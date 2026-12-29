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
            checkSkipped(context, empty, AutobkOcrEngine.WALLET_NOT_READY);
        } finally {
            empty.recycle();
        }
        for (boolean manual : new boolean[]{false, true}) {
            Bitmap frame = syntheticBill.copy(Bitmap.Config.ARGB_8888, false);
            ArrayBlockingQueue<String> result = new ArrayBlockingQueue<>(1);
            AutobkOcrEngine.recognizeWallet(context, frame, manual, (lines, duration, error) -> {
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
    }

    private static void checkSkipped(Context context, Bitmap source, String expected) throws Exception {
        ArrayBlockingQueue<Boolean> result = new ArrayBlockingQueue<>(1);
        Bitmap frame = source.copy(Bitmap.Config.ARGB_8888, false);
        AutobkOcrEngine.recognizeWallet(context, frame, false, (lines, duration, error) ->
                result.offer(lines.isEmpty() && expected.equals(error) && frame.isRecycled()));
        if (!Boolean.TRUE.equals(result.poll(10, TimeUnit.SECONDS))) throw new AssertionError(expected);
    }
}
