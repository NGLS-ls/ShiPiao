package app.shipiao.autobk;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thread-safe sliding-window deduplicator for repeated accessibility/OCR/notification events.
 */
public final class DedupCache {
    public enum Decision {
        ACCEPT,
        SKIP_TRADE_NO,
        SKIP_BURST,
        SKIP_WINDOW,
        POSSIBLE_DUPLICATE
    }

    private static final class Entry {
        long timestampMs;
        boolean settled;
        final String tradeNo;

        Entry(long timestampMs, String tradeNo) {
            this.tradeNo = tradeNo;
            this.timestampMs = timestampMs;
        }
    }

    private static final long TRADE_NO_TTL_MS = 24L * 60L * 60L * 1000L;
    private static final long FUZZY_AMOUNT_TTL_MS = 3_000L;
    private static final long BURST_TTL_MS = 2_000L;
    private static final int MAX_ENTRIES = 512;

    private final Map<String, Long> tradeNos = new LinkedHashMap<String, Long>();
    private final Map<String, Entry> keys = new LinkedHashMap<String, Entry>();
    private final Map<String, Entry> amountKeys = new LinkedHashMap<String, Entry>();

    public synchronized boolean isDuplicateAndRecord(ParsedRecord record, long windowMs) {
        return evaluateAndRecord(record, windowMs, false, false) != Decision.ACCEPT;
    }

    /**
     * Evaluates whether a candidate record is fresh, a hard duplicate, an animation/echo burst,
     * or a suspected repeat transaction that can trigger secondary confirmation.
     */
    public synchronized Decision evaluateAndRecord(
            ParsedRecord record, long windowMs, boolean dupConfirmEnabled, boolean uiShowing) {
        if (record == null) return Decision.SKIP_WINDOW;
        return evaluateAt(record, windowMs, dupConfirmEnabled, uiShowing, record.capturedAtMs);
    }

    public synchronized Decision evaluateAt(ParsedRecord record, long windowMs,
            boolean dupConfirmEnabled, boolean uiShowing, long now) {
        prune(now, Math.max(windowMs, FUZZY_AMOUNT_TTL_MS));

        String tKey = record.tradeNo.isEmpty() ? null : record.dedupKey();
        if (tKey != null) {
            Long prev = tradeNos.get(tKey);
            if (prev != null && Math.abs(now - prev) <= TRADE_NO_TTL_MS) {
                return Decision.SKIP_TRADE_NO;
            }
        }

        String exactKey = exactKeyOf(record);
        String amtKey = amountKeyOf(record);
        Entry prevExact = keys.get(exactKey);
        Entry prevAmt = amountKeys.get(amtKey);

        boolean inExactWindow = prevExact != null && Math.abs(now - prevExact.timestampMs) <= windowMs;
        boolean inFuzzyWindow = prevAmt != null && Math.abs(now - prevAmt.timestampMs) <= FUZZY_AMOUNT_TTL_MS;

        // A distinct nonempty transaction number outweighs proximity and the active card.
        if (tKey != null) {
            if (prevExact != null && !prevExact.tradeNo.isEmpty()) inExactWindow = false;
            if (prevAmt != null && !prevAmt.tradeNo.isEmpty()) inFuzzyWindow = false;
        }
        if (inExactWindow || inFuzzyWindow) {
            if (!dupConfirmEnabled) {
                return Decision.SKIP_WINDOW;
            }
            // Never stack a duplicate popup on top of an already-visible card.
            if (uiShowing) {
                return Decision.SKIP_BURST;
            }
            Entry latest = (prevExact != null && (prevAmt == null || prevExact.timestampMs >= prevAmt.timestampMs))
                    ? prevExact : prevAmt;
            // Suppress unsettled same-frame/cross-channel echoes inside BURST_TTL_MS,
            // but once the user has confirmed/ignored the first card OR enough time has elapsed,
            // surface the candidate for explicit secondary confirmation.
            if (latest != null && !latest.settled && Math.abs(now - latest.timestampMs) <= BURST_TTL_MS) {
                return Decision.SKIP_BURST;
            }
            if (tKey != null) {
                tradeNos.remove(tKey);
                tradeNos.put(tKey, Long.valueOf(now));
            }
            keys.remove(exactKey);
            keys.put(exactKey, new Entry(now, record.tradeNo));
            amountKeys.remove(amtKey);
            amountKeys.put(amtKey, new Entry(now, record.tradeNo));
            return Decision.POSSIBLE_DUPLICATE;
        }

        if (tKey != null) {
            tradeNos.remove(tKey);
            tradeNos.put(tKey, Long.valueOf(now));
        }
        keys.remove(exactKey);
        keys.put(exactKey, new Entry(now, record.tradeNo));
        amountKeys.remove(amtKey);
        amountKeys.put(amtKey, new Entry(now, record.tradeNo));
        return Decision.ACCEPT;
    }

    /**
     * Marks a matching record as settled (confirmed or ignored by the user), so a genuine
     * follow-up identical transaction (e.g. a second ¥0.01 red packet) prompts secondary confirmation
     * immediately rather than being swallowed as an unsettled frame burst.
     */
    public synchronized void markSettled(ParsedRecord record) {
        if (record == null) return;
        Entry e1 = keys.get(exactKeyOf(record));
        if (e1 != null) e1.settled = true;
        Entry e2 = amountKeys.get(amountKeyOf(record));
        if (e2 != null) e2.settled = true;
    }

    /** Records an authoritative tradeNo reconciled from a follow-up bill detail so repeat opens skip immediately. */
    public synchronized void recordTradeNo(ParsedRecord record, long now) {
        if (record == null || record.tradeNo.isEmpty()) return;
        String tKey = record.dedupKey();
        tradeNos.remove(tKey);
        tradeNos.put(tKey, Long.valueOf(now));
    }

    public synchronized void clear() {
        tradeNos.clear();
        keys.clear();
        amountKeys.clear();
    }

    private static String exactKeyOf(ParsedRecord r) {
        return r.sourcePkg + "|" + r.eventKind() + "|" + r.currency + "|" + r.amountFen + "|" + r.normalizedMerchantKey();
    }

    private static String amountKeyOf(ParsedRecord r) {
        return r.sourcePkg + "|" + r.eventKind() + "|" + r.currency + "|" + r.amountFen;
    }

    private void prune(long now, long maxKeyWindow) {
        pruneLongMap(tradeNos, now, TRADE_NO_TTL_MS);
        pruneEntryMap(keys, now, maxKeyWindow);
        pruneEntryMap(amountKeys, now, FUZZY_AMOUNT_TTL_MS);
    }

    private static void pruneLongMap(Map<String, Long> map, long now, long ttl) {
        Iterator<Map.Entry<String, Long>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (now - e.getValue().longValue() > ttl || map.size() > MAX_ENTRIES) {
                it.remove();
            }
        }
    }

    private static void pruneEntryMap(Map<String, Entry> map, long now, long ttl) {
        Iterator<Map.Entry<String, Entry>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Entry> e = it.next();
            if (now - e.getValue().timestampMs > ttl || map.size() > MAX_ENTRIES) {
                it.remove();
            }
        }
    }
}

