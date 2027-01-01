package app.shipiao.autobk;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable parsed bookkeeping candidate extracted from WeChat or Alipay.
 * Pure JVM (no Android dependencies).
 */
public final class ParsedRecord {
    public static final String PKG_WECHAT = "com.tencent.mm";
    public static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";

    public static final String TYPE_EXPENSE = "expense";
    public static final String TYPE_INCOME = "income";
    public static final String TYPE_TRANSFER = "transfer";

    public static final String CH_ACCESSIBILITY = "accessibility";
    public static final String CH_NOTIFICATION = "notification";
    public static final String CH_OCR = "ocr";
    public static final String CH_IMAGE = "selected_image";

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_SAVED = "saved";
    public static final String STATUS_IGNORED = "ignored";
    public static final String STATUS_FAILED = "failed";

    public final String id;
    public final String sourcePkg;
    public final String sourceName;
    public final String type;
    public final long amountFen;
    public final String currency;
    public final String merchant;
    public final String title;
    public final String category;
    public final String note;
    public final String tradeNo;
    public final String channel;
    public final String rawSummary;
    public final long timestampMs;
    public final long capturedAtMs;
    // Only a live parser may authorize automatic posting. Never restored from disk.
    final boolean verifiedPayment;
    public final int confidence;
    public final String status;
    public final String accountId;
    public final boolean possibleDuplicate;
    public final String ledgerId;

    public ParsedRecord(
            String id,
            String sourcePkg,
            String sourceName,
            String type,
            long amountFen,
            String currency,
            String merchant,
            String title,
            String category,
            String note,
            String tradeNo,
            String channel,
            String rawSummary,
            long timestampMs,
            int confidence,
            String status) {
        this(id, sourcePkg, sourceName, type, amountFen, currency, merchant, title, category, note,
                tradeNo, channel, rawSummary, timestampMs, confidence, status, "", false, "");
    }

    public ParsedRecord(
            String id,
            String sourcePkg,
            String sourceName,
            String type,
            long amountFen,
            String currency,
            String merchant,
            String title,
            String category,
            String note,
            String tradeNo,
            String channel,
            String rawSummary,
            long timestampMs,
            int confidence,
            String status,
            String accountId,
            boolean possibleDuplicate) {
        this(id, sourcePkg, sourceName, type, amountFen, currency, merchant, title, category, note,
                tradeNo, channel, rawSummary, timestampMs, confidence, status, accountId, possibleDuplicate, "");
    }

    public ParsedRecord(
            String id,
            String sourcePkg,
            String sourceName,
            String type,
            long amountFen,
            String currency,
            String merchant,
            String title,
            String category,
            String note,
            String tradeNo,
            String channel,
            String rawSummary,
            long timestampMs,
            int confidence,
            String status,
            String accountId,
            boolean possibleDuplicate,
            String ledgerId) {
        this(id, sourcePkg, sourceName, type, amountFen, currency, merchant, title, category, note,
                tradeNo, channel, rawSummary, timestampMs, confidence, status, accountId, possibleDuplicate, ledgerId, timestampMs, false);
    }

    public ParsedRecord(
            String id,
            String sourcePkg,
            String sourceName,
            String type,
            long amountFen,
            String currency,
            String merchant,
            String title,
            String category,
            String note,
            String tradeNo,
            String channel,
            String rawSummary,
            long timestampMs,
            int confidence,
            String status,
            String accountId,
            boolean possibleDuplicate,
            String ledgerId, long capturedAtMs, boolean verifiedPayment) {
        this.verifiedPayment = verifiedPayment;
        this.id = id;
        this.sourcePkg = sourcePkg;
        this.sourceName = sourceName;
        this.type = type;
        this.amountFen = amountFen;
        this.currency = currency == null || currency.isEmpty() ? "CNY" : currency;
        this.merchant = merchant == null ? "" : merchant;
        this.title = title == null ? "" : title;
        this.category = category == null || category.isEmpty() ? defaultCategoryFor(type) : category;
        this.note = note == null ? "" : note;
        this.tradeNo = tradeNo == null ? "" : tradeNo;
        this.channel = channel == null ? CH_ACCESSIBILITY : channel;
        this.rawSummary = rawSummary == null ? "" : rawSummary;
        this.timestampMs = timestampMs;
        this.capturedAtMs = capturedAtMs;
        this.confidence = confidence;
        this.status = status == null ? STATUS_PENDING : status;
        this.accountId = accountId == null ? "" : accountId;
        this.possibleDuplicate = possibleDuplicate;
        this.ledgerId = ledgerId == null ? "" : ledgerId;
    }

    public ParsedRecord withEdits(String type, long amountFen, String category, String title, String note, String status) {
        return new ParsedRecord(
                id,
                sourcePkg,
                sourceName,
                type,
                amountFen,
                currency,
                merchant,
                title,
                category,
                note,
                tradeNo,
                channel,
                rawSummary,
                timestampMs,
                confidence,
                status,
                accountId,
                possibleDuplicate,
                ledgerId, capturedAtMs, verifiedPayment);
    }

    public ParsedRecord withImageTime(long at) {
        if(!CH_IMAGE.equals(channel))throw new IllegalStateException("Only imports support date editing");
        return new ParsedRecord(id,sourcePkg,sourceName,type,amountFen,currency,merchant,title,category,
                note,tradeNo,channel,rawSummary,at,confidence,status,accountId,possibleDuplicate,ledgerId,capturedAtMs,false);
    }

    /** Returns a copy that can never auto-commit silently (always requires manual confirmation card). */
    ParsedRecord requireManualConfirm() {
        if (!verifiedPayment) return this;
        return new ParsedRecord(id, sourcePkg, sourceName, type, amountFen, currency, merchant, title, category,
                note, tradeNo, channel, rawSummary, timestampMs, confidence, status, accountId,
                possibleDuplicate, ledgerId, capturedAtMs, false);
    }

    public ParsedRecord withAccountId(String newAccountId) {
        return new ParsedRecord(
                id,
                sourcePkg,
                sourceName,
                type,
                amountFen,
                currency,
                merchant,
                title,
                category,
                note,
                tradeNo,
                channel,
                rawSummary,
                timestampMs,
                confidence,
                status,
                newAccountId,
                possibleDuplicate,
                ledgerId, capturedAtMs, verifiedPayment);
    }

    public ParsedRecord withLedgerId(String newLedgerId) {
        return new ParsedRecord(
                id,
                sourcePkg,
                sourceName,
                type,
                amountFen,
                currency,
                merchant,
                title,
                category,
                note,
                tradeNo,
                channel,
                rawSummary,
                timestampMs,
                confidence,
                status,
                accountId,
                possibleDuplicate,
                newLedgerId, capturedAtMs, verifiedPayment);
    }

    public ParsedRecord withPossibleDuplicate(boolean flag) {
        return new ParsedRecord(
                id,
                sourcePkg,
                sourceName,
                type,
                amountFen,
                currency,
                merchant,
                title,
                category,
                note,
                tradeNo,
                channel,
                rawSummary,
                timestampMs,
                confidence,
                status,
                accountId,
                flag,
                ledgerId, capturedAtMs, verifiedPayment);
    }

    public ParsedRecord withStatus(String newStatus) {
        return withEdits(type, amountFen, category, title, note, newStatus);
    }

    public double amountYuan() {
        return amountFen / 100.0;
    }

    public String amountYuanString() {
        long abs = Math.abs(amountFen);
        return String.format(Locale.US, "%d.%02d", abs / 100L, abs % 100L);
    }

    public String normalizedMerchantKey() {
        if (merchant.isEmpty()) return "";
        return merchant.toLowerCase(Locale.ROOT).replaceAll("[\\s·•*()（）\\[\\]【】_\\-]+", "");
    }

    public boolean isPacket() {
        return PKG_WECHAT.equals(sourcePkg) && "微信红包".equals(merchant);
    }

    public String eventKind() {
        return "refund".equals(category) ? "refund" : type;
    }

    public String dedupKey() {
        if (!tradeNo.isEmpty()) {
            return sourcePkg + "|" + eventKind() + "|no:" + tradeNo;
        }
        return sourcePkg + "|" + type + "|" + amountFen + "|" + normalizedMerchantKey();
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("sourcePkg", sourcePkg);
        m.put("sourceName", sourceName);
        m.put("type", type);
        m.put("amountFen", Long.valueOf(amountFen));
        m.put("currency", currency);
        m.put("merchant", merchant);
        m.put("title", title);
        m.put("category", category);
        m.put("note", note);
        m.put("tradeNo", tradeNo);
        m.put("channel", channel);
        // Keep raw notification and OCR text out of the history file.
        m.put("capturedAtMs", capturedAtMs);
        m.put("timestampMs", Long.valueOf(timestampMs));
        m.put("confidence", Integer.valueOf(confidence));
        m.put("status", status);
        if (!accountId.isEmpty()) m.put("accountId", accountId);
        if (!ledgerId.isEmpty()) m.put("ledgerId", ledgerId);
        if (possibleDuplicate) m.put("possibleDuplicate", Boolean.TRUE);
        return m;
    }

    public static ParsedRecord fromMap(Map<String, Object> m) {
        return new ParsedRecord(
                asString(m.get("id")),
                asString(m.get("sourcePkg")),
                asString(m.get("sourceName")),
                asString(m.get("type")),
                asLong(m.get("amountFen"), 0L),
                asString(m.get("currency")),
                asString(m.get("merchant")),
                asString(m.get("title")),
                asString(m.get("category")),
                asString(m.get("note")),
                asString(m.get("tradeNo")),
                asString(m.get("channel")),
                asString(m.get("rawSummary")),
                asLong(m.get("timestampMs"), 0L),
                (int) asLong(m.get("confidence"), 80L),
                asString(m.get("status")),
                asString(m.get("accountId")),
                Boolean.TRUE.equals(m.get("possibleDuplicate")),
                asString(m.get("ledgerId")), asLong(m.get("capturedAtMs"), asLong(m.get("timestampMs"), 0L)), false);
    }

    public static boolean isValidCategoryForType(String type, String category) {
        if (category == null || category.isEmpty()) return false;
        for (String c : categoriesForType(type)) {
            if (c.equals(category)) return true;
        }
        return false;
    }

    private static String asString(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Number) return ((Number) o).longValue();
        if (o instanceof String) {
            try {
                return Long.parseLong((String) o);
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    public static String defaultCategoryFor(String type) {
        if (TYPE_INCOME.equals(type)) return "side";
        if (TYPE_TRANSFER.equals(type)) return "transfer";
        return "daily";
    }

    public static String sourceDisplayName(String pkg) {
        if (PKG_WECHAT.equals(pkg)) return "微信";
        if (PKG_ALIPAY.equals(pkg)) return "支付宝";
        return pkg == null ? "未知" : pkg;
    }

    public static String typeLabel(String type) {
        if (TYPE_INCOME.equals(type)) return "收入";
        if (TYPE_TRANSFER.equals(type)) return "转账/还款";
        return "支出";
    }

    public static String channelLabel(String channel) {
        if (CH_NOTIFICATION.equals(channel)) return "通知栏";
        if (CH_IMAGE.equals(channel)) return "账单截图";
        if (CH_OCR.equals(channel)) return "端侧OCR";
        return "无障碍节点";
    }

    public static final String[] EXPENSE_CATEGORIES = {
            "food", "drink", "transport", "shopping", "daily",
            "digital", "telecom", "housing", "health", "fun",
            "learning", "sport", "social", "travel"
    };

    public static final String[] INCOME_CATEGORIES = {
            "salary", "bonus", "redpacket", "refund", "invest", "side"
    };

    public static final String[] TRANSFER_CATEGORIES = {
            "transfer", "repay"
    };

    public static String[] categoriesForType(String type) {
        if (TYPE_INCOME.equals(type)) return INCOME_CATEGORIES;
        if (TYPE_TRANSFER.equals(type)) return TRANSFER_CATEGORIES;
        return EXPENSE_CATEGORIES;
    }

    public static String categoryLabel(String cat) {
        if (cat == null) return "日用";
        switch (cat) {
            case "food": return "餐饮";
            case "drink": return "饮品";
            case "transport": return "交通";
            case "shopping": return "购物";
            case "daily": return "日用";
            case "digital": return "数码";
            case "telecom": return "通讯";
            case "housing": return "居住";
            case "health": return "医疗";
            case "fun": return "娱乐";
            case "learning": return "学习";
            case "sport": return "运动";
            case "social": return "社交";
            case "travel": return "旅行";
            case "salary": return "工资";
            case "bonus": return "奖金";
            case "redpacket": return "红包";
            case "refund": return "退款";
            case "invest": return "理财";
            case "side": return "其他收入";
            case "transfer": return "转账";
            case "repay": return "还款";
            default: return cat;
        }
    }
}

