package app.shipiao.autobk;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Only fixed labels and digests survive a frame. No bitmaps or transaction text. */
final class WalletLabels {
    /** Cross-session bounded LRU cache strictly for the 17 hardcoded static UI label strings (zero PII). */
    private static final int MAX_SHARED_LABELS = 64;
    private static final Map<String, PpOcrV5Engine.OcrBox> SHARED_KNOWN =
            new LinkedHashMap<String, PpOcrV5Engine.OcrBox>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, PpOcrV5Engine.OcrBox> eldest) {
                    return size() > MAX_SHARED_LABELS;
                }
            };

    private final Map<String, PpOcrV5Engine.OcrBox> known = new HashMap<>();
    final String previous;
    String current;

    WalletLabels(String previous) { this.previous = previous; }

    private PpOcrV5Engine.OcrBox lookupKnown(String key) {
        PpOcrV5Engine.OcrBox local = known.get(key);
        if (local != null) return local;
        synchronized (SHARED_KNOWN) {
            return SHARED_KNOWN.get(key);
        }
    }

    private void putKnown(String key, PpOcrV5Engine.OcrBox field) {
        if (known.size() < 32) known.put(key, field);
        synchronized (SHARED_KNOWN) {
            SHARED_KNOWN.put(key, field);
        }
    }

    // Exact pixel comparison of ALL OCR inputs, including amounts, dates and secondary rows.
    // Used only to suppress an already recognized receipt when returning from another app.
    boolean unchanged(Bitmap src, WechatBillLayout layout) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        byte[] coord = new byte[8];
        for (Rect rect : layout.regions) {
            ByteBuffer.wrap(coord).putInt(rect.left).putInt(rect.top);
            hash.update(coord);
            hash.update(fingerprint(src, rect).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        current = android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP);
        return current.equals(previous);
    }

    List<PpOcrV5Engine.OcrBox> read(PpOcrV5Engine engine, Bitmap src, WechatBillLayout layout)
            throws Exception {
        List<Rect> fresh = new ArrayList<>(layout.regions.size());
        List<PpOcrV5Engine.OcrBox> fields = new ArrayList<>(layout.regions.size());
        Map<Rect, String> keys = new HashMap<>();

        // Resolve cached static labels first so we can skip wide non-essential right-column values
        // (such as 32-digit 商户单号 / 收单机构) once 交易单号 is already present.
        Map<Rect, PpOcrV5Engine.OcrBox> resolvedLabels = new HashMap<>();
        boolean hasPrimaryTradeNo = false;
        for (Rect labelBox : layout.labels) {
            String key = fingerprint(src, labelBox);
            PpOcrV5Engine.OcrBox label = lookupKnown(key);
            if (label != null) {
                resolvedLabels.put(labelBox, label);
                if ("交易单号".equals(label.text) || "退款单号".equals(label.text)) {
                    hasPrimaryTradeNo = true;
                }
            } else {
                keys.put(labelBox, key);
            }
        }

        Set<Rect> skippedValues = Collections.emptySet();
        if (hasPrimaryTradeNo && layout.labels.size() == layout.pairValues.size()) {
            skippedValues = new HashSet<>();
            for (int i = 0; i < layout.labels.size(); i++) {
                PpOcrV5Engine.OcrBox lbl = resolvedLabels.get(layout.labels.get(i));
                if (lbl != null && skippableValueLabel(lbl.text)) {
                    skippedValues.add(layout.pairValues.get(i));
                }
            }
        }

        for (Rect box : layout.regions) {
            if (skippedValues.contains(box)) continue;
            PpOcrV5Engine.OcrBox cached = resolvedLabels.get(box);
            if (cached != null) {
                fields.add(new PpOcrV5Engine.OcrBox(cached.text, box, cached.score, cached.minCharScore));
                continue;
            }
            fresh.add(box);
        }
        List<PpOcrV5Engine.OcrBox> recognized = fresh.isEmpty()
                ? Collections.emptyList()
                : engine.recognizeRegions(src, fresh);
        for (PpOcrV5Engine.OcrBox field : recognized) {
            String key = keys.get(field.box);
            if (key != null && field.minCharScore >= .96f && fixedLabel(field.text)) {
                putKnown(key, field);
            }
        }
        fields.addAll(recognized);
        return fields;
    }

    private static boolean skippableValueLabel(String label) {
        return "商户单号".equals(label) || "收单机构".equals(label) || "清算机构".equals(label);
    }

    private static boolean fixedLabel(String text) {
        switch (text) {
            case "当前状态": case "支付时间": case "交易时间": case "收款时间":
            case "支付方式": case "付款方式": case "收款方式": case "交易单号":
            case "商户单号": case "收单机构": case "清算机构": case "红包详情":
            case "商品": case "商户全称": case "退款时间": case "退款状态":
            case "退款方式": case "退款单号": case "原订单": return true;
            default: return false;
        }
    }

    static String fingerprint(Bitmap src, Rect box) throws Exception {
        int w = box.width(), h = box.height();
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, box.left, box.top, w, h);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] chunk = new byte[4096];
        chunk[0] = (byte) (w >>> 24); chunk[1] = (byte) (w >>> 16); chunk[2] = (byte) (w >>> 8); chunk[3] = (byte) w;
        chunk[4] = (byte) (h >>> 24); chunk[5] = (byte) (h >>> 16); chunk[6] = (byte) (h >>> 8); chunk[7] = (byte) h;
        int pos = 8;
        for (int p : pixels) {
            if (pos + 4 > chunk.length) {
                digest.update(chunk, 0, pos);
                pos = 0;
            }
            chunk[pos++] = (byte) (p >>> 24);
            chunk[pos++] = (byte) (p >>> 16);
            chunk[pos++] = (byte) (p >>> 8);
            chunk[pos++] = (byte) p;
        }
        if (pos > 0) digest.update(chunk, 0, pos);
        return android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP);
    }
}
