package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 100%-offline PaddleOCR PP-OCRv5 mobile inference engine backed by ONNX Runtime Mobile.
 * Pipeline: DBNet text detection (ch_PP-OCRv5_det_mobile) -> aspect-ratio-batched SVTR
 * recognition (ch_PP-OCRv5_rec_mobile) with zero-copy FloatBuffer CTC decoding.
 */
public final class PpOcrV5Engine {
    public static final class OcrBox {
        public final String text;
        public final Rect box;
        public final float score;
        public final float minCharScore;

        public OcrBox(String text, Rect box, float score, float minCharScore) {
            this.text = text;
            this.box = box;
            this.score = score;
            this.minCharScore = minCharScore;
        }
    }

    private static final String ASSET_DIR = "ppocrv5";
    private static final String DET_FILE = "ch_PP-OCRv5_det_mobile.onnx";
    private static final String REC_FILE = "ch_PP-OCRv5_rec_mobile.onnx";
    private static final long DET_EXPECTED_BYTES = 4819576L;
    private static final long REC_EXPECTED_BYTES = 16631306L;

    // ImageNet BGR normalization used by PP-OCRv5 DBNet
    private static final float DET_MEAN_B = 0.485f, DET_MEAN_G = 0.456f, DET_MEAN_R = 0.406f;
    private static final float DET_INV_STD_B = 1f / (255f * 0.229f);
    private static final float DET_INV_STD_G = 1f / (255f * 0.224f);
    private static final float DET_INV_STD_R = 1f / (255f * 0.225f);
    private static final float DET_SHIFT_B = DET_MEAN_B / 0.229f;
    private static final float DET_SHIFT_G = DET_MEAN_G / 0.224f;
    private static final float DET_SHIFT_R = DET_MEAN_R / 0.225f;

    private static final float DB_THRESH = 0.30f;
    private static final float DB_BOX_THRESH = 0.45f;
    private static final float DB_UNCLIP_RATIO = 1.55f;
    private static final int REC_HEIGHT = 48;
    private static final int REC_MAX_WIDTH = 1024;
    private static final int REC_BATCH_SIZE = 8;
    private static final int MAX_BOXES = 128;

    private static volatile PpOcrV5Engine instance;
    private static volatile String lastInitError;

    private final OrtEnvironment env;
    private final OrtSession detSession;
    private final OrtSession recSession;
    private final String detInputName;
    private final String recInputName;
    private final String[] dict;

    private PpOcrV5Engine(Context context) throws Exception {
        Context app = context.getApplicationContext();
        File detPath = ensureAssetFile(app, DET_FILE, DET_EXPECTED_BYTES);
        File recPath = ensureAssetFile(app, REC_FILE, REC_EXPECTED_BYTES);

        this.env = OrtEnvironment.getEnvironment();
        OrtSession det = null;
        OrtSession rec = null;
        try {
            det = createSession(env, detPath.getAbsolutePath());
            rec = createSession(env, recPath.getAbsolutePath());
            String detIn = det.getInputNames().iterator().next();
            String recIn = rec.getInputNames().iterator().next();
            String[] loadedDict = loadDictionary(rec);
            this.detSession = det;
            this.recSession = rec;
            this.detInputName = detIn;
            this.recInputName = recIn;
            this.dict = loadedDict;
        } catch (Throwable t) {
            closeQuietly(rec);
            closeQuietly(det);
            // Evict potentially corrupted cached models so a retry re-extracts cleanly from assets
            detPath.delete();
            recPath.delete();
            throw t;
        }
    }

    public static synchronized PpOcrV5Engine getInstance(Context context) {
        if (instance != null) return instance;
        try {
            instance = new PpOcrV5Engine(context);
            lastInitError = null;
            return instance;
        } catch (Throwable t) {
            lastInitError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    public static String getInitError() {
        return lastInitError;
    }

    private static OrtSession createSession(OrtEnvironment env, String modelPath) throws OrtException {
        int threads = Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        try {
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            opts.setIntraOpNumThreads(threads);
            opts.setInterOpNumThreads(1);
            try {
                opts.addXnnpack(Collections.singletonMap("intra_op_num_threads", String.valueOf(threads)));
            } catch (Throwable ignored) {
                // Fall back cleanly to default ARM NEON / CPU execution provider.
            }
            return env.createSession(modelPath, opts);
        } finally {
            opts.close();
        }
    }

    private static File ensureAssetFile(Context app, String filename, long expectedSize) throws IOException {
        File dir = new File(app.getNoBackupFilesDir(), ASSET_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create model cache directory: " + dir);
        }
        File target = new File(dir, filename);
        if (target.isFile() && target.length() == expectedSize) {
            return target;
        }
        File tmp = new File(dir, filename + ".tmp");
        try (InputStream in = app.getAssets().open(ASSET_DIR + "/" + filename);
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        } catch (IOException copyErr) {
            tmp.delete();
            throw copyErr;
        }
        long actualSize = tmp.length();
        if (actualSize != expectedSize) {
            tmp.delete();
            throw new IOException("Model asset size mismatch for " + filename + ": " + actualSize);
        }
        if (!tmp.renameTo(target)) {
            if (!target.delete() || !tmp.renameTo(target)) {
                tmp.delete();
                throw new IOException("Cannot finalize model file: " + target);
            }
        }
        return target;
    }

    private static String[] loadDictionary(OrtSession recSession) throws OrtException, IOException {
        Map<String, String> meta = recSession.getMetadata().getCustomMetadata();
        String raw = meta == null ? null : meta.get("character");
        if (raw == null || raw.isEmpty()) {
            throw new IOException("PP-OCRv5 recognition model missing embedded character dictionary");
        }
        String[] lines = raw.split("\\r?\\n");
        // Index 0 = CTC blank, 1..lines.length = characters, last index = space char
        String[] table = new String[lines.length + 2];
        table[0] = "";
        System.arraycopy(lines, 0, table, 1, lines.length);
        table[table.length - 1] = " ";
        return table;
    }

    /** Warms up both DET and REC ONNX graphs with tiny blank tensors. */
    public synchronized void warmUp() {
        try {
            FloatBuffer detBuf = FloatBuffer.allocate(3 * 32 * 32);
            try (OnnxTensor in = OnnxTensor.createTensor(env, detBuf, new long[]{1, 3, 32, 32});
                 OrtSession.Result ignored = detSession.run(Collections.singletonMap(detInputName, in))) {
                // Graph initialized
            }
            FloatBuffer recBuf = FloatBuffer.allocate(3 * REC_HEIGHT * 32);
            try (OnnxTensor in = OnnxTensor.createTensor(env, recBuf, new long[]{1, 3, REC_HEIGHT, 32});
                 OrtSession.Result ignored = recSession.run(Collections.singletonMap(recInputName, in))) {
                // Graph initialized
            }
        } catch (Throwable ignored) {
        }
    }

    /** Full DET + batched REC pipeline returning 2D coordinate boxes with confidence scores. */
    public synchronized List<OcrBox> recognize(Bitmap bitmap, int maxDetSide) throws OrtException {
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() < 4 || bitmap.getHeight() < 4) {
            return Collections.emptyList();
        }
        List<Rect> boxes = detect(bitmap, maxDetSide);
        if (boxes.isEmpty()) return Collections.emptyList();
        return recognizeRegions(bitmap, boxes);
    }

    /** Recognizes a single cropped region directly via REC (no DET), for micro-rereads. */
    public synchronized OcrBox recognizeSingle(Bitmap crop, Rect originalBox) throws OrtException {
        if (crop == null || crop.isRecycled() || crop.getWidth() < 4 || crop.getHeight() < 4) {
            return null;
        }
        int rw = computeRecWidth(crop.getWidth(), crop.getHeight());
        FloatBuffer input = FloatBuffer.allocate(3 * REC_HEIGHT * rw);
        Bitmap scaled = (crop.getHeight() == REC_HEIGHT && crop.getWidth() == rw)
                ? crop : Bitmap.createScaledBitmap(crop, rw, REC_HEIGHT, true);
        try {
            writeRecImage(scaled, input, 0, rw);
        } finally {
            if (scaled != crop) scaled.recycle();
        }
        input.rewind();
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, input, new long[]{1, 3, REC_HEIGHT, rw});
             OrtSession.Result res = recSession.run(Collections.singletonMap(recInputName, tensor))) {
            OnnxTensor out = (OnnxTensor) res.get(0);
            long[] shape = out.getInfo().getShape();
            int steps = (int) shape[1];
            int classes = (int) shape[2];
            FloatBuffer fb = out.getFloatBuffer();
            return decodeSingle(fb, 0, steps, classes, originalBox == null ? new Rect(0, 0, crop.getWidth(), crop.getHeight()) : originalBox);
        }
    }

    private List<Rect> detect(Bitmap src, int maxSide) throws OrtException {
        int ow = src.getWidth();
        int oh = src.getHeight();
        int limit = Math.max(256, maxSide);
        float scale = Math.min(1f, limit / (float) Math.max(ow, oh));
        int nw = Math.max(32, Math.round(ow * scale / 32f) * 32);
        int nh = Math.max(32, Math.round(oh * scale / 32f) * 32);

        Bitmap resized = (nw == ow && nh == oh) ? src : Bitmap.createScaledBitmap(src, nw, nh, true);
        int plane = nw * nh;
        int[] pixels = new int[plane];
        try {
            resized.getPixels(pixels, 0, nw, 0, 0, nw, nh);
        } finally {
            if (resized != src) resized.recycle();
        }

        FloatBuffer input = FloatBuffer.allocate(3 * plane);
        float[] data = input.array();
        int gOff = plane;
        int rOff = plane * 2;
        for (int i = 0; i < plane; i++) {
            int p = pixels[i];
            int r = (p >>> 16) & 0xff;
            int g = (p >>> 8) & 0xff;
            int b = p & 0xff;
            // BGR order for PaddleOCR DBNet
            data[i] = b * DET_INV_STD_B - DET_SHIFT_B;
            data[gOff + i] = g * DET_INV_STD_G - DET_SHIFT_G;
            data[rOff + i] = r * DET_INV_STD_R - DET_SHIFT_R;
        }
        input.rewind();

        float[] prob;
        int outH, outW;
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, input, new long[]{1, 3, nh, nw});
             OrtSession.Result res = detSession.run(Collections.singletonMap(detInputName, tensor))) {
            OnnxTensor out = (OnnxTensor) res.get(0);
            long[] shape = out.getInfo().getShape();
            outH = (int) shape[2];
            outW = (int) shape[3];
            prob = new float[outH * outW];
            out.getFloatBuffer().get(prob);
        }

        return extractBoxes(prob, outW, outH, ow, oh);
    }

    private static List<Rect> extractBoxes(float[] prob, int w, int h, int origW, int origH) {
        int total = w * h;
        boolean[] visited = new boolean[total];
        int[] queue = new int[Math.min(total, 65536)];
        float sx = origW / (float) w;
        float sy = origH / (float) h;
        List<Rect> boxes = new ArrayList<>();
        List<Rect> cores = new ArrayList<>();

        for (int y = 0; y < h && boxes.size() < MAX_BOXES; y++) {
            int rowOff = y * w;
            for (int x = 0; x < w && boxes.size() < MAX_BOXES; x++) {
                int idx = rowOff + x;
                if (visited[idx] || prob[idx] <= DB_THRESH) continue;

                int head = 0, tail = 0;
                queue[tail++] = idx;
                visited[idx] = true;
                int minX = x, maxX = x, minY = y, maxY = y;
                float sum = 0f;
                int count = 0;
                boolean overflow = false;

                while (head < tail) {
                    int cur = queue[head++];
                    int cy = cur / w;
                    int cx = cur - cy * w;
                    sum += prob[cur];
                    count++;
                    if (cx < minX) minX = cx;
                    if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy;
                    if (cy > maxY) maxY = cy;

                    if (cx > 0) {
                        int n = cur - 1;
                        if (!visited[n] && prob[n] > DB_THRESH) {
                            visited[n] = true;
                            if (tail < queue.length) queue[tail++] = n;
                            else overflow = true;
                        }
                    }
                    if (cx + 1 < w) {
                        int n = cur + 1;
                        if (!visited[n] && prob[n] > DB_THRESH) {
                            visited[n] = true;
                            if (tail < queue.length) queue[tail++] = n;
                            else overflow = true;
                        }
                    }
                    if (cy > 0) {
                        int n = cur - w;
                        if (!visited[n] && prob[n] > DB_THRESH) {
                            visited[n] = true;
                            if (tail < queue.length) queue[tail++] = n;
                            else overflow = true;
                        }
                    }
                    if (cy + 1 < h) {
                        int n = cur + w;
                        if (!visited[n] && prob[n] > DB_THRESH) {
                            visited[n] = true;
                            if (tail < queue.length) queue[tail++] = n;
                            else overflow = true;
                        }
                    }
                }

                int bw = maxX - minX + 1;
                int bh = maxY - minY + 1;
                if (overflow || count < 8 || bw < 3 || bh < 3 || (sum / count) < DB_BOX_THRESH) continue;

                // DBNet unclip approximation: dist = area * unclip_ratio / perimeter
                float dist = DB_UNCLIP_RATIO * (bw * (float) bh) / (2f * (bw + bh));
                float padY = Math.max(1.5f, dist);
                float padX = Math.max(1.5f, Math.min(dist * 1.05f, bw * 0.35f + 2f));

                int cx0 = Math.max(0, Math.round(minX * sx));
                int cy0 = Math.max(0, Math.round(minY * sy));
                int cx1 = Math.min(origW, Math.round((maxX + 1f) * sx));
                int cy1 = Math.min(origH, Math.round((maxY + 1f) * sy));

                int ox0 = Math.max(0, Math.round((minX - padX) * sx));
                int oy0 = Math.max(0, Math.round((minY - padY) * sy));
                int ox1 = Math.min(origW, Math.round((maxX + padX + 1f) * sx));
                int oy1 = Math.min(origH, Math.round((maxY + padY + 1f) * sy));
                if (ox1 - ox0 >= 4 && oy1 - oy0 >= 4) {
                    boxes.add(new Rect(ox0, oy0, ox1, oy1));
                    cores.add(new Rect(cx0, cy0, cx1, cy1));
                    if (boxes.size() >= MAX_BOXES) break;
                }
            }
        }
        clampHorizontalOverlaps(boxes, cores);
        return boxes;
    }

    /** Prevents DBNet unclip expansion from invading adjacent same-row text cores (e.g. "9.38" vs "元"). */
    private static void clampHorizontalOverlaps(List<Rect> boxes, List<Rect> cores) {
        int n = boxes.size();
        for (int i = 0; i < n; i++) {
            Rect bi = boxes.get(i);
            Rect ci = cores.get(i);
            for (int j = i + 1; j < n; j++) {
                Rect bj = boxes.get(j);
                Rect cj = cores.get(j);
                int vOverlap = Math.min(ci.bottom, cj.bottom) - Math.max(ci.top, cj.top);
                int minH = Math.max(1, Math.min(ci.height(), cj.height()));
                if (vOverlap < minH * 0.35f) continue;
                if (ci.right <= cj.left && bi.right > bj.left) {
                    int mid = (ci.right + cj.left) / 2;
                    if (bi.right > mid) bi.right = Math.max(ci.right, mid);
                    if (bj.left < mid) bj.left = Math.min(cj.left, mid);
                } else if (cj.right <= ci.left && bj.right > bi.left) {
                    int mid = (cj.right + ci.left) / 2;
                    if (bj.right > mid) bj.right = Math.max(cj.right, mid);
                    if (bi.left < mid) bi.left = Math.min(ci.left, mid);
                }
            }
        }
    }

    synchronized List<OcrBox> recognizeRegions(Bitmap src, List<Rect> boxes) throws OrtException {
        // Sort by target REC width so each dynamic batch has minimal right-padding waste.
        final List<int[]> indexed = new ArrayList<>(boxes.size());
        for (int i = 0; i < boxes.size(); i++) {
            Rect r = boxes.get(i);
            int rw = computeRecWidth(r.width(), r.height());
            indexed.add(new int[]{i, rw});
        }
        Collections.sort(indexed, new Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return Integer.compare(a[1], b[1]);
            }
        });

        List<OcrBox> results = new ArrayList<>(boxes.size());
        int start = 0;
        while (start < indexed.size()) {
            int firstW = indexed.get(start)[1];
            int end = start + 1;
            while (end < indexed.size() && (end - start) < REC_BATCH_SIZE) {
                int candW = indexed.get(end)[1];
                if (candW > firstW * 1.45f && candW - firstW > 64) break;
                end++;
            }
            int batchSize = end - start;
            int maxW = indexed.get(end - 1)[1];
            runRecBatch(src, boxes, indexed, start, batchSize, maxW, results);
            start = end;
        }
        return results;
    }

    private void runRecBatch(Bitmap src, List<Rect> boxes, List<int[]> indexed,
                             int start, int batchSize, int maxW, List<OcrBox> outList) throws OrtException {
        int imgStride = 3 * REC_HEIGHT * maxW;
        FloatBuffer input = FloatBuffer.allocate(batchSize * imgStride);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        for (int b = 0; b < batchSize; b++) {
            int boxIdx = indexed.get(start + b)[0];
            int rw = indexed.get(start + b)[1];
            Rect r = boxes.get(boxIdx);
            Bitmap crop = Bitmap.createBitmap(rw, REC_HEIGHT, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(crop);
                canvas.drawBitmap(src, r, new Rect(0, 0, rw, REC_HEIGHT), paint);
                writeRecImage(crop, input, b * imgStride, maxW);
            } finally {
                crop.recycle();
            }
        }
        input.rewind();

        try (OnnxTensor tensor = OnnxTensor.createTensor(env, input, new long[]{batchSize, 3, REC_HEIGHT, maxW});
             OrtSession.Result res = recSession.run(Collections.singletonMap(recInputName, tensor))) {
            OnnxTensor out = (OnnxTensor) res.get(0);
            long[] shape = out.getInfo().getShape();
            int steps = (int) shape[1];
            int classes = (int) shape[2];
            FloatBuffer fb = out.getFloatBuffer();
            int batchStride = steps * classes;
            for (int b = 0; b < batchSize; b++) {
                Rect origRect = boxes.get(indexed.get(start + b)[0]);
                OcrBox decoded = decodeSingle(fb, b * batchStride, steps, classes, origRect);
                if (decoded != null && !decoded.text.isEmpty() && decoded.score >= 0.35f) {
                    outList.add(decoded);
                }
            }
        }
    }

    private static int computeRecWidth(int w, int h) {
        if (h <= 0) return 32;
        int rw = Math.round((float) REC_HEIGHT * w / h);
        return Math.max(16, Math.min(REC_MAX_WIDTH, rw));
    }

    private static void writeRecImage(Bitmap crop, FloatBuffer dst, int baseOffset, int paddedW) {
        int cw = crop.getWidth();
        int ch = crop.getHeight();
        int[] pixels = new int[cw * ch];
        crop.getPixels(pixels, 0, cw, 0, 0, cw, ch);
        float[] arr = dst.array();
        int plane = ch * paddedW;
        int gOff = baseOffset + plane;
        int rOff = baseOffset + plane * 2;
        final float inv = 1f / 127.5f;
        for (int y = 0; y < ch; y++) {
            int srcRow = y * cw;
            int dstRow = y * paddedW;
            for (int x = 0; x < cw; x++) {
                int p = pixels[srcRow + x];
                int r = (p >>> 16) & 0xff;
                int g = (p >>> 8) & 0xff;
                int b = p & 0xff;
                int d = dstRow + x;
                arr[baseOffset + d] = b * inv - 1f;
                arr[gOff + d] = g * inv - 1f;
                arr[rOff + d] = r * inv - 1f;
            }
        }
    }

    private OcrBox decodeSingle(FloatBuffer fb, int offset, int steps, int classes, Rect box) {
        StringBuilder sb = new StringBuilder();
        int prev = 0;
        float scoreSum = 0f;
        float minScore = 1f;
        int charCount = 0;
        float[] row = new float[classes];

        for (int t = 0; t < steps; t++) {
            fb.position(offset + t * classes);
            fb.get(row, 0, classes);
            int bestIdx = 0;
            float bestVal = row[0];
            for (int c = 1; c < classes; c++) {
                float v = row[c];
                if (v > bestVal) {
                    bestVal = v;
                    bestIdx = c;
                }
            }
            if (bestIdx != 0 && bestIdx != prev && bestIdx < dict.length) {
                String ch = dict[bestIdx];
                if (!ch.isEmpty()) {
                    sb.append(ch);
                    scoreSum += bestVal;
                    if (bestVal < minScore) minScore = bestVal;
                    charCount++;
                }
            }
            prev = bestIdx;
        }

        String text = sb.toString().trim();
        if (text.isEmpty() || charCount == 0) return null;
        return new OcrBox(text, new Rect(box), scoreSum / charCount, minScore);
    }

    private static void closeQuietly(OrtSession s) {
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }
}
