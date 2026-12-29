package app.shipiao.autobk;

import java.time.*;
import java.util.*;
import java.util.regex.*;
import static app.shipiao.autobk.ParsedRecord.*;

/** Explicit imports only. No list parsing on live windows, messages or notifications. */
public final class BillImageParser {
    public static final String UNKNOWN = "local.image";
    private static final Pattern MONTH = Pattern.compile("^(20\\d{2})年(\\d{1,2})月(?!\\d)");
    private static final Pattern DATE = Pattern.compile(
            "^(?:(20\\d{2})[年./-])?(\\d{1,2})[月./-](\\d{1,2})(?:日\\s*|\\s+)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$");
    private static final Pattern AMOUNT = Pattern.compile(
            "^(.*?)([+−–—-])\\s*[¥￥]?\\s*((?:\\d{1,3}(?:,\\d{3}){1,2}|\\d{1,8})\\.\\d{2})元?$");
    private static final Pattern SKIP = Pattern.compile(
            "合计|总计|总额|统计|本月|汇总|收入[¥￥]|支出[¥￥]|余额[¥￥]|手续费|优惠金额|交易关闭|已关闭|已取消|失败|退款中|待支付|待付款|待收款|已撤销|已退款|未支付|密码|验证码|[€$£]|美元|港币|(?:USD|HKD|EUR)");
    public final List<ParsedRecord> rows = new ArrayList<>();
    public int skipped;
    public boolean list;

    public static String source(List<String> lines) {
        String text = String.join("", lines);
        if (text.matches(".*(支付宝|余额宝|花呗|蚂蚁森林).*")) return PKG_ALIPAY;
        if (text.matches(".*(微信|财付通|红包|紅包|零钱|筛选交易.*查找交易).*")) return PKG_WECHAT;
        return UNKNOWN;
    }

    public static BillImageParser parse(List<String> raw, RuleEngine engine, long now) {
        BillImageParser result = new BillImageParser();
        List<String> lines = RuleEngine.normalizeLines(raw,true);
        String pkg = source(lines);
        String text = String.join("\n",lines);
        if (text.contains("支付密码") || text.contains("验证码") || text.contains("确认入账")) return result;
        boolean detail = text.contains("当前状态") || text.contains("交易单号") || text.contains("订单号")
                || text.contains("账单详情") || text.contains("交易详情") || text.contains("退款状态");
        if (!detail) result.readList(lines, engine, pkg, now);
        if (result.list) return result;
        String provider = UNKNOWN.equals(pkg) ? PKG_WECHAT : pkg;
        ParsedRecord one = engine.parse(new CaptureEvent(provider,"SelectedBillImage",lines,CH_IMAGE,now),
                Collections.singleton(provider));
        if (one != null) {
            if (UNKNOWN.equals(pkg)) {
                one = new ParsedRecord(one.id,UNKNOWN,"账单截图",one.type,one.amountFen,one.currency,
                        one.merchant,one.title,one.category,one.note,one.tradeNo,CH_IMAGE,"",one.timestampMs,
                        one.confidence,STATUS_PENDING,"",false,"",now,false);
            }
            result.rows.add(one);
        }
        return result;
    }

    public boolean canReplaceWith(BillImageParser alt) {
        if(!alt.list || alt.rows.size()<=rows.size() || alt.skipped>=skipped
                || alt.rows.size()>rows.size()+skipped)return false;
        List<ParsedRecord> unmatched=new ArrayList<>(alt.rows);
        for(ParsedRecord r:rows) {
            ParsedRecord match=null;
            for(ParsedRecord candidate:unmatched){
                if(r.timestampMs==candidate.timestampMs && r.amountFen==candidate.amountFen
                        && r.type.equals(candidate.type) && r.sourcePkg.equals(candidate.sourcePkg)){
                    match=candidate; break;
                }
            }
            if(match==null)return false;
            unmatched.remove(match);
        }
        return true;
    }

    private void readList(List<String> lines, RuleEngine engine, String pkg, long now) {
        ZoneId zone=ZoneId.systemDefault();
        LocalDate today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        int year=0, month=0;
        boolean billHeader=false;
        for (int i=0;i<lines.size();i++) {
            String line=lines.get(i).replaceFirst("^[|丨]\\s*","").trim();
            Matcher period=MONTH.matcher(line.replace(" ",""));
            if (period.find()) {
                year=Integer.parseInt(period.group(1));
                month=Integer.parseInt(period.group(2));
                billHeader=true;
                continue;
            }
            if (line.matches(".*(账单|交易明细|收支明细|查找交易|收支统计).*")) billHeader=true;
            Matcher money=AMOUNT.matcher(line);
            if (!money.matches()) continue;
            String name=money.group(1).trim();
            if (name.isEmpty() && i>0) name=lines.get(i-1).trim();
            String date=i+1<lines.size()?lines.get(i+1).trim():"";
            Matcher time=DATE.matcher(date);
            if (!time.matches()) {
                if (billHeader && !SKIP.matcher(line).find()) { list=true; skipped++; }
                continue;
            }
            list=true;
            i++;
            boolean income="+".equals(money.group(2));
            long fen=RuleEngine.parseYuanToFen(money.group(3));
            name=name.replaceFirst("^[|丨]\\s*","").replaceFirst("^(?:微信|故信)[红紅]包[-—−]?发[给绘]","微信红包-发给")
                    .replaceFirst("^微信[红紅]包[-—−]?来自","微信红包-来自");
            if (name.isEmpty() || name.length()>80 || fen<=0 || SKIP.matcher(name).find()
                    || name.matches(".*\\d[.,]\\d\\d.*") || name.matches(".*(账单|支出|收入|合计)$")
                    || (income && name.startsWith("微信红包-发给")) || (!income && name.startsWith("微信红包-来自"))) {
                skipped++;
                continue;
            }
            try {
                int m=Integer.parseInt(time.group(2));
                boolean inferred=time.group(1)==null && year==0;
                int y=time.group(1)!=null?Integer.parseInt(time.group(1)):inferred?today.getYear():year;
                if (time.group(1)==null && month!=0 && month!=m) { skipped++; continue; }
                if (inferred && m>today.getMonthValue()) y--;
                LocalDateTime at=LocalDateTime.of(y,m,Integer.parseInt(time.group(3)),
                        Integer.parseInt(time.group(4)),Integer.parseInt(time.group(5)),
                        time.group(6)==null?0:Integer.parseInt(time.group(6)));
                rows.add(engine.imageRow(pkg,name,fen,income,at.atZone(zone).toInstant().toEpochMilli(),now));
            } catch (DateTimeException invalid) { skipped++; }
        }
    }
}
