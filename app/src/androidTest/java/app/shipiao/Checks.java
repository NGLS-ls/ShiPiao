package app.shipiao;
import android.app.*;
import android.graphics.*;
import app.shipiao.autobk.*;
import android.content.*;
import android.os.Bundle;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Runs inside the test process with isolated preferences and in-memory HTTP fixtures. */
public class Checks extends Instrumentation {
    private int status=200;
    private Mock last;
    class Mock extends HttpsURLConnection {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        Mock(URL url){super(url);}
        @Override public OutputStream getOutputStream(){return bytes;}
        @Override public int getResponseCode(){return status;}
        @Override public InputStream getInputStream(){
            String msg="{\"choices\":[{\"message\":{\"content\":\"回答\"}}]}";
            return new ByteArrayInputStream(msg.getBytes(StandardCharsets.UTF_8));
        }
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public String getCipherSuite(){return "fixture";}
        @Override public void disconnect(){}
        @Override public boolean usingProxy(){return false;}
        @Override public void connect(){}
    }
    private int packetBench;
    private int fullBench;
    private int walletBench;
    private int payBench;
    @Override public void onCreate(Bundle args){
        if (args != null) {
            packetBench = parseBenchArg(args.getString("packetBench", "0"));
            fullBench = parseBenchArg(args.getString("fullBench", "0"));
            walletBench = parseBenchArg(args.getString("walletBench", "0"));
            payBench = parseBenchArg(args.getString("payBench", "0"));
        }
        start();
    }
    private static int parseBenchArg(String raw) {
        try { return Integer.parseInt(raw == null ? "0" : raw.trim()); }
        catch (NumberFormatException ignored) { return 0; }
    }
    private void check(boolean value,String tag){if(!value)throw new AssertionError(tag);}
    private void checkImageShare() {
        Context app=getTargetContext();
        Intent share=new Intent(Intent.ACTION_SEND).setType("image/png").setPackage(app.getPackageName());
        android.content.pm.ResolveInfo target=app.getPackageManager().resolveActivity(share,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        check(target!=null && target.activityInfo.name.endsWith(".BillImageShare"), "single image share");
        share.setAction(Intent.ACTION_SEND_MULTIPLE);
        check(share.resolveActivity(app.getPackageManager())!=null,"multiple bill images");
        share.setType("text/plain");
        check(share.resolveActivity(app.getPackageManager())==null, "no text sharing");
    }

    private void checkWindowDelivery() throws Exception {
        Context app = getTargetContext();
        android.content.pm.ServiceInfo tile = app.getPackageManager().getServiceInfo(
                new ComponentName(app, BillTileService.class), 0);
        check("android.permission.BIND_QUICK_SETTINGS_TILE".equals(tile.permission), "tile is SystemUI only");
        try (android.content.res.XmlResourceParser config =
                     getTargetContext().getResources().getXml(R.xml.autobk_accessibility)) {
            int token;
            do { token = config.next(); }
            while (token != config.START_TAG && token != config.END_DOCUMENT);
            check(token == config.START_TAG, "missing accessibility service config");
            int events = config.getAttributeIntValue("http://schemas.android.com/apk/res/android",
                    "accessibilityEventTypes", 0);
            int needed = android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    | android.view.accessibility.AccessibilityEvent.TYPE_WINDOWS_CHANGED;
            check((events & needed) == needed, "window signals for shared bill pages");
            check(config.getAttributeIntValue("http://schemas.android.com/apk/res/android",
                    "notificationTimeout", -1) == 0, "do not coalesce packet and pane state events");
        }
    }

    private void checkLedgerRouting() throws Exception {
        String space = "ledger-fixture-" + System.nanoTime();
        File dir = new File(getTargetContext().getCacheDir(), space);
        check(dir.mkdir(), "isolated ledger directory");
        Context isolated = new ContextWrapper(getTargetContext()) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return dir; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return getTargetContext().getSharedPreferences(space, MODE_PRIVATE);
            }
        };
        try {
            AutobkConfig cfg = new AutobkConfig(isolated);
            check(cfg.isDupConfirmEnabled() && cfg.isUpdateBalanceEnabled() && !cfg.isEnabled(), "safe defaults");
            check(!cfg.walletCompat(), "wallet fallback requires opt-in");
            cfg.setWalletCompat(true);
            check(new AutobkConfig(isolated).walletCompat() && !cfg.isOcrCaptureEnabled()
                    && !cfg.isEnabled(), "wallet preference cannot enable capture");
            cfg.setWalletCompat(false);
            check(!cfg.trusted(ParsedRecord.PKG_WECHAT) && !cfg.approveInstalled("example.other"), "unapproved source");
            String pkg = ParsedRecord.PKG_WECHAT;
            LedgerBridge.ensureLedgerFileExists(isolated, LedgerBridge.ID_PERSONAL);
            LedgerBridge.LedgerMeta work = LedgerBridge.createLedger(isolated, "work", "wallet", 1, "");
            AutobkStore store = new AutobkStore(isolated);
            ParsedRecord gift = new RuleEngine().parse(new CaptureEvent(pkg, "LuckyMoneyNewDetailUI",
                    java.util.Arrays.asList("已存入零钱", "1.23元"), ParsedRecord.CH_ACCESSIBILITY,
                    System.currentTimeMillis()), java.util.Collections.singleton(pkg)).withLedgerId(work.id).withAccountId("wx");
            checkConfirmUi(isolated, gift);
            check(store.upsert(gift), "save candidate");
            String prior = LedgerCodec.readUtf8(LedgerBridge.file(isolated, false));
            check(LedgerBridge.deleteLedger(isolated, work.id).isEmpty(), "delete target");
            check(!LedgerBridge.commitRecord(isolated, gift, true).success, "deleted target fails closed");
            check(prior.equals(LedgerCodec.readUtf8(LedgerBridge.file(isolated, false))), "no fallback write");
            ParsedRecord edited = gift.withLedgerId(LedgerBridge.ID_PERSONAL);
            check(LedgerBridge.commitRecord(isolated, edited, true).adjusted, "explicit reroute");
            check(LedgerBridge.commitRecord(isolated, edited, true).duplicate, "double click");
            check(cfg.getMerchantMemory(pkg).lookupRule("微信红包","income") != null, "learn binding");
            check(cfg.getMerchantMemory(pkg).lookupRule("微信红包","expense") == null, "no direction leakage");
            check(cfg.getMerchantMemory(ParsedRecord.PKG_ALIPAY).lookupRule("微信红包","income") == null, "no app leakage");
            cfg.setDebugLogEnabled(true);
            store.log("synthetic-private-text");
            store.log("OCR");
            check(store.readLogs().size()==1 && !store.readLogs().get(0).contains("private"), "no raw log");
            java.util.List<Object> backlog = new java.util.ArrayList<>();
            for (int i=0; i<201; i++) {
                java.util.Map<String,Object> item=gift.toMap();
                item.put("id","test-"+i);
                backlog.add(item);
            }
            LedgerCodec.writeUtf8Atomic(new File(dir, "autobk/records.json"), MiniJson.stringify(backlog));
            check(store.upsert(gift) && store.loadPending().size()==202, "pending items not evicted");
        } finally {
            getTargetContext().deleteSharedPreferences(space);
            for (File f : java.util.Objects.requireNonNull(dir.listFiles())) {
                if (f.isDirectory()) for (File item : java.util.Objects.requireNonNull(f.listFiles())) item.delete();
                f.delete();
            }
            dir.delete();
        }
    }

    private android.view.View action(android.view.View root, String text) {
        java.util.ArrayList<android.view.View> hits = new java.util.ArrayList<>();
        root.findViewsWithText(hits, text, android.view.View.FIND_VIEWS_WITH_TEXT);
        for (android.view.View hit : hits) {
            if (hit instanceof android.widget.Button && text.contentEquals(((android.widget.Button) hit).getText()))
                return hit;
        }
        throw new AssertionError("missing action " + text);
    }

    private void checkConfirmUi(Context ctx, ParsedRecord gift) throws Exception {
        java.util.concurrent.FutureTask<Boolean> test = new java.util.concurrent.FutureTask<>(() -> {
            java.util.List<ParsedRecord> saved = new java.util.ArrayList<>();
            android.view.View card = ConfirmUiBuilder.buildCard(ctx, gift.withPossibleDuplicate(true),
                    new ConfirmUiBuilder.Listener() {
                        public void onConfirm(ParsedRecord edited, Runnable retry) { saved.add(edited); }
                        public void onIgnore(ParsedRecord r) { throw new AssertionError("unexpected ignore"); }
                        public void onDefer(ParsedRecord r) { throw new AssertionError("unexpected defer"); }
                    });
            action(card, "编辑").performClick();
            check(action(card, "红包").isSelected(), "selected category");
            action(card, "奖金").performClick();
            action(card, "收起").performClick();
            android.view.View submit = action(card, "仍要入账");
            submit.performClick();
            submit.performClick();
            check(saved.size() == 1 && !submit.isEnabled(), "single submission");
            ParsedRecord edited = saved.get(0);
            check("bonus".equals(edited.category) && gift.ledgerId.equals(edited.ledgerId)
                    && "wx".equals(edited.accountId) && edited.amountFen == 123 && edited.possibleDuplicate,
                    "edited receipt and duplicate flag");
            return true;
        });
        runOnMainSync(test);
        test.get();
    }

    private void checkPacketOcr(boolean incoming) throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(720, 1100, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.BLACK);
        text.setTextSize(42);
        canvas.drawText(incoming ? "微信红包" : "发出的红包", 250, 165, text);
        text.setTextSize(78);
        canvas.drawText(incoming ? "18.50 元" : "88.00 元", 210, 350, text);
        text.setTextSize(42);
        canvas.drawText(incoming ? "已存入零钱" : "等待对方领取", 230, 460, text);
        canvas.drawText("3个红包共88.00元", 120, 680, text);
        canvas.drawText("领取记录", 90, 820, text);
        canvas.drawText("38.00元", 450, 940, text);
        BlockingQueue<String> answer = new LinkedBlockingQueue<>();
        AutobkOcrEngine.recognize(getTargetContext(), bitmap, true, (lines, elapsed, error) -> {
            if (error != null) { answer.offer(error); return; }
            String pkg = ParsedRecord.PKG_WECHAT;
            ParsedRecord r = new RuleEngine().parse(new CaptureEvent(pkg, "LuckyMoneyNewDetailUI",
                    lines, ParsedRecord.CH_OCR, System.currentTimeMillis()), java.util.Collections.singleton(pkg));
            answer.offer(r != null && r.isPacket() && r.amountFen == (incoming ? 1850L : 8800L)
                    && (incoming ? ParsedRecord.TYPE_INCOME : ParsedRecord.TYPE_EXPENSE).equals(r.type) ? "OK" : "unexpected synthetic lines " + lines);
        });
        String result = answer.poll(30, TimeUnit.SECONDS);
        check("OK".equals(result), "red packet OCR " + result);
    }

    private void checkPacketBillImage() throws Exception {
        Bitmap bmp=Bitmap.createBitmap(1080,2408,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.BLACK);
        p.setTextSize(46);
        c.drawText("微信红包-发给测试",310,525,p);
        p.setTextSize(96);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText("-0.05",425,670,p);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(40);
        String[] keys={"当前状态","红包详情","支付时间","支付方式","交易单号","商户单号"};
        String[] values={"支付成功","恭喜发财","2026-12-25 12:30:00","零钱","42000000112233445566","8899000011112222"};
        for(int i=0;i<keys.length;i++){
            p.setColor(Color.GRAY); c.drawText(keys[i],70,920+i*90,p);
            p.setColor(Color.BLACK); c.drawText(values[i],310,920+i*90,p);
        }
        BlockingQueue<String> answer=new LinkedBlockingQueue<>();
        WalletChecks.run(getTargetContext(),bmp);
        AutobkOcrEngine.recognize(getTargetContext(),bmp,true,(lines,elapsed,error)->{
            String pkg=ParsedRecord.PKG_WECHAT;
            ParsedRecord r=new RuleEngine().parse(new CaptureEvent(pkg,"SelectedPacketImage",lines,
                    ParsedRecord.CH_IMAGE,System.currentTimeMillis()),java.util.Collections.singleton(pkg));
            answer.offer(r!=null && r.isPacket() && r.amountFen==5 && ParsedRecord.TYPE_EXPENSE.equals(r.type)
                    && !CapturePolicy.mayAutoCommit(r) ? "OK" : "synthetic bill: "+lines);
        });
        String result=answer.poll(30, TimeUnit.SECONDS);
        check("OK".equals(result),"packet bill OCR "+result);
    }

    @Override public void onStart(){
        Bundle result=new Bundle();
        if (packetBench != 0 || fullBench != 0 || walletBench != 0 || payBench != 0) {
            try {
                String report = payBench != 0
                        ? WalletChecks.benchmarkPaySuccess(getTargetContext(), payBench)
                        : walletBench != 0
                        ? WalletChecks.benchmarkWalletBills(getTargetContext(), walletBench)
                        : packetBench != 0
                        ? PacketBenchmark.run(getTargetContext(), packetBench)
                        : PacketBenchmark.runAllScenes(getTargetContext(), fullBench);
                result.putString("benchmark", report);
                finish(Activity.RESULT_OK, result);
            } catch (Throwable failure) {
                result.putString("benchmark", "FAIL " + failure);
                finish(Activity.RESULT_CANCELED, result);
            }
            return;
        }
        String space="assistant-fixture-"+System.nanoTime();
        SharedPreferences prefs=getTargetContext().getSharedPreferences(space,0);
        BlockingQueue<String> replies=new LinkedBlockingQueue<>();
        AssistantClient client=new AssistantClient(prefs,url->last=new Mock(url),replies::offer);
        int code=Activity.RESULT_CANCELED;
        try{
            checkWindowDelivery();
            checkImageShare();
            checkLedgerRouting();
            checkPacketOcr(true);
            checkPacketOcr(false);
            checkPacketBillImage();
            client.send("0","本机");
            check(last==null&&replies.take().contains("联网开关"),"disabled");
            String key="fixture-token";
            for(String id:new String[]{"gemini","deepseek","compatible"}){
                String endpoint="https://example.invalid/v1";
                check(client.save(id,endpoint,"model-fixture",key,true).isEmpty(),"save "+id);
                check(!client.settings().contains(key)&&!prefs.getAll().toString().contains(key),"storage");
                client.send("1","本月支出");
                JSONObject msg=new JSONObject(replies.poll(8,TimeUnit.SECONDS));
                check("回答".equals(msg.optString("answer")),"response "+msg.optString("error"));
                check(last.getURL().getPath().endsWith("/chat/completions"),"route");
                check(!last.getInstanceFollowRedirects(),"redirect");
                check(("Bearer "+key).equals(last.getRequestProperty("Authorization")),"auth");
                check(last.bytes.toString("UTF-8").contains("本月支出"),"payload");
            }
            check(!client.save("compatible","https://other.invalid","m","",true).isEmpty(),"changed host");
            check(!client.save("compatible","http://example.invalid","m",key,true).isEmpty(),"http");
            status=401;client.send("2","fixture");check(replies.take().contains("API Key"),"401");
            status=429;client.send("3","fixture");check(replies.take().contains("额度"),"429");
            client.forget("compatible");check(!prefs.contains("compatible.secret")&&!prefs.getBoolean("enabled",true),"delete");
            result.putString("checks","PASS: window event delivery config, image sharing, confirmation UI, ledger routing, merchant binding, backlog, diagnostic privacy, red packet and bill PP-OCRv5 OCR, mock Gemini, DeepSeek, compatible, opt-in, credentials, endpoint change, 401/429");
            code=Activity.RESULT_OK;
        }catch(Throwable e){result.putString("checks","FAIL "+e.toString());}
        finally{client.close();getTargetContext().deleteSharedPreferences(space);finish(code,result);}
    }
}
