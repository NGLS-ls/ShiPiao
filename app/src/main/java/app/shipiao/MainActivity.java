package app.shipiao;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.*;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import app.shipiao.autobk.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    public static final String OFFER_BILL_PICKER = "app.shipiao.action.OFFER_BILL_PICKER";
    static final int REQ_EXPORT_BACKUP = 10;
    static final int REQ_IMPORT_BACKUP = 11;
    static final int REQ_PICK_ACCOUNT_COVER = 12;
    static final int REQ_PICK_BILLS = 13;
    private WebView web;
    private AssistantClient assistant;
    private AutomationPanel automation;
    private RelayHubUpdater updater;
    private void relay(String callback, String data){
        runOnUiThread(()->js("window."+callback+" && "+callback+"("+JSONObject.quote(data)+")"));
    }
    private int top,bottom;
    private String pendingBackup;
    private final Runnable updated=()->runOnUiThread(()->js("window.refresh && refresh(true)"));
    private final Bridge bridge=new Bridge();
    private void js(String s){if(web!=null)web.evaluateJavascript(s,null);}
    private void message(String s){runOnUiThread(()->Toast.makeText(this,s,Toast.LENGTH_LONG).show());}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        web=new WebView(this);
        if(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")){
            web.setLayerType(View.LAYER_TYPE_SOFTWARE,null);
        }
        android.widget.FrameLayout root=new android.widget.FrameLayout(this);
        root.addView(web);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            float density=getResources().getDisplayMetrics().density;
            top=Math.round(bars.top/density);
            bottom=Math.round(bars.bottom/density);
            int keyboard=insets.getInsets(WindowInsets.Type.ime()).bottom;
            // Resize the viewport once. Padding a WebView leaves fixed elements under the IME.
            if (keyboard>0) bottom=0;
            if(v.getPaddingBottom()!=keyboard)v.setPadding(0,0,0,keyboard);
            js("window.insets && insets()");
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient(){
            public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
        });
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(bridge,"Phone");
        automation=new AutomationPanel(this, data->relay("testResult",data));
        web.addJavascriptInterface(automation,"Automation");
        assistant=new AssistantClient(this,data->relay("assistantResult",data));
        web.addJavascriptInterface(assistant,"Online");
        updater=new RelayHubUpdater(this,data->relay("updateState",data));
        web.addJavascriptInterface(updater,"Updater");
        synchronized(LedgerBridge.LOCK){LedgerBridge.listener=updated;}
        web.loadUrl("file:///android_asset/index.html");
        if(state==null) offerBillImages(getIntent());
    }

    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        offerBillImages(intent);
    }

    private AlertDialog billPrompt;
    private final BillImageImport billImport = new BillImageImport(this);
    private void offerBillImages(Intent intent){
        if (intent != null && OFFER_BILL_PICKER.equals(intent.getAction())) {
            if (billPrompt != null) billPrompt.dismiss();
            billPrompt = new AlertDialog.Builder(this)
                    .setTitle("选择账单截图补记？")
                    .setMessage("未能确认可识别的账单窗口。可从相册选择已保存的账单截图，仅在本机识别，核对后入账。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("选择截图", (dialog, which) -> automation.pickBillImages())
                    .show();
            return;
        }
        if(intent==null || !(Intent.ACTION_SEND.equals(intent.getAction())
                || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()))) return;
        java.util.List<android.net.Uri> images=billImport.images(intent,true);
        if(images.isEmpty()) return;
        if(billPrompt!=null) billPrompt.dismiss();
        billPrompt=new AlertDialog.Builder(this)
                .setTitle("识别 "+images.size()+" 张账单截图？")
                .setMessage("仅在本机读取所选图片。请核对每笔交易，确认后入账。")
                .setNegativeButton("取消",null)
                .setPositiveButton("识别", (dialog,which)->billImport.start(images))
                .show();
    }
    @Override protected void onResume(){
        super.onResume();
        if(updater!=null) updater.onHostResume();
        js("window.refresh && refresh(false)");
    }
    @Override public void onConfigurationChanged(Configuration newConfig){
        super.onConfigurationChanged(newConfig);
        js("window.onSystemThemeChanged && onSystemThemeChanged()");
    }
    @Override protected void onDestroy(){
        synchronized(LedgerBridge.LOCK){if(LedgerBridge.listener==updated)LedgerBridge.listener=null;}
        billImport.close();
        if(billPrompt!=null)billPrompt.dismiss();
        if(updater!=null)updater.close();
        assistant.close(); web.destroy(); web=null; super.onDestroy();
    }
    @Override public void onBackPressed(){
        web.evaluateJavascript("window.back && back()",value->{if(!"true".equals(value))moveTaskToBack(true);});
    }
    private class Bridge {
        private String snapshot;
        private String currentId = LedgerBridge.ID_PERSONAL;
        @JavascriptInterface public int top(){return top;}
        @JavascriptInterface public int bottom(){return bottom;}
        @JavascriptInterface public void icons(boolean light){
            runOnUiThread(()->{
                int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                int bits=(light?WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS:0);
                if(getPreferences(0).getBoolean("lightNav",true))bits|=WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                getWindow().getInsetsController().setSystemBarsAppearance(bits,mask);
            });
        }
        @JavascriptInterface public void lightNav(boolean b){getPreferences(0).edit().putBoolean("lightNav",b).apply();}
        @JavascriptInterface public void haptic(){runOnUiThread(()->web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP));}
        @JavascriptInterface public boolean isSystemDark(){
            int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return mode == Configuration.UI_MODE_NIGHT_YES;
        }
        @JavascriptInterface public void pickAccountCover(){
            runOnUiThread(()->{
                Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                try{startActivityForResult(i,REQ_PICK_ACCOUNT_COVER);}catch(Exception e){message("未找到相册或文件选择器");}
            });
        }
        @JavascriptInterface public boolean demo(){return LedgerBridge.ID_DEMO.equals(currentBook());}
        @JavascriptInterface public void choose(boolean b){chooseBook(b?LedgerBridge.ID_DEMO:LedgerBridge.ID_PERSONAL);}
        @JavascriptInterface public String books(){
            java.util.List<java.util.Map<String,Object>> out=new java.util.ArrayList<>();
            for(LedgerBridge.LedgerMeta m:LedgerBridge.listLedgers(MainActivity.this)) out.add(m.toMap());
            return MiniJson.stringify(out);
        }
        @JavascriptInterface public String currentBook(){
            SharedPreferences p=getPreferences(0);
            String saved=p.getString("current_book","");
            if(saved.isEmpty()) saved=p.getBoolean("demo",true)?LedgerBridge.ID_DEMO:LedgerBridge.ID_PERSONAL;
            if(LedgerBridge.findLedger(MainActivity.this,saved)==null) saved=LedgerBridge.ID_PERSONAL;
            return saved;
        }
        @JavascriptInterface public void chooseBook(String id){
            if(LedgerBridge.findLedger(MainActivity.this,id)==null) id=LedgerBridge.ID_PERSONAL;
            getPreferences(0).edit()
                .putString("current_book",id)
                .putBoolean("demo",LedgerBridge.ID_DEMO.equals(id))
                .apply();
        }
        @JavascriptInterface public String createBook(String name,String icon,int color,String desc){
            try{
                LedgerBridge.LedgerMeta m=LedgerBridge.createLedger(MainActivity.this,name,icon,color,desc);
                return MiniJson.stringify(m.toMap());
            }catch(Exception e){
                return "{\"error\":"+JSONObject.quote(e.getMessage()!=null?e.getMessage():"创建账本失败")+"}";
            }
        }
        @JavascriptInterface public String updateBook(String id,String name,String icon,int color,String desc){
            return LedgerBridge.updateLedger(MainActivity.this,id,name,icon,color,desc);
        }
        @JavascriptInterface public String deleteBook(String id){
            String err=LedgerBridge.deleteLedger(MainActivity.this,id);
            if(err.isEmpty() && id.equals(currentBook())) chooseBook(LedgerBridge.ID_PERSONAL);
            return err;
        }
        @JavascriptInterface public boolean enabled(){return new AutobkConfig(MainActivity.this).isEnabled();}
        @JavascriptInterface public int pending(){return new AutobkStore(MainActivity.this).loadPending().size();}
        @JavascriptInterface public void keyboard(boolean show){
            runOnUiThread(()->{
                if(web==null)return;
                android.view.inputmethod.InputMethodManager ime=getSystemService(android.view.inputmethod.InputMethodManager.class);
                if(show){web.requestFocus();ime.showSoftInput(web,0);}
                else ime.hideSoftInputFromWindow(web.getWindowToken(),0);
            });
        }
        @JavascriptInterface public long revision(String id){
            String target = (id == null || id.isEmpty()) ? currentId : id;
            return LedgerBridge.revision(target);
        }
        @JavascriptInterface public String read(boolean demo){
            return readBook(demo?LedgerBridge.ID_DEMO:LedgerBridge.ID_PERSONAL);
        }
        @JavascriptInterface public String readBook(String id){
            synchronized(LedgerBridge.LOCK){
                if(LedgerBridge.findLedger(MainActivity.this,id)==null) id=LedgerBridge.ID_PERSONAL;
                currentId=id;
                File f=LedgerBridge.file(MainActivity.this,id);
                try{return snapshot=f.exists()?LedgerCodec.readUtf8(f):"";}
                catch(Exception e){snapshot=null;return "ERROR";}
            }
        }
        @JavascriptInterface public String save(boolean demo,String body){
            return saveBook(demo?LedgerBridge.ID_DEMO:LedgerBridge.ID_PERSONAL,body);
        }
        @JavascriptInterface public String saveBook(String id,String body){
            synchronized(LedgerBridge.LOCK){
                if(id==null || !id.equals(currentId)) return "账本已有新记录，已刷新，请重试";
                File f=LedgerBridge.file(MainActivity.this,id);
                try{
                    String prior=f.exists()?LedgerCodec.readUtf8(f):"";
                    if(!prior.equals(snapshot)) return "账本已有新记录，已刷新，请重试";
                    String invalid=LedgerCodec.validateSchema(MiniJson.parseObject(body));
                    if(invalid!=null)return invalid;
                    if(!prior.isEmpty())LedgerCodec.writeUtf8Atomic(new File(f+".backup"),prior);
                    LedgerCodec.writeUtf8Atomic(f,body);
                    LedgerBridge.bumpRevision(id);
                    snapshot=body;
                    if(!LedgerBridge.ID_DEMO.equals(id))Reminder.schedule(MainActivity.this);
                    return "";
                }catch(Exception e){return "保存失败，请检查存储空间";}
            }
        }
        @JavascriptInterface public void reminders(){
            if(Build.VERSION.SDK_INT>=33)runOnUiThread(()->requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},1));
        }
        @JavascriptInterface public void notifyBudget(String title, String body, int id){
            if(title==null || body==null || body.isEmpty()) return;
            Reminder.notifyBudgetAlert(MainActivity.this, title, body, id > 0 ? id : 88);
        }
        @JavascriptInterface public void backup(boolean export){
            final String exportSnap;
            final String label;
            synchronized(LedgerBridge.LOCK){
                exportSnap=export?snapshot:null;
                LedgerBridge.LedgerMeta meta=LedgerBridge.findLedger(MainActivity.this,currentId);
                label=meta!=null?meta.name:"账本";
            }
            if(export && exportSnap==null){
                message("账本尚未就绪，请稍后重试导出");
                return;
            }
            runOnUiThread(()->{
                if(export) pendingBackup=exportSnap;
                Intent i=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
                if(export)i.putExtra(Intent.EXTRA_TITLE,"拾票-"+label+".json");
                try{startActivityForResult(i,export?REQ_EXPORT_BACKUP:REQ_IMPORT_BACKUP);}catch(Exception e){message("未找到文件管理器");}
            });
        }
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==REQ_PICK_BILLS){
            if(result==RESULT_OK && data!=null)billImport.start(billImport.images(data,false));
            return;
        }
        if(result!=RESULT_OK||data==null||data.getData()==null){
            if(code==REQ_EXPORT_BACKUP)pendingBackup=null;
            return;
        }
        final android.net.Uri uri=data.getData();
        if(code==REQ_EXPORT_BACKUP){
            final String payload=pendingBackup;
            pendingBackup=null;
            if(payload==null){
                message("导出失败：账本快照已失效，请重新导出");
                return;
            }
            new Thread(()->{
                try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null)throw new IOException("无法打开输出流");
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                    message("已导出账本");
                }catch(Exception e){message("文件导出失败，请检查存储权限与空间");}
            },"shipiao-export").start();
        }else if(code==REQ_IMPORT_BACKUP){
            new Thread(()->{
                try(InputStream in=getContentResolver().openInputStream(uri)){
                    if(in==null)throw new IOException("无法打开输入流");
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    byte[] buf=new byte[8192];
                    for(int n;(n=in.read(buf))!=-1;){
                        if(n==0)continue;
                        bytes.write(buf,0,n);
                        if(bytes.size()>12*1024*1024)throw new IOException("文件过大");
                    }
                    final String json=bytes.toString("UTF-8");
                    runOnUiThread(()->js("restore("+JSONObject.quote(json)+")"));
                }catch(Exception e){message("文件操作失败，请检查格式和权限（最大 12 MB）");}
            },"shipiao-import").start();
        }else if(code==REQ_PICK_ACCOUNT_COVER){
            new Thread(()->{
                try{
                    byte[] rawBytes;
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        if(in==null)throw new IOException("无法读取图片");
                        ByteArrayOutputStream bos=new ByteArrayOutputStream();
                        byte[] buf=new byte[8192];
                        for(int n;(n=in.read(buf))!=-1;){
                            if(n==0)continue;
                            bos.write(buf,0,n);
                            if(bos.size()>20*1024*1024)throw new IOException("图片过大");
                        }
                        rawBytes=bos.toByteArray();
                    }
                    BitmapFactory.Options bounds=new BitmapFactory.Options();
                    bounds.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(rawBytes,0,rawBytes.length,bounds);
                    if(bounds.outWidth<=0 || bounds.outHeight<=0)throw new IOException("无效图片");
                    int maxDim=900;
                    int sample=1;
                    while((bounds.outWidth/sample)>maxDim*2 || (bounds.outHeight/sample)>maxDim*2){
                        sample*=2;
                    }
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inSampleSize=sample;
                    Bitmap bmp=BitmapFactory.decodeByteArray(rawBytes,0,rawBytes.length,opts);
                    if(bmp==null)throw new IOException("解码图片失败");
                    int rot=0;
                    try(InputStream exIn=new ByteArrayInputStream(rawBytes)){
                        ExifInterface exif=new ExifInterface(exIn);
                        int ori=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);
                        if(ori==ExifInterface.ORIENTATION_ROTATE_90)rot=90;
                        else if(ori==ExifInterface.ORIENTATION_ROTATE_180)rot=180;
                        else if(ori==ExifInterface.ORIENTATION_ROTATE_270)rot=270;
                    }catch(Exception ignored){}
                    if(rot!=0){
                        Matrix m=new Matrix();
                        m.postRotate(rot);
                        Bitmap rotated=Bitmap.createBitmap(bmp,0,0,bmp.getWidth(),bmp.getHeight(),m,true);
                        if(rotated!=bmp){bmp.recycle();bmp=rotated;}
                    }
                    int w=bmp.getWidth(), h=bmp.getHeight();
                    if(w>maxDim || h>maxDim){
                        float ratio=Math.min((float)maxDim/w,(float)maxDim/h);
                        int nw=Math.max(1,Math.round(w*ratio));
                        int nh=Math.max(1,Math.round(h*ratio));
                        Bitmap scaled=Bitmap.createScaledBitmap(bmp,nw,nh,true);
                        if(scaled!=bmp){bmp.recycle();bmp=scaled;}
                        w=nw; h=nh;
                    }
                    ByteArrayOutputStream jpegOut=new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG,82,jpegOut);
                    bmp.recycle();
                    String b64="data:image/jpeg;base64,"+Base64.encodeToString(jpegOut.toByteArray(),Base64.NO_WRAP);
                    final int fw=w, fh=h;
                    runOnUiThread(()->js("window.onAccountCoverPicked && onAccountCoverPicked("+JSONObject.quote(b64)+","+fw+","+fh+")"));
                }catch(Exception e){
                    message("导入卡面图片失败，请选择常见 JPG/PNG/WebP 图片");
                }
            },"shipiao-cover").start();
        }
    }
}
