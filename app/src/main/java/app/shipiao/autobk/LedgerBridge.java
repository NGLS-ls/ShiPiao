package app.shipiao.autobk;

import android.content.Context;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class LedgerBridge {
    public static final Object LOCK = new Object();
    public static final String ID_PERSONAL = "personal";
    public static final String ID_DEMO = "demo";
    public static volatile Runnable listener;

    private static final ConcurrentHashMap<String, AtomicLong> REVISIONS = new ConcurrentHashMap<>();

    private static String normId(String ledgerId) {
        return isValidLedgerId(ledgerId) ? ledgerId : ID_PERSONAL;
    }

    /** O(1) lock-free monotonic revision for a ledger, bumped on every save/commit/repair/delete. */
    public static long revision(String ledgerId) {
        AtomicLong atom = REVISIONS.get(normId(ledgerId));
        return atom == null ? 0L : atom.get();
    }

    public static long bumpRevision(String ledgerId) {
        String id = normId(ledgerId);
        AtomicLong atom = REVISIONS.get(id);
        if (atom == null) {
            AtomicLong created = new AtomicLong(0L);
            AtomicLong prev = REVISIONS.putIfAbsent(id, created);
            atom = prev != null ? prev : created;
        }
        return atom.incrementAndGet();
    }

    public static final class LedgerMeta {
        public final String id;
        public final String name;
        public final String icon;
        public final int color;
        public final String desc;
        public final boolean isDemo;
        public final String createdAt;

        public LedgerMeta(String id, String name, String icon, int color, String desc, boolean isDemo, String createdAt) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.color = color;
            this.desc = desc == null ? "" : desc;
            this.isDemo = isDemo;
            this.createdAt = createdAt == null ? "" : createdAt;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", id);
            m.put("name", name);
            m.put("icon", icon);
            m.put("color", Integer.valueOf(color));
            m.put("desc", desc);
            m.put("isDemo", Boolean.valueOf(isDemo));
            m.put("createdAt", createdAt);
            return m;
        }

        public static LedgerMeta fromMap(Map<String, Object> m) {
            String id = m.get("id") == null ? "" : String.valueOf(m.get("id"));
            String name = m.get("name") == null ? id : String.valueOf(m.get("name"));
            String icon = m.get("icon") == null ? "wallet" : String.valueOf(m.get("icon"));
            int color = m.get("color") instanceof Number ? ((Number) m.get("color")).intValue() : 0;
            String desc = m.get("desc") == null ? "" : String.valueOf(m.get("desc"));
            boolean isDemo = Boolean.TRUE.equals(m.get("isDemo")) || ID_DEMO.equals(id);
            String createdAt = m.get("createdAt") == null ? "" : String.valueOf(m.get("createdAt"));
            return new LedgerMeta(id, name, icon, color, desc, isDemo, createdAt);
        }
    }

    private static File indexFile(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "ledgers.json");
    }

    public static boolean isValidLedgerId(String id) {
        return id != null && id.matches("^[a-zA-Z0-9_-]{1,64}$");
    }

    public static File file(Context c, boolean demo) {
        return file(c, demo ? ID_DEMO : ID_PERSONAL);
    }

    public static File file(Context c, String ledgerId) {
        String id = isValidLedgerId(ledgerId) ? ledgerId : ID_PERSONAL;
        File dir = c.getApplicationContext().getFilesDir();
        if (ID_DEMO.equals(id)) return new File(dir, "demo.json");
        if (ID_PERSONAL.equals(id)) return new File(dir, "ledger.json");
        return new File(dir, "ledger_" + id + ".json");
    }

    private static List<LedgerMeta> loadIndexLocked(Context c, boolean strict) throws IOException {
        List<LedgerMeta> out = new ArrayList<LedgerMeta>();
        File idx = indexFile(c);
        boolean hasPersonal = false;
        boolean hasDemo = false;
        boolean loadFailed = false;
        if (idx.exists()) {
            try {
                List<Object> arr = MiniJson.parseArray(LedgerCodec.readUtf8(idx));
                for (Object o : arr) {
                    if (!(o instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    LedgerMeta meta = LedgerMeta.fromMap((Map<String, Object>) o);
                    if (!isValidLedgerId(meta.id)) continue;
                    if (ID_PERSONAL.equals(meta.id)) hasPersonal = true;
                    if (ID_DEMO.equals(meta.id)) hasDemo = true;
                    out.add(meta);
                }
            } catch (Exception e) {
                loadFailed = true;
                if (strict) {
                    throw new IOException("账本索引文件读取或解析失败，已中止写入以保护数据", e);
                }
            }
        }
        String nowStr = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        boolean changed = false;
        if (!hasPersonal) {
            out.add(0, new LedgerMeta(ID_PERSONAL, "个人账本", "wallet", 0, "日常个人收支", false, nowStr));
            changed = true;
        }
        if (!hasDemo) {
            out.add(new LedgerMeta(ID_DEMO, "示例账本", "book-open", 2, "内置演示数据", true, nowStr));
            changed = true;
        }
        // Never overwrite an existing index file that failed to read/parse!
        if (!loadFailed && (changed || !idx.exists())) {
            try {
                saveIndexLocked(c, out);
            } catch (IOException e) {
                if (strict) throw e;
            }
        }
        return out;
    }

    private static void saveIndexLocked(Context c, List<LedgerMeta> list) throws IOException {
        List<Object> arr = new ArrayList<Object>(list.size());
        for (LedgerMeta m : list) arr.add(m.toMap());
        LedgerCodec.writeUtf8Atomic(indexFile(c), MiniJson.stringify(arr));
    }

    public static List<LedgerMeta> listLedgers(Context c) {
        synchronized (LOCK) {
            try {
                return loadIndexLocked(c, false);
            } catch (IOException e) {
                List<LedgerMeta> fallback = new ArrayList<LedgerMeta>();
                fallback.add(new LedgerMeta(ID_PERSONAL, "个人账本", "wallet", 0, "日常个人收支", false, ""));
                fallback.add(new LedgerMeta(ID_DEMO, "示例账本", "book-open", 2, "内置演示数据", true, ""));
                return fallback;
            }
        }
    }

    public static List<LedgerMeta> listWritableLedgers(Context c) {
        List<LedgerMeta> all = listLedgers(c);
        List<LedgerMeta> out = new ArrayList<LedgerMeta>();
        for (LedgerMeta m : all) {
            if (!m.isDemo) out.add(m);
        }
        return out;
    }

    public static LedgerMeta findLedger(Context c, String ledgerId) {
        if (ledgerId == null || ledgerId.isEmpty()) return null;
        for (LedgerMeta m : listLedgers(c)) {
            if (ledgerId.equals(m.id)) return m;
        }
        return null;
    }

    public static String resolveWritableLedgerId(Context c, String preferredId) {
        List<LedgerMeta> writable = listWritableLedgers(c);
        if (preferredId != null && !preferredId.isEmpty()) {
            for (LedgerMeta m : writable) {
                if (preferredId.equals(m.id)) return m.id;
            }
        }
        return writable.isEmpty() ? ID_PERSONAL : writable.get(0).id;
    }

    public static String blankLedgerJson() {
        Map<String, Object> doc = new LinkedHashMap<String, Object>();
        doc.put("version", Integer.valueOf(3));
        doc.put("format", "ShiPiao/1");

        List<Object> methods = new ArrayList<Object>();
        methods.add(makeBlankMethod("ali", "支付宝", "alipay", 2));
        methods.add(makeBlankMethod("wx", "微信", "wechat", 1));
        methods.add(makeBlankMethod("cash", "现金", "banknote", 3));
        doc.put("methods", methods);

        doc.put("txns", new ArrayList<Object>());
        doc.put("subs", new ArrayList<Object>());
        doc.put("debts", new ArrayList<Object>());
        doc.put("budget", Double.valueOf(0.0));

        Map<String, Object> rates = new LinkedHashMap<String, Object>();
        rates.put("CNY", Double.valueOf(1.0));
        rates.put("USD", Double.valueOf(6.675));
        rates.put("EUR", Double.valueOf(7.6));
        rates.put("GBP", Double.valueOf(8.95));
        rates.put("JPY", Double.valueOf(0.046));
        rates.put("HKD", Double.valueOf(0.86));
        rates.put("TRY", Double.valueOf(0.131));
        rates.put("TWD", Double.valueOf(0.22));
        rates.put("KRW", Double.valueOf(0.005));
        rates.put("SGD", Double.valueOf(5.2));
        rates.put("AUD", Double.valueOf(4.4));
        rates.put("CAD", Double.valueOf(4.86));
        doc.put("rates", rates);

        doc.put("quick", new ArrayList<Object>());
        doc.put("hide", Boolean.FALSE);
        doc.put("dark", Boolean.FALSE);
        doc.put("haptic", Boolean.TRUE);
        doc.put("reminder", "");
        return MiniJson.stringify(doc);
    }

    private static Map<String, Object> makeBlankMethod(String id, String name, String icon, int color) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("name", name);
        m.put("icon", icon);
        m.put("color", Integer.valueOf(color));
        m.put("balance", Double.valueOf(0.0));
        m.put("currency", "CNY");
        m.put("track", Boolean.TRUE);
        return m;
    }

    public static void ensureLedgerFileExists(Context c, String ledgerId) {
        synchronized (LOCK) {
            File f = file(c, ledgerId);
            if (!f.exists() && !ID_DEMO.equals(ledgerId)) {
                try {
                    LedgerCodec.writeUtf8Atomic(f, blankLedgerJson());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static boolean hasLedgerId(List<LedgerMeta> list, String id) {
        for (LedgerMeta m : list) {
            if (id.equals(m.id)) return true;
        }
        return false;
    }

    public static LedgerMeta createLedger(Context c, String name, String icon, int color, String desc) throws IOException {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > 30) {
            throw new IllegalArgumentException("请输入 1-30 字的账本名称");
        }
        String cleanIcon = (icon == null || !icon.matches("^[a-zA-Z0-9_-]{1,40}$")) ? "wallet" : icon;
        String cleanDesc = desc == null ? "" : desc.trim();
        if (cleanDesc.length() > 60) cleanDesc = cleanDesc.substring(0, 60);
        int safeColor = Math.max(0, Math.min(7, color));

        synchronized (LOCK) {
            List<LedgerMeta> list = loadIndexLocked(c, true);
            String id;
            File f;
            do {
                id = "b-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                f = file(c, id);
            } while (hasLedgerId(list, id) || f.exists());

            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            LedgerMeta meta = new LedgerMeta(id, cleanName, cleanIcon, safeColor, cleanDesc, false, today);

            LedgerCodec.writeUtf8Atomic(f, blankLedgerJson());

            int insertAt = list.size();
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).isDemo) {
                    insertAt = i;
                    break;
                }
            }
            list.add(insertAt, meta);
            try {
                saveIndexLocked(c, list);
            } catch (IOException e) {
                f.delete();
                throw e;
            }
            return meta;
        }
    }

    public static String updateLedger(Context c, String id, String name, String icon, int color, String desc) {
        if (!isValidLedgerId(id) || ID_DEMO.equals(id)) return "示例账本不支持修改";
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > 30) return "请输入 1-30 字的账本名称";
        String cleanIcon = (icon == null || !icon.matches("^[a-zA-Z0-9_-]{1,40}$")) ? "wallet" : icon;
        String cleanDesc = desc == null ? "" : desc.trim();
        if (cleanDesc.length() > 60) cleanDesc = cleanDesc.substring(0, 60);
        int safeColor = Math.max(0, Math.min(7, color));

        synchronized (LOCK) {
            try {
                List<LedgerMeta> list = loadIndexLocked(c, true);
                for (int i = 0; i < list.size(); i++) {
                    LedgerMeta cur = list.get(i);
                    if (id.equals(cur.id)) {
                        list.set(i, new LedgerMeta(cur.id, cleanName, cleanIcon, safeColor, cleanDesc, false, cur.createdAt));
                        saveIndexLocked(c, list);
                        return "";
                    }
                }
                return "未找到该账本";
            } catch (IOException e) {
                return "保存账本信息失败，请重试";
            }
        }
    }

    public static String deleteLedger(Context c, String id) {
        if (!isValidLedgerId(id) || ID_DEMO.equals(id) || ID_PERSONAL.equals(id)) {
            return "默认个人账本和示例账本不能删除";
        }
        synchronized (LOCK) {
            try {
                List<LedgerMeta> list = loadIndexLocked(c, true);
                int idx = -1;
                for (int i = 0; i < list.size(); i++) {
                    if (id.equals(list.get(i).id)) {
                        idx = i;
                        break;
                    }
                }
                if (idx < 0) return "未找到该账本";
                list.remove(idx);
                // Persist index first so a write failure never leaves dangling index entries pointing to deleted files
                saveIndexLocked(c, list);

                File f = file(c, id);
                if (f.exists()) f.delete();
                File bak = new File(f.getAbsolutePath() + ".backup");
                if (bak.exists()) bak.delete();
                File abBak = new File(f.getAbsolutePath() + ".autobk.bak");
                if (abBak.exists()) abBak.delete();

                AutobkConfig cfg = new AutobkConfig(c);
                if (id.equals(cfg.getDefaultLedgerId())) {
                    cfg.setDefaultLedgerId(ID_PERSONAL);
                }
                return "";
            } catch (IOException e) {
                return "更新账本索引失败，未删除账本";
            }
        }
    }

    public static boolean ledgerExists(Context c) {
        return ledgerExists(c, new AutobkConfig(c).getDefaultLedgerId());
    }

    public static boolean ledgerExists(Context c, String ledgerId) {
        return file(c, resolveWritableLedgerId(c, ledgerId)).exists();
    }

    public static List<LedgerCodec.AccountOption> listAccounts(Context c) {
        return listAccounts(c, new AutobkConfig(c).getDefaultLedgerId());
    }

    public static List<LedgerCodec.AccountOption> listAccounts(Context c, String ledgerId) {
        synchronized (LOCK) {
            String target = resolveWritableLedgerId(c, ledgerId);
            return LedgerCodec.listAccounts(file(c, target));
        }
    }

    public static LedgerCodec.RepairResult repairLedgerIfNeeded(Context c) {
        synchronized (LOCK) {
            LedgerCodec.RepairResult res = LedgerCodec.repairMissingAccountIds(file(c, ID_PERSONAL));
            if (res != null && res.repairedCount > 0) bumpRevision(ID_PERSONAL);
            return res;
        }
    }

    public static LedgerCodec.AppendResult commitRecord(Context c, ParsedRecord record, boolean learn) {
        AutobkConfig cfg = new AutobkConfig(c);
        AutobkStore store = new AutobkStore(c);
        LedgerCodec.AppendResult result;
        Runnable cb = null;
        synchronized (LOCK) {
            // Re-validate latest persisted state atomically inside LOCK to prevent TOCTOU double-booking / committing ignored rows
            ParsedRecord existing = store.findById(record.id);
            if (existing == null) return LedgerCodec.AppendResult.fail("记录已失效，请重新核对");
            if (ParsedRecord.STATUS_SAVED.equals(existing.status))
                return LedgerCodec.AppendResult.dup("ab-" + record.id.replaceFirst("^ab-", ""), existing.accountId);
            if (ParsedRecord.STATUS_IGNORED.equals(existing.status))
                return LedgerCodec.AppendResult.fail("该笔记录已被忽略");

            if (!learn && (!cfg.getDefaultLedgerId().equals(record.ledgerId) || !cfg.trusted(record.sourcePkg) || !cfg.getWhitelistPackages().contains(record.sourcePkg)
                    || !cfg.isNodeCaptureEnabled() || cfg.isPopupConfirmMode() || !CapturePolicy.mayAutoCommit(record)))
                return LedgerCodec.AppendResult.fail("自动入账条件已变化");
            String requested = (record.ledgerId != null && !record.ledgerId.isEmpty())
                    ? record.ledgerId
                    : cfg.getDefaultLedgerId();
            LedgerMeta target = findLedger(c, requested);
            if (target == null || target.isDemo)
                return LedgerCodec.AppendResult.fail("目标账本已不可用，请重新选择");
            String targetId = target.id;
            for (ParsedRecord prior : store.loadAll()) {
                if (!prior.id.equals(record.id) && !record.tradeNo.isEmpty()
                        && prior.dedupKey().equals(record.dedupKey())
                        && ParsedRecord.STATUS_SAVED.equals(prior.status)
                        && !prior.ledgerId.isEmpty() && !prior.ledgerId.equals(targetId)
                        && findLedger(c, prior.ledgerId) != null)
                    return LedgerCodec.AppendResult.fail("此单号已记入其他账本，请核对原流水");
            }
            ensureLedgerFileExists(c, targetId);
            final File targetFile = file(c, targetId);

            result = LedgerCodec.appendRecordToFile(
                    targetFile, record, cfg.isUpdateBalanceEnabled(), learn && record.possibleDuplicate,
                    cfg.getDedupWindowSeconds() * 1000L);
            if (!result.success) {
                store.upsert(record.withLedgerId(targetId).withPossibleDuplicate(true).withStatus(ParsedRecord.STATUS_FAILED));
                store.log("ERROR");
                return result;
            }
            if (!result.duplicate) bumpRevision(targetId);
            if (!store.upsert(record.withLedgerId(targetId).withAccountId(result.accountId).withStatus(ParsedRecord.STATUS_SAVED)))
                store.log("HISTORY_ERR");
            if (!result.duplicate) store.log("LEDGER");
            if (!result.duplicate && !record.merchant.isEmpty()) {
                if (learn && !ParsedRecord.CH_IMAGE.equals(record.channel)) cfg.rememberMerchantRule(targetId, record.sourcePkg, record.eventKind(), record.merchant,
                        record.category, result.accountId, record.title);
            }
            cb = listener;
            if (!result.duplicate && ParsedRecord.TYPE_EXPENSE.equals(record.type)) {
                final String txnDate = LedgerCodec.formatIso(record.timestampMs > 0 ? record.timestampMs : System.currentTimeMillis());
                app.shipiao.Reminder.checkBudgetOverrunsForLedger(c, targetFile, record.category, txnDate);
            }
        }
        // Invoke listener outside LOCK to prevent UI-thread lock contention or deadlock
        if (cb != null) {
            try {
                cb.run();
            } catch (Throwable ignored) {
            }
        }
        return result;
    }
}
