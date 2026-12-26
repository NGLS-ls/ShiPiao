package app.shipiao;
import android.app.*;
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
    @Override public void onCreate(Bundle args){start();}
    private void check(boolean value,String tag){if(!value)throw new AssertionError(tag);}
    @Override public void onStart(){
        Bundle result=new Bundle();
        String space="assistant-fixture-"+System.nanoTime();
        SharedPreferences prefs=getTargetContext().getSharedPreferences(space,0);
        BlockingQueue<String> replies=new LinkedBlockingQueue<>();
        AssistantClient client=new AssistantClient(prefs,url->last=new Mock(url),replies::offer);
        int code=Activity.RESULT_CANCELED;
        try{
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
            result.putString("checks","PASS: mock Gemini, DeepSeek, compatible, opt-in, credentials, endpoint change, 401/429");
            code=Activity.RESULT_OK;
        }catch(Throwable e){result.putString("checks","FAIL "+e.toString());}
        finally{client.close();getTargetContext().deleteSharedPreferences(space);finish(code,result);}
    }
}
