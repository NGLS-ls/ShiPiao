package app.shipiao.autobk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** No recorded screens. Exercise the live wallet recognizer and the shared-WebView rules. */
public final class WalletChecks {
    private WalletChecks() {}

    public static void run(Context context, Bitmap syntheticBill) throws Exception {
        Bitmap empty = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(empty);
            canvas.drawColor(Color.WHITE);
            if (WechatBillLayout.locate(empty).amount != null) throw new AssertionError("loading");
            Paint p = new Paint();
            for (int y = 340; y < 1400; y += 150) {
                canvas.drawRect(30, y, 112, y + 82, p);
                canvas.drawRect(590, y, 690, y + 30, p);
            }
            if (!WechatBillLayout.locate(empty).list) throw new AssertionError("list with icons");
            checkSkipped(context, empty, AutobkOcrEngine.WALLET_LIST);
            canvas.drawColor(Color.WHITE);
            checkSkipped(context, empty, AutobkOcrEngine.WALLET_LOADING);
            canvas.drawRect(190, 315, 530, 340, p);
            canvas.drawRect(290, 400, 430, 446, p);
            for (int y = 560; y < 1400; y += 60) canvas.drawRect(28, y, 635, y + 22, p);
            // Non-bill article / paragraph layout has a centered title/subtitle but no key-value columns -> WALLET_HINT or WALLET_NOT_READY.
            WechatBillLayout artLayout = WechatBillLayout.locate(empty);
            if (artLayout.amount != null || artLayout.list) throw new AssertionError("article must not parse as bill or list");
            // Pure paragraph article without centered hero amount -> strict WALLET_NOT_READY (circuit breaker).
            canvas.drawColor(Color.WHITE);
            for (int y = 260; y < 1400; y += 68) canvas.drawRect(28, y, 620, y + 22, p);
            checkSkipped(context, empty, AutobkOcrEngine.WALLET_NOT_READY);
        } finally {
            empty.recycle();
        }
        WalletLabels labels = new WalletLabels(null);
        WechatBillLayout layout = WechatBillLayout.locate(syntheticBill);
        if (layout.labels.size() != 6 || layout.labels.contains(layout.amount))
            throw new AssertionError("only static left columns can be reused");
        android.graphics.Rect label = layout.labels.get(0);
        Bitmap changed = syntheticBill.copy(Bitmap.Config.ARGB_8888, true);
        try {
            if (labels.unchanged(syntheticBill, layout)) throw new AssertionError("first visit");
            WalletLabels restored = new WalletLabels(labels.current);
            if (!restored.unchanged(changed, layout)) throw new AssertionError("identical restored receipt");
            changed.setPixel(layout.amount.left, layout.amount.top, Color.BLACK);
            if (restored.unchanged(changed, layout)) throw new AssertionError("changed amount region");
            String original = WalletLabels.fingerprint(syntheticBill, label);
            changed.setPixel(label.left, label.top, changed.getPixel(label.left, label.top) ^ 1);
            if (original.equals(WalletLabels.fingerprint(changed, label)))
                throw new AssertionError("a single changed pixel must invalidate the label");
        } finally {
            changed.recycle();
        }
        for (boolean manual : new boolean[]{false, false, true}) {
            Bitmap frame = syntheticBill.copy(Bitmap.Config.ARGB_8888, false);
            ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
            AutobkOcrEngine.recognizeWallet(context, frame, manual, labels, (lines, duration, error) -> {
                String pkg = ParsedRecord.PKG_WECHAT;
                ParsedRecord r = new RuleEngine().parse(new CaptureEvent(pkg, WechatBillRoute.WEB, lines,
                        ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                result.offer(frame.isRecycled() && r != null && r.amountFen == 5
                        && ParsedRecord.TYPE_EXPENSE.equals(r.type) && !CapturePolicy.mayAutoCommit(r)
                        ? "OK" : "synthetic wallet " + error + " " + lines);
            });
            String actual = result.poll(30, TimeUnit.SECONDS);
            if (!"OK".equals(actual)) throw new AssertionError(actual);
        }

        // Verify comma-grouped large amount + dark mode + sidebar handle + footer "申请退款" noise on fast path!
        Bitmap largeDark = Bitmap.createBitmap(1080, 2408, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(largeDark);
            c.drawColor(0xff191919);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            // Simulate a bright OEM sidebar handle on the left edge at height/2.
            p.setColor(0xffeeeeee);
            c.drawRect(0, 1140, 24, 1270, p);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(48);
            c.drawText("瑞幸咖啡旗舰店", 540, 520, p);
            p.setTextSize(100);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            c.drawText("-1,280.50", 540, 675, p);
            p.setTypeface(android.graphics.Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(42);
            String[] keys = {"当前状态", "商品", "商户全称", "支付时间", "支付方式", "交易单号", "商户单号"};
            String[] vals = {"支付成功", "年度咖啡礼盒", "瑞幸咖啡(中国)有限公司",
                    "2026-12-28 10:15:30", "零钱", "42000099887766554433", "20261228998877665544332211"};
            for (int i = 0; i < keys.length; i++) {
                p.setColor(0xff9a9a9a); c.drawText(keys[i], 70, 920 + i * 92, p);
                p.setColor(0xffeeeeee); c.drawText(vals[i], 330, 920 + i * 92, p);
            }
            // Footer section separated by a divider gap (must be ignored by section cutoff & BillTrigger).
            p.setColor(0xff9a9a9a);
            c.drawText("账单服务", 70, 1740, p);
            p.setColor(0xffeeeeee);
            c.drawText("对订单有疑惑  申请退款", 70, 1830, p);
            ArrayBlockingQueue<String> res = new ArrayBlockingQueue<>(1);
            AutobkOcrEngine.recognizeWallet(context, largeDark.copy(Bitmap.Config.ARGB_8888, false), false,
                    new WalletLabels(null), (lines, duration, error) -> {
                        String pkg = ParsedRecord.PKG_WECHAT;
                        ParsedRecord r = new RuleEngine().parse(new CaptureEvent(pkg, WechatBillRoute.WEB, lines,
                                ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                        res.offer(r != null && r.amountFen == 128050 && ParsedRecord.TYPE_EXPENSE.equals(r.type)
                                && "42000099887766554433".equals(r.tradeNo) ? "OK" : "largeDark " + error + " " + lines);
                    });
            String actual = res.poll(30, TimeUnit.SECONDS);
            if (!"OK".equals(actual)) throw new AssertionError(actual);
        } finally {
            largeDark.recycle();
        }

        // Verify unfolded foldable / square screen (e.g. Samsung Z Fold / Huawei Mate X 2176x1812) centered bill layout!
        Bitmap foldable = Bitmap.createBitmap(2176, 1812, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(foldable);
            c.drawColor(Color.WHITE);
            int colW = Math.round(1812 * 0.56f);
            int colLeft = (2176 - colW) / 2;
            c.save();
            c.translate(colLeft, 0);
            c.scale(colW / 1080f, 1812 / 2408f);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(Color.BLACK);
            p.setTextSize(48);
            c.drawText("星巴克咖啡", 540, 520, p);
            p.setTextSize(100);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            c.drawText("-38.00", 540, 675, p);
            p.setTypeface(android.graphics.Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(42);
            String[] keys = {"当前状态", "商品", "支付时间", "支付方式", "交易单号"};
            String[] vals = {"支付成功", "美式咖啡", "2026-12-28 09:15:00", "零钱", "42000011122233344455"};
            for (int i = 0; i < keys.length; i++) {
                p.setColor(Color.GRAY); c.drawText(keys[i], 70, 920 + i * 92, p);
                p.setColor(Color.BLACK); c.drawText(vals[i], 330, 920 + i * 92, p);
            }
            c.restore();
            ArrayBlockingQueue<String> res = new ArrayBlockingQueue<>(1);
            AutobkOcrEngine.recognizeWallet(context, foldable.copy(Bitmap.Config.ARGB_8888, false), false,
                    new WalletLabels(null), (lines, duration, error) -> {
                        String pkg = ParsedRecord.PKG_WECHAT;
                        ParsedRecord r = new RuleEngine().parse(new CaptureEvent(pkg, WechatBillRoute.WEB, lines,
                                ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                        res.offer(r != null && r.amountFen == 3800 && ParsedRecord.TYPE_EXPENSE.equals(r.type)
                                ? "OK" : "foldable " + error + " " + lines);
                    });
            String actual = res.poll(30, TimeUnit.SECONDS);
            if (!"OK".equals(actual)) throw new AssertionError(actual);
        } finally {
            foldable.recycle();
        }

        // Verify WechatPaySuccessLayout geometric pre-filter:
        // 1) WeChat Pay Success (light, dark, foldable) -> matched & OCR parses exact amount + merchant.
        // 2) MallIndexUIv2 (full-width green banner), Wallet Home (yellow coin), Password sheet -> REJECTED in <5ms (PAY_NOT_READY, 0 OCR).
        for (int variant = 0; variant < 3; variant++) {
            final int v = variant;
            Bitmap payBmp = drawWeChatPaySuccess(variant, 2850, "瑞幸咖啡", variant == 1, variant == 2);
            try {
                WechatPaySuccessLayout pl = WechatPaySuccessLayout.locate(payBmp);
                if (!pl.matched || pl.amount == null || pl.header == null) {
                    throw new AssertionError("WechatPaySuccessLayout missed variant=" + v);
                }
                ArrayBlockingQueue<String> res = new ArrayBlockingQueue<>(1);
                AutobkOcrEngine.recognizePaySuccess(context, payBmp.copy(Bitmap.Config.ARGB_8888, false), true,
                        (lines, duration, error) -> {
                            String pkg = ParsedRecord.PKG_WECHAT;
                            ParsedRecord r = new RuleEngine().parse(new CaptureEvent(pkg,
                                    "com.tencent.mm.framework.app.UIPageFragmentActivity", lines,
                                    ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                            boolean ok = error == null && r != null && r.amountFen == 2850
                                    && ParsedRecord.TYPE_EXPENSE.equals(r.type)
                                    && PaySuccessGate.matchesPaySuccess(r, lines)
                                    && !CapturePolicy.mayAutoCommit(r);
                            res.offer(ok ? "OK" : "paySuccess v" + v + " err=" + error + " lines=" + lines);
                        });
                String actual = res.poll(30, TimeUnit.SECONDS);
                if (!"OK".equals(actual)) throw new AssertionError(actual);
            } finally {
                payBmp.recycle();
            }
        }
        for (int negKind = 0; negKind < 3; negKind++) {
            Bitmap negPay = drawNegativePayScreen(negKind, false);
            try {
                if (WechatPaySuccessLayout.locate(negPay).matched) {
                    throw new AssertionError("WechatPaySuccessLayout false positive on negKind=" + negKind);
                }
                ArrayBlockingQueue<Boolean> nq = new ArrayBlockingQueue<>(1);
                AutobkOcrEngine.recognizePaySuccess(context, negPay.copy(Bitmap.Config.ARGB_8888, false), true,
                        (lines, duration, error) -> nq.offer(lines.isEmpty() && AutobkOcrEngine.PAY_NOT_READY.equals(error)));
                if (!Boolean.TRUE.equals(nq.poll(10, TimeUnit.SECONDS))) {
                    throw new AssertionError("recognizePaySuccess did not reject negKind=" + negKind);
                }
            } finally {
                negPay.recycle();
            }
        }
    }

    /** Multi-archetype front-loaded Pay-Success benchmark (WeChat + Alipay + negative Wallet/Mall/Password frames). */
    public static String benchmarkPaySuccess(Context context, int count) throws Exception {
        if (count < 4 || count > 600) throw new IllegalArgumentException("payBench range 4..600");
        long[] ms = new long[count];
        int[] correct = new int[4], total = new int[4]; // 0=wx light, 1=wx dark, 2=wx foldable, 3=alipay light/dark
        int wrong = 0, late = 0, negRejected = 0, negTotal = 0;
        RuleEngine parser = new RuleEngine();

        AutobkOcrEngine.ensureInitialized(context);
        PpOcrV5Engine engine = PpOcrV5Engine.getInstance(context);
        if (engine != null) engine.warmUp();

        String[] shops = {"瑞幸咖啡", "星巴克咖啡", "全家便利店", "美团外卖", "喜茶门店", "罗森便利店"};
        for (int i = 0; i < count; i++) {
            int kind = i % 4;
            int cents = (i % 10 == 0) ? (100000 + (i * 7919) % 499900) : (15 + (i * 1933) % 88765);
            String shop = shops[i % shops.length];
            boolean wechat = kind < 3;
            Bitmap frame = wechat
                    ? drawWeChatPaySuccess(i, cents, shop, kind == 1, kind == 2)
                    : drawAlipayPaySuccess(i, cents, shop, (i / 4) % 2 == 1);
            String pkg = wechat ? ParsedRecord.PKG_WECHAT : ParsedRecord.PKG_ALIPAY;
            String cls = wechat
                    ? "com.tencent.mm.framework.app.UIPageFragmentActivity"
                    : "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity";
            ArrayBlockingQueue<String> q = new ArrayBlockingQueue<>(1);
            long t0 = android.os.SystemClock.elapsedRealtime();
            AutobkOcrEngine.recognizePaySuccess(context, frame, wechat, (lines, elapsed, error) -> {
                if (error != null) { q.offer("err:" + error); return; }
                ParsedRecord r = parser.parse(new CaptureEvent(pkg, cls, lines,
                        ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                boolean ok = r != null && r.amountFen == cents && ParsedRecord.TYPE_EXPENSE.equals(r.type)
                        && PaySuccessGate.matchesPaySuccess(r, lines);
                q.offer(ok ? "ok" : (r == null ? "miss:" : "wrong:") + lines);
            });
            String ans = q.poll(12, TimeUnit.SECONDS);
            if (ans == null) throw new AssertionError("payBench timeout #" + i);
            ms[i] = android.os.SystemClock.elapsedRealtime() - t0;
            if (ms[i] >= 1000) late++;
            total[kind]++;
            if ("ok".equals(ans)) correct[kind]++;
            else {
                if (ans.startsWith("wrong:")) wrong++;
                android.util.Log.i("PayBench", "#" + i + " k=" + kind + " " + ans);
            }

            if (i % 8 == 7) {
                negTotal += 3;
                for (int nk = 0; nk < 3; nk++) {
                    Bitmap neg = drawNegativePayScreen(nk, (i / 8) % 2 == 1);
                    ArrayBlockingQueue<Boolean> nq = new ArrayBlockingQueue<>(1);
                    AutobkOcrEngine.recognizePaySuccess(context, neg, true, (lines, elapsed, error) ->
                            nq.offer(lines.isEmpty() && AutobkOcrEngine.PAY_NOT_READY.equals(error)));
                    if (Boolean.TRUE.equals(nq.poll(10, TimeUnit.SECONDS))) negRejected++;
                }
            }
        }
        long cold = ms[0];
        java.util.Arrays.sort(ms);
        return "wxLight/wxDark/wxFold/aliPay correct=" + java.util.Arrays.toString(correct)
                + " total=" + java.util.Arrays.toString(total)
                + " negReject=" + negRejected + "/" + negTotal
                + " wrong=" + wrong + " >=1s=" + late
                + " first/p50/p95/p99/max(ms)=" + cold + "/"
                + ms[(count - 1) / 2] + "/" + ms[(95 * count - 1) / 100] + "/"
                + ms[(99 * count - 1) / 100] + "/" + ms[count - 1];
    }

    private static Bitmap drawWeChatPaySuccess(int seed, int cents, String merchant, boolean dark, boolean foldable) {
        int w = foldable ? 2176 : new int[]{720, 1080, 1260}[seed % 3];
        int h = foldable ? 1812 : w * 20 / 9;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(dark ? 0xff191919 : Color.WHITE);
        c.save();
        if (foldable) {
            int colW = Math.round(h * 0.56f);
            int colLeft = (w - colW) / 2;
            c.translate(colLeft, 0);
            c.scale(colW / 1080f, h / 2408f);
        } else {
            c.scale(w / 1080f, w / 1080f);
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Centered WeChat-green #07C160 check circle + "支付成功" header
        p.setColor(0xff07c160);
        c.drawCircle(410, 318, 28, p);
        p.setColor(Color.WHITE);
        p.setStrokeWidth(7);
        c.drawLine(398, 318, 408, 328, p);
        c.drawLine(408, 328, 424, 308, p);
        p.setColor(0xff07c160);
        p.setTextSize(48);
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText("支付成功", 456, 336, p);

        int fg = dark ? 0xffeeeeee : 0xff151515;
        int gray = dark ? 0xff9a9a9a : 0xff888888;
        p.setColor(fg);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(50);
        c.drawText(merchant, 540, 560, p);

        String amt = cents >= 100000
                ? String.format(java.util.Locale.US, "¥%,d.%02d", cents / 100, cents % 100)
                : String.format(java.util.Locale.US, "¥%d.%02d", cents / 100, cents % 100);
        p.setTextSize(104);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        c.drawText(amt, 540, 720, p);
        p.setTypeface(android.graphics.Typeface.DEFAULT);

        p.setTextSize(38);
        p.setColor(gray);
        c.drawText("付款方式   零钱", 540, 860, p);

        // Bottom "完成" button (neutral outline, no green margins)
        p.setColor(dark ? 0xff2b2b2b : 0xfff2f2f2);
        c.drawRoundRect(330, 1850, 750, 1960, 16, 16, p);
        p.setColor(0xff07c160);
        p.setTextSize(46);
        c.drawText("完成", 540, 1922, p);
        c.restore();
        return bmp;
    }

    private static Bitmap drawAlipayPaySuccess(int seed, int cents, String merchant, boolean dark) {
        int w = new int[]{720, 1080}[seed % 2];
        int h = w * 20 / 9;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(dark ? 0xff14161a : 0xfff5f6fa);
        c.scale(w / 1080f, w / 1080f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xff1677ff);
        c.drawCircle(540, 290, 44, p);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(48);
        c.drawText("支付成功", 540, 395, p);

        int fg = dark ? 0xffeeeeee : 0xff111111;
        p.setColor(fg);
        p.setTextSize(48);
        c.drawText(merchant, 540, 520, p);
        String amt = cents >= 100000
                ? String.format(java.util.Locale.US, "¥%,d.%02d", cents / 100, cents % 100)
                : String.format(java.util.Locale.US, "¥%d.%02d", cents / 100, cents % 100);
        p.setTextSize(98);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        c.drawText(amt, 540, 665, p);
        p.setTypeface(android.graphics.Typeface.DEFAULT);
        p.setColor(dark ? 0xff9a9a9a : 0xff666666);
        p.setTextSize(38);
        c.drawText("付款方式：余额宝", 540, 780, p);
        p.setColor(0xff1677ff);
        p.setTextSize(44);
        c.drawText("完成", 540, 1780, p);
        return bmp;
    }

    private static Bitmap drawNegativePayScreen(int kind, boolean dark) {
        Bitmap bmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(dark ? 0xff191919 : 0xfff5f5f5);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int fg = dark ? 0xffeeeeee : 0xff151515;
        if (kind == 0) {
            // MallIndexUIv2: full-width WeChat-green header card touching both margins!
            p.setColor(0xff07c160);
            c.drawRoundRect(32, 220, 1048, 560, 24, 24, p);
            p.setColor(Color.WHITE);
            p.setTextSize(46);
            c.drawText("收付款", 220, 410, p);
            c.drawText("钱包", 740, 410, p);
            p.setTextSize(38);
            c.drawText("¥1,234.56", 700, 480, p);
        } else if (kind == 1) {
            // Wallet Home / Balance: yellow coin icon, no green header!
            p.setColor(0xfff5a623);
            c.drawCircle(540, 420, 64, p);
            p.setColor(fg);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(46);
            c.drawText("我的零钱", 540, 560, p);
            p.setTextSize(102);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            c.drawText("¥2,468.00", 540, 710, p);
        } else {
            // Password checkout sheet: dark backdrop + white dialog + 6 password boxes, no green badge!
            c.drawColor(0xff444444);
            p.setColor(Color.WHITE);
            c.drawRoundRect(110, 520, 970, 1220, 24, 24, p);
            p.setColor(Color.BLACK);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(44);
            c.drawText("请输入支付密码", 540, 620, p);
            p.setTextSize(88);
            c.drawText("¥99.00", 540, 820, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            c.drawRect(190, 940, 890, 1060, p);
        }
        return bmp;
    }

    /** Multi-archetype WeChat MMWebViewUI bill benchmark (accuracy >= 99.5% & < 1s fast path). */
    public static String benchmarkWalletBills(Context context, int count) throws Exception {
        if (count < 4 || count > 600) throw new IllegalArgumentException("walletBench range 4..600");
        long[] ms = new long[count];
        int[] correct = new int[4], total = new int[4];
        int wrong = 0, late = 0, negRejected = 0, negTotal = 0;
        RuleEngine parser = new RuleEngine();
        WalletLabels sessionLabels = new WalletLabels(null);

        // Warm up once before timing steady-state fast path.
        AutobkOcrEngine.ensureInitialized(context);
        PpOcrV5Engine engine = PpOcrV5Engine.getInstance(context);
        if (engine != null) engine.warmUp();

        for (int i = 0; i < count; i++) {
            int kind = i % 4; // 0=merchant std/comma, 1=large-font/wrapped merchant, 2=packet debit/credit, 3=packet refund
            int cents = (kind == 0 && i % 8 == 0)
                    ? (100000 + (i * 7919) % 899900) // >= 1,000.00 comma-formatted!
                    : (5 + (i * 1933) % 98765);
            boolean income = (kind == 2 && (i / 4) % 2 == 1) || kind == 3;
            Bitmap frame = drawWalletBill(i, kind, cents, income);
            ArrayBlockingQueue<String> q = new ArrayBlockingQueue<>(1);
            long t0 = android.os.SystemClock.elapsedRealtime();
            AutobkOcrEngine.recognizeWallet(context, frame, false, sessionLabels, (lines, elapsed, error) -> {
                if (error != null) { q.offer("err:" + error); return; }
                ParsedRecord r = parser.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, WechatBillRoute.WEB, lines,
                        ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(ParsedRecord.PKG_WECHAT));
                boolean ok = r != null && r.amountFen == cents
                        && (income ? ParsedRecord.TYPE_INCOME : ParsedRecord.TYPE_EXPENSE).equals(r.type)
                        && (kind != 3 || "refund".equals(r.eventKind()));
                q.offer(ok ? "ok" : (r == null ? "miss:" : "wrong:") + lines);
            });
            String ans = q.poll(12, TimeUnit.SECONDS);
            if (ans == null) throw new AssertionError("walletBench timeout #" + i);
            ms[i] = android.os.SystemClock.elapsedRealtime() - t0;
            if (ms[i] >= 1000) late++;
            total[kind]++;
            if ("ok".equals(ans)) correct[kind]++;
            else {
                if (ans.startsWith("wrong:")) wrong++;
                android.util.Log.i("WalletBench", "#" + i + " k=" + kind + " " + ans);
            }

            // Interleave negative pages every 10 frames (list, loading, non-bill H5 article with price).
            if (i % 10 == 9) {
                negTotal += 3;
                for (int nk = 0; nk < 3; nk++) {
                    Bitmap neg = drawNegativeWeb(nk, (i / 10) % 2 == 1);
                    ArrayBlockingQueue<Boolean> nq = new ArrayBlockingQueue<>(1);
                    final int negKind = nk;
                    AutobkOcrEngine.recognizeWallet(context, neg, false, new WalletLabels(null), (lines, elapsed, error) -> {
                        boolean rejected = (negKind == 0 && AutobkOcrEngine.WALLET_LIST.equals(error))
                                || (negKind == 1 && AutobkOcrEngine.WALLET_LOADING.equals(error))
                                || (negKind == 2 && (AutobkOcrEngine.WALLET_NOT_READY.equals(error) || lines.isEmpty()));
                        nq.offer(rejected);
                    });
                    if (Boolean.TRUE.equals(nq.poll(10, TimeUnit.SECONDS))) negRejected++;
                }
            }
        }
        long cold = ms[0];
        java.util.Arrays.sort(ms);
        return "std/bigFont/packet/refund correct=" + java.util.Arrays.toString(correct)
                + " total=" + java.util.Arrays.toString(total)
                + " negReject=" + negRejected + "/" + negTotal
                + " wrong=" + wrong + " >=1s=" + late
                + " first/p50/p95/p99/max(ms)=" + cold + "/"
                + ms[(count - 1) / 2] + "/" + ms[(95 * count - 1) / 100] + "/"
                + ms[(99 * count - 1) / 100] + "/" + ms[count - 1];
    }

    private static Bitmap drawWalletBill(int i, int kind, int cents, boolean income) {
        int width = new int[]{720, 1080, 1260, 1080}[i / 4 % 4];
        Bitmap frame = Bitmap.createBitmap(width, width * 20 / 9, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(frame);
        c.scale(width / 1080f, width / 1080f);
        boolean dark = (i / 16) % 2 != 0;
        c.drawColor(dark ? 0xff191919 : Color.WHITE);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int fg = dark ? 0xffeeeeee : 0xff151515;
        int gray = dark ? 0xff9a9a9a : 0xff888888;
        boolean bigFont = kind == 1;
        String amtNum = cents >= 100000
                ? String.format(java.util.Locale.US, "%,d.%02d", cents / 100, cents % 100)
                : String.format(java.util.Locale.US, "%d.%02d", cents / 100, cents % 100);
        String signedAmt = (income ? "+" : "-") + amtNum;

        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(fg);
        p.setTextSize(bigFont ? 54 : 46);
        if (kind == 0) {
            c.drawText("瑞幸咖啡", 540, 520, p);
        } else if (kind == 1) {
            c.drawText("深圳南山科技园", 540, 465, p);
            c.drawText("便利蜂精选超市", 540, 535, p);
        } else if (kind == 2) {
            c.drawText(income ? "微信红包-来自好友" : "微信红包-发给好友", 540, 520, p);
        } else {
            c.drawText("微信红包-退款", 540, 520, p);
        }

        p.setTextSize(bigFont ? 108 : 96);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        c.drawText(signedAmt, 540, bigFont ? 690 : 670, p);
        p.setTypeface(android.graphics.Typeface.DEFAULT);

        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(bigFont ? 48 : 40);
        int valX = bigFont ? 360 : 310;
        int rowStep = bigFont ? 102 : 90;
        String idSuffix = String.format(java.util.Locale.US, "%06d", i);
        String[] keys;
        String[] vals;
        if (kind == 3) {
            keys = new String[]{"退款状态", "退款时间", "退款方式", "退款单号", "原订单"};
            vals = new String[]{"已退款", "2026年12月28日 09:41:16", "零钱", "101234567890" + idSuffix, "查看"};
        } else if (kind == 2) {
            keys = income
                    ? new String[]{"当前状态", "红包详情", "收款时间", "交易单号", "商户单号"}
                    : new String[]{"当前状态", "红包详情", "支付时间", "支付方式", "交易单号", "商户单号"};
            vals = income
                    ? new String[]{"已存入零钱", "恭喜发财", "2026-12-28 11:20:05", "42000011223344" + idSuffix, "99887766554433221100" + idSuffix}
                    : new String[]{"支付成功", "恭喜发财", "2026-12-28 11:20:05", "零钱", "42000011223344" + idSuffix, "99887766554433221100" + idSuffix};
        } else {
            keys = new String[]{"当前状态", "商品", "商户全称", "支付时间", "支付方式", "交易单号", "商户单号"};
            vals = new String[]{"支付成功", "日常消费商品", "示例商户有限公司",
                    "2026-12-28 12:30:45", "零钱", "42000055667788" + idSuffix, "2026122811223344556677" + idSuffix};
        }
        int y = 920;
        for (int r = 0; r < keys.length; r++) {
            p.setColor(gray); c.drawText(keys[r], 70, y + r * rowStep, p);
            p.setColor(fg); c.drawText(vals[r], valX, y + r * rowStep, p);
        }
        // Realistic WeChat footer section below a clear section gap (must not corrupt or slow down OCR).
        int footerY = y + keys.length * rowStep + 140;
        if (footerY + 120 < 2300) {
            p.setColor(gray); c.drawText("账单服务", 70, footerY, p);
            p.setColor(fg); c.drawText("对订单有疑惑   申请退款", 70, footerY + 86, p);
        }
        return frame;
    }

    private static Bitmap drawNegativeWeb(int kind, boolean dark) {
        Bitmap bmp = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(dark ? 0xff191919 : Color.WHITE);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int fg = dark ? 0xffeeeeee : 0xff222222;
        if (kind == 0) {
            // Bill list with repeating left icons + right amounts.
            p.setColor(fg);
            for (int y = 340; y < 1400; y += 150) {
                c.drawRect(30, y, 112, y + 82, p);
                c.drawRect(590, y, 690, y + 30, p);
            }
        } else if (kind == 1) {
            // Blank loading skeleton (< 4 rows).
            p.setColor(0xff888888);
            c.drawText("加载中...", 290, 720, p);
        } else {
            // Non-bill H5 article / FAQ mentioning prices & "支付成功".
            p.setColor(fg);
            p.setTextSize(34);
            String[] paras = {
                "微信公众号精选文章：如何规划月度家庭开支",
                "很多读者问支付成功 ¥199.00 后如何统计餐饮支出，",
                "其实只要在每天睡前花一分钟复盘就能看清结构。",
                "常见问题解答：为什么账单分类经常不准确？",
                "点击下方阅读原文查看更多理财案例与客服帮助。",
                "本文仅代表作者个人观点，不构成任何投资建议。"
            };
            for (int r = 0; r < paras.length; r++) {
                c.drawText(paras[r], 36, 300 + r * 90, p);
            }
        }
        return bmp;
    }

    private static void checkSkipped(Context context, Bitmap source, String expected) throws Exception {
        ArrayBlockingQueue<Boolean> result = new ArrayBlockingQueue<>(1);
        Bitmap frame = source.copy(Bitmap.Config.ARGB_8888, false);
        AutobkOcrEngine.recognizeWallet(context, frame, false, new WalletLabels(null), (lines, duration, error) ->
                result.offer(lines.isEmpty() && expected.equals(error) && frame.isRecycled()));
        if (!Boolean.TRUE.equals(result.poll(10, TimeUnit.SECONDS))) throw new AssertionError(expected);
    }
}
