package app.shipiao;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import app.shipiao.autobk.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public final class MainActivity extends Activity {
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
        if(state==null) offerPacketImage(getIntent());
    }

    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        offerPacketImage(intent);
    }

    private AlertDialog packetPrompt;
    private void offerPacketImage(Intent intent){
        if(intent==null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        android.net.Uri uri;
        try {
            String mime=intent.getType();
            if(mime==null || !mime.startsWith("image/")) return;
            ClipData clip=intent.getClipData();
            if(clip==null || clip.getItemCount()!=1){
                message("请分享一张红包截图，或在自动记账中选择图片");
                return;
            }
            uri=clip.getItemAt(0).getUri();
            if(uri==null || !"content".equals(uri.getScheme()) || uri.getAuthority()==null
                    || uri.getAuthority().equals(getPackageName()+".fileprovider")
                    || checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                message("无法读取分享的图片，请在自动记账中选择截图");
                return;
            }
        } catch(RuntimeException malformed) {
            message("无法读取分享的图片");
            return;
        }
        // An external sender cannot initiate a read or create a pending record on its own.
        if(packetPrompt!=null) packetPrompt.dismiss();
        packetPrompt=new AlertDialog.Builder(this)
                .setTitle("识别微信红包截图？")
                .setMessage("仅在本机读取这张图片。识别后请核对金额和收支方向，确认后入账。")
                .setNegativeButton("取消",null)
                .setPositiveButton("识别", (dialog,which)->automation.readPacketImage(uri))
                .show();
    }
    @Override protected void onResume(){super.onResume(); js("window.refresh && refresh(false)");}
    @Override protected void onDestroy(){
        synchronized(LedgerBridge.LOCK){if(LedgerBridge.listener==updated)LedgerBridge.listener=null;}
        if(packetPrompt!=null)packetPrompt.dismiss();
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
                    snapshot=body;
                    if(!LedgerBridge.ID_DEMO.equals(id))Reminder.schedule(MainActivity.this);
                    return "";
                }catch(Exception e){return "保存失败，请检查存储空间";}
            }
        }
        @JavascriptInterface public void reminders(){
            if(Build.VERSION.SDK_INT>=33)runOnUiThread(()->requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},1));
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
                try{startActivityForResult(i,export?10:11);}catch(Exception e){message("未找到文件管理器");}
            });
        }
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null){
            if(code==10)pendingBackup=null;
            return;
        }
        final android.net.Uri uri=data.getData();
        if(code==AutomationPanel.PICK_PACKET){
            automation.readPacketImage(uri);
        }else if(code==10){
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
        }else if(code==11){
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
        }
    }
}
