package app.shipiao.autobk;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Local-only persistence for pending queue, auto-bookkeeping history, and masked diagnostic logs.
 */
public final class AutobkStore {
    private static final Object LOCK = LedgerBridge.LOCK;
    // Do not serialize diagnostics with ledger writes or compile 120 regexes per trace.
    private static final Object LOG_LOCK = new Object();
    private static final AtomicLong LOG_EPOCH = new AtomicLong(0L);
    private static final ExecutorService LOG_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shipiao-diag-log");
        t.setDaemon(true);
        return t;
    });
    private static final java.util.regex.Pattern DIAG_LINE = java.util.regex.Pattern.compile(
            "\\d\\d:\\d\\d:\\d\\d \\[(?:[A-Z_]+|(?:PACKET|BILL)_FRAME_MS \\d{1,5}"
            + "|BILL_TIMING_MS \\d{1,5} \\d{1,5}|BILL_SAMPLE_MS(?: \\d{1,5}){3})\\]");
    private static final int MAX_RECORDS = 200;
    private static final int MAX_LOG_LINES = 120;

    private final AutobkConfig config;
    private final File dir;
    private final File recordsFile;
    private final File diagFile;

    public AutobkStore(Context context) {
        config = new AutobkConfig(context);
        this.dir = new File(context.getApplicationContext().getFilesDir(), "autobk");
        if (!this.dir.exists()) {
            this.dir.mkdirs();
        }
        this.recordsFile = new File(this.dir, "records.json");
        this.diagFile = new File(this.dir, "diag.log");
        if (config.hasSanitizedLogs()) return;
        LOG_EXECUTOR.execute(() -> {
            synchronized (LOG_LOCK) {
                if (!config.hasSanitizedLogs()) {
                    try {
                        if (diagFile.exists()) {
                            writeDiagNoSync(diagFile, android.text.TextUtils.join("\n", readDiagLinesLocked()));
                        }
                        config.markLogsSanitized();
                    } catch (IOException ignored) { /* Only sanitized lines are ever exposed. */ }
                }
            }
        });
    }

    public List<ParsedRecord> loadAll() {
        synchronized (LOCK) {
            try {
                return loadAllStrictLocked();
            } catch (Exception e) {
                return new ArrayList<ParsedRecord>();
            }
        }
    }

    public List<ParsedRecord> loadPending() {
        List<ParsedRecord> out = new ArrayList<ParsedRecord>();
        for (ParsedRecord r : loadAll()) {
            if (ParsedRecord.STATUS_PENDING.equals(r.status) || ParsedRecord.STATUS_FAILED.equals(r.status)) {
                out.add(r);
            }
        }
        return out;
    }

    public ParsedRecord findById(String id) {
        if (id == null || id.isEmpty()) return null;
        for (ParsedRecord r : loadAll()) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    public boolean upsert(ParsedRecord record) {
        if (record == null) return false;
        synchronized (LOCK) {
            List<ParsedRecord> list;
            try {
                list = loadAllStrictLocked();
            } catch (Exception e) {
                // Preserve corrupt history for recovery.
                return false;
            }
            int idx = -1;
            for (int i = 0; i < list.size(); i++) {
                if (record.id.equals(list.get(i).id)) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) {
                list.set(idx, record);
            } else {
                list.add(0, record);
            }
            int closed = 0;
            for (java.util.Iterator<ParsedRecord> it = list.iterator(); it.hasNext();) {
                String state = it.next().status;
                if ((ParsedRecord.STATUS_SAVED.equals(state) || ParsedRecord.STATUS_IGNORED.equals(state))
                        && ++closed > MAX_RECORDS) it.remove();
            }
            return saveAllLocked(list);
        }
    }

    /**
     * Atomically transitions a record from PENDING/FAILED to targetStatus.
     * Prevents TOCTOU races from overwriting an already SAVED/IGNORED record.
     */
    public boolean transitionPendingStatus(String id, String targetStatus) {
        if (id == null || id.isEmpty() || targetStatus == null) return false;
        synchronized (LOCK) {
            List<ParsedRecord> list;
            try {
                list = loadAllStrictLocked();
            } catch (Exception e) {
                return false;
            }
            for (int i = 0; i < list.size(); i++) {
                ParsedRecord cur = list.get(i);
                if (id.equals(cur.id)) {
                    if (!ParsedRecord.STATUS_PENDING.equals(cur.status)
                            && !ParsedRecord.STATUS_FAILED.equals(cur.status)) {
                        return false;
                    }
                    list.set(i, cur.withStatus(targetStatus));
                    return saveAllLocked(list);
                }
            }
            return false;
        }
    }

    public void remove(String id) {
        if (id == null) return;
        synchronized (LOCK) {
            List<ParsedRecord> list;
            try {
                list = loadAllStrictLocked();
            } catch (Exception e) {
                return;
            }
            for (int i = list.size() - 1; i >= 0; i--) {
                if (id.equals(list.get(i).id)) {
                    list.remove(i);
                }
            }
            saveAllLocked(list);
        }
    }

    public void clearAllRecords() {
        synchronized (LOCK) {
            saveAllLocked(new ArrayList<ParsedRecord>());
        }
    }

    public void log(String tag) {
        if (!config.isDebugLogEnabled() || !tag.matches("[A-Z_]{1,32}")) return;
        appendLog(tag);
    }

    void logDetailFrame(boolean bill, long elapsedMs) {
        if (!config.isDebugLogEnabled() || elapsedMs < 0) return;
        appendLog((bill ? "BILL_FRAME_MS " : "PACKET_FRAME_MS ") + Math.min(99999, elapsedMs));
    }

    void logBillTiming(long wait, long read) {
        if (!config.isDebugLogEnabled() || wait < 0 || read < 0) return;
        appendLog("BILL_TIMING_MS " + Math.min(99999, wait) + " " + Math.min(99999, read));
    }

    void logBillSample(long age, long capture, long recognition) {
        if (!config.isDebugLogEnabled() || age < 0 || capture < 0 || recognition < 0) return;
        appendLog("BILL_SAMPLE_MS " + Math.min(99999, age) + " " + Math.min(99999, capture)
                + " " + Math.min(99999, recognition));
    }

    void logWalletHit(long wait, long read, boolean fast) {
        if (!config.isDebugLogEnabled() || wait < 0 || read < 0) return;
        String timing = "BILL_TIMING_MS " + Math.min(99999, wait) + " " + Math.min(99999, read);
        if (fast) appendLog(timing, "WX_WALLET_FAST", "WX_WALLET_HIT");
        else appendLog(timing, "WX_WALLET_HIT");
    }

    private void appendLog(String... tags) {
        if (tags == null || tags.length == 0) return;
        final String[] copy = tags.clone();
        final String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        final long epoch = LOG_EPOCH.get();
        LOG_EXECUTOR.execute(() -> {
            synchronized (LOG_LOCK) {
                if (epoch != LOG_EPOCH.get()) return;
                try {
                    List<String> lines = readDiagLinesLocked();
                    for (String tag : copy) lines.add(0, stamp + " [" + tag + "]");
                    while (lines.size() > MAX_LOG_LINES) {
                        lines.remove(lines.size() - 1);
                    }
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < lines.size(); i++) {
                        if (i > 0) sb.append('\n');
                        sb.append(lines.get(i));
                    }
                    writeDiagNoSync(diagFile, sb.toString());
                } catch (Exception ignored) {
                }
            }
        });
    }

    public List<String> readLogs() {
        synchronized (LOG_LOCK) {
            return readDiagLinesLocked();
        }
    }

    public void clearLogs() {
        LOG_EPOCH.incrementAndGet();
        synchronized (LOG_LOCK) {
            try {
                writeDiagNoSync(diagFile, "");
            } catch (Exception ignored) {
            }
        }
    }

    /** Atomic rename write for non-critical diagnostic logs WITHOUT fsync(). */
    private static void writeDiagNoSync(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        boolean written = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(bytes);
                fos.flush();
            }
            written = true;
        } finally {
            if (!written && tmp.exists()) {
                tmp.delete();
            }
        }
        if (tmp.renameTo(target)) return;
        if (target.exists()) {
            File old = new File(parent, target.getName() + ".old." + System.nanoTime());
            if (!target.renameTo(old)) {
                tmp.delete();
                throw new IOException("无法替换日志文件");
            }
            if (!tmp.renameTo(target)) {
                old.renameTo(target);
                tmp.delete();
                throw new IOException("日志原子替换失败");
            }
            old.delete();
            return;
        }
        tmp.delete();
        throw new IOException("无法创建日志文件");
    }

    private List<String> readDiagLinesLocked() {
        List<String> lines = new ArrayList<String>();
        if (!diagFile.exists()) return lines;
        try {
            String raw = LedgerCodec.readUtf8(diagFile);
            if (!raw.isEmpty()) {
                String[] parts = raw.split("\n");
                for (String p : parts) {
                    if (DIAG_LINE.matcher(p).matches()) lines.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return lines;
    }

    @SuppressWarnings("unchecked")
    private List<ParsedRecord> loadAllStrictLocked() throws IOException {
        List<ParsedRecord> list = new ArrayList<ParsedRecord>();
        if (!recordsFile.exists()) return list;
        String raw = LedgerCodec.readUtf8(recordsFile);
        if (raw.trim().isEmpty()) return list;
        List<Object> arr = MiniJson.parseArray(raw);
        for (Object item : arr) {
            if (item instanceof Map) {
                list.add(ParsedRecord.fromMap((Map<String, Object>) item));
            }
        }
        return list;
    }

    private boolean saveAllLocked(List<ParsedRecord> list) {
        try {
            List<Object> arr = new ArrayList<Object>(list.size());
            for (ParsedRecord r : list) {
                arr.add(r.toMap());
            }
            LedgerCodec.writeUtf8Atomic(recordsFile, MiniJson.stringify(arr));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
