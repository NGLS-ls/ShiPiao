package app.shipiao.autobk;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;

/**
 * 5ms 360px geometric pre-filter for WeChat Pay-Success screens ("支付成功").
 *
 * Distinguishes WeChat's iconic Pay-Success screen (compact centered #07C160 green checkmark +
 * "支付成功" header, centered merchant name, centered bold hero amount) from:
 *   - MallIndexUIv2 (full-width green banner across margins)
 *   - Wallet home / Balance (yellow coin, no centered green header)
 *   - Bank card / Settings / Password sheets (no green checkmark header)
 */
final class WechatPaySuccessLayout {
    private static final int W = 360;
    final List<Rect> regions = new ArrayList<>();
    Rect header;
    Rect merchant;
    Rect amount;
    boolean matched;
    boolean loading;
    private int height;
    private int cropLeft, cropWidth;
    private int[] pixels;
    private boolean dark;

    static WechatPaySuccessLayout locate(Bitmap source) {
        WechatPaySuccessLayout layout = new WechatPaySuccessLayout();
        int sw = source.getWidth(), sh = source.getHeight();
        if (sw < W || sh * 2 < sw || sh > sw * 3) return layout;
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
        Bitmap small = Bitmap.createScaledBitmap(working, W, layout.height, false);
        try {
            layout.pixels = new int[W * layout.height];
            small.getPixels(layout.pixels, 0, W, 0, 0, W, layout.height);
            layout.inspect(source);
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

    private boolean isWeChatGreen(int x, int y) {
        int c = pixels[y * W + x];
        int r = (c >> 16) & 255;
        int g = (c >> 8) & 255;
        int b = c & 255;
        return g >= 120 && g - r >= 45 && g - b >= 20 && r <= 120;
    }

    private boolean ink(int x, int y) {
        int l = luma(x, y);
        return dark ? l > 98 : l < 185;
    }

    private boolean detectDarkBackground() {
        int[] xs = {14, W - 15, W / 2};
        int[] ys = {Math.min(height - 1, height / 3), height / 2, Math.min(height - 1, height * 2 / 3)};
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
        int dy = Math.max(4, r.height() / 3);
        int dx = Math.max(5, r.height() / 3);
        float scale = (float) cropWidth / W;
        return new Rect(Math.max(0, cropLeft + Math.round((r.left - dx) * scale)),
                Math.max(0, Math.round((r.top - dy) * scale)),
                Math.min(src.getWidth(), cropLeft + Math.round((r.right + dx) * scale)),
                Math.min(src.getHeight(), Math.round((r.bottom + dy) * scale)));
    }

    private void inspect(Bitmap src) {
        dark = detectDarkBackground();

        // 1. Verify compact, centered WeChat-green header badge (#07C160) in upper band [45, 220].
        //    Reject full-width green banners (MallIndexUIv2 / WalletOfflineCoinPurseUI) where margins are green.
        int gMinX = W, gMaxX = -1, gMinY = height, gMaxY = -1;
        int centerGreen = 0, marginGreen = 0;
        int scanTop = Math.min(height - 1, 45);
        int scanBottom = Math.min(height - 1, 225);
        for (int y = scanTop; y < scanBottom; y++) {
            for (int x = 10; x < W - 10; x++) {
                if (!isWeChatGreen(x, y)) continue;
                if (x < 55 || x > W - 55) {
                    marginGreen++;
                } else {
                    centerGreen++;
                    if (x < gMinX) gMinX = x;
                    if (x > gMaxX) gMaxX = x;
                    if (y < gMinY) gMinY = y;
                    if (y > gMaxY) gMaxY = y;
                }
            }
        }
        if (marginGreen > 30 || centerGreen < 35) return;
        int gw = gMaxX - gMinX + 1;
        int gh = gMaxY - gMinY + 1;
        int gCenter = (gMinX + gMaxX) / 2;
        if (gw > 200 || gh < 8 || gh > 110 || Math.abs(gCenter - W / 2) > 40) return;

        // 2. Scan centered text rows below the green header for merchant name + bold hero amount.
        List<Rect> rows = new ArrayList<>();
        int first = -1, last = -1;
        int startY = Math.max(45, gMinY - 4);
        int endY = Math.min(height - 20, Math.max(460, gMaxY + 340));
        for (int y = startY; y < endY; y++) {
            int count = 0;
            for (int x = 14; x < W - 14; x++) if (ink(x, y)) count++;
            if (count >= 4 && count < 300) {
                if (first < 0) first = y;
                last = y;
            } else if (first >= 0 && y - last >= 3) {
                if (last - first >= 5) rows.add(bounds(14, W - 14, first, last + 1));
                first = -1;
            }
        }
        loading = rows.size() < 2;
        if (loading) return;

        // Find tallest centered bold hero amount below green header (height >= 20 in 360px coords).
        int bestHero = -1, bestH = -1;
        for (int i = 0; i < rows.size(); i++) {
            Rect r = rows.get(i);
            if (r.top < gMinY + 12 || r.top > 420) continue;
            if (r.height() >= 20 && r.height() <= 54 && r.width() >= 36 && r.width() <= 275
                    && Math.abs(r.centerX() - W / 2) <= 28 && r.height() > bestH) {
                bestH = r.height();
                bestHero = i;
            }
        }
        if (bestHero < 0) return;

        // Header line (containing "支付成功") + merchant line above hero amount + hero amount + up to 4 detail rows.
        Rect heroRect = rows.get(bestHero);
        header = padded(new Rect(Math.max(14, gMinX - 8), gMinY, Math.min(W - 14, gMaxX + 8), gMaxY + 1), src);
        amount = padded(heroRect, src);
        regions.add(header);
        for (int i = 0; i < bestHero; i++) {
            Rect r = rows.get(i);
            // Skip duplicate green icon/header row already covered by header.
            if (r.bottom <= gMaxY + 4 && r.top >= gMinY - 4) continue;
            if (Math.abs(r.centerX() - W / 2) <= 50 && r.height() <= 34) {
                Rect m = padded(r, src);
                merchant = m;
                regions.add(m);
            }
        }
        regions.add(amount);
        int extra = 0;
        for (int j = bestHero + 1; j < rows.size() && extra < 4; j++) {
            Rect r = rows.get(j);
            if (r.top - heroRect.bottom > 180) break;
            regions.add(padded(r, src));
            extra++;
        }
        matched = true;
    }
}
