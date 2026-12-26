package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;

import com.google.android.gms.tasks.OnCanceledListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.common.MlKit;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bundled 100%-offline Google ML Kit Chinese OCR engine wrapper.
 * Uses libmlkit_google_ocr_pipeline.so + assets/mlkit-google-ocr-models/ (no GMS required).
 */
public final class AutobkOcrEngine {
    public interface Callback {
        void onResult(List<String> lines, long elapsedMs, String error);
    }

    private static volatile TextRecognizer recognizer;
    private static volatile boolean initAttempted;
    private static volatile String initError;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private AutobkOcrEngine() {}

    public static synchronized boolean ensureInitialized(Context context) {
        if (recognizer != null) return true;
        if (initAttempted && initError != null) return false;
        initAttempted = true;
        try {
            Context appCtx = context.getApplicationContext();
            try {
                MlKit.initialize(appCtx);
            } catch (Throwable ignored) {
                // Already initialized by MlKitInitProvider or safe to continue
            }
            ChineseTextRecognizerOptions opts = new ChineseTextRecognizerOptions.Builder().build();
            recognizer = TextRecognition.getClient(opts);
            initError = null;
            return true;
        } catch (Throwable t) {
            initError = t.getClass().getSimpleName() + ": " + t.getMessage();
            recognizer = null;
            return false;
        }
    }

    public static String getInitError() {
        return initError;
    }

    public static boolean isAvailable(Context context) {
        return ensureInitialized(context);
    }

    /**
     * Runs bundled Chinese OCR asynchronously.
     * Always calls callback exactly once. Does NOT recycle caller's bitmap if caller still needs it
     * unless recycleBitmap is true.
     */
    public static void recognize(Context context, final Bitmap bitmap, final boolean recycleBitmap, final Callback callback) {
        if (bitmap == null || bitmap.isRecycled()) {
            callback.onResult(Collections.<String>emptyList(), 0L, "位图为空");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            callback.onResult(Collections.<String>emptyList(), 0L, "OCR正在处理中");
            return;
        }
        if (!ensureInitialized(context)) {
            BUSY.set(false);
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            callback.onResult(Collections.<String>emptyList(), 0L, "OCR初始化失败: " + initError);
            return;
        }

        final long startMs = SystemClock.elapsedRealtime();
        final AtomicBoolean completed = new AtomicBoolean(false);
        Bitmap safeBmpRef = null;
        boolean ownCopyRef = recycleBitmap;
        try {
            // Ensure software ARGB_8888 bitmap for safe ML Kit input across all OEM hardware buffers
            if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                safeBmpRef = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                ownCopyRef = true;
                if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            } else {
                safeBmpRef = bitmap;
                ownCopyRef = recycleBitmap;
            }
            if (safeBmpRef == null) {
                BUSY.set(false);
                callback.onResult(Collections.<String>emptyList(), 0L, "HARDWARE位图转换失败");
                return;
            }

            final Bitmap baseBmp = safeBmpRef;
            final boolean ownBase = ownCopyRef;
            // Crop status bar (top 4.5%) and gesture nav bar (bottom 4%) on full-screen captures
            // to eliminate clock/battery/network-speed ("24.0 KB/s") OCR noise.
            final Bitmap ocrBmp;
            final boolean ownOcrBmp;
            if (baseBmp.getHeight() >= 800 && baseBmp.getWidth() >= 400) {
                int topCrop = Math.round(baseBmp.getHeight() * 0.045f);
                int bottomCrop = Math.round(baseBmp.getHeight() * 0.04f);
                int cropH = Math.max(100, baseBmp.getHeight() - topCrop - bottomCrop);
                ocrBmp = Bitmap.createBitmap(baseBmp, 0, topCrop, baseBmp.getWidth(), cropH);
                ownOcrBmp = true;
                if (ownBase && !baseBmp.isRecycled()) baseBmp.recycle();
            } else {
                ocrBmp = baseBmp;
                ownOcrBmp = ownBase;
            }
            safeBmpRef = ocrBmp;
            ownCopyRef = ownOcrBmp;

            final Bitmap safeBmp = ocrBmp;
            final boolean ownCopy = ownOcrBmp;
            InputImage image = InputImage.fromBitmap(safeBmp, 0);
            recognizer.process(image)
                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                        @Override
                        public void onSuccess(Text result) {
                            if (!completed.compareAndSet(false, true)) return;
                            try {
                                List<String> lines = groupByBaseline(result);
                                Rect amountBox = findSuspiciousAmountBox(result);
                                if (amountBox != null && safeBmp.getWidth() >= 400 && safeBmp.getHeight() >= 600) {
                                    // Second-pass zoomed high-contrast ROI re-read for large WeChat/Alipay amount digits
                                    final Bitmap roiBmp = buildEnhancedRoi(safeBmp, amountBox);
                                    if (roiBmp != null) {
                                        final List<String> baseLines = lines;
                                        final AtomicBoolean roiDone = new AtomicBoolean(false);
                                        final Runnable finishRoi = new Runnable() {
                                            @Override
                                            public void run() {
                                                if (!roiBmp.isRecycled()) roiBmp.recycle();
                                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                                                BUSY.set(false);
                                            }
                                        };
                                        try {
                                            recognizer.process(InputImage.fromBitmap(roiBmp, 0))
                                                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                                                        @Override
                                                        public void onSuccess(Text roiText) {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            List<String> merged;
                                                            try {
                                                                merged = mergeRoiAmount(baseLines, groupByBaseline(roiText));
                                                            } catch (Throwable ignored) {
                                                                merged = baseLines;
                                                            } finally {
                                                                finishRoi.run();
                                                            }
                                                            callback.onResult(merged, elapsed, null);
                                                        }
                                                    })
                                                    .addOnFailureListener(new OnFailureListener() {
                                                        @Override
                                                        public void onFailure(Exception e) {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            finishRoi.run();
                                                            callback.onResult(baseLines, elapsed, null);
                                                        }
                                                    })
                                                    .addOnCanceledListener(new OnCanceledListener() {
                                                        @Override
                                                        public void onCanceled() {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            finishRoi.run();
                                                            callback.onResult(baseLines, elapsed, null);
                                                        }
                                                    });
                                            return;
                                        } catch (Throwable ignored) {
                                            if (roiDone.compareAndSet(false, true)) {
                                                long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                finishRoi.run();
                                                callback.onResult(baseLines, elapsed, null);
                                                return;
                                            }
                                        }
                                    }
                                }
                                long elapsed = SystemClock.elapsedRealtime() - startMs;
                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                                BUSY.set(false);
                                callback.onResult(lines, elapsed, null);
                            } catch (Throwable t) {
                                long elapsed = SystemClock.elapsedRealtime() - startMs;
                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                                BUSY.set(false);
                                callback.onResult(Collections.<String>emptyList(), elapsed,
                                        t.getClass().getSimpleName() + ": " + t.getMessage());
                            }
                        }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override
                        public void onFailure(Exception e) {
                            if (!completed.compareAndSet(false, true)) return;
                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                            try {
                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                            } finally {
                                BUSY.set(false);
                            }
                            callback.onResult(Collections.<String>emptyList(), elapsed, e.getMessage());
                        }
                    })
                    .addOnCanceledListener(new OnCanceledListener() {
                        @Override
                        public void onCanceled() {
                            if (!completed.compareAndSet(false, true)) return;
                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                            try {
                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                            } finally {
                                BUSY.set(false);
                            }
                            callback.onResult(Collections.<String>emptyList(), elapsed, "OCR任务已取消");
                        }
                    });
        } catch (Throwable t) {
            if (completed.compareAndSet(false, true)) {
                try {
                    if (ownCopyRef && safeBmpRef != null && !safeBmpRef.isRecycled()) safeBmpRef.recycle();
                    if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
                } finally {
                    BUSY.set(false);
                }
                callback.onResult(Collections.<String>emptyList(),
                        SystemClock.elapsedRealtime() - startMs,
                        t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }
    }

    /**
     * FlowLedger ScreenshotImport.kt baseline grouping:
     * Rejoins columns split horizontally by OCR (e.g. "付款金额" + "¥18.50" or "¥" + "23.50")
     * without merging adjacent rows.
     */
    private static List<String> groupByBaseline(Text result) {
        List<String> out = new ArrayList<String>();
        if (result == null) return out;

        List<Text.Line> all = new ArrayList<Text.Line>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getText() != null && !line.getText().trim().isEmpty()) {
                    all.add(line);
                }
            }
        }
        Collections.sort(all, new Comparator<Text.Line>() {
            @Override
            public int compare(Text.Line a, Text.Line b) {
                Rect ra = a.getBoundingBox();
                Rect rb = b.getBoundingBox();
                int ya = ra == null ? 0 : ra.centerY();
                int yb = rb == null ? 0 : rb.centerY();
                return Integer.compare(ya, yb);
            }
        });

        List<Text.Line> group = new ArrayList<Text.Line>();
        for (Text.Line line : all) {
            Rect first = group.isEmpty() ? null : group.get(0).getBoundingBox();
            Rect next = line.getBoundingBox();
            boolean sameRow = first != null && next != null
                    && Math.abs(first.centerY() - next.centerY())
                    <= Math.min(first.height(), next.height()) * 0.55f;
            if (!group.isEmpty() && !sameRow) {
                flushGroup(group, out);
            }
            group.add(line);
        }
        flushGroup(group, out);
        return out;
    }

    private static void flushGroup(List<Text.Line> group, List<String> out) {
        if (group.isEmpty()) return;
        Collections.sort(group, new Comparator<Text.Line>() {
            @Override
            public int compare(Text.Line a, Text.Line b) {
                Rect ra = a.getBoundingBox();
                Rect rb = b.getBoundingBox();
                int xa = ra == null ? 0 : ra.left;
                int xb = rb == null ? 0 : rb.left;
                return Integer.compare(xa, xb);
            }
        });
        StringBuilder sb = new StringBuilder();
        for (Text.Line l : group) {
            String t = l.getText().trim();
            if (!t.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(t);
            }
        }
        if (sb.length() > 0) out.add(sb.toString());
        group.clear();
    }

    /**
     * Finds the bounding box of the most prominent amount line (large font or currency glyph)
     * when it looks likely to benefit from a zoomed high-contrast second OCR pass.
     */
    private static Rect findSuspiciousAmountBox(Text result) {
        if (result == null) return null;
        Rect best = null;
        int bestHeight = 0;
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String t = line.getText() == null ? "" : line.getText().trim();
                Rect r = line.getBoundingBox();
                if (r == null || r.width() <= 0 || r.height() <= 0) continue;
                boolean looksAmount = t.matches(".*(?:[¥￥Y羊夫]|^[+-−－]?\\d{1,6}[.,]?\\d{0,2}$).*")
                        && t.matches(".*\\d.*") && t.length() <= 18;
                boolean largeFont = r.height() >= 52;
                boolean suspect = t.contains("Y") || t.contains("O") || t.contains("l")
                        || t.contains(",") || !t.contains(".");
                if (looksAmount && (largeFont || suspect) && r.height() > bestHeight) {
                    bestHeight = r.height();
                    best = new Rect(r);
                }
            }
        }
        return best;
    }

    private static Bitmap buildEnhancedRoi(Bitmap src, Rect box) {
        try {
            int padX = Math.max(24, box.width() / 5);
            int padY = Math.max(18, box.height() / 2);
            int left = Math.max(0, box.left - padX);
            int top = Math.max(0, box.top - padY);
            int right = Math.min(src.getWidth(), box.right + padX);
            int bottom = Math.min(src.getHeight(), box.bottom + padY);
            int w = right - left;
            int h = bottom - top;
            if (w < 16 || h < 12) return null;

            // Upscale 2x with white margin & mild contrast boost for crisp decimal point recognition
            int scale = 2;
            int margin = 24;
            Bitmap out = Bitmap.createBitmap(w * scale + margin * 2, h * scale + margin * 2, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(Color.WHITE);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            ColorMatrix cm = new ColorMatrix(new float[]{
                    1.25f, 0, 0, 0, -25,
                    0, 1.25f, 0, 0, -25,
                    0, 0, 1.25f, 0, -25,
                    0, 0, 0, 1, 0
            });
            p.setColorFilter(new ColorMatrixColorFilter(cm));
            c.drawBitmap(src, new Rect(left, top, right, bottom),
                    new Rect(margin, margin, margin + w * scale, margin + h * scale), p);
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<String> mergeRoiAmount(List<String> baseLines, List<String> roiLines) {
        if (roiLines == null || roiLines.isEmpty()) return baseLines;
        String cleanAmount = null;
        for (String l : roiLines) {
            String t = l.trim();
            if (t.matches(".*[¥￥+-−－]?\\s*\\d+(?:,\\d{3})*\\.\\d{2}.*")) {
                cleanAmount = t;
                break;
            }
        }
        if (cleanAmount == null) return baseLines;
        List<String> out = new ArrayList<String>(baseLines.size() + 1);
        out.addAll(baseLines);
        // Place verified decimal amount right near top so proximity & decimal bonus win cleanly
        out.add(Math.min(1, out.size()), "实付 " + cleanAmount);
        return out;
    }
}

