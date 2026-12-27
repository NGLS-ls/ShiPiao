package app.shipiao.autobk;

import android.app.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;
import static app.shipiao.autobk.ParsedRecord.*;

/** In-memory preview. Only explicitly checked rows enter the normal ledger writer. */
public final class BillReview {
    private static final int INK=0xff241f1d, MUTED=0xff726863, RED=0xffb23f20, GREEN=0xff087252;
    private static final class Row {
        ParsedRecord record;
        boolean checked,locked;
        String warning="",error="";
        Row(ParsedRecord record){this.record=record;}
    }
    private final Activity host;
    private final List<Row> rows=new ArrayList<>();
    private final List<ParsedRecord> history;
    private final List<?> txns;
    private final List<LedgerCodec.AccountOption> accounts;
    private final String ledgerName;
    private final int unread, skipped;
    private final long window;
    private final boolean broken;
    private Dialog dialog,editor;
    private TextView totals,submit,all;
    private ScrollView scroll;
    private LinearLayout list;
    private boolean saving;

    // Load one consistent snapshot off the UI thread. The writer validates again at commit.
    public BillReview(Activity host,List<ParsedRecord> input,int unread,int skipped){
        this.host=host;
        this.unread=unread;
        this.skipped=skipped;
        String id=input.get(0).ledgerId;
        window=new AutobkConfig(host).getDedupWindowSeconds()*1000L;
        synchronized(LedgerBridge.LOCK){
            LedgerBridge.LedgerMeta meta=LedgerBridge.findLedger(host,id);
            ledgerName=meta==null?"账本不可用":meta.name;
            accounts=LedgerBridge.listAccounts(host,id);
            history=new AutobkStore(host).loadAll();
            List<?> saved=Collections.emptyList();
            boolean failed=false;
            try {
                File f=LedgerBridge.file(host,id);
                if(f.exists()){
                    Object data=MiniJson.parseObject(LedgerCodec.readUtf8(f)).get("txns");
                    if(data instanceof List)saved=(List<?>)data;
                    else failed=true;
                }
            }catch(Exception e){failed=true;}
            txns=saved;
            broken=failed || meta==null || meta.isDemo;
        }
        // Prefer an itemized receipt with an ID to an overlapping statement row.
        input.sort(Comparator.comparing((ParsedRecord r)->r.tradeNo.isEmpty()));
        for(ParsedRecord r:input){
            Row row=new Row(r.withAccountId(ConfirmUiBuilder.resolveInitialAccountId(r,accounts)));
            classify(row);
            row.checked=!row.locked && row.warning.isEmpty();
            rows.add(row);
        }
        rows.sort(Comparator.comparingLong((Row r)->r.record.timestampMs).reversed());
    }

    private void classify(Row row){
        ParsedRecord r=row.record;
        row.locked=broken;
        row.warning=broken?"账本不可用，请重新选择账本":"";
        if(broken)return;
        for(ParsedRecord prior:history){
            if(prior.id.equals(r.id) || STATUS_IGNORED.equals(prior.status))continue;
            if(!r.tradeNo.isEmpty() && prior.dedupKey().equals(r.dedupKey())){
                row.locked=true;
                row.warning=STATUS_SAVED.equals(prior.status)?"同一单号已入账":"同一单号已在识别记录中";
                return;
            }
            if(!STATUS_SAVED.equals(prior.status) && similar(r,prior))row.warning="待确认记录中有相似交易";
        }
        for(Object item:txns){
            if(!(item instanceof Map))continue;
            Map<?,?> txn=(Map<?,?>)item;
            if(!r.tradeNo.isEmpty() && r.tradeNo.equals(txn.get("tradeNo"))
                    && r.sourcePkg.equals(txn.get("sourcePkg")) && r.eventKind().equals(txn.get("eventKind"))){
                row.locked=true;
                row.warning="同一单号已入账";
                return;
            }
            if(LedgerCodec.similar(txn,r,window))row.warning="账本中有相似交易";
        }
        for(Row other:rows){
            if(other==row)continue;
            if(!r.tradeNo.isEmpty() && other.record.dedupKey().equals(r.dedupKey()) && !other.locked){
                row.locked=true;
                row.warning="本批次单号重复";
                return;
            }
            if(row.warning.isEmpty() && similar(r,other.record))row.warning="本批次中有相似交易";
        }
        row.record=r.withPossibleDuplicate(!row.warning.isEmpty());
    }

    private static boolean similar(ParsedRecord a,ParsedRecord b){
        if(!a.ledgerId.equals(b.ledgerId) || !a.eventKind().equals(b.eventKind()) || a.amountFen!=b.amountFen
                || !a.currency.equals(b.currency) || LedgerCodec.distinctImageIds(a.tradeNo,b.tradeNo))return false;
        return a.timestampMs/60000==b.timestampMs/60000
                || (a.isPacket() && b.isPacket() && (a.capturedAtMs==a.timestampMs || b.capturedAtMs==b.timestampMs)
                    && Math.abs(a.capturedAtMs-b.capturedAtMs)<86400000L);
    }

    public boolean isShowing(){return dialog!=null && dialog.isShowing();}
    public void close(){
        if(editor!=null)editor.dismiss();
        if(dialog!=null)dialog.dismiss();
    }
    private int dp(int n){return ConfirmUiBuilder.dp(host,n);}
    private LinearLayout box(boolean horizontal){
        LinearLayout b=new LinearLayout(host);
        b.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(horizontal)b.setGravity(Gravity.CENTER_VERTICAL);
        return b;
    }
    private TextView text(String value,int size,int color,boolean bold){
        TextView t=new TextView(host);
        t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return t;
    }
    private TextView action(String value,View.OnClickListener click){
        TextView t=text(value,14,RED,true);
        t.setMinHeight(dp(44));t.setGravity(Gravity.CENTER);t.setPadding(dp(8),0,dp(8),0);
        t.setOnClickListener(click);return t;
    }
    private GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private LinearLayout.LayoutParams fill(){return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);}
    private static String yuan(long fen){return String.format(Locale.CHINA,"¥%,d.%02d",fen/100,fen%100);}

    public void show(){
        dialog=new Dialog(host,android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root=box(false);
        root.setBackgroundColor(0xfff6f4f1);
        root.setPadding(dp(16),dp(10),dp(16),dp(12));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(dp(16)+bars.left,dp(10)+bars.top,dp(16)+bars.right,dp(12)+bars.bottom);
            return insets;
        });
        LinearLayout header=box(true);
        header.addView(text("核对账单",24,INK,true),fill());
        header.addView(action("取消",v->{if(!saving)close();}));
        root.addView(header);
        LinearLayout tools=box(true);
        tools.addView(text(ledgerName+"  ·  共 "+rows.size()+" 笔",14,MUTED,false),fill());
        tools.addView(action("批量选账户",v->chooseAccount()));
        all=action("",v->{
            if(saving)return;
            boolean select=false;
            for(Row r:rows)if(!r.locked && r.warning.isEmpty() && !r.checked)select=true;
            for(Row r:rows)r.checked=select && !r.locked && r.warning.isEmpty();
            render();
        });
        tools.addView(all);
        root.addView(tools);
        String tip="点交易修改金额和分类，点日期修改时间";
        if(unread+skipped>0)tip=unread+" 张未识别，"+skipped+" 行信息不完整，已跳过";
        int excluded=0;
        for(Row row:rows)if(!row.checked)excluded++;
        if(excluded>0 && !broken)tip="已排除 "+excluded+" 条重复或相似记录 · "+tip;
        TextView hint=text(tip,13,unread+skipped>0?RED:MUTED,false);
        hint.setPadding(0,0,0,dp(10));root.addView(hint);
        scroll=new ScrollView(host);list=box(false);scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        totals=text("",15,INK,true);totals.setPadding(0,dp(12),0,dp(12));root.addView(totals);
        submit=action("",v->confirm());
        submit.setTextSize(17);submit.setTextColor(0xffffffff);
        submit.setBackground(bg(INK,16));submit.setMinHeight(dp(54));root.addView(submit,MATCH_PARENT,WRAP_CONTENT);
        dialog.setContentView(root);
        dialog.getWindow().setDecorFitsSystemWindows(false);
        dialog.show();
        render();
    }

    private void render(){
        int y=scroll.getScrollY();
        list.removeAllViews();
        for(Row row:rows){
            ParsedRecord r=row.record;
            LinearLayout card=box(true);
            card.setBackground(bg(0xffffffff,17));
            card.setPadding(dp(4),dp(11),dp(13),dp(11));
            CheckBox check=new CheckBox(host);
            check.setButtonTintList(android.content.res.ColorStateList.valueOf(row.checked?RED:0xffaea49e));
            check.setChecked(row.checked);check.setEnabled(!row.locked);
            check.setContentDescription("选择"+r.title+" "+r.amountYuanString());
            check.setOnCheckedChangeListener((button,on)->{
                if(saving){button.setChecked(row.checked);return;}
                row.checked=on;
                button.setButtonTintList(android.content.res.ColorStateList.valueOf(on?RED:0xffaea49e));
                update();
            });
            card.addView(check,dp(44),dp(54));
            LinearLayout body=box(false),line=box(true);
            TextView title=text(r.title,16,INK,true);
            title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(title,fill());
            boolean income=TYPE_INCOME.equals(r.type);
            line.addView(text("  "+(income?"+":TYPE_TRANSFER.equals(r.type)?"":"−")+yuan(r.amountFen),
                    17,income?GREEN:INK,true));
            body.addView(line);
            String account=r.accountId.isEmpty()?"选择账户":r.sourceName;
            for(LedgerCodec.AccountOption a:accounts)if(a.id.equals(r.accountId))account=a.name;
            String date=new SimpleDateFormat("yyyy/MM/dd HH:mm",Locale.CHINA).format(new Date(r.timestampMs));
            TextView when=text(date+(r.timestampMs==r.capturedAtMs?" · 识别时间":""),13,MUTED,false);
            when.setPadding(0,dp(5),0,dp(4));
            when.setOnClickListener(v->{if(!row.locked && !saving)date(row);});
            body.addView(when);
            body.addView(text(ParsedRecord.categoryLabel(r.category)+" · "+account,13,r.accountId.isEmpty()?RED:MUTED,false));
            if(!row.warning.isEmpty())body.addView(text(row.warning,13,RED,true));
            if(!row.error.isEmpty())body.addView(text(row.error,13,RED,true));
            body.setOnClickListener(v->{if(!row.locked && !saving)edit(row);});
            card.addView(body,fill());if(row.locked)card.setAlpha(.58f);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT);
            lp.bottomMargin=dp(8);list.addView(card,lp);
        }
        scroll.post(()->scroll.scrollTo(0,y));update();
    }

    private void update(){
        int count=0;
        long income=0,out=0;
        boolean more=false;
        for(Row row:rows){
            if(!row.checked){
                if(!row.locked && row.warning.isEmpty())more=true;
                continue;
            }
            count++;
            if(TYPE_INCOME.equals(row.record.type))income+=row.record.amountFen;
            if(TYPE_EXPENSE.equals(row.record.type))out+=row.record.amountFen;
        }
        all.setText(more?"全选非重复":"全不选");
        totals.setText(String.format(Locale.CHINA,"支出 %s    收入 %s",yuan(out),yuan(income)));
        submit.setText(saving?"正在入账…":"确认入账  "+count+" 笔");
        submit.setEnabled(!saving && count>0);
        submit.setAlpha(submit.isEnabled()?1f:.45f);
    }

    private void chooseAccount(){
        if(saving)return;
        if(accounts.isEmpty()){toast("请先在钱包中添加账户");return;}
        String[] names=new String[accounts.size()];
        for(int i=0;i<names.length;i++)names[i]=accounts.get(i).name;
        new AlertDialog.Builder(host).setTitle("为选中交易设置账户").setItems(names,(d,i)->{
            for(Row row:rows)if(row.checked)row.record=row.record.withAccountId(accounts.get(i).id);
            render();
        }).show();
    }

    private void changed(Row row,ParsedRecord edited){
        row.error="";
        row.record=edited;
        classify(row);
        row.checked=!row.locked && row.warning.isEmpty();
        render();
    }

    private void date(Row row){
        Calendar c=Calendar.getInstance();
        c.setTimeInMillis(row.record.timestampMs);
        new DatePickerDialog(host,(d,y,m,day)->{
            c.set(y,m,day);
            new TimePickerDialog(host,(t,h,min)->{
                c.set(y,m,day,h,min,0);c.set(Calendar.MILLISECOND,0);
                changed(row,row.record.withImageTime(c.getTimeInMillis()));
            },c.get(Calendar.HOUR_OF_DAY),c.get(Calendar.MINUTE),true).show();
        },c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void edit(Row row){
        editor=new Dialog(host);
        editor.requestWindowFeature(Window.FEATURE_NO_TITLE);
        editor.setContentView(ConfirmUiBuilder.imageEditor(host,row.record,new ConfirmUiBuilder.Listener(){
            public void onConfirm(ParsedRecord r,Runnable retry){editor.dismiss();changed(row,r);}
            public void onIgnore(ParsedRecord r){editor.dismiss();}
            public void onDefer(ParsedRecord r){editor.dismiss();}
        }));
        editor.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        editor.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        editor.show();
        editor.getWindow().setLayout(host.getResources().getDisplayMetrics().widthPixels-dp(32),WRAP_CONTENT);
    }

    private void toast(String value){Toast.makeText(host,value,Toast.LENGTH_LONG).show();}

    private void confirm(){
        if(saving)return;
        List<Row> chosen=new ArrayList<>();
        int risk=0;
        for(Row row:rows)if(row.checked && !row.locked){
            if(row.record.accountId.isEmpty()){toast("请先为选中交易选择账户");chooseAccount();return;}
            if(!row.warning.isEmpty())risk++;
            chosen.add(row);
        }
        if(chosen.isEmpty())return;
        if(risk>0){
            new AlertDialog.Builder(host).setTitle("再次核对重复交易")
                    .setMessage("已选 "+chosen.size()+" 笔中有 "+risk+" 笔疑似重复。请核实它们是独立交易。")
                    .setNegativeButton("返回核对",null)
                    .setPositiveButton("仍要入账",(d,i)->save(chosen)).show();
        }else save(chosen);
    }

    private void save(List<Row> chosen){
        if(saving)return;
        // The writer prepends each transaction. Insert the oldest selected item first.
        Collections.reverse(chosen);
        saving=true;dialog.setCancelable(false);update();
        new Thread(()->{
            Map<Row,String> failed=new LinkedHashMap<>();
            int duplicates=0;
            AutobkStore store=new AutobkStore(host);
            for(Row row:chosen){
                ParsedRecord r=row.record;
                try{
                    if(!store.upsert(r)){failed.put(row,"无法保存到识别记录");continue;}
                    LedgerCodec.AppendResult result=LedgerBridge.commitRecord(host,r,true);
                    if(!result.success)failed.put(row,result.error);
                    else if(result.duplicate)duplicates++;
                    else SharedDedup.INSTANCE.markSettled(r);
                }catch(RuntimeException ex){failed.put(row,"请检查账本后重试");}
            }
            String outcome="已入账 "+(chosen.size()-duplicates-failed.size())+" 笔"
                    +(duplicates>0?"，跳过重复 "+duplicates+" 笔":"")
                    +(failed.isEmpty()?"":"，失败 "+failed.size()+" 笔");
            host.runOnUiThread(()->{
                if(!isShowing() || host.isDestroyed())return;
                saving=false;dialog.setCancelable(true);
                toast(outcome);
                if(failed.isEmpty()){close();return;}
                for(Row row:chosen){
                    if(!failed.containsKey(row)){rows.remove(row);continue;}
                    row.error=failed.get(row);
                    if(row.error.contains("同金额")){
                        row.warning="账本中有相似交易";
                        row.record=row.record.withPossibleDuplicate(true);
                        row.checked=false;
                    }
                }
                render();
            });
        },"save-bill-images").start();
    }
}
