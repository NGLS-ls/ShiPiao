package app.shipiao;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.widget.Toast;
import app.shipiao.autobk.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Decode only user-selected, granted images, one at a time. Never persist the bitmap. */
final class BillImageImport {
    private static final int LIMIT=12;
    private final Activity host;
    private AlertDialog progress;
    private BillReview review;
    private volatile Thread worker;

    BillImageImport(Activity host){ this.host=host; }

    private void message(String message){
        Toast.makeText(host,message,Toast.LENGTH_LONG).show();
    }

    List<Uri> images(Intent data, boolean share){
        Set<Uri> picked=new LinkedHashSet<>();
        try {
            if (share && (data.getType()==null || !data.getType().startsWith("image/")))
                return Collections.emptyList();
            ClipData clip=data.getClipData();
            int count=clip==null?1:clip.getItemCount();
            if(count>LIMIT){message("每次最多选择 "+LIMIT+" 张截图");return Collections.emptyList();}
            for(int i=0;i<count;i++){
                Uri uri=clip==null?data.getData():clip.getItemAt(i).getUri();
                if(uri==null || !"content".equals(uri.getScheme()) || uri.getAuthority()==null
                        || uri.getAuthority().equals(host.getPackageName()+".fileprovider")
                        || (share && host.checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION)!=PackageManager.PERMISSION_GRANTED)){
                    message("无法读取图片，请在自动记账中选择截图");
                    return Collections.emptyList();
                }
                picked.add(uri);
            }
        }catch(RuntimeException malformed){message("无法读取图片");return Collections.emptyList();}
        return new ArrayList<>(picked);
    }

    void close(){
        Thread current=worker;
        worker=null;
        if(current!=null)current.interrupt();
        if(progress!=null)progress.dismiss();
        if(review!=null)review.close();
    }

    void start(List<Uri> images){
        if(images.isEmpty())return;
        if(worker!=null || (review!=null && review.isShowing())){
            message("请先完成当前账单核对");return;
        }
        progress=new AlertDialog.Builder(host).setTitle("正在识别账单")
                .setMessage("本机识别中，请稍候…").setNegativeButton("取消",null).show();
        progress.setOnDismissListener(dialog->{
            if(dialog==progress && worker!=null){worker.interrupt();worker=null;}
        });
        worker=new Thread(()->scan(images),"bill-images");
        worker.start();
    }

    private List<String> recognize(Uri uri,int width) throws Exception {
        Bitmap bmp=ImageDecoder.decodeBitmap(ImageDecoder.createSource(host.getContentResolver(),uri),
                (decoder,info,source)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    double scale=Math.min(1,Math.min(width/(double)w,Math.sqrt(7000000d/w/h)));
                    decoder.setTargetSize(Math.max(1,(int)Math.round(w*scale)),Math.max(1,(int)Math.round(h*scale)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        CompletableFuture<List<String>> task=new CompletableFuture<>();
        AutobkOcrEngine.recognize(host,bmp,true,(lines,elapsed,error)->{
            if(error==null)task.complete(lines);
            else task.completeExceptionally(new IOException(error));
        });
        return task.get(30,TimeUnit.SECONDS);
    }

    private void scan(List<Uri> images){
        Thread ticket=Thread.currentThread();
        AutobkConfig cfg=new AutobkConfig(host);
        String ledger=LedgerBridge.resolveWritableLedgerId(host,cfg.getDefaultLedgerId());
        List<ParsedRecord> rows=new ArrayList<>();
        int unread=0,skipped=0;
        long now=System.currentTimeMillis();
        for(int i=0;i<images.size() && ticket==worker;i++){
            int index=i+1;
            host.runOnUiThread(()->{
                if(ticket==worker)progress.setMessage("第 "+index+" / "+images.size()+" 张 · 仅在本机处理");
            });
            try{
                List<String> lines=recognize(images.get(i),1600);
                RuleEngine engine=new RuleEngine(cfg.getMerchantMemory(BillImageParser.source(lines)));
                BillImageParser parsed=BillImageParser.parse(lines,engine,now);
                if(parsed.list && parsed.skipped>0 && ticket==worker){
                    // Replace the entire pass only if all good rows are accounted for.
                    try{
                        BillImageParser alt=BillImageParser.parse(recognize(images.get(i),720),engine,now);
                        if(parsed.canReplaceWith(alt))parsed=alt;
                    }catch(InterruptedException cancel){return;}
                    catch(Exception ignored){ /* keep the original rows */ }
                }
                if(parsed.rows.isEmpty()) unread++;
                skipped+=parsed.skipped;
                for(ParsedRecord r:parsed.rows)rows.add(r.withLedgerId(ledger));
            }catch(InterruptedException cancel){return;}
            catch(Exception unavailable){unread++;}
        }
        if(ticket!=worker)return;
        int failed=unread, incomplete=skipped;
        BillReview draft=rows.isEmpty()?null:new BillReview(host,rows,failed,incomplete);
        host.runOnUiThread(()->{
            if(ticket!=worker || host.isFinishing() || host.isDestroyed())return;
            worker=null;
            progress.dismiss();
            if(draft==null){
                message("未识别到完整交易，请选择含金额、收支方向和时间的账单列表或支付详情");
                return;
            }
            review=draft;
            review.show();
        });
    }
}
