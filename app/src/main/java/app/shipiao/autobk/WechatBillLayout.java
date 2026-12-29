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
    Rect amount;
    boolean list, loading;
    private int height;
    private int[] pixels;
    private boolean dark;

    static WechatBillLayout locate(Bitmap source) {
        WechatBillLayout layout = new WechatBillLayout();
        if (source.getWidth() < W || source.getHeight() < source.getWidth()
                || source.getHeight() > source.getWidth() * 3) return layout;
        layout.height = Math.round(source.getHeight() * (float) W / source.getWidth());
        Bitmap small = Bitmap.createScaledBitmap(source, W, layout.height, true);
        try {
            layout.pixels = new int[W * layout.height];
            small.getPixels(layout.pixels, 0, W, 0, 0, W, layout.height);
            layout.findRows(source);
        } finally {
            layout.pixels = null;
            if (small != source) small.recycle();
        }
        return layout;
    }

    private boolean ink(int x, int y) {
        int c = pixels[y * W + x];
        int l = ((c >> 16 & 255) + 2 * (c >> 8 & 255) + (c & 255)) / 4;
        return dark ? l > 98 : l < 185;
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
        float scale = (float) src.getWidth() / W;
        return new Rect(Math.max(0, Math.round((r.left - dx) * scale)),
                Math.max(0, Math.round((r.top - dy) * scale)),
                Math.min(src.getWidth(), Math.round((r.right + dx) * scale)),
                Math.min(src.getHeight(), Math.round((r.bottom + dy) * scale)));
    }

    private void findRows(Bitmap src) {
        dark = (pixels[height / 2 * W + 4] & 255) < 128;
        List<Rect> rows = new ArrayList<>();
        int first = -1, last = -1;
        for (int y = 64; y < height - 16; y++) {
            int count = 0;
            for (int x = 5; x < W - 5; x++) if (ink(x, y)) count++;
            if (count >= 4 && count < 325) {
                if (first < 0) first = y;
                last = y;
            } else if (first >= 0 && y - last >= 3) {
                if (last - first >= 5) rows.add(bounds(5, W - 5, first, last + 1));
                first = -1;
            }
        }
        loading = rows.size() < 4;
        // A return to the list resumes the exact same Activity class. Don't run
        // the expensive detector on rows with repeating left icons and right amounts.
        int entries = 0;
        for (Rect row : rows) {
            if (row.left < 25 && row.right > 330 && row.height() >= 30 && row.height() <= 80
                    && ++entries >= 3) {
                list = true;
                return;
            }
        }
        for (int i = 1; i < rows.size(); i++) {
            Rect hero = rows.get(i);
            Rect name = rows.get(i - 1);
            if (hero.top < 135 || hero.top > 305 || hero.height() < 16 || hero.height() > 38
                    || hero.width() < 40 || hero.width() > 240 || Math.abs(hero.centerX() - W / 2) > 12
                    || Math.abs(name.centerX() - W / 2) > 28 || name.height() > 26
                    || hero.top - name.bottom > 60 || hero.height() < name.height()) continue;
            int pairs = 0;
            List<Rect> body = new ArrayList<>();
            for (int j = i + 1; j < rows.size(); j++) {
                Rect row = rows.get(j);
                if (row.top > height - 50) break;
                if (body.size() > 24) return;
                Rect left = bounds(5, 94, row.top, row.bottom);
                Rect right = bounds(94, W - 5, row.top, row.bottom);
                if (left.left >= 16 && left.left < 51 && left.width() > 12 && right.width() > 6
                        && right.left - left.right >= 10) {
                    pairs++;
                    Rect label = padded(left, src);
                    labels.add(label);
                    body.add(label);
                    body.add(padded(right, src));
                } else {
                    body.add(padded(row, src));
                }
            }
            if (pairs < 3) return;
            amount = padded(hero, src);
            regions.add(padded(name, src));
            regions.add(amount);
            regions.addAll(body);
            return;
        }
    }
}
