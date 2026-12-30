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

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Bundled 100%-offline PaddleOCR PP-OCRv5 mobile OCR engine facade.
 * Uses ONNX Runtime Mobile (XNNPACK / ARM NEON) with 2D coordinate baseline grouping
 * and confidence-gated single-box micro-rereads. Zero GMS or network dependency.
 */
public final class AutobkOcrEngine {
    public interface Callback {
        void onResult(List<String> lines, long elapsedMs, String error);
    }

    static final String BUSY_ERROR = "OCR正在处理中";
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static final AtomicBoolean WARMED = new AtomicBoolean(false);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shipiao-ppocrv5");
        t.setDaemon(true);
        return t;
    });

    private static final int DET_SIDE_PACKET = 736;
    private static final int DET_SIDE_GENERAL = 960;
    private static final int DET_SIDE_TALL = 1280;
    private static final float MICRO_REREAD_MIN_CHAR_SCORE = 0.88f;
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");
    private static final Pattern NUMBER_SPAN = Pattern.compile("\\d+(?:[.,]\\d+)*");
    private static final Pattern COMMA_CENTS_ONLY = Pattern.compile("^\\D*\\d+,\\d{2}\\D*$");
    private static final Pattern ROI_CONFLICT_CUE = Pattern.compile(
            "(原价|优惠|立减|满减|抵扣|余额|可用|额度|退款|总计|手续费|汇率)");
    private static final Pattern WAITING_UNANCHORED = Pattern.compile(
            "(?:红包[金全][额額颜]|等[待侍传]对方[领領]取).*\\d|\\d.*等[待侍传]对方[领領]取");

    private AutobkOcrEngine() {}

    static boolean isBusy() { return BUSY.get(); }

    public static boolean ensureInitialized(Context context) {
        return PpOcrV5Engine.getInstance(context) != null;
    }

    public static String getInitError() {
        return PpOcrV5Engine.getInitError();
    }

    public static boolean isAvailable(Context context) {
        return ensureInitialized(context);
    }

    /** Warms up DET + REC ONNX sessions once on the background worker (no screen data, no BUSY slot). */
    static void warmUp(Context context) {
        if (WARMED.get() || !WARMED.compareAndSet(false, true)) return;
        final Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            try {
                PpOcrV5Engine engine = PpOcrV5Engine.getInstance(app);
                if (engine != null) {
                    engine.warmUp();
                } else {
                    WARMED.set(false);
                }
            } catch (Throwable ignored) {
                WARMED.set(false);
            }
        });
    }

    /**
     * Runs bundled PP-OCRv5 Chinese OCR asynchronously.
     * Always calls callback exactly once and releases BUSY before invoking callback.
     */
    public static void recognize(Context context, final Bitmap bitmap, final boolean recycleBitmap, final Callback callback) {
        recognize(context, bitmap, recycleBitmap, Mode.GENERAL, null, callback);
    }

    /** Takes ownership of a live packet frame. Keep the footer for refund and group guards. */
    public static void recognizePacket(Context context, Bitmap bitmap, Callback callback) {
        recognize(context, bitmap, true, Mode.PACKET, null, callback);
    }

    static final String WALLET_NOT_READY = "wallet_layout";
    static final String WALLET_HINT = "wallet_hint";
    static final String WALLET_LOADING = "wallet_loading";
    static final String WALLET_LIST = "wallet_list";
    static final String WALLET_UNCHANGED = "wallet_unchanged";
    static final String PAY_NOT_READY = "pay_layout";
    static final String PAY_LOADING = "pay_loading";
    private static final Pattern WALLET_AMOUNT_PATTERN = Pattern.compile(
            "^[+＋−－–—-]\\s*[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3}){1,2}|\\d{1,8})[.．]\\d{2}$");
    private static final Pattern PAY_AMOUNT_PATTERN = Pattern.compile(
            "^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3}){1,2}|\\d{1,8})[.．]\\d{2}$");

    /** Always check the current frame's geometry before allowing expensive detection. */
    static void recognizeWallet(Context context, Bitmap bitmap, boolean allowFallback,
                                WalletLabels labels, Callback callback) {
        recognize(context, bitmap, true, allowFallback ? Mode.WALLET_FALLBACK : Mode.WALLET, labels, callback);
    }

    /** Guarded OCR for front-loaded payment-completion screens.
     *  WeChat runs a 5ms 360px geometric pre-filter first so Wallet/Mall/Password frames cost 0 OCR. */
    static void recognizePaySuccess(Context context, Bitmap bitmap, boolean wechat, Callback callback) {
        recognize(context, bitmap, true, wechat ? Mode.PAY_SUCCESS_WECHAT : Mode.PAY_SUCCESS_ALIPAY, null, callback);
    }

    private enum Mode { GENERAL, PACKET, WALLET, WALLET_FALLBACK, PAY_SUCCESS_WECHAT, PAY_SUCCESS_ALIPAY }

    private static void recognize(Context context, final Bitmap bitmap, final boolean recycleBitmap,
                                  final Mode mode, final WalletLabels labels, final Callback callback) {
        boolean packet = mode == Mode.PACKET;
        if (context == null || bitmap == null || bitmap.isRecycled()) {
            if (recycleBitmap && bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            callback.onResult(Collections.emptyList(), 0L, context == null ? "上下文为空" : "位图为空");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            callback.onResult(Collections.emptyList(), 0L, BUSY_ERROR);
            return;
        }

        final Context app = context.getApplicationContext();
        final long startMs = SystemClock.elapsedRealtime();

        try {
            WORKER.execute(() -> {
            Bitmap safeBmp = null;
            boolean ownSafe = recycleBitmap;
            Bitmap ocrBmp = null;
            boolean ownOcr = false;
            List<String> lines = Collections.emptyList();
            String error = null;
            try {
                PpOcrV5Engine engine = PpOcrV5Engine.getInstance(app);
                if (engine == null) {
                    error = "OCR初始化失败: " + PpOcrV5Engine.getInitError();
                    return;
                }

                if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                    safeBmp = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                    ownSafe = true;
                    if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
                } else {
                    safeBmp = bitmap;
                    ownSafe = recycleBitmap;
                }
                if (safeBmp == null || safeBmp.isRecycled()) {
                    error = "位图转换失败";
                    return;
                }

                if (mode == Mode.PAY_SUCCESS_WECHAT) {
                    WechatPaySuccessLayout layout = WechatPaySuccessLayout.locate(safeBmp);
                    if (layout.loading) {
                        error = PAY_LOADING;
                        return;
                    }
                    if (!layout.matched || layout.regions.isEmpty()) {
                        error = PAY_NOT_READY;
                        return;
                    }
                    List<PpOcrV5Engine.OcrBox> fields = engine.recognizeRegions(safeBmp, layout.regions);
                    for (int fi = 0; fi < fields.size(); fi++) {
                        PpOcrV5Engine.OcrBox field = fields.get(fi);
                        if (layout.amount == null || !layout.amount.equals(field.box)) continue;
                        String trimmed = field.text.trim();
                        boolean matched = PAY_AMOUNT_PATTERN.matcher(trimmed).matches();
                        if (!matched || field.minCharScore < MICRO_REREAD_MIN_CHAR_SCORE) {
                            PpOcrV5Engine.OcrBox reread = microRereadBox(engine, safeBmp, layout.amount, 10, 5, 1.25f);
                            if (reread != null && PAY_AMOUNT_PATTERN.matcher(reread.text.trim()).matches()
                                    && reread.score >= 0.85f && reread.minCharScore >= 0.72f
                                    && (!matched || (isSafeNumericReplacement(field.text, reread.text)
                                            && reread.minCharScore > field.minCharScore + 0.03f))) {
                                fields.set(fi, reread);
                            }
                        }
                        break;
                    }
                    fields = refineLowConfidenceBoxes(engine, safeBmp, fields, false);
                    lines = groupByBaseline(fields);
                    return;
                }

                if (mode == Mode.WALLET || mode == Mode.WALLET_FALLBACK) {
                    WechatBillLayout layout = WechatBillLayout.locate(safeBmp);
                    if (layout.list || layout.loading || (layout.amount == null && mode == Mode.WALLET)) {
                        error = layout.list ? WALLET_LIST
                                : layout.loading ? WALLET_LOADING
                                : layout.receiptHint ? WALLET_HINT : WALLET_NOT_READY;
                        return;
                    }
                    labels.current = null;
                    if (layout.amount != null && labels.unchanged(safeBmp, layout)) {
                        error = WALLET_UNCHANGED;
                        return;
                    }
                    List<PpOcrV5Engine.OcrBox> fields = layout.amount == null ? Collections.emptyList()
                            : labels.read(engine, safeBmp, layout);
                    boolean validHero = false;
                    for (int fi = 0; fi < fields.size(); fi++) {
                        PpOcrV5Engine.OcrBox field = fields.get(fi);
                        if (!layout.amount.equals(field.box)) continue;
                        String trimmed = field.text.trim();
                        boolean matched = WALLET_AMOUNT_PATTERN.matcher(trimmed).matches();
                        if (!matched || field.minCharScore < MICRO_REREAD_MIN_CHAR_SCORE) {
                            PpOcrV5Engine.OcrBox reread = microRereadBox(engine, safeBmp, layout.amount, 10, 5, 1.25f);
                            if (reread != null && WALLET_AMOUNT_PATTERN.matcher(reread.text.trim()).matches()
                                    && reread.score >= 0.85f && reread.minCharScore >= 0.72f
                                    && (!matched || (isSafeNumericReplacement(field.text, reread.text)
                                            && reread.minCharScore > field.minCharScore + 0.03f))) {
                                field = reread;
                                fields.set(fi, reread);
                                matched = true;
                            }
                        }
                        if (matched && field.score >= .85f && field.minCharScore >= .65f) {
                            validHero = true;
                        }
                        break;
                    }
                    if (validHero) {
                        fields = refineLowConfidenceBoxes(engine, safeBmp, fields, false);
                        lines = groupByBaseline(fields);
                    }
                    if (mode == Mode.WALLET) return;
                    String text = BillTrigger.compact(lines);
                    if (AutobkAccessibilityService.sensitive(lines) || BillTrigger.blocked(text)
                            || (BillTrigger.evidence(ParsedRecord.PKG_WECHAT, text) && BillTrigger.settled(text))) return;
                    // Reuse this same frame for nonstandard layouts.
                }

                // Crop status bar (top 4.5%) and gesture nav bar (bottom 4%) on full-screen captures
                // to eliminate clock/battery/network-speed noise and reduce DET pixels.
                if (safeBmp.getHeight() >= 800 && safeBmp.getWidth() >= 400) {
                    int topCrop = Math.round(safeBmp.getHeight() * 0.045f);
                    int bottomCrop = Math.round(safeBmp.getHeight() * 0.04f);
                    int cropH = Math.max(100, safeBmp.getHeight() - topCrop - bottomCrop);
                    ocrBmp = Bitmap.createBitmap(safeBmp, 0, topCrop, safeBmp.getWidth(), cropH);
                    ownOcr = true;
                    if (ownSafe && !safeBmp.isRecycled()) safeBmp.recycle();
                    safeBmp = null;
                    ownSafe = false;
                } else {
                    ocrBmp = safeBmp;
                    ownOcr = ownSafe;
                    safeBmp = null;
                    ownSafe = false;
                }

                int maxDetSide;
                if (packet || mode == Mode.PAY_SUCCESS_ALIPAY) {
                    maxDetSide = DET_SIDE_PACKET;
                } else if (ocrBmp.getHeight() > ocrBmp.getWidth() * 2.2f) {
                    maxDetSide = DET_SIDE_TALL;
                } else {
                    maxDetSide = DET_SIDE_GENERAL;
                }

                List<PpOcrV5Engine.OcrBox> boxes = engine.recognize(ocrBmp, maxDetSide);
                boxes = refineLowConfidenceBoxes(engine, ocrBmp, boxes, packet);
                lines = groupByBaseline(boxes);

                // Keep packet waiting-row decimal/conflict guard when confidence is borderline
                if (packet) {
                    lines = verifyPacketRowsIfNeeded(engine, ocrBmp, boxes, lines);
                }
            } catch (Throwable t) {
                lines = Collections.emptyList();
                error = t.getClass().getSimpleName() + ": " + t.getMessage();
            } finally {
                if (ownOcr && ocrBmp != null && !ocrBmp.isRecycled()) ocrBmp.recycle();
                if (ownSafe && safeBmp != null && !safeBmp.isRecycled()) safeBmp.recycle();
                if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
                BUSY.set(false);
                // Initialization and conversion errors also return through this block.
                final long elapsed = SystemClock.elapsedRealtime() - startMs;
                final List<String> finalLines = lines;
                final String finalError = error;
                MAIN_HANDLER.post(() -> callback.onResult(finalLines, elapsed, finalError));
            }
            });
        } catch (Throwable submitError) {
            if (recycleBitmap && !bitmap.isRecycled()) bitmap.recycle();
            BUSY.set(false);
            final long elapsed = SystemClock.elapsedRealtime() - startMs;
            final String errMsg = submitError.getClass().getSimpleName() + ": " + submitError.getMessage();
            MAIN_HANDLER.post(() -> callback.onResult(Collections.emptyList(), elapsed, errMsg));
        }
    }

    /**
     * Confidence-gated micro-reread: only crops & re-reads individual low-confidence numeric boxes
     * (adds ~15ms only when needed; 99% of clean PP-OCRv5 boxes skip this completely).
     */
    private static List<PpOcrV5Engine.OcrBox> refineLowConfidenceBoxes(
            PpOcrV5Engine engine, Bitmap src, List<PpOcrV5Engine.OcrBox> boxes, boolean packet) {
        if (boxes == null || boxes.isEmpty()) return Collections.emptyList();
        List<PpOcrV5Engine.OcrBox> out = new ArrayList<>(boxes.size());
        int refinedCount = 0;
        for (PpOcrV5Engine.OcrBox item : boxes) {
            if (item == null || item.text == null) continue;
            String compact = item.text.replaceAll("\\s+", "");
            // Defer packet-specific missing-point and waiting-row validation strictly to verifyPacketRowsIfNeeded
            if (packet && (RuleEngine.MISSING_PACKET_POINT.matcher(compact).matches()
                    || RuleEngine.WAITING_ROW.matcher(compact).matches()
                    || WAITING_UNANCHORED.matcher(compact).find())) {
                out.add(item);
                continue;
            }
            boolean lowConfDigit = HAS_DIGIT.matcher(compact).find()
                    && item.minCharScore < MICRO_REREAD_MIN_CHAR_SCORE
                    && refinedCount < 3;
            if (!lowConfDigit) {
                out.add(item);
                continue;
            }
            refinedCount++;
            PpOcrV5Engine.OcrBox reread = microRereadBox(engine, src, item.box, 12, 6, 1.0f);
            if (reread != null && isSafeNumericReplacement(item.text, reread.text)
                    && reread.score >= item.score && reread.minCharScore > item.minCharScore + 0.04f) {
                out.add(reread);
            } else {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Prevents CTC micro-rereads from dropping digits/decimals or altering/introducing signs
     * (CTC scores do not penalize omitted characters). Only allows equal-length character
     * corrections within numeric/lookalike characters while preserving exact sign, decimal, and currency.
     */
    private static boolean isSafeNumericReplacement(String original, String replacement) {
        if (original == null || replacement == null) return false;
        String orig = original.trim();
        String repl = replacement.trim();
        if (orig.isEmpty() || repl.isEmpty() || orig.equals(repl)) return false;
        if (ROI_CONFLICT_CUE.matcher(orig).find() || ROI_CONFLICT_CUE.matcher(repl).find()) return false;

        String origCompact = orig.replaceAll("\\s+", "");
        String replCompact = repl.replaceAll("\\s+", "");
        if (origCompact.length() != replCompact.length()) return false;

        // Require single numeric span in both strings so padding cannot pull in adjacent columns
        if (countMatches(NUMBER_SPAN, origCompact) != 1 || countMatches(NUMBER_SPAN, replCompact) != 1) {
            return false;
        }
        // Preserve exact leading sign (never drop existing sign, never introduce a new sign)
        if (!leadingSign(origCompact).equals(leadingSign(replCompact))) return false;
        // Preserve exact decimal point position (or allow comma->dot strictly for XX,XX cents, never thousands)
        int origDot = origCompact.indexOf('.');
        int replDot = replCompact.indexOf('.');
        if (origDot >= 0 && origDot != replDot) return false;
        if (origDot < 0 && replDot >= 0) {
            if (origCompact.charAt(replDot) != ',' || !COMMA_CENTS_ONLY.matcher(origCompact).matches()) {
                return false;
            }
        }
        if ((origCompact.contains("¥") || origCompact.contains("￥"))
                != (replCompact.contains("¥") || replCompact.contains("￥"))) {
            return false;
        }
        boolean allowCommaToDot = origDot < 0 && replDot >= 0 && COMMA_CENTS_ONLY.matcher(origCompact).matches();
        // Only allow substitutions within digits / common OCR lookalikes and validated cents comma->dot
        int diffs = 0;
        for (int i = 0; i < origCompact.length(); i++) {
            char a = origCompact.charAt(i);
            char b = replCompact.charAt(i);
            if (a == b) continue;
            diffs++;
            if (diffs > 2) return false;
            if (a == ',' && b == '.') {
                if (!allowCommaToDot || i != replDot) return false;
            } else if (!isNumericCorrectionPair(a, b)) {
                return false;
            }
        }
        return diffs > 0;
    }

    private static boolean isNumericCorrectionPair(char a, char b) {
        String allowed = "0123456789OoIlSB";
        return allowed.indexOf(a) >= 0 && Character.isDigit(b);
    }

    private static int countMatches(Pattern p, String s) {
        int c = 0;
        java.util.regex.Matcher m = p.matcher(s);
        while (m.find()) c++;
        return c;
    }

    private static String leadingSign(String s) {
        if (s.startsWith("+")) return "+";
        if (s.startsWith("-") || s.startsWith("−") || s.startsWith("－")) return "-";
        return "";
    }

    private static PpOcrV5Engine.OcrBox microRereadBox(
            PpOcrV5Engine engine, Bitmap src, Rect box, int padXDiv, int padYDiv, float scale) {
        if (box == null || box.width() < 8 || box.height() < 8) return null;
        int padX = Math.max(4, Math.min(18, box.width() / Math.max(1, padXDiv)));
        int padY = Math.max(3, Math.min(12, box.height() / Math.max(1, padYDiv)));
        int left = Math.max(0, box.left - padX);
        int top = Math.max(0, box.top - padY);
        int right = Math.min(src.getWidth(), box.right + padX);
        int bottom = Math.min(src.getHeight(), box.bottom + padY);
        int w = right - left;
        int h = bottom - top;
        if (w < 8 || h < 8) return null;

        int dstW = Math.max(8, Math.round(w * scale));
        int dstH = Math.max(8, Math.round(h * scale));
        boolean darkBg = isDarkRegion(src, left, top, w, h);
        Bitmap enhanced = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(enhanced);
            c.drawColor(darkBg ? Color.BLACK : Color.WHITE);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            // Mild contrast enhancement without inverting dark-mode polarity that PP-OCRv5 already handles natively
            float contrast = 1.18f;
            float translate = (1f - contrast) * 128f;
            ColorMatrix cm = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, translate,
                    0, contrast, 0, 0, translate,
                    0, 0, contrast, 0, translate,
                    0, 0, 0, 1, 0
            });
            p.setColorFilter(new ColorMatrixColorFilter(cm));
            c.drawBitmap(src, new Rect(left, top, right, bottom), new Rect(0, 0, dstW, dstH), p);
            return engine.recognizeSingle(enhanced, box);
        } catch (Throwable ignored) {
            return null;
        } finally {
            enhanced.recycle();
        }
    }

    private static boolean isDarkRegion(Bitmap src, int left, int top, int w, int h) {
        int[] xs = {left + 1, left + w / 2, Math.max(left, left + w - 2)};
        int[] ys = {top + 1, Math.max(top, top + h - 2)};
        int lumaSum = 0, count = 0;
        for (int y : ys) {
            if (y < 0 || y >= src.getHeight()) continue;
            for (int x : xs) {
                if (x < 0 || x >= src.getWidth()) continue;
                int p = src.getPixel(x, y);
                int luma = (((p >>> 16) & 0xff) * 77 + ((p >>> 8) & 0xff) * 150 + (p & 0xff) * 29) >>> 8;
                lumaSum += luma;
                count++;
            }
        }
        return count > 0 && (lumaSum / count) < 110;
    }

    /**
     * Preserves strict safety guards for WeChat red-packet faint rows:
     * - If a claimed summary missed a decimal point, validate via restorePacketPoint.
     * - Checks both individual boxes and baseline-merged lines for WAITING_ROW / WAITING_UNANCHORED.
     * - Always verifies a single complete waiting row via multi-crop micro-rereads and RuleEngine.verifyWaiting;
     *   any conflict, multi-line, split-box, or unanchored waiting cue is fail-closed redacted while keeping
     *   sensitive-screen and packet cues intact.
     */
    private static List<String> verifyPacketRowsIfNeeded(
            PpOcrV5Engine engine, Bitmap src, List<PpOcrV5Engine.OcrBox> boxes, List<String> lines) {
        if (lines == null || lines.isEmpty()) return Collections.emptyList();
        int waitingBoxCount = 0;
        PpOcrV5Engine.OcrBox singleWaitingBox = null;
        if (boxes != null) {
            for (PpOcrV5Engine.OcrBox item : boxes) {
                if (item == null || item.text == null) continue;
                String compact = item.text.replaceAll("\\s+", "");
                if (RuleEngine.MISSING_PACKET_POINT.matcher(compact).matches()) {
                    PpOcrV5Engine.OcrBox reread = microRereadBox(engine, src, item.box, 10, 4, 1.35f);
                    if (reread != null && !reread.text.isEmpty()) {
                        lines = RuleEngine.restorePacketPoint(lines, item.text.trim(), Collections.singletonList(reread.text));
                    }
                }
                if (RuleEngine.WAITING_ROW.matcher(compact).matches()
                        || WAITING_UNANCHORED.matcher(compact).find()) {
                    waitingBoxCount++;
                    singleWaitingBox = (waitingBoxCount == 1) ? item : null;
                }
            }
        }

        int waitingLineCount = 0;
        for (String line : lines) {
            if (line == null) continue;
            String compact = line.replaceAll("\\s+", "");
            if (RuleEngine.WAITING_ROW.matcher(compact).matches()
                    || WAITING_UNANCHORED.matcher(compact).find()) {
                waitingLineCount++;
            }
        }
        if (waitingBoxCount == 0 && waitingLineCount == 0) {
            return lines;
        }

        // Always verify a single unsplit waiting row via multi-crop micro-rereads and RuleEngine.verifyWaiting
        // (CTC scores do not penalize omitted digits/points). Fail closed via redaction on conflict or split lines.
        String target = singleWaitingBox == null ? null : singleWaitingBox.text.trim();
        if (waitingBoxCount == 1 && waitingLineCount == 1 && target != null
                && RuleEngine.WAITING_ROW.matcher(target.replaceAll("\\s+", "")).matches()
                && lines.contains(target)) {
            List<String> readings = new ArrayList<>(4);
            readings.add(target);
            PpOcrV5Engine.OcrBox r1 = microRereadBox(engine, src, singleWaitingBox.box, 12, 5, 1.0f);
            if (r1 != null && !r1.text.isEmpty()) readings.add(r1.text);
            PpOcrV5Engine.OcrBox r2 = microRereadBox(engine, src, singleWaitingBox.box, 8, 3, 1.2f);
            if (r2 != null && !r2.text.isEmpty()) readings.add(r2.text);
            PpOcrV5Engine.OcrBox r3 = microRereadBox(engine, src, singleWaitingBox.box, 6, 3, 1.4f);
            if (r3 != null && !r3.text.isEmpty()) readings.add(r3.text);
            List<String> verified = RuleEngine.verifyWaiting(lines, target, readings);
            return verified.isEmpty() ? redactWaitingAmount(lines, target) : verified;
        }

        return redactWaitingAmount(lines, target);
    }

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

    /**
     * 2D coordinate baseline grouping: joins horizontally adjacent columns or baseline-aligned
     * currency glyphs (e.g. large "18.50" + smaller "元", or "付款金额" + "¥18.50") without
     * merging vertically stacked lines.
     */
    static List<String> groupByBaseline(List<PpOcrV5Engine.OcrBox> boxes) {
        List<String> out = new ArrayList<>();
        if (boxes == null || boxes.isEmpty()) return out;

        List<PpOcrV5Engine.OcrBox> sorted = new ArrayList<>(boxes.size());
        for (PpOcrV5Engine.OcrBox item : boxes) {
            if (item != null && item.box != null && item.text != null && !item.text.trim().isEmpty()) {
                sorted.add(item);
            }
        }
        if (sorted.isEmpty()) return out;
        Collections.sort(sorted, new Comparator<PpOcrV5Engine.OcrBox>() {
            @Override
            public int compare(PpOcrV5Engine.OcrBox a, PpOcrV5Engine.OcrBox b) {
                int cy = Integer.compare(a.box.centerY(), b.box.centerY());
                return cy != 0 ? cy : Integer.compare(a.box.left, b.box.left);
            }
        });

        List<PpOcrV5Engine.OcrBox> row = new ArrayList<>();
        Rect anchor = null;
        for (PpOcrV5Engine.OcrBox item : sorted) {
            if (row.isEmpty()) {
                row.add(item);
                anchor = item.box;
                continue;
            }
            int minH = Math.max(1, Math.min(anchor.height(), item.box.height()));
            int overlap = Math.min(anchor.bottom, item.box.bottom) - Math.max(anchor.top, item.box.top);
            boolean sameRow = overlap >= minH * 0.45f
                    || Math.abs(anchor.centerY() - item.box.centerY()) <= minH * 0.50f;
            if (sameRow) {
                row.add(item);
            } else {
                flushRow(row, out);
                row.add(item);
                anchor = item.box;
            }
        }
        flushRow(row, out);
        return out;
    }

    private static void flushRow(List<PpOcrV5Engine.OcrBox> row, List<String> out) {
        if (row.isEmpty()) return;
        Collections.sort(row, new Comparator<PpOcrV5Engine.OcrBox>() {
            @Override
            public int compare(PpOcrV5Engine.OcrBox a, PpOcrV5Engine.OcrBox b) {
                return Integer.compare(a.box.left, b.box.left);
            }
        });
        StringBuilder sb = new StringBuilder();
        for (PpOcrV5Engine.OcrBox item : row) {
            String t = item.text.trim();
            if (!t.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(t);
            }
        }
        if (sb.length() > 0) out.add(sb.toString());
        row.clear();
    }
}
