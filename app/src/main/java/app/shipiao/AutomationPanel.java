package app.shipiao;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.widget.Toast;
import app.shipiao.autobk.*;
import org.json.*;
import java.util.*;
import java.util.function.Consumer;

final class AutomationPanel {
    private final Activity host;
    private final AutobkConfig cfg;
    private final AutobkStore store;
    private final Consumer<String> result;
    private volatile ParsedRecord preview;

    AutomationPanel(Activity host, Consumer<String> result){
        this.host=host;
        cfg=new AutobkConfig(host);
        store=new AutobkStore(host);
        this.result=result;
    }
    private String installed(String pkg){
        try{return host.getPackageManager().getPackageInfo(pkg,0).versionName;}
        catch(Exception e){return "";}
    }
    @JavascriptInterface public String state(){
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("enabled",cfg.isEnabled());
        m.put("wx",cfg.isWeChatAllowed());
        m.put("ali",cfg.isAlipayAllowed());
        m.put("wxVersion",installed(ParsedRecord.PKG_WECHAT));
        m.put("aliVersion",installed(ParsedRecord.PKG_ALIPAY));
        m.put("wxTrusted",cfg.trusted(ParsedRecord.PKG_WECHAT));
        m.put("aliTrusted",cfg.trusted(ParsedRecord.PKG_ALIPAY));
        m.put("connected",AutobkNotificationListener.isConnected());
        m.put("nodes",cfg.isNodeCaptureEnabled());
        m.put("notify",cfg.isNotifyCaptureEnabled());
        m.put("ocr",cfg.isOcrCaptureEnabled());
        m.put("popup",cfg.isPopupConfirmMode());
        m.put("duplicate",cfg.isDupConfirmEnabled());
        m.put("balance",cfg.isUpdateBalanceEnabled());
        m.put("seconds",cfg.getDedupWindowSeconds());
        m.put("log",cfg.isDebugLogEnabled());
        m.put("a11y",AutobkAccessibilityService.isConnected());
        m.put("overlay",Settings.canDrawOverlays(host));
        NotificationManager nm=host.getSystemService(NotificationManager.class);
        m.put("listener",nm.isNotificationListenerAccessGranted(new ComponentName(host,AutobkNotificationListener.class)));
        m.put("post",nm.areNotificationsEnabled());
        m.put("power",host.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(host.getPackageName()));
        m.put("rules",cfg.loadAllMerchantRules().size());
        m.put("pending",store.loadPending().size());
        String defaultId=LedgerBridge.resolveWritableLedgerId(host,cfg.getDefaultLedgerId());
        LedgerBridge.LedgerMeta defMeta=LedgerBridge.findLedger(host,defaultId);
        m.put("defaultLedger",defaultId);
        m.put("defaultLedgerName",defMeta!=null?defMeta.name:"个人账本");
        m.put("pickLedger",cfg.isPickLedgerOnConfirmEnabled());
        List<Map<String,Object>> ledgersOut=new ArrayList<>();
        for(LedgerBridge.LedgerMeta lm:LedgerBridge.listWritableLedgers(host)){
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("id",lm.id);item.put("name",lm.name);
            ledgersOut.add(item);
        }
        m.put("ledgers",ledgersOut);
        m.put("ready",LedgerBridge.ledgerExists(host,defaultId));
        return MiniJson.stringify(m);
    }
    @JavascriptInterface public boolean approveSource(String key){
        String pkg = "wx".equals(key) ? ParsedRecord.PKG_WECHAT : "ali".equals(key) ? ParsedRecord.PKG_ALIPAY : "";
        if(!cfg.approveInstalled(pkg))return false;
        set(key,true);
        return true;
    }
    @JavascriptInterface public void set(String key,boolean enabled){
        switch(key){
            case "enabled":cfg.setEnabled(enabled);break;
            case "wx":cfg.setWeChatAllowed(enabled);break;
            case "ali":cfg.setAlipayAllowed(enabled);break;
            case "nodes":cfg.setNodeCaptureEnabled(enabled);break;
            case "notify":cfg.setNotifyCaptureEnabled(enabled);break;
            case "ocr":cfg.setOcrCaptureEnabled(enabled);break;
            case "popup":cfg.setPopupConfirmMode(enabled);break;
            case "duplicate":cfg.setDupConfirmEnabled(enabled);break;
            case "balance":cfg.setUpdateBalanceEnabled(enabled);break;
            case "pickLedger":cfg.setPickLedgerOnConfirmEnabled(enabled);break;
            case "log":cfg.setDebugLogEnabled(enabled);break;
            default:return;
        }
        host.runOnUiThread(AutobkAccessibilityService::refreshServiceConfig);
    }
    @JavascriptInterface public void defaultLedger(String id){
        String resolved=LedgerBridge.resolveWritableLedgerId(host,id);
        LedgerBridge.ensureLedgerFileExists(host,resolved);
        cfg.setDefaultLedgerId(resolved);
        host.runOnUiThread(AutobkAccessibilityService::refreshServiceConfig);
    }
    @JavascriptInterface public void seconds(int n){cfg.setDedupWindowSeconds(n);}
    @JavascriptInterface public void permission(String key){
        host.runOnUiThread(()->{
            Intent intent;
            Uri uri=Uri.parse("package:"+host.getPackageName());
            switch(key){
                case "a11y":intent=new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);break;
                case "listener":intent=new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);break;
                case "overlay":intent=new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,uri);break;
                case "post":intent=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,host.getPackageName());break;
                case "power":intent=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,uri);break;
                default:return;
            }
            try{host.startActivity(intent);}
            catch(Exception e){
                try{host.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri));}
                catch(Exception ignored){Toast.makeText(host,"请在系统设置中打开拾票记账",Toast.LENGTH_LONG).show();}
            }
        });
    }
    @JavascriptInterface public String history(){
        List<Map<String,Object>> out=new ArrayList<>();
        for(ParsedRecord r:store.loadAll()){
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("id",r.id);item.put("title",r.title);item.put("source",r.sourceName);
            item.put("type",r.type);item.put("amount",r.amountYuan());item.put("time",r.timestampMs);
            item.put("channel",ParsedRecord.channelLabel(r.channel));
            item.put("status",r.status);item.put("category",ParsedRecord.categoryLabel(r.category));
            item.put("dup",r.possibleDuplicate);out.add(item);
        }
        return MiniJson.stringify(out);
    }
    @JavascriptInterface public String rules(){
        Map<String,String> labels=new HashMap<>();
        for(LedgerBridge.LedgerMeta m:LedgerBridge.listWritableLedgers(host)) labels.put(m.id,m.name);
        Map<String,Map<String,String>> accounts=new HashMap<>();
        List<List<String>> out=new ArrayList<>();
        cfg.loadAllMerchantRules().forEach((key,r)->{
            String[] parts=key.split("\\|",4);
            String scope="旧规则 · 仅建议分类", name=key, account="";
            if(parts.length==4 && labels.containsKey(parts[0])){
                scope=labels.get(parts[0])+" · "+ParsedRecord.sourceDisplayName(parts[1]);
                name=parts[3];
                if(!accounts.containsKey(parts[0])){
                    Map<String,String> names=new HashMap<>();
                    for(LedgerCodec.AccountOption a:LedgerBridge.listAccounts(host,parts[0])) names.put(a.id,a.name);
                    accounts.put(parts[0], names);
                }
                account=accounts.get(parts[0]).getOrDefault(r.accountId,"");
            }else if(parts.length==4){
                scope="账本已删除"; name=parts[3];
            }
            out.add(Arrays.asList(key,r.titleAlias.isEmpty()?name:r.titleAlias,
                    r.category.startsWith("cat_")?"自定义分类":ParsedRecord.categoryLabel(r.category),account,scope));
        });
        return MiniJson.stringify(out);
    }
    @JavascriptInterface public String logs(){return MiniJson.stringify(store.readLogs());}
    @JavascriptInterface public void clear(String key,String name){
        switch(key){
            case "rules":cfg.clearMerchantRules();break;
            case "rule":cfg.deleteMerchantRule(name);break;
            case "logs":store.clearLogs();break;
            case "history":store.clearAllRecords();break;
        }
    }
    @JavascriptInterface public void review(String id){
        ParsedRecord p=preview;
        if(p!=null && id.equals(p.id)){store.upsert(p);preview=null;}
        if(store.findById(id)==null)return;
        host.runOnUiThread(()->host.startActivity(new Intent(host,ConfirmDialogActivity.class)
                .putExtra(ConfirmDialogActivity.EXTRA_RECORD_ID,id)));
    }
    private void parse(String pkg,List<String> lines,String channel,String info){
        ParsedRecord r=new RuleEngine(cfg.getMerchantMemory(pkg)).parse(
            new CaptureEvent(pkg,"selftest",lines,channel,System.currentTimeMillis()),Collections.singleton(pkg));
        preview=r;
        Map<String,String> m=new HashMap<>();
        m.put("info",info);
        if(r!=null){
            m.put("id",r.id);
            m.put("label",r.sourceName+" · "+ParsedRecord.typeLabel(r.type)+" ¥"+r.amountYuanString()
                +" · "+ParsedRecord.categoryLabel(r.category)+" "+r.title);
        }else m.put("label","没有识别到完整的交易信息");
        result.accept(MiniJson.stringify(m));
    }
    @JavascriptInterface public void testText(String text,boolean alipay){
        parse(alipay?ParsedRecord.PKG_ALIPAY:ParsedRecord.PKG_WECHAT,
            Arrays.asList(text.split("\\r?\\n")),ParsedRecord.CH_ACCESSIBILITY,"文本识别");
    }
    static final int PICK_PACKET = 12;

    @JavascriptInterface public void pickPacketImage(){
        host.runOnUiThread(()->{
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            try { host.startActivityForResult(pick, PICK_PACKET); }
            catch (ActivityNotFoundException e) { imageMessage("未找到图片选择器"); }
        });
    }

    private void imageMessage(String text){
        host.runOnUiThread(()->{
            if(!host.isFinishing() && !host.isDestroyed()) Toast.makeText(host,text,Toast.LENGTH_LONG).show();
        });
    }

    void readPacketImage(Uri uri){
        if(!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())){
            imageMessage("请从系统选择器选择截图");
            return;
        }
        final String ledger = LedgerBridge.resolveWritableLedgerId(host,cfg.getDefaultLedgerId());
        imageMessage("正在本机识别微信红包截图");
        new Thread(()->{
            try{
                ImageDecoder.Source src = ImageDecoder.createSource(host.getContentResolver(),uri);
                Bitmap image = ImageDecoder.decodeBitmap(src,(decoder,info,source)->{
                    int side = Math.max(info.getSize().getWidth(),info.getSize().getHeight());
                    if (side > 3200) decoder.setTargetSampleSize((side + 3199) / 3200);
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                AutobkOcrEngine.recognize(host,image,true,(lines,elapsed,error)->{
                    if(error!=null){imageMessage("截图识别失败，请稍后重试");return;}
                    String pkg=ParsedRecord.PKG_WECHAT;
                    ParsedRecord record=new RuleEngine(cfg.getMerchantMemory(pkg)).parse(
                            new CaptureEvent(pkg,"SelectedPacketImage",lines,ParsedRecord.CH_IMAGE,
                                    System.currentTimeMillis()), Collections.singleton(pkg));
                    if(record==null || !record.isPacket()){
                        imageMessage("未识别到明确金额和收支方向，请选择完整的微信红包详情或已到账、支付成功的红包账单");
                        return;
                    }
                    final ParsedRecord candidate = record.withLedgerId(ledger);
                    new Thread(()->reviewPacketImage(candidate), "shipiao-packet-review").start();
                });
            }catch(Exception e){imageMessage("无法读取这张图片，请重新选择截图");}
        },"shipiao-packet-image").start();
    }

    // This explicit import must not require live capture permissions or silently post a bill.
    private void reviewPacketImage(ParsedRecord record){
        if(host.isFinishing() || host.isDestroyed()) return;
        boolean pendingMatch = false;
        String pendingReviewId = null;
        for(ParsedRecord existing:store.loadAll()){
            if (existing.isPacket() && ParsedRecord.STATUS_PENDING.equals(existing.status)
                    && record.ledgerId.equals(existing.ledgerId) && record.type.equals(existing.type)
                    && record.amountFen == existing.amountFen
                    && (record.tradeNo.isEmpty() || existing.tradeNo.isEmpty())
                    && Math.abs(record.capturedAtMs-existing.capturedAtMs) <= 86_400_000L) pendingMatch=true;
            if(!record.tradeNo.isEmpty() && record.dedupKey().equals(existing.dedupKey())){
                if(ParsedRecord.STATUS_SAVED.equals(existing.status)){
                    imageMessage("同一交易单号已经入账");
                    return;
                }
                if(ParsedRecord.STATUS_PENDING.equals(existing.status) && pendingReviewId == null){
                    pendingReviewId = existing.id;
                }
            }
        }
        if(pendingReviewId != null){
            final String targetId = pendingReviewId;
            host.runOnUiThread(()->{
                if(!host.isFinishing() && !host.isDestroyed()) review(targetId);
            });
            return;
        }
        boolean similar;
        try {
            similar=LedgerCodec.hasSimilar(LedgerBridge.file(host,record.ledgerId),record,
                    cfg.getDedupWindowSeconds()*1000L);
        } catch(Exception unavailable) { similar=true; }
        if(!store.upsert(record.withPossibleDuplicate(similar || pendingMatch))){
            imageMessage("待确认记录保存失败");
            return;
        }
        host.runOnUiThread(()->{
            if(!host.isFinishing() && !host.isDestroyed()) review(record.id);
        });
    }

    @JavascriptInterface public void testOcr(){
        Bitmap bmp=Bitmap.createBitmap(720,420,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(7,193,96)); p.setTextSize(42);p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText("支付成功",270,95,p);
        p.setColor(Color.DKGRAY);p.setTextSize(36);c.drawText("瑞幸咖啡",285,175,p);
        p.setTextSize(64);c.drawText("¥23.50",240,270,p);
        p.setTextSize(26);c.drawText("交易单号: 420000999920261224",150,345,p);
        AutobkOcrEngine.recognize(host,bmp,true,(lines,elapsed,error)->{
            if(error!=null){result.accept("{\"label\":\"OCR 自检失败，请重试\"}");return;}
            parse(ParsedRecord.PKG_WECHAT,lines,ParsedRecord.CH_OCR,"离线 OCR · "+elapsed+" ms\n"+String.join("\n",lines));
        });
    }
}
