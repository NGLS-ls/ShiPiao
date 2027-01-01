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
        List<Map<String,Object>> embeddedHosts=cfg.listInstalledEmbeddedHosts();
        int embeddedUntrusted=0;
        for(Map<String,Object> eh:embeddedHosts){
            if(!Boolean.TRUE.equals(eh.get("trusted"))) embeddedUntrusted++;
        }
        m.put("embeddedHosts",embeddedHosts);
        m.put("embeddedUntrustedCount",embeddedUntrusted);
        m.put("connected",AutobkNotificationListener.isConnected());
        m.put("nodes",cfg.isNodeCaptureEnabled());
        m.put("notify",cfg.isNotifyCaptureEnabled());
        m.put("ocr",cfg.isOcrCaptureEnabled());
        m.put("walletCompat",cfg.walletCompat());
        m.put("walletSession",cfg.walletSession());
        m.put("usage",cfg.usageAllowed());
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
        m.put("rules",cfg.getMerchantRulesCount());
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
    @JavascriptInterface public int approveEmbeddedHosts(){
        if(!cfg.trusted(ParsedRecord.PKG_ALIPAY)) return 0;
        int count=cfg.approveEmbeddedAlipayHosts();
        host.runOnUiThread(AutobkAccessibilityService::refreshServiceConfig);
        return count;
    }
    @JavascriptInterface public void set(String key,boolean enabled){
        switch(key){
            case "enabled":cfg.setEnabled(enabled);break;
            case "wx":cfg.setWeChatAllowed(enabled);break;
            case "ali":
                cfg.setAlipayAllowed(enabled);
                if (enabled && cfg.trusted(ParsedRecord.PKG_ALIPAY)) cfg.approveEmbeddedAlipayHosts();
                break;
            case "nodes":cfg.setNodeCaptureEnabled(enabled);break;
            case "notify":cfg.setNotifyCaptureEnabled(enabled);break;
            case "ocr":cfg.setOcrCaptureEnabled(enabled);break;
            case "walletCompat":cfg.setWalletCompat(enabled);break;
            case "walletSession":cfg.setWalletSession(enabled);break;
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
                case "usage":
                    intent=new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,uri);
                    if(intent.resolveActivity(host.getPackageManager())==null)
                        intent=new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    break;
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
    static final int PICK_BILLS = MainActivity.REQ_PICK_BILLS;
    @JavascriptInterface public void pickBillImages(){
        host.runOnUiThread(()->{
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            try { host.startActivityForResult(pick,PICK_BILLS); }
            catch (ActivityNotFoundException missing) {
                Toast.makeText(host,"未找到图片选择器",Toast.LENGTH_LONG).show();
            }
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
