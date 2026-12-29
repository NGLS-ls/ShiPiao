package app.shipiao.autobk;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;

/** Locate the centered amount and two-column receipt on a low-resolution copy.
 * Geometry only selects regions. The recognizer and receipt rules still validate all fields. */
final class WechatBillLayout {
    private static final int W = 360;
    final List<Rect> regions = new ArrayList<>();
    final List<Rect> labels = new ArrayList<>();
    final List<Rect> pairValues = new ArrayList<>();
    Rect amount;
    boolean list, loading, receiptHint;
    private int height;
    private int cropLeft, cropWidth;
    private int[] pixels;
    private boolean dark;

    static WechatBillLayout locate(Bitmap source) {
        WechatBillLayout layout = new WechatBillLayout();
        int sw = source.getWidth(), sh = source.getHeight();
        if (sw < W || sh * 2 < sw || sh > sw * 3) return layout;
        // On unfolded foldables or square/tablet screens (width/height > 0.70), WeChat centers
        // the bill card inside a portrait column; inspect that central column and map rects back.
        Bitmap working = source;
        boolean ownWorking = false;
        if (sw > Math.round(sh * 0.70f)) {
            layout.cropWidth = Math.min(sw, Math.max(W, Math.round(sh * 0.56f)));
            layout.cropLeft = (sw - layout.cropWidth) / 2;
            working = Bitmap.createBitmap(source, layout.cropLeft, 0, layout.cropWidth, sh);
            ownWorking = true;
        } else {
            layout.cropLeft = 0;
            layout.cropWidth = sw;
        }
        layout.height = Math.round(sh * (float) W / layout.cropWidth);
        // Nearest-neighbor downsample is 5-8x faster and preserves sharp glyph edges for ink scans.
        Bitmap small = Bitmap.createScaledBitmap(working, W, layout.height, false);
        try {
            layout.pixels = new int[W * layout.height];
            small.getPixels(layout.pixels, 0, W, 0, 0, W, layout.height);
            layout.findRows(source);
        } finally {
            layout.pixels = null;
            if (small != working) small.recycle();
            if (ownWorking) working.recycle();
        }
        return layout;
    }

    private int luma(int x, int y) {
        int c = pixels[y * W + x];
        return ((c >> 16 & 255) + 2 * (c >> 8 & 255) + (c & 255)) >>> 2;
    }

    private boolean ink(int x, int y) {
        int l = luma(x, y);
        return dark ? l > 98 : l < 185;
    }

    private boolean detectDarkBackground() {
        int[] xs = {10, W - 11, W / 2};
        int[] ys = {Math.min(height - 1, height / 4), height / 2, Math.min(height - 1, height * 3 / 4)};
        int darkCount = 0;
        for (int y : ys) {
            for (int x : xs) {
                if (luma(x, y) < 128) darkCount++;
            }
        }
        return darkCount >= 5;
    }

    private Rect bounds(int left, int right, int top, int bottom) {
        int start = right, end = left;
        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x++) {
                if (ink(x, y)) {
                    start = Math.min(start, x);
                    end = Math.max(end, x + 1);
                }
            }
        }
        return new Rect(start, top, end, bottom);
    }

    private Rect padded(Rect r, Bitmap src) {
        int dy = Math.max(3, r.height() / 4);
        int dx = Math.max(4, r.height() / 3);
        float scale = (float) cropWidth / W;
        return new Rect(Math.max(0, cropLeft + Math.round((r.left - dx) * scale)),
                Math.max(0, Math.round((r.top - dy) * scale)),
                Math.min(src.getWidth(), cropLeft + Math.round((r.right + dx) * scale)),
                Math.min(src.getHeight(), Math.round((r.bottom + dy) * scale)));
    }

    /** Find the vertical whitespace gutter between the left label column and right value column,
     *  adapting dynamically across standard and large system font scales. */
    private int findColumnSplit(List<Rect> rows, int startIdx) {
        int[] colInk = new int[W];
        int scanned = 0;
        int prevBottom = -1;
        for (int j = startIdx; j < rows.size() && scanned < 10; j++) {
            Rect row = rows.get(j);
            if (row.top > height - 50) break;
            if (prevBottom >= 0 && scanned >= 3 && row.top - prevBottom >= 34) break;
            prevBottom = row.bottom;
            scanned++;
            for (int y = row.top; y < row.bottom; y++) {
                for (int x = 68; x <= 156; x++) {
                    if (ink(x, y)) colInk[x]++;
                }
            }
        }
        if (scanned < 2) return 96;
        // Prefer the widest contiguous zero-ink band (gutter) in [72, 152].
        int bestRunStart = -1, bestRunLen = 0;
        int curStart = -1;
        for (int x = 72; x <= 152; x++) {
            if (colInk[x] == 0) {
                if (curStart < 0) curStart = x;
                int len = x - curStart + 1;
                if (len > bestRunLen) {
                    bestRunLen = len;
                    bestRunStart = curStart;
                }
            } else {
                curStart = -1;
            }
        }
        if (bestRunLen >= 6) return bestRunStart + bestRunLen / 2;
        // Fallback: column with minimum ink near default split.
        int bestX = 96, bestVal = Integer.MAX_VALUE;
        for (int x = 76; x <= 146; x++) {
            if (colInk[x] < bestVal) {
                bestVal = colInk[x];
                bestX = x;
            }
        }
        return bestX;
    }

    private boolean hasLeftIconBlock(Rect row) {
        int x1 = Math.min(58, row.right);
        int x0 = Math.max(8, row.left);
        if (x1 - x0 < 16 || row.height() < 26) return false;
        int total = (x1 - x0) * row.height();
        int inkCount = 0;
        for (int y = row.top; y < row.bottom; y++) {
            for (int x = x0; x < x1; x++) {
                if (ink(x, y)) inkCount++;
            }
        }
        return inkCount * 100 >= total * 24;
    }

    private void findRows(Bitmap src) {
        dark = detectDarkBackground();
        List<Rect> rows = new ArrayList<>();
        int first = -1, last = -1;
        for (int y = 64; y < height - 16; y++) {
            int count = 0;
            // Ignore outer 12px screen margins so OEM sidebars / edge handles never merge receipt rows.
            for (int x = 12; x < W - 12; x++) if (ink(x, y)) count++;
            if (count >= 4 && count < 312) {
                if (first < 0) first = y;
                last = y;
            } else if (first >= 0 && y - last >= 3) {
                if (last - first >= 5) rows.add(bounds(12, W - 12, first, last + 1));
                first = -1;
            }
        }
        loading = rows.size() < 4;
        if (loading) return;

        // First scan for the tallest centered hero amount (immune to 2-line wrapped merchant names
        // and prevents multi-line bill details from ever being misclassified as lists).
        int bestHeroIdx = -1;
        int bestHeroHeight = -1;
        int maxHeroScan = Math.min(rows.size(), 8);
        for (int i = 1; i < maxHeroScan; i++) {
            Rect hero = rows.get(i);
            Rect name = rows.get(i - 1);
            if (isHeroCandidate(hero, name) && hero.height() > bestHeroHeight) {
                bestHeroHeight = hero.height();
                bestHeroIdx = i;
            }
        }
        boolean hasHero = bestHeroIdx > 0;
        if (hasHero) {
            int i = bestHeroIdx;
            Rect hero = rows.get(i);
            Rect name = rows.get(i - 1);
            receiptHint = true;
            int splitX = findColumnSplit(rows, i + 1);
            int pairs = 0;
            List<Rect> body = new ArrayList<>();
            List<Rect> foundLabels = new ArrayList<>();
            List<Rect> foundValues = new ArrayList<>();
            int prevBottom = hero.bottom;
            for (int j = i + 1; j < rows.size(); j++) {
                Rect row = rows.get(j);
                if (row.top > height - 50) break;
                // Stop at the section divider above footer links ("账单服务" / "常见问题").
                if (pairs >= 4 && row.top - prevBottom >= 34) break;
                if (pairs >= 10 || body.size() > 24) break;
                Rect left = bounds(12, splitX, row.top, row.bottom);
                Rect right = bounds(splitX, W - 12, row.top, row.bottom);
                if (left.left >= 12 && left.left < 56 && left.width() > 10 && right.width() > 5
                        && right.left - left.right >= 6) {
                    pairs++;
                    Rect label = padded(left, src);
                    Rect value = padded(right, src);
                    foundLabels.add(label);
                    foundValues.add(value);
                    body.add(label);
                    body.add(value);
                } else if (pairs > 0 && row.left >= splitX - 8 && row.width() > 5) {
                    // Continuation line of a wrapped right-column value (e.g. long product/merchant name).
                    body.add(padded(row, src));
                } else if (pairs < 3) {
                    body.add(padded(row, src));
                }
                prevBottom = row.bottom;
            }
            if (pairs >= 3) {
                amount = padded(hero, src);
                if (i >= 2) {
                    Rect prevName = rows.get(i - 2);
                    if (name.top - prevName.bottom <= 22 && prevName.height() <= 32
                            && Math.abs(prevName.centerX() - W / 2) <= 36) {
                        regions.add(padded(prevName, src));
                    }
                }
                regions.add(padded(name, src));
                regions.add(amount);
                regions.addAll(body);
                labels.addAll(foundLabels);
                pairValues.addAll(foundValues);
                return;
            }
        }

        // A return to the list resumes the exact same Activity class. Don't run
        // the expensive detector on rows with repeating left icons and right amounts.
        if (!hasHero) {
            int entries = 0;
            for (Rect row : rows) {
                if (row.left < 30 && row.right > 328 && row.height() >= 28 && row.height() <= 84
                        && hasLeftIconBlock(row) && ++entries >= 3) {
                    list = true;
                    return;
                }
            }
        }
    }

    private static boolean isHeroCandidate(Rect hero, Rect name) {
        return hero.top >= 115 && hero.top <= 345
                && hero.height() >= 18 && hero.height() <= 48
                && hero.width() >= 32 && hero.width() <= 270
                && Math.abs(hero.centerX() - W / 2) <= 20
                && Math.abs(name.centerX() - W / 2) <= 36
                && name.height() <= 32
                && hero.top - name.bottom <= 68
                && hero.height() >= name.height() + 4;
    }
}
