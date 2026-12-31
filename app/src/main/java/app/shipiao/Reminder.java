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
    static void notifyBudgetAlert(Context c, String title, String body, int notifId) {
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.createNotificationChannel(new NotificationChannel("budget_alerts", "预算超额提醒", NotificationManager.IMPORTANCE_HIGH));
            Notification n = new Notification.Builder(c, "budget_alerts")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, notifId, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .build();
            nm.notify(notifId, n);
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("unchecked")
    public static void checkBudgetOverrunsForLedger(Context c, java.io.File ledgerFile, String txnCategory, String txnDateIso) {
        if (c == null || ledgerFile == null || !ledgerFile.exists()) return;
        try {
            JSONObject doc = new JSONObject(LedgerCodec.readUtf8(ledgerFile));
            JSONArray txns = doc.optJSONArray("txns");
            if (txns == null) return;
            JSONObject rates = doc.optJSONObject("rates");
            JSONObject prefs = doc.optJSONObject("prefs");
            int weekStart = prefs != null ? prefs.optInt("weekStart", 1) : 1;

            LocalDate today = LocalDate.now();
            LocalDate txnDay = (txnDateIso != null && txnDateIso.length() >= 10)
                ? LocalDate.parse(txnDateIso.substring(0, 10)) : today;
            String curMonth = today.toString().substring(0, 7);
            int dow = today.getDayOfWeek().getValue() % 7; // Sun=0..Sat=6
            LocalDate wkStart = today.minusDays((dow - weekStart + 7) % 7);
            LocalDate wkEnd = wkStart.plusDays(6);

            double monthBudget = doc.optDouble("budget", 0);
            double weekBudget = doc.optDouble("weekBudget", 0);
            JSONObject catBudgets = doc.optJSONObject("catBudgets");
            double catLimit = (catBudgets != null && txnCategory != null) ? catBudgets.optDouble(txnCategory, 0) : 0;

            double monthSpent = 0, weekSpent = 0, catSpent = 0;
            for (int i = 0; i < txns.length(); i++) {
                JSONObject t = txns.optJSONObject(i);
                if (t == null || !"expense".equals(t.optString("type"))) continue;
                String tm = t.optString("time", "");
                if (tm.length() < 10) continue;
                String dStr = tm.substring(0, 10);
                double amt = t.optDouble("amount", 0);
                String cur = t.optString("currency", "CNY");
                double fx = (rates != null && rates.has(cur)) ? rates.optDouble(cur, 1.0) : 1.0;
                double cny = Math.round(amt * fx * 100.0) / 100.0;
                if (dStr.startsWith(curMonth)) {
                    monthSpent += cny;
                    if (txnCategory != null && txnCategory.equals(t.optString("category"))) {
                        catSpent += cny;
                    }
                }
                if (dStr.compareTo(wkStart.toString()) >= 0 && dStr.compareTo(wkEnd.toString()) <= 0) {
                    weekSpent += cny;
                }
            }
            java.util.List<String> lines = new java.util.ArrayList<>();
            boolean inCurWeek = !txnDay.isBefore(wkStart) && !txnDay.isAfter(wkEnd);
            boolean inCurMonth = txnDay.toString().startsWith(curMonth);
            if (inCurWeek && weekBudget > 0 && weekSpent > weekBudget) {
                lines.add(String.format(java.util.Locale.CHINA, "周预算超支 ¥%.2f（预算 ¥%.0f，已花 ¥%.2f）", weekSpent - weekBudget, weekBudget, weekSpent));
            }
            if (inCurMonth && catLimit > 0 && catSpent > catLimit) {
                String catLbl = ParsedRecord.categoryLabel(txnCategory);
                lines.add(String.format(java.util.Locale.CHINA, "%s分类超支 ¥%.2f（上限 ¥%.0f，已花 ¥%.2f）", catLbl, catSpent - catLimit, catLimit, catSpent));
            }
            if (inCurMonth && monthBudget > 0 && monthSpent > monthBudget) {
                lines.add(String.format(java.util.Locale.CHINA, "月总预算超支 ¥%.2f（预算 ¥%.0f，已花 ¥%.2f）", monthSpent - monthBudget, monthBudget, monthSpent));
            }
            if (!lines.isEmpty()) {
                notifyBudgetAlert(c, "预算超额提醒", String.join("；", lines), 88);
            }
        } catch (Exception ignored) {}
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
