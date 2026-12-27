package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.google.android.gms.tasks.OnCanceledListener;
import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bundled 100%-offline Google ML Kit Chinese OCR engine wrapper.
 * Uses libmlkit_google_ocr_pipeline.so + assets/mlkit-google-ocr-models/ (no GMS required).
 */
public final class AutobkOcrEngine {
    public interface Callback {
        void onResult(List<String> lines, long elapsedMs, String error);
    }

    private static volatile TextRecognizer recognizer;
    private static volatile String initError;
    static final String BUSY_ERROR = "OCR正在处理中";
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static final long ROI_TIMEOUT_MS = 4000L;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Pattern STRICT_CURRENCY_LINE = Pattern.compile(
            "(?:[¥￥羊夫]|(?<![A-Za-z])Y)\\s*[\\dOlIS.,\\s]{1,12}|^[+−－\\-]?\\s*\\d{1,6}(?:,\\d{3})*[.,]\\d{1,2}$");
    private static final Pattern ROI_PURE_AMOUNT = Pattern.compile(
            "([+−－\\-]?)\\s*([¥￥]?)\\s*(\\d+(?:,\\d{3})*\\.\\d{2})(?!\\d)");
    private static final Pattern ROI_CONFLICT_CUE = Pattern.compile(
            "(原价|优惠|立减|满减|抵扣|余额|可用|额度|退款|总计|手续费|汇率)");
    private static final Pattern WAITING_UNANCHORED = Pattern.compile(
            "(?:红包[金全][额額颜]|等[待侍传]对方[领領]取).*\\d|\\d.*等[待侍传]对方[领領]取");

    private static final class AmountCandidate {
        final Rect box;
        final String rawText;
        AmountCandidate(Rect box, String rawText) {
            this.box = box;
            this.rawText = rawText;
        }
    }

    private AutobkOcrEngine() {}

    public static synchronized boolean ensureInitialized(Context context) {
        if (recognizer != null) return true;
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

    private static final AtomicBoolean warmed = new AtomicBoolean();

    // Run once on the service worker after opt-in. No screen content, no BUSY slot.
    static void warmUp(Context context) {
        if (warmed.get() || !ensureInitialized(context) || !warmed.compareAndSet(false, true)) return;
        Bitmap blank = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        blank.eraseColor(Color.WHITE);
        try {
            recognizer.process(InputImage.fromBitmap(blank, 0)).addOnCompleteListener(task -> {
                blank.recycle();
                if (!task.isSuccessful()) warmed.set(false);
            });
        } catch (RuntimeException failure) {
            blank.recycle();
            warmed.set(false);
        }
    }

    /**
     * Runs bundled Chinese OCR asynchronously.
     * Always calls callback exactly once. Does NOT recycle caller's bitmap if caller still needs it
     * unless recycleBitmap is true.
     */
    public static void recognize(Context context, final Bitmap bitmap, final boolean recycleBitmap, final Callback callback) {
        recognize(context, bitmap, recycleBitmap, false, callback);
    }

    /** Takes ownership of a live packet frame. Keep the footer for refund and group guards. */
    public static void recognizePacket(Context context, Bitmap bitmap, Callback callback) {
        recognize(context, bitmap, true, true, callback);
    }

    private static void recognize(Context context, final Bitmap bitmap, final boolean recycleBitmap,
                                  final boolean packet, final Callback callback) {
        if (bitmap == null || bitmap.isRecycled()) {
            callback.onResult(Collections.<String>emptyList(), 0L, "位图为空");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            callback.onResult(Collections.<String>emptyList(), 0L, BUSY_ERROR);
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
                if (packet && baseBmp.getWidth() < 900 && cropH < 3 * baseBmp.getWidth()) {
                    // Preserve thin leading digits in the gray status line on low-resolution devices.
                    int height = Math.round(cropH * 1080f / baseBmp.getWidth());
                    ocrBmp = Bitmap.createBitmap(1080, height, Bitmap.Config.ARGB_8888);
                    new Canvas(ocrBmp).drawBitmap(baseBmp, new Rect(0, topCrop, baseBmp.getWidth(), topCrop + cropH),
                            new Rect(0, 0, 1080, height), new Paint(Paint.FILTER_BITMAP_FLAG));
                } else {
                    ocrBmp = Bitmap.createBitmap(baseBmp, 0, topCrop, baseBmp.getWidth(), cropH);
                }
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
                            List<String> linesToReturn = null;
                            String errorToReturn = null;
                            boolean roiHandedOff = false;
                            try {
                                List<String> lines = groupByBaseline(result);
                                // The packet parser needs the original amount and its context. Avoid
                                // the generic second OCR pass just because the amount uses a large font.
                                final AmountCandidate candidate = packet ? packetAmountBox(result) : findSuspiciousAmountBox(result);
                                boolean waiting = packet && candidate != null
                                        && RuleEngine.WAITING_ROW.matcher(candidate.rawText.replaceAll("\\s+", "")).matches();
                                boolean hasWaiting = packet && (waiting || hasWaitingRow(result, lines));
                                final List<String> fallback = hasWaiting
                                        ? redactWaitingAmount(lines, candidate == null ? null : candidate.rawText) : lines;
                                if (candidate != null && safeBmp.getWidth() >= 400 && safeBmp.getHeight() >= 600) {
                                    // Second-pass zoomed high-contrast ROI re-read for large/glitched WeChat/Alipay amount digits
                                    final Bitmap roiBmp = waiting ? waitingViews(safeBmp, candidate.box)
                                            : packet ? packetSummary(safeBmp, candidate.box)
                                            : buildEnhancedRoi(safeBmp, candidate.box);
                                    if (roiBmp != null) {
                                        roiHandedOff = true;
                                        final List<String> baseLines = lines;
                                        final AtomicBoolean roiDone = new AtomicBoolean(false);
                                        final AtomicBoolean roiResourcesReleased = new AtomicBoolean(false);
                                        final Runnable[] timeoutRef = new Runnable[1];
                                        final Runnable releaseRoiResources = new Runnable() {
                                            @Override
                                            public void run() {
                                                if (!roiResourcesReleased.compareAndSet(false, true)) return;
                                                if (timeoutRef[0] != null) MAIN_HANDLER.removeCallbacks(timeoutRef[0]);
                                                if (!roiBmp.isRecycled()) roiBmp.recycle();
                                                if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                                                BUSY.set(false);
                                            }
                                        };
                                        // Timeout ONLY returns fallback baseLines to caller without recycling bitmaps
                                        // while ML Kit may still read them; actual recycle & BUSY release happen in OnCompleteListener.
                                        timeoutRef[0] = new Runnable() {
                                            @Override
                                            public void run() {
                                                if (!roiDone.compareAndSet(false, true)) return;
                                                long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                callback.onResult(fallback, elapsed, null);
                                            }
                                        };
                                        try {
                                            MAIN_HANDLER.postDelayed(timeoutRef[0], ROI_TIMEOUT_MS);
                                            recognizer.process(InputImage.fromBitmap(roiBmp, 0))
                                                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                                                        @Override
                                                        public void onSuccess(Text roiText) {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            List<String> merged;
                                                            try {
                                                                List<String> reread = groupByBaseline(roiText);
                                                                if (waiting) {
                                                                    List<String> verified = RuleEngine.verifyWaiting(baseLines, candidate.rawText, reread);
                                                                    merged = verified.isEmpty() ? fallback : verified;
                                                                } else if (packet) {
                                                                    merged = RuleEngine.restorePacketPoint(baseLines, candidate.rawText, reread);
                                                                } else {
                                                                    merged = mergeRoiAmount(baseLines, candidate.rawText, reread);
                                                                }
                                                            } catch (Throwable ignored) {
                                                                merged = fallback;
                                                            }
                                                            releaseRoiResources.run();
                                                            callback.onResult(merged, elapsed, null);
                                                        }
                                                    })
                                                    .addOnFailureListener(new OnFailureListener() {
                                                        @Override
                                                        public void onFailure(Exception e) {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            releaseRoiResources.run();
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            callback.onResult(fallback, elapsed, null);
                                                        }
                                                    })
                                                    .addOnCanceledListener(new OnCanceledListener() {
                                                        @Override
                                                        public void onCanceled() {
                                                            if (!roiDone.compareAndSet(false, true)) return;
                                                            releaseRoiResources.run();
                                                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                            callback.onResult(fallback, elapsed, null);
                                                        }
                                                    })
                                                    .addOnCompleteListener(new OnCompleteListener<Text>() {
                                                        @Override
                                                        public void onComplete(Task<Text> task) {
                                                            releaseRoiResources.run();
                                                        }
                                                    });
                                            return;
                                        } catch (Throwable ignored) {
                                            releaseRoiResources.run();
                                            if (roiDone.compareAndSet(false, true)) {
                                                long elapsed = SystemClock.elapsedRealtime() - startMs;
                                                callback.onResult(fallback, elapsed, null);
                                            }
                                            return;
                                        }
                                    }
                                }
                                linesToReturn = fallback;
                            } catch (Throwable t) {
                                linesToReturn = Collections.emptyList();
                                errorToReturn = t.getClass().getSimpleName() + ": " + t.getMessage();
                            } finally {
                                if (!roiHandedOff) {
                                    if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                                    BUSY.set(false);
                                }
                            }
                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                            callback.onResult(linesToReturn, elapsed, errorToReturn);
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
     * Finds the bounding box of the most prominent amount line (large font or currency glyph
     * with OCR glitch characters) so a zoomed high-contrast second OCR pass can re-read it cleanly.
     */
    private static AmountCandidate findSuspiciousAmountBox(Text result) {
        if (result == null) return null;
        AmountCandidate best = null;
        int bestHeight = 0;
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String t = line.getText() == null ? "" : line.getText().trim();
                Rect r = line.getBoundingBox();
                if (r == null || r.width() <= 0 || r.height() <= 0) continue;
                if (t.length() > 18 || !t.matches(".*\\d.*")) continue;
                // Exclude obvious dates, timestamps, version strings, and non-amount labels
                if (t.contains(":") || t.contains("/") || t.matches(".*20\\d\\d.*")
                        || ROI_CONFLICT_CUE.matcher(t).find()) {
                    continue;
                }
                if (!STRICT_CURRENCY_LINE.matcher(t).find()) continue;
                boolean largeFont = r.height() >= 52;
                boolean hasGlitch = t.matches(".*(?:(?<![A-Za-z])Y|[羊夫OlIS]|,\\d{2}$).*");
                if ((largeFont || hasGlitch) && r.height() > bestHeight) {
                    bestHeight = r.height();
                    best = new AmountCandidate(new Rect(r), t);
                }
            }
        }
        return best;
    }

    private static AmountCandidate packetAmountBox(Text result) {
        AmountCandidate found = null;
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String text = line.getText().trim();
                String compact = text.replaceAll("\\s+", "");
                if (!RuleEngine.MISSING_PACKET_POINT.matcher(compact).matches()
                        && !RuleEngine.WAITING_ROW.matcher(compact).matches()) continue;
                Rect box = line.getBoundingBox();
                if (found != null || box == null || box.isEmpty()) return null;
                found = new AmountCandidate(new Rect(box), text);
            }
        }
        return found;
    }

    private static boolean hasWaitingRow(Text result, List<String> lines) {
        if (result != null) {
            for (Text.TextBlock block : result.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String compact = line.getText().replaceAll("\\s+", "");
                    if (RuleEngine.WAITING_ROW.matcher(compact).matches()
                            || WAITING_UNANCHORED.matcher(compact).find()) return true;
                }
            }
        }
        if (lines != null) {
            for (String line : lines) {
                if (line == null) continue;
                String compact = line.replaceAll("\\s+", "");
                if (RuleEngine.WAITING_ROW.matcher(compact).matches()
                        || WAITING_UNANCHORED.matcher(compact).find()) return true;
            }
        }
        return false;
    }

    // Preserve sensitive-screen and packet cues when waiting-amount verification fails,
    // while removing the unverified digits so no unverified candidate can be parsed.
    private static List<String> redactWaitingAmount(List<String> baseLines, String rawTarget) {
        if (baseLines == null || baseLines.isEmpty()) return Collections.emptyList();
        String rawCompact = rawTarget == null ? "" : rawTarget.replaceAll("\\s+", "");
        List<String> out = new ArrayList<>(baseLines.size());
        for (String line : baseLines) {
            if (line == null) continue;
            String compact = line.replaceAll("\\s+", "");
            if (line.equals(rawTarget)
                    || (!rawCompact.isEmpty() && compact.contains(rawCompact))
                    || RuleEngine.WAITING_ROW.matcher(compact).matches()
                    || WAITING_UNANCHORED.matcher(compact).find()) {
                out.add("红包金额待复核");
            } else {
                out.add(line);
            }
        }
        return out;
    }

    // A single inference covers four sizes of the same waiting status. Keep all
    // views in memory and discard the tile as soon as the task completes.
    private static Bitmap waitingViews(Bitmap src, Rect box) {
        if (box.width() < 6 * box.height()) return null;
        Bitmap zoom = buildEnhancedRoi(src, box);
        if (zoom == null || zoom.getWidth() <= 0 || zoom.getHeight() <= 0) return null;
        try {
            int[] widths = {760, 960, 1160, 1280};
            int[] heights = new int[widths.length];
            int gap = 28;
            int totalH = 0;
            for (int i = 0; i < widths.length; i++) {
                heights[i] = Math.max(16, zoom.getHeight() * widths[i] / zoom.getWidth());
                totalH += heights[i] + (i > 0 ? gap : 0);
            }
            if (totalH > 1600) return null;
            Bitmap tile = Bitmap.createBitmap(1280, totalH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tile);
            canvas.drawColor(Color.WHITE);
            Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
            int y = 0;
            for (int i = 0; i < widths.length; i++) {
                canvas.drawBitmap(zoom, null, new Rect(0, y, widths[i], y + heights[i]), filter);
                y += heights[i] + gap;
            }
            return tile;
        } finally {
            zoom.recycle();
        }
    }

    // Normalize the size of the single pale summary line. At the generic 2x zoom
    // some devices still miss the point, even when they read both rows' digits correctly.
    private static Bitmap packetSummary(Bitmap src, Rect box) {
        if (box.width() < box.height() * 2) return null;
        Bitmap zoom = buildEnhancedRoi(src, box);
        if (zoom == null || zoom.getWidth() == 640) return zoom;
        int height = Math.max(32, 640 * zoom.getHeight() / zoom.getWidth());
        try {
            return Bitmap.createScaledBitmap(zoom, 640, height, true);
        } finally {
            zoom.recycle();
        }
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

    /**
     * Replaces the original suspicious amount token in-place without fabricating any synthetic
     * label ("实付") and aborts safely if the ROI captures conflicting lines (discount/balance/refund).
     */
    private static List<String> mergeRoiAmount(List<String> baseLines, String rawTarget, List<String> roiLines) {
        if (baseLines == null || baseLines.isEmpty() || roiLines == null || roiLines.isEmpty()) {
            return baseLines;
        }
        if (roiLines.size() > 2) return baseLines;
        String extractedToken = null;
        int matchCount = 0;
        for (String l : roiLines) {
            String t = l == null ? "" : l.trim();
            if (t.isEmpty()) continue;
            if (ROI_CONFLICT_CUE.matcher(t).find()) return baseLines;
            Matcher m = ROI_PURE_AMOUNT.matcher(t);
            while (m.find()) {
                matchCount++;
                if (matchCount > 1) return baseLines; // Ambiguous multiple amounts in ROI -> abort
                String sign = m.group(1) == null ? "" : m.group(1);
                String cur = m.group(2) == null ? "" : m.group(2);
                String num = m.group(3);
                // Preserve sign from rawTarget if ROI dropped leading sign
                if (sign.isEmpty() && rawTarget != null && rawTarget.matches("^[+−－\\-].*")) {
                    sign = rawTarget.substring(0, 1);
                }
                if (cur.isEmpty() && rawTarget != null && rawTarget.matches(".*[¥￥Y羊夫].*")) {
                    cur = "¥";
                }
                extractedToken = sign + cur + num;
            }
        }
        if (extractedToken == null || rawTarget == null || rawTarget.isEmpty()) return baseLines;

        // Match a unique numeric span, retaining its label and surrounding text.
        Matcher token = Pattern.compile("[+−－\\-]?[¥￥Y羊夫]?\\s*[0-9OoIlS][0-9OoIlS,.]*").matcher(rawTarget);
        if (!token.find()) return baseLines;
        int start = token.start(), end = token.end();
        if (token.find()) return baseLines;
        int found = -1, offset = -1;
        for (int i = 0; i < baseLines.size(); i++) {
            String line = baseLines.get(i);
            if (line == null) continue;
            int pos = line.indexOf(rawTarget);
            if (pos < 0) continue;
            if (found >= 0 || line.lastIndexOf(rawTarget) != pos) return baseLines;
            found = i;
            offset = pos;
        }
        if (found < 0) return baseLines;
        List<String> out = new ArrayList<>(baseLines);
        String original = out.get(found);
        out.set(found, original.substring(0, offset + start) + extractedToken + original.substring(offset + end));
        return out;
    }
}

