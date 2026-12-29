package app.shipiao.autobk;

import java.util.List;
import java.util.regex.Pattern;

/** Pure checks for live bill details. Window identity, OCR permission and posting are separate. */
final class BillTrigger {
    private BillTrigger() {}

    private static final Pattern SPACE = Pattern.compile("\\s+");

    private static String stripSpaces(String value) {
        return SPACE.matcher(value).replaceAll("");
    }

    private static final Pattern REJECT = Pattern.compile(
            "筛选交易|查找交易|收支统计|账单列表|按住说话|公众号|服务号|小程序首页|https?://|"
            + "输入密码|验证码|确认付款|立即付款|立即支付|待支付|待付款|处理中|支付中|"
            + "交易关闭|已关闭|已取消|已撤销|支付失败|交易失败|退款中|未支付|尚未到账");
    private static final Pattern TIME = Pattern.compile("(?:支付|交易|付款|收款|领取|退款)时间");
    private static final Pattern METHOD = Pattern.compile("支付方式|支付万式|付款方式|收款方式");
    private static final Pattern SETTLED = Pattern.compile(
            "支付成功|交易成功|付款成功|收款成功|已存入零钱|已到账|已收款|退款成功|退款到账|已退款|已全额退款|还款成功|转账成功");
    private static final Pattern SIGNED = Pattern.compile(
            "^[|丨]?([+−－-])[¥￥]?((?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})\\.\\d{2})元?$");
    private static final Pattern SPOKEN_AMOUNT = Pattern.compile(
            "^(支出|收入)[:：]?[¥￥]?((?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})(?:\\.\\d{1,2})?)元$");

    static final String ALIPAY_TITLE_ID = "com.alipay.multiplatform.phone.xriver_integration:id/textView_title";

    static void normalizeAlipayNodes(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            String value = lines.get(i);
            if (!value.endsWith("元")) continue;
            java.util.regex.Matcher amount = SPOKEN_AMOUNT.matcher(stripSpaces(value));
            if (!amount.matches()) continue;
            // Alipay's accessibility label elides trailing zeros, unlike its visual amount.
            String yuan = amount.group(2);
            int dot = yuan.indexOf('.');
            if (dot < 0) yuan += ".00";
            else if (dot == yuan.length() - 2) yuan += "0";
            lines.set(i, ("支出".equals(amount.group(1)) ? "-" : "+") + yuan);
        }
    }

    static String merchantAboveAmount(List<String> lines) {
        for (int i = 1; i < lines.size(); i++) {
            if (SIGNED.matcher(stripSpaces(lines.get(i))).matches())
                return lines.get(i - 1).replaceFirst("[>〉›》]+$", "").trim();
        }
        return "";
    }

    static String compact(List<String> lines) {
        return stripSpaces(String.join("", lines));
    }

    static boolean blocked(String text) {
        return REJECT.matcher(text).find();
    }

    static boolean detailTitle(CharSequence title) {
        return "账单详情".contentEquals(title == null ? "" : title)
                || "交易详情".contentEquals(title == null ? "" : title);
    }

    // Never use the title or an empty tree alone to authorize an automatic screenshot.
    static boolean evidence(String pkg, String text) {
        if (blocked(text) || !TIME.matcher(text).find()) return false;
        boolean heading = text.contains("账单详情") || text.contains("交易详情");
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            return packetRefund(text) || (heading || text.contains("当前状态"))
                    && (text.contains("交易单号") || text.contains("账单服务") || METHOD.matcher(text).find());
        }
        return ParsedRecord.PKG_ALIPAY.equals(pkg) && heading
                && (METHOD.matcher(text).find() || text.contains("账单分类") || text.contains("收款方全称"));
    }

    static boolean packetRefund(String text) {
        return text.contains("微信红包") && text.matches(".*退款状态[:：]?已退款.*")
                && text.contains("退款时间") && text.contains("退款方式") && text.contains("退款单号")
                && !blocked(text) && !text.matches(".*(?:部分退款|退款失败|待退款|支付成功|收款成功|当前状态|转账|支付时间|原支付金额).*");
    }

    static boolean settled(String text) {
        return !blocked(text) && SETTLED.matcher(text).find();
    }

    // A user click still cannot override a known sensitive screen or a list.
    static boolean mayCapture(String pkg, String text, boolean titleWithWebContent, boolean manual) {
        return !blocked(text) && (manual || (ParsedRecord.PKG_ALIPAY.equals(pkg) && titleWithWebContent)
                || evidence(pkg, text));
    }

    // Cross-check the sign and amount against the single prominent amount in the header.
    static boolean matches(ParsedRecord record, List<String> lines) {
        if (record == null) return false;
        String text = compact(lines);
        int sign = 0;
        for (String line : lines) {
            java.util.regex.Matcher match = SIGNED.matcher(stripSpaces(line));
            if (!match.matches()) continue;
            if (sign != 0 || RuleEngine.parseYuanToFen(match.group(2)) != record.amountFen) return false;
            sign = match.group(1).equals("+") ? 1 : -1;
        }
        boolean credit = text.contains("收款成功") || text.contains("已存入零钱")
                || text.contains("已收款") || text.contains("已到账");
        boolean debit = text.contains("支付成功") || text.contains("付款成功");
        if (ParsedRecord.PKG_WECHAT.equals(record.sourcePkg) && "refund".equals(record.category))
            return sign > 0 && ParsedRecord.TYPE_INCOME.equals(record.type) && packetRefund(text);
        if (hasExcludedTransactionKind(lines)) return false;
        return sign > 0 ? !debit && ParsedRecord.TYPE_INCOME.equals(record.type)
                : sign < 0 && !credit && ParsedRecord.TYPE_EXPENSE.equals(record.type);
    }

    private static final Pattern EXCLUDED_TXN_STATUS = Pattern.compile(
            "(?:当前状态|退款状态|交易状态)[:：]?.*(?:退款|退回|转账|还款|提现)"
            + "|^(?:已退款|已全额退款|部分退款|已部分退款|退款成功|退款到账|已退回|原路退回|转账成功|还款成功|提现成功|已发起提现|信用卡还款|花呗还款|零钱提现|微信转账)$"
            + "|(?:微信转账|转账给|来自转账|发起转账|信用卡还款|花呗还款|借呗还款|零钱提现|已全额退款|部分退款|退款成功|退款到账|退款单号)");

    private static final Pattern EXCLUDED_HEADER_KIND = Pattern.compile(
            "(?:微信转账|向.*转账|转账给|信用卡还款|花呗还款|借呗还款|零钱提现|提现到|零钱充值|零钱通转|余额宝转|退款$|-退款)");

    /** Reject transfers, repayments, withdrawals and non-packet refunds by header/status fields,
     *  without false-rejecting normal merchant bills that mention "申请退款" or "退款记录" in footer services. */
    private static boolean hasExcludedTransactionKind(List<String> lines) {
        boolean beforeBody = true;
        for (int i = 0; i < lines.size(); i++) {
            String compact = stripSpaces(lines.get(i));
            if (compact.isEmpty()) continue;
            if (compact.startsWith("账单服务") || compact.startsWith("更多服务")) break;
            if (SIGNED.matcher(compact).matches() || compact.contains("当前状态")) beforeBody = false;
            if (beforeBody && EXCLUDED_HEADER_KIND.matcher(compact).find()) return true;
            if (EXCLUDED_TXN_STATUS.matcher(compact).find()) return true;
            // Handle split key/value rows: "当前状态" on line i, status text on line i+1.
            if ((compact.equals("当前状态") || compact.equals("退款状态")) && i + 1 < lines.size()) {
                String next = stripSpaces(lines.get(i + 1));
                if (next.contains("退款") || next.contains("退回") || next.contains("转账")
                        || next.contains("还款") || next.contains("提现")) return true;
            }
        }
        return false;
    }

    static String visitKey(ParsedRecord record) {
        String key = record.dedupKey();
        return record.tradeNo.isEmpty() && record.timestampMs != record.capturedAtMs
                ? key + "|" + record.timestampMs : key;
    }
}
