package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;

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
        try {
            // Ensure software ARGB_8888 bitmap for safe ML Kit input across all OEM hardware buffers
            final Bitmap safeBmp;
            final boolean ownCopy;
            if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                safeBmp = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                ownCopy = true;
                if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            } else {
                safeBmp = bitmap;
                ownCopy = recycleBitmap;
            }
            if (safeBmp == null) {
                BUSY.set(false);
                callback.onResult(Collections.<String>emptyList(), 0L, "HARDWARE位图转换失败");
                return;
            }

            InputImage image = InputImage.fromBitmap(safeBmp, 0);
            recognizer.process(image)
                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                        @Override
                        public void onSuccess(Text result) {
                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                            List<String> lines = groupByBaseline(result);
                            if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                            BUSY.set(false);
                            callback.onResult(lines, elapsed, null);
                        }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override
                        public void onFailure(Exception e) {
                            long elapsed = SystemClock.elapsedRealtime() - startMs;
                            if (ownCopy && !safeBmp.isRecycled()) safeBmp.recycle();
                            BUSY.set(false);
                            callback.onResult(Collections.<String>emptyList(), elapsed, e.getMessage());
                        }
                    });
        } catch (Throwable t) {
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            BUSY.set(false);
            callback.onResult(Collections.<String>emptyList(),
                    SystemClock.elapsedRealtime() - startMs,
                    t.getClass().getSimpleName() + ": " + t.getMessage());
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
}

