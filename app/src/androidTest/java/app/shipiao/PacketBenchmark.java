package app.shipiao;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import app.shipiao.autobk.*;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in, local fixtures only. Measures bitmap-to-decision, not window delivery or overlay latency. */
final class PacketBenchmark {
    static String run(Context ctx, int count) throws Exception {
        if (count < 3 || count > 2000) throw new IllegalArgumentException("packetBench range 3..2000");
        long[] ms = new long[count];
        int[] correct = new int[3], total = new int[3];
        int wrong = 0, late = 0;
        String pkg = ParsedRecord.PKG_WECHAT;
        RuleEngine parser = new RuleEngine();
        for (int i = 0; i < count; i++) {
            int kind = i % 3;
            int cents = 1 + (i / 3 * 937) % 19999;
            Bitmap frame = draw(i, kind, cents);
            BlockingQueue<String> result = new LinkedBlockingQueue<>();
            long start = SystemClock.elapsedRealtime();
            AutobkOcrEngine.recognizePacket(ctx, frame, (lines, elapsed, error) -> {
                if (error != null) { result.offer("error"); return; }
                ParsedRecord r = parser.parse(new CaptureEvent(pkg, "LuckyMoneyNewDetailUI", lines,
                        ParsedRecord.CH_OCR, System.currentTimeMillis()), Collections.singleton(pkg));
                result.offer(r == null ? "miss " + lines : r.isPacket() && r.amountFen == cents &&
                        (kind == 0 ? ParsedRecord.TYPE_INCOME : ParsedRecord.TYPE_EXPENSE).equals(r.type)
                        ? "ok" : "wrong " + lines);
            });
            String answer = result.poll(12, TimeUnit.SECONDS);
            if (answer == null) throw new AssertionError("timeout #" + i);
            ms[i] = SystemClock.elapsedRealtime() - start;
            if (ms[i] >= 1000) late++;
            total[kind]++;
            if ("ok".equals(answer)) correct[kind]++;
            else {
                if (answer.startsWith("wrong")) wrong++;
                android.util.Log.i("PacketFixture", "#" + i + " " + answer);
            }
        }
        long cold = ms[0];
        Arrays.sort(ms);
        return "received/waiting/claimed correct=" + Arrays.toString(correct) + " total=" + Arrays.toString(total)
                + " wrong=" + wrong + " >=1s=" + late + " first/p50/p95/p99/max(ms)=" + cold + "/"
                + ms[(count - 1) / 2] + "/" + ms[(95 * count - 1) / 100] + "/"
                + ms[(99 * count - 1) / 100] + "/" + ms[count - 1];
    }

    private static Bitmap draw(int i, int kind, int cents) {
        int width = new int[]{720, 1080, 1260, 1080}[i / 3 % 4];
        Bitmap frame = Bitmap.createBitmap(width, width * 20 / 9, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(frame);
        c.scale(width / 1080f, width / 1080f);
        boolean dark = i / 12 % 2 != 0;
        c.drawColor(dark ? 0xff191919 : Color.WHITE);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int fg = dark ? 0xffeeeeee : 0xff151515;
        int gray = dark ? 0xff9a9a9a : 0xffababab;
        p.setColor(0xffee5242);
        c.drawOval(-180, -350, 1260, 302, p);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(fg);
        p.setTextSize(50);
        c.drawText("朋友的红包", 540, 460, p);
        p.setColor(gray);
        p.setTextSize(39);
        c.drawText("恭喜发财，大吉大利", 540, 544, p);
        String amount = String.format(Locale.US, "%d.%02d", cents / 100, cents % 100);
        if (kind == 0) {
            p.setColor(0xffccaa72);
            p.setTextSize(151);
            float right = 510 + p.measureText(amount) / 2;
            c.drawText(amount, 510, 762, p);
            p.setTextSize(40);
            c.drawText("元", right + 35, 762, p);
            c.drawText("已存入零钱，可用于发红包", 540, 852, p);
            c.drawText("回复表情到聊天", 540, 1010, p);
        } else {
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(36);
            c.drawText(kind == 1 ? "红包金额" + amount + "元，等待对方领取" : "1个红包共" + amount + "元", 42, 732, p);
            if (kind == 1) c.drawText("未领取的红包，将于24小时后发起退款", 206, 2250, p);
            else {
                p.setColor(fg);
                p.setTextSize(46);
                c.drawText("小陈", 150, 860, p);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(amount + "元", 1030, 860, p);
                p.setTextAlign(Paint.Align.LEFT);
                p.setColor(gray);
                p.setTextSize(36);
                c.drawText("12:38", 150, 926, p);
            }
        }
        return frame;
    }
}
