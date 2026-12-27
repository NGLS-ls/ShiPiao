package app.shipiao;
import android.app.*;
import android.content.*;
import app.shipiao.autobk.*;
import java.time.*;
import org.json.*;

public class Reminder extends BroadcastReceiver {
    private static JSONObject read(Context c)throws Exception{
        return new JSONObject(LedgerCodec.readUtf8(LedgerBridge.file(c,false)));
    }
    static void schedule(Context c){
        try {
            AlarmManager am=c.getSystemService(AlarmManager.class);
            PendingIntent pi=PendingIntent.getBroadcast(c,7,new Intent(c,Reminder.class),PendingIntent.FLAG_IMMUTABLE);
            String time=read(c).optString("reminder","");
            if(time.isEmpty()){am.cancel(pi);return;}
            ZonedDateTime now=ZonedDateTime.now(),next=now.with(LocalTime.parse(time));
            if(!next.isAfter(now))next=next.plusDays(1);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next.toInstant().toEpochMilli(),pi);
        }catch(Exception ignored){}
    }
    @Override public void onReceive(Context c,Intent i){
        schedule(c);
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()))return;
        try{
            JSONObject book=read(c);
            if(book.optString("reminder").isEmpty())return;
            int count=0;
            for(LedgerBridge.LedgerMeta m:LedgerBridge.listWritableLedgers(c)){
                try{
                    java.io.File f=LedgerBridge.file(c,m.id);
                    if(!f.exists())continue;
                    JSONObject b=new JSONObject(LedgerCodec.readUtf8(f));
                    JSONArray subs=b.optJSONArray("subs");
                    if(subs==null)continue;
                    for(int n=0;n<subs.length();n++){
                        try{
                            JSONObject s=subs.getJSONObject(n);
                            if(!s.optBoolean("paused")&&!LocalDate.parse(s.getString("date")).isAfter(LocalDate.now()))count++;
                        }catch(Exception ignored){}
                    }
                }catch(Exception ignored){}
            }
            if(count==0)return;
            NotificationManager nm=c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("bills","到期提醒",NotificationManager.IMPORTANCE_DEFAULT));
            nm.notify(7,new Notification.Builder(c,"bills").setSmallIcon(android.R.drawable.ic_menu_today)
                .setContentTitle("拾票记账").setContentText("有 "+count+" 笔周期账单到期，请核对")
                .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c,0,new Intent(c,MainActivity.class),PendingIntent.FLAG_IMMUTABLE)).build());
        }catch(Exception ignored){}
    }
}
