package app.shipiao.autobk;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Only fixed labels and digests survive a frame. No bitmaps or transaction text. */
final class WalletLabels {
    private final Map<String, PpOcrV5Engine.OcrBox> known = new HashMap<>();
    final String previous;
    String current;

    WalletLabels(String previous) { this.previous = previous; }

    // Exact pixel comparison of ALL OCR inputs, including amounts, dates and secondary rows.
    // Used only to suppress an already recognized receipt when returning from another app.
    boolean unchanged(Bitmap src, WechatBillLayout layout) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        for (Rect rect : layout.regions) {
            hash.update(ByteBuffer.allocate(8).putInt(rect.left).putInt(rect.top).array());
            hash.update(fingerprint(src, rect).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        current = android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP);
        return current.equals(previous);
    }

    List<PpOcrV5Engine.OcrBox> read(PpOcrV5Engine engine, Bitmap src, WechatBillLayout layout)
            throws Exception {
        List<Rect> fresh = new ArrayList<>();
        List<PpOcrV5Engine.OcrBox> fields = new ArrayList<>();
        Map<Rect, String> keys = new HashMap<>();
        for (Rect box : layout.regions) {
            // Only the left column of a verified pair can be a static label.
            if (layout.labels.contains(box)) {
                String key = fingerprint(src, box);
                PpOcrV5Engine.OcrBox label = known.get(key);
                if (label != null) {
                    fields.add(new PpOcrV5Engine.OcrBox(label.text, box, label.score, label.minCharScore));
                    continue;
                }
                keys.put(box, key);
            }
            fresh.add(box);
        }
        List<PpOcrV5Engine.OcrBox> recognized = engine.recognizeRegions(src, fresh);
        for (PpOcrV5Engine.OcrBox field : recognized) {
            String key = keys.get(field.box);
            if (key != null && known.size() < 32 && field.minCharScore >= .96f
                    && fixedLabel(field.text)) known.put(key, field);
        }
        fields.addAll(recognized);
        return fields;
    }

    private static boolean fixedLabel(String text) {
        switch (text) {
            case "当前状态": case "支付时间": case "交易时间": case "收款时间":
            case "支付方式": case "付款方式": case "收款方式": case "交易单号":
            case "商户单号": case "红包详情": case "商品": case "商户全称":
            case "退款时间": case "退款状态": case "退款方式": case "退款单号":
            case "原订单": return true;
            default: return false;
        }
    }

    static String fingerprint(Bitmap src, Rect box) throws Exception {
        int w = box.width(), h = box.height();
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, box.left, box.top, w, h);
        ByteBuffer data = ByteBuffer.allocate(8 + pixels.length * 4);
        data.putInt(w).putInt(h).asIntBuffer().put(pixels);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data.array());
        return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP);
    }
}
