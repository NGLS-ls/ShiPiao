package app.shipiao.autobk;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Atomic ledger updates shared with manual bookkeeping.
 */
public final class LedgerCodec {
    private static final ConcurrentHashMap<String, Object> FILE_LOCKS = new ConcurrentHashMap<String, Object>();

    private static Object lockFor(File file) {
        String key;
        try {
            key = file.getCanonicalPath();
        } catch (IOException e) {
            key = file.getAbsolutePath();
        }
        Object created = new Object();
        Object existing = FILE_LOCKS.putIfAbsent(key, created);
        return existing != null ? existing : created;
    }
    public static final class AppendResult {
        public final boolean success;
        public final boolean duplicate;
        public final String txnId;
        public final String accountId;
        public final String error;
        public final boolean adjusted;

        public String message(ParsedRecord record) {
            if (duplicate) return "该笔已存在，未重复记账";
            return "已记账 ¥" + record.amountYuanString() + (adjusted ? " · 已同步余额" : " · 未同步余额");
        }

        private AppendResult(boolean success, boolean duplicate, String txnId, String accountId, String error, boolean adjusted) {
            this.adjusted = adjusted;
            this.success = success;
            this.duplicate = duplicate;
            this.txnId = txnId;
            this.accountId = accountId;
            this.error = error;
        }

        public static AppendResult ok(String txnId, String accountId, boolean adjusted) {
            return new AppendResult(true, false, txnId, accountId, null, adjusted);
        }

        public static AppendResult dup(String txnId, String accountId) {
            return new AppendResult(true, true, txnId, accountId, null, false);
        }

        public static AppendResult fail(String error) {
            return new AppendResult(false, false, null, null, error, false);
        }
    }

    public static final class RepairResult {
        public final boolean success;
        public final int repairedCount;
        public final int createdAccounts;
        public final String error;

        public RepairResult(boolean success, int repairedCount, int createdAccounts, String error) {
            this.success = success;
            this.repairedCount = repairedCount;
            this.createdAccounts = createdAccounts;
            this.error = error;
        }
    }

    public static final class AccountOption {
        public final String id;
        public final String name;
        public final String icon;

        public AccountOption(String id, String name, String icon) {
            this.id = id;
            this.name = name;
            this.icon = icon;
        }
    }

    private LedgerCodec() {}

    @SuppressWarnings("unchecked")
    public static List<AccountOption> listAccounts(File ledgerFile) {
        if (ledgerFile != null && ledgerFile.exists()) {
            try {
                return accountsFromDocument(MiniJson.parseObject(readUtf8(ledgerFile)));
            } catch (Exception ignored) {}
        }
        return new java.util.ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    static List<AccountOption> accountsFromDocument(Map<String, Object> doc) {
        List<AccountOption> out = new java.util.ArrayList<AccountOption>();
        if (doc.get("methods") instanceof List) {
            for (Object item : (List<Object>) doc.get("methods")) {
                if (!(item instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) item;
                String id = m.get("id") == null ? "" : String.valueOf(m.get("id"));
                String name = m.get("name") == null ? id : String.valueOf(m.get("name"));
                String icon = m.get("icon") == null ? "" : String.valueOf(m.get("icon"));
                if (!id.isEmpty()) {
                    out.add(new AccountOption(id, name, icon));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> categoryOptions(Map<String, Object> doc, String type) {
        Map<String, String> result = new LinkedHashMap<>();
        Map<?, ?> cats = doc.get("cats") instanceof Map ? (Map<?, ?>)doc.get("cats") : java.util.Collections.emptyMap();
        List<?> hidden = cats.get("hidden") instanceof List ? (List<?>)cats.get("hidden") : java.util.Collections.emptyList();
        Map<?, ?> custom = cats.get("custom") instanceof Map ? (Map<?, ?>)cats.get("custom") : java.util.Collections.emptyMap();
        List<String> defaults = java.util.Arrays.asList(ParsedRecord.categoriesForType(type));
        List<Object> keys = new java.util.ArrayList<>();
        if (cats.get(type) instanceof List) keys.addAll((List<?>)cats.get(type));
        keys.addAll(defaults);
        for (Object key : keys) {
            if (!(key instanceof String) || hidden.contains(key)) continue;
            Object spec = custom.get(key);
            if (spec instanceof List && !((List<?>)spec).isEmpty() && ((List<?>)spec).get(0) instanceof String)
                result.put((String)key, (String)((List<?>)spec).get(0));
            else if (defaults.contains(key)) result.put((String)key, ParsedRecord.categoryLabel((String)key));
        }
        if (result.isEmpty()) result.put(defaults.get(0), ParsedRecord.categoryLabel(defaults.get(0)));
        return result;
    }

    public static String validateSchema(Map<String, Object> doc) {
        if (doc == null) return "账本内容为空";
        Object ver = doc.get("version");
        if (!(ver instanceof Number) || ((Number) ver).intValue() != 3) {
            return "不支持的账本版本: " + ver;
        }
        if (!(doc.get("txns") instanceof List)) return "缺少 txns 数组";
        if (!(doc.get("methods") instanceof List)) return "缺少 methods 数组";
        return null;
    }

    @SuppressWarnings("unchecked")
    public static String findMatchingAccountId(List<Object> methods, String sourcePkg) {
        if (methods == null) return null;
        String wantIcon = ParsedRecord.PKG_WECHAT.equals(sourcePkg) ? "wechat"
                : (ParsedRecord.PKG_ALIPAY.equals(sourcePkg) ? "alipay" : "");
        String wantName = ParsedRecord.PKG_WECHAT.equals(sourcePkg) ? "微信"
                : (ParsedRecord.PKG_ALIPAY.equals(sourcePkg) ? "支付宝" : "");
        for (Object item : methods) {
            if (!(item instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) item;
            String icon = m.get("icon") == null ? "" : String.valueOf(m.get("icon")).toLowerCase(Locale.ROOT);
            String name = m.get("name") == null ? "" : String.valueOf(m.get("name"));
            if (!wantIcon.isEmpty() && wantIcon.equals(icon)) {
                return String.valueOf(m.get("id"));
            }
            if (!wantName.isEmpty() && name.contains(wantName)) {
                return String.valueOf(m.get("id"));
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static String validateTxn(Map<String, Object> txn) {
        if (txn == null) return "流水为空";
        String[] requiredStrings = {"id", "type", "currency", "category", "accountId", "time", "createdAt"};
        for (String key : requiredStrings) {
            Object v = txn.get(key);
            if (!(v instanceof String) || ((String) v).isEmpty()) {
                return "流水缺少必填字段: " + key;
            }
        }
        if (!(txn.get("amount") instanceof Number)) {
            return "流水缺少有效金额: amount";
        }
        return null;
    }

    private static boolean hasMethodId(List<Object> methods, String id) {
        if (methods == null || id == null) return false;
        for (Object item : methods) {
            if (item instanceof Map) {
                Object existing = ((Map<?, ?>) item).get("id");
                if (id.equals(String.valueOf(existing))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String uniqueMethodId(List<Object> methods, String preferred) {
        if (!hasMethodId(methods, preferred)) return preferred;
        String candidate = preferred + "-autobk";
        if (!hasMethodId(methods, candidate)) return candidate;
        int n = 2;
        while (hasMethodId(methods, candidate + "-" + n)) n++;
        return candidate + "-" + n;
    }

    /**
     * Ensures a valid non-empty accountId exists in doc.methods for the given payment source.
     * After clearing demo data in , methods is empty ([]) — omitting accountId on a new
     * txn breaks 's v3 loader ("账本不完整"). Creating the native wallet method matching
     * 's exact schema keeps the ledger valid and visible in the Wallet tab.
     */
    @SuppressWarnings("unchecked")
    public static String ensureMatchingAccountId(List<Object> methods, String sourcePkg, String currency) {
        String existing = findMatchingAccountId(methods, sourcePkg);
        if (existing != null && !existing.isEmpty()) {
            return existing;
        }
        if (methods == null) return null;

        String curr = (currency == null || currency.isEmpty()) ? "CNY" : currency;
        String preferredId;
        String name;
        String icon;
        long color1;
        long color2;
        if (ParsedRecord.PKG_WECHAT.equals(sourcePkg)) {
            preferredId = "m-wechat";
            name = "微信";
            icon = "wechat";
            color1 = 4281058155L;
            color2 = 4278947653L;
        } else if (ParsedRecord.PKG_ALIPAY.equals(sourcePkg)) {
            preferredId = "m-alipay";
            name = "支付宝";
            icon = "alipay";
            color1 = 4282027519L;
            color2 = 4279588564L;
        } else {
            // Non-WeChat/Alipay source: reuse first existing method if available
            for (Object item : methods) {
                if (item instanceof Map) {
                    Object idObj = ((Map<String, Object>) item).get("id");
                    if (idObj instanceof String && !((String) idObj).isEmpty()) {
                        return (String) idObj;
                    }
                }
            }
            preferredId = "m-autobk";
            name = "自动记账";
            icon = "wallet";
            color1 = 4282027519L;
            color2 = 4279588564L;
        }

        String id = uniqueMethodId(methods, preferredId);
        Map<String, Object> wallet = new LinkedHashMap<String, Object>();
        wallet.put("id", id);
        wallet.put("name", name);
        wallet.put("kind", "wallet");
        wallet.put("currency", curr);
        wallet.put("balance", Double.valueOf(0.0));
        wallet.put("icon", icon);
        wallet.put("color1", Long.valueOf(color1));
        wallet.put("color2", Long.valueOf(color2));
        wallet.put("darkText", Boolean.FALSE);
        methods.add(wallet);
        return id;
    }

    private static String inferSourcePkgForTxn(Map<String, Object> txn) {
        String note = txn.get("note") == null ? "" : String.valueOf(txn.get("note"));
        String title = txn.get("title") == null ? "" : String.valueOf(txn.get("title"));
        String combined = note + " " + title;
        if (combined.contains("支付宝") || combined.toLowerCase(Locale.ROOT).contains("alipay")) {
            return ParsedRecord.PKG_ALIPAY;
        }
        return ParsedRecord.PKG_WECHAT;
    }

    @SuppressWarnings("unchecked")
    private static int[] repairMissingAccountIdsInDoc(Map<String, Object> doc) {
        List<Object> txns = (List<Object>) doc.get("txns");
        List<Object> methods = (List<Object>) doc.get("methods");
        int repaired = 0;
        int methodsBefore = methods.size();
        for (Object item : txns) {
            if (!(item instanceof Map)) continue;
            Map<String, Object> t = (Map<String, Object>) item;
            Object acct = t.get("accountId");
            if (acct instanceof String && !((String) acct).isEmpty()) continue;
            String curr = t.get("currency") instanceof String ? (String) t.get("currency") : "CNY";
            String inferredPkg = inferSourcePkgForTxn(t);
            String fixedId = ensureMatchingAccountId(methods, inferredPkg, curr);
            if (fixedId != null && !fixedId.isEmpty()) {
                t.put("accountId", fixedId);
                repaired++;
            }
        }
        return new int[]{repaired, methods.size() - methodsBefore};
    }

    @SuppressWarnings("unchecked")
    public static RepairResult repairMissingAccountIds(File ledgerFile) {
        if (ledgerFile == null || !ledgerFile.exists()) {
            return new RepairResult(true, 0, 0, null);
        }
        synchronized (lockFor(ledgerFile)) {
            try {
                String original = readUtf8(ledgerFile);
                Map<String, Object> doc = MiniJson.parseObject(original);
                String schemaErr = validateSchema(doc);
                if (schemaErr != null) {
                    return new RepairResult(false, 0, 0, schemaErr);
                }
                int[] stats = repairMissingAccountIdsInDoc(doc);
                if (stats[0] == 0) {
                    return new RepairResult(true, 0, 0, null);
                }
                String updated = MiniJson.stringify(doc);
                Map<String, Object> verify = MiniJson.parseObject(updated);
                String verifyErr = validateSchema(verify);
                if (verifyErr != null) {
                    return new RepairResult(false, 0, 0, "修复前校验失败: " + verifyErr);
                }
                File backup = new File(ledgerFile.getParentFile(), ledgerFile.getName() + ".autobk.bak");
                writeUtf8Atomic(backup, original);
                writeUtf8Atomic(ledgerFile, updated);
                return new RepairResult(true, stats[0], stats[1], null);
            } catch (Exception e) {
                return new RepairResult(false, 0, 0, "修复账本失败: " + e.getMessage());
            }
        }
    }

    public static AppendResult appendRecordToFile(File ledgerFile, ParsedRecord record, boolean updateBalance) {
        return appendRecordToFile(ledgerFile, record, updateBalance, false, 10_000L);
    }

    static boolean distinctImageIds(String a,String b) {
        // Older OCR imports may contain only the first line of a wrapped number.
        return !a.isEmpty() && !b.isEmpty() && !a.startsWith(b) && !b.startsWith(a);
    }

    static boolean similar(Map<?, ?> txn, ParsedRecord record, long windowMs) {
        String priorNo=txn.get("tradeNo") instanceof String ? (String)txn.get("tradeNo") : "";
        if (!record.tradeNo.isEmpty() && !priorNo.isEmpty()
                && (!ParsedRecord.CH_IMAGE.equals(record.channel)
                    || distinctImageIds(record.tradeNo,priorNo))) return false;
        // Historical list rows are scanned together. Compare their transaction minute,
        // not the import time, or two same-value purchases hours apart collide.
        boolean image = ParsedRecord.CH_IMAGE.equals(record.channel);
        boolean liveDetail = (ParsedRecord.CH_OCR.equals(record.channel)
                || ParsedRecord.CH_ACCESSIBILITY.equals(record.channel))
                && record.sourcePkg.equals(txn.get("sourcePkg"));
        boolean liveNotify = ParsedRecord.CH_NOTIFICATION.equals(record.channel)
                && record.sourcePkg.equals(txn.get("sourcePkg"));
        boolean sameCore = record.eventKind().equals(txn.get("eventKind") != null ? txn.get("eventKind") : txn.get("type"))
                && record.currency.equals(txn.get("currency"))
                && txn.get("amount") instanceof Number
                && Math.round(((Number) txn.get("amount")).doubleValue() * 100) == record.amountFen;
        if ((image || liveDetail) && record.timestampMs != record.capturedAtMs) {
            String minute = formatIso(record.timestampMs).substring(0,16);
            if (String.valueOf(txn.get("time")).startsWith(minute) && sameCore)
                return true;
            if (image && Boolean.TRUE.equals(txn.get("datedImage"))) return false;
        }
        // Cross-channel minute-boundary dedup (e.g., pay-success at :58 without tradeNo vs
        // bill detail or notification at :01 with tradeNo). Strict <=15s for dated bills so distinct
        // purchases 60s apart never collide; live pay-success records (priorTime ~= priorCapturedAt,
        // no tradeNo) tolerate up to +/-120s device-vs-server clock drift against a dated bill detail.
        if ((liveDetail || liveNotify) && sameCore && (record.tradeNo.isEmpty() || priorNo.isEmpty())) {
            long priorTimeMs = parseIsoMs(txn.get("time"));
            long priorCapMs = txn.get("capturedAtMs") instanceof Number ? ((Number) txn.get("capturedAtMs")).longValue() : -1L;
            if (priorTimeMs > 0 && Math.abs(record.timestampMs - priorTimeMs) <= 15_000L) {
                return true;
            }
            boolean priorWasLivePaySuccess = priorNo.isEmpty() && priorTimeMs > 0 && priorCapMs > 0
                    && Math.abs(priorTimeMs - priorCapMs) <= 2_000L;
            boolean incomingIsDatedDetail = !record.tradeNo.isEmpty() && record.timestampMs != record.capturedAtMs;
            if (priorWasLivePaySuccess && incomingIsDatedDetail
                    && Math.abs(record.timestampMs - priorCapMs) <= 120_000L) {
                return true;
            }
        }
        // Packet detail pages often expose no ID. Reopening a receipt should prompt,
        // without discarding a legitimate second gift of the same amount.
        if (record.isPacket() && Boolean.TRUE.equals(txn.get("wechatPacket"))) windowMs = 86_400_000L;
        Object at = txn.get("capturedAtMs");
        Object amount = txn.get("amount");
        return at instanceof Number && amount instanceof Number
                && record.sourcePkg.equals(txn.get("sourcePkg"))
                && record.eventKind().equals(txn.get("eventKind"))
                && record.currency.equals(txn.get("currency"))
                && Math.round(((Number) amount).doubleValue() * 100) == record.amountFen
                && Math.abs(record.capturedAtMs - ((Number) at).longValue()) <= windowMs;
    }

    private static long parseIsoMs(Object raw) {
        if (!(raw instanceof String)) return -1L;
        String s = ((String) raw).trim();
        if (s.length() < 19) return -1L;
        try {
            SimpleDateFormat sdf = new SimpleDateFormat(
                    s.length() >= 23 ? "yyyy-MM-dd'T'HH:mm:ss.SSS" : "yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            sdf.setLenient(false);
            Date d = sdf.parse(s.length() >= 23 ? s.substring(0, 23) : s.substring(0, 19));
            return d == null ? -1L : d.getTime();
        } catch (Exception ignored) {
            return -1L;
        }
    }

    public static boolean hasSimilar(File file, ParsedRecord record, long windowMs) throws IOException {
        if (!file.exists()) return false;
        Object rows = MiniJson.parseObject(readUtf8(file)).get("txns");
        if (!(rows instanceof List)) throw new IOException("账本流水无法读取");
        for (Object row : (List<?>) rows)
            if (row instanceof Map && similar((Map<?, ?>)row, record, windowMs)) return true;
        return false;
    }

    /**
     * Checks whether a dated bill-detail record (with authoritative tradeNo) already exists in the
     * ledger either by exact tradeNo, or by matching a recently saved live pay-success transaction
     * (no tradeNo, time ~= capturedAtMs, same source/kind/currency/amount within +/-120s clock drift).
     * When matched against a saved pay-success entry, atomically backfills its tradeNo so future
     * bill opens match by exact ID and distinct follow-up purchases never collide with it.
     */
    @SuppressWarnings("unchecked")
    public static boolean reconcileBookedBill(File ledgerFile, ParsedRecord record) {
        if (ledgerFile == null || !ledgerFile.exists() || record == null || record.tradeNo.isEmpty()) {
            return false;
        }
        boolean incomingIsDated = record.timestampMs != record.capturedAtMs;
        synchronized (lockFor(ledgerFile)) {
            try {
                String original = readUtf8(ledgerFile);
                Map<String, Object> doc = MiniJson.parseObject(original);
                if (validateSchema(doc) != null) return false;
                List<Object> txns = (List<Object>) doc.get("txns");
                Map<String, Object> bestPayMatch = null;
                long bestDelta = Long.MAX_VALUE;

                for (Object item : txns) {
                    if (!(item instanceof Map)) continue;
                    Map<String, Object> old = (Map<String, Object>) item;
                    boolean sameSource = record.sourcePkg.equals(old.get("sourcePkg"))
                            || (old.get("sourcePkg") == null && record.sourceName.equals(old.get("source")));
                    if (!sameSource) continue;
                    Object kind = old.get("eventKind");
                    if (kind == null) kind = "refund".equals(old.get("category")) ? "refund" : old.get("type");
                    if (!record.eventKind().equals(kind)) continue;

                    String priorNo = old.get("tradeNo") instanceof String ? (String) old.get("tradeNo") : "";
                    if (record.tradeNo.equals(priorNo)) {
                        return true;
                    }
                    if (!incomingIsDated || !priorNo.isEmpty()) continue;
                    if (!record.currency.equals(old.get("currency"))) continue;
                    if (!(old.get("amount") instanceof Number)
                            || Math.round(((Number) old.get("amount")).doubleValue() * 100) != record.amountFen) {
                        continue;
                    }
                    long priorTimeMs = parseIsoMs(old.get("time"));
                    long priorCapMs = old.get("capturedAtMs") instanceof Number
                            ? ((Number) old.get("capturedAtMs")).longValue() : -1L;
                    if (priorTimeMs <= 0 || priorCapMs <= 0 || Math.abs(priorTimeMs - priorCapMs) > 2_000L) {
                        continue;
                    }
                    long delta = Math.abs(record.timestampMs - priorCapMs);
                    if (delta <= 120_000L && delta < bestDelta) {
                        bestDelta = delta;
                        bestPayMatch = old;
                    }
                }

                if (bestPayMatch == null) return false;
                bestPayMatch.put("tradeNo", record.tradeNo);
                String updated = MiniJson.stringify(doc);
                Map<String, Object> verify = MiniJson.parseObject(updated);
                if (validateSchema(verify) != null) return true;
                File backup = new File(ledgerFile.getParentFile(), ledgerFile.getName() + ".autobk.bak");
                writeUtf8Atomic(backup, original);
                writeUtf8Atomic(ledgerFile, updated);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    @SuppressWarnings("unchecked")
    public static AppendResult appendRecordToFile(File ledgerFile, ParsedRecord record, boolean updateBalance,
            boolean confirmedSimilar, long windowMs) {
        if (ledgerFile == null || !ledgerFile.exists()) {
            return AppendResult.fail("未找到拾票账本文件，请先打开一次拾票初始化");
        }
        synchronized (lockFor(ledgerFile)) {
            try {
                String original = readUtf8(ledgerFile);
                Map<String, Object> doc = MiniJson.parseObject(original);
                String schemaErr = validateSchema(doc);
                if (schemaErr != null) {
                    return AppendResult.fail(schemaErr);
                }

                // Heal any legacy txns missing accountId (e.g. written earlier when methods was empty)
                repairMissingAccountIdsInDoc(doc);

                List<Object> txns = (List<Object>) doc.get("txns");
                List<Object> methods = (List<Object>) doc.get("methods");
                String txnId = "ab-" + record.id.replaceFirst("^ab-", "");

                for (Object item : txns) {
                    if (item instanceof Map) {
                        Map<?, ?> old = (Map<?, ?>) item;
                        boolean sameSource = record.sourcePkg.equals(old.get("sourcePkg"))
                                || (old.get("sourcePkg") == null && record.sourceName.equals(old.get("source")));
                        Object kind = old.get("eventKind");
                        if (kind == null) kind = "refund".equals(old.get("category")) ? "refund" : old.get("type");
                        boolean sameTrade = sameSource && record.eventKind().equals(kind)
                                && !record.tradeNo.isEmpty() && record.tradeNo.equals(old.get("tradeNo"));
                        if (txnId.equals(old.get("id")) || sameTrade) {
                            if (sameTrade && (!record.currency.equals(old.get("currency"))
                                    || !(old.get("amount") instanceof Number)
                                    || Math.round(((Number) old.get("amount")).doubleValue() * 100) != record.amountFen))
                                return AppendResult.fail("同一交易单号的金额不一致，请核对原流水");
                            return AppendResult.dup(String.valueOf(old.get("id")), String.valueOf(old.get("accountId")));
                        }
                        if (!confirmedSimilar && similar(old, record, windowMs))
                            return AppendResult.fail("近期存在同金额流水，请核对后再次确认");
                    }
                }

                if (!categoryOptions(doc, record.type).containsKey(record.category))
                    return AppendResult.fail("分类已隐藏或不存在，请重新选择");
                String accountId;
                if (!record.accountId.isEmpty()) {
                    if (!hasMethodId(methods, record.accountId)) return AppendResult.fail("账户已不存在，请重新选择");
                    accountId = record.accountId;
                } else {
                    accountId = ensureMatchingAccountId(methods, record.sourcePkg, record.currency);
                }
                if (accountId == null || accountId.isEmpty()) {
                    return AppendResult.fail("无法确定或创建对应账户 accountId");
                }
                String isoTime = formatIso(record.timestampMs > 0 ? record.timestampMs : System.currentTimeMillis());

                Map<String, Object> txn = new LinkedHashMap<String, Object>();
                txn.put("id", txnId);
                txn.put("type", record.type);
                txn.put("amount", Double.valueOf(round2(record.amountYuan())));
                txn.put("currency", record.currency);
                txn.put("category", record.category);
                txn.put("accountId", accountId);
                txn.put("time", isoTime);
                txn.put("source", record.sourceName);
                txn.put("tradeNo", record.tradeNo);
                txn.put("adjusted", Boolean.FALSE);
                if (record.title != null && !record.title.isEmpty()) {
                    txn.put("title", record.title);
                }
                if (record.note != null && !record.note.isEmpty()) {
                    txn.put("note", record.note);
                }
                txn.put("createdAt", formatIso(System.currentTimeMillis()));
                txn.put("capturedAtMs", record.capturedAtMs);
                txn.put("sourcePkg", record.sourcePkg);
                txn.put("eventKind", record.eventKind());
                if (record.isPacket()) txn.put("wechatPacket", true);
                if (ParsedRecord.CH_IMAGE.equals(record.channel) && record.timestampMs != record.capturedAtMs)
                    txn.put("datedImage", true);

                String txnErr = validateTxn(txn);
                if (txnErr != null) {
                    return AppendResult.fail("流水校验失败: " + txnErr);
                }

                // Insert at index 0 to match 's newest-first ordering
                txns.add(0, txn);

                if (updateBalance) {
                    adjustMethodBalance(methods, accountId, record, doc, txn);
                }

                String updated = MiniJson.stringify(doc);
                // Round-trip sanity check before touching disk
                Map<String, Object> verify = MiniJson.parseObject(updated);
                String verifyErr = validateSchema(verify);
                if (verifyErr != null) {
                    return AppendResult.fail("写入前校验失败: " + verifyErr);
                }
                List<Object> verifyTxns = (List<Object>) verify.get("txns");
                if (verifyTxns.size() != txns.size()) {
                    return AppendResult.fail("写入前条数校验失败");
                }

                File backup = new File(ledgerFile.getParentFile(), ledgerFile.getName() + ".autobk.bak");
                writeUtf8Atomic(backup, original);
                writeUtf8Atomic(ledgerFile, updated);

                // Read-back verification with guaranteed rollback on parse/IO/schema failure
                try {
                    Map<String, Object> readBack = MiniJson.parseObject(readUtf8(ledgerFile));
                    if (validateSchema(readBack) != null || ((List<Object>) readBack.get("txns")).size() != txns.size()) {
                        throw new IOException("写后结构或条数不一致");
                    }
                } catch (Exception verifyEx) {
                    try {
                        writeUtf8Atomic(ledgerFile, original);
                    } catch (Exception rollbackEx) {
                        return AppendResult.fail("写后校验失败且回滚失败: " + rollbackEx.getMessage());
                    }
                    return AppendResult.fail("写后校验失败，已自动回滚");
                }

                return AppendResult.ok(txnId, accountId, Boolean.TRUE.equals(txn.get("adjusted")));
            } catch (Exception e) {
                return AppendResult.fail("写入账本失败: " + e.getMessage());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void adjustMethodBalance(List<Object> methods, String accountId, ParsedRecord record, Map<String,Object> doc, Map<String,Object> txn) {
        if (!ParsedRecord.TYPE_EXPENSE.equals(record.type) && !ParsedRecord.TYPE_INCOME.equals(record.type)) {
            txn.put("adjusted", Boolean.FALSE);
            return;
        }
        for (Object item : methods) {
            if (!(item instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) item;
            if (!accountId.equals(String.valueOf(m.get("id")))) continue;
            if (Boolean.FALSE.equals(m.get("track"))) {
                txn.put("adjusted", Boolean.FALSE);
                return;
            }
            Object balObj = m.get("balance");
            if (!(balObj instanceof Number)) {
                txn.put("adjusted", Boolean.FALSE);
                return;
            }
            double bal = ((Number) balObj).doubleValue();
            if (!Double.isFinite(bal)) {
                txn.put("adjusted", Boolean.FALSE);
                return;
            }
            String methodCurrency = m.get("currency") instanceof String && !((String) m.get("currency")).isEmpty()
                    ? (String) m.get("currency") : "CNY";
            double amount = record.amountYuan();
            if (!record.currency.equals(methodCurrency)) {
                if (!(doc.get("rates") instanceof Map)) {
                    txn.put("adjusted", Boolean.FALSE);
                    return;
                }
                Map<String, Object> rates = (Map<String, Object>) doc.get("rates");
                Object fromObj = rates.get(record.currency);
                Object toObj = rates.get(methodCurrency);
                if (!(fromObj instanceof Number) || !(toObj instanceof Number)) {
                    txn.put("adjusted", Boolean.FALSE);
                    return;
                }
                double from = ((Number) fromObj).doubleValue();
                double to = ((Number) toObj).doubleValue();
                if (!Double.isFinite(from) || !Double.isFinite(to) || from <= 0.0 || to <= 0.0) {
                    txn.put("adjusted", Boolean.FALSE);
                    return;
                }
                amount = round2(amount * from / to);
            }
            if (ParsedRecord.TYPE_EXPENSE.equals(record.type)) {
                bal = round2(bal - amount);
            } else {
                bal = round2(bal + amount);
            }
            m.put("balance", Double.valueOf(bal));
            txn.put("debit", Double.valueOf(amount));
            txn.put("adjusted", Boolean.TRUE);
            return;
        }
        txn.put("adjusted", Boolean.FALSE);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public static String formatIso(long timestampMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US);
        return sdf.format(new Date(timestampMs));
    }

    public static String readUtf8(File file) throws IOException {
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            fis.close();
        }
    }

    public static void writeUtf8Atomic(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        boolean written = false;
        try {
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(bytes);
                fos.flush();
                fos.getFD().sync();
            } finally {
                fos.close();
            }
            written = true;
        } finally {
            if (!written && tmp.exists()) {
                tmp.delete();
            }
        }
        if (tmp.renameTo(target)) {
            return;
        }
        if (target.exists()) {
            // Fallback on filesystems where renameTo won't overwrite existing target
            File old = new File(parent, target.getName() + ".old." + System.nanoTime());
            if (!target.renameTo(old)) {
                tmp.delete();
                throw new IOException("无法替换目标文件: " + target.getAbsolutePath());
            }
            if (!tmp.renameTo(target)) {
                old.renameTo(target);
                tmp.delete();
                throw new IOException("原子替换失败，已恢复原文件");
            }
            old.delete();
            return;
        }
        tmp.delete();
        throw new IOException("无法创建目标文件: " + target.getAbsolutePath());
    }
}

