package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;
import java.util.List;
import java.util.concurrent.Executor;
import static app.shipiao.autobk.ParsedRecord.PKG_WECHAT;

/** Opt-in compatibility path for a wallet that disappears from the accessibility window list. */
final class WechatBillWatch {
    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::poll;
    private final Runnable checkWindows = this::checkWindows;
    private final AutobkConfig cfg;
    private final Executor worker;
    private WechatBillRoute route;
    private long bootstrapUntil, epoch, visit, start, nextShot, pausedSince;
    private int captures, throttles;
    private boolean automatic, continuous, direct, manual, busy, done, useDetector;
    private long lastRead;

    WechatBillWatch(AccessibilityService service, Executor worker) {
        this.service = service;
        this.worker = worker;
        cfg = new AutobkConfig(service);
    }

    void stop() {
        handler.removeCallbacks(checkWindows);
        endVisit();
    }

    private void endVisit() {
        epoch++;
        handler.removeCallbacks(tick); // queued frame callbacks must still recycle their images
        route = null;
        automatic = direct = manual = busy = false;
        lastRead = 0;
        pausedSince = visit = 0;
    }

    private boolean enabled() {
        return cfg.walletCompat() && cfg.isEnabled() && cfg.isWeChatAllowed()
                && cfg.isOcrCaptureEnabled() && cfg.usageAllowed();
    }

    // On some devices switching back to the hidden WebView produces NO WeChat
    // accessibility event at all. Only inspect window types while idle. Do not
    // query usage for a visible application, read its nodes or take a snapshot.
    void armDirect() {
        handler.removeCallbacks(checkWindows);
        if (cfg.webBill() && cfg.isEnabled() && cfg.isWeChatAllowed()
                && cfg.isOcrCaptureEnabled() && cfg.trusted(PKG_WECHAT)) handler.post(checkWindows);
    }

    private void checkWindows() {
        if (!cfg.webBill()) return;
        boolean screenOn = awake();
        if (!running() && screenOn && onlySystemWindows() && enabled()) {
            route = new WechatBillRoute();
            if (readEvents(2500) && route.webVisit(System.currentTimeMillis()) != 0
                    && cfg.trusted(PKG_WECHAT)) {
                automatic = direct = true;
                log("WX_WEB_WATCH");
                schedule(0);
            } else endVisit();
        }
        handler.postDelayed(checkWindows, screenOn ? 410 : 1500);
    }

    void onScene(String cls) {
        if (automatic || manual || (!cfg.webBill() && !WechatBillRoute.entry(cls))
                || !enabled() || !awake() || !cfg.trusted(PKG_WECHAT)) return;
        endVisit();
        route = new WechatBillRoute();
        automatic = true;
        continuous = cfg.walletSession();
        direct = cfg.webBill();
        // UsageStats can trail the accessibility event that starts this check.
        bootstrapUntil = SystemClock.uptimeMillis() + 1000;
        log(direct ? "WX_WEB_WATCH" : "WX_WALLET_WATCH");
        schedule(0);
    }

    boolean running() { return automatic || manual; }

    boolean requestManual() {
        if (!enabled() || !awake() || !cfg.trusted(PKG_WECHAT) || busy || manual) return false;
        if (route == null) {
            route = new WechatBillRoute();
            // Only on a tile click, look back for an unchanged foreground Activity.
            // Do not start an automatic watch from this history.
            if (!readEvents(WechatBillRoute.LIMIT_MS) || route.cursor() == 0 && !readEvents(86_400_000L)) {
                endVisit();
                return false;
            }
        }
        long current = refresh() ? route.webVisit(System.currentTimeMillis()) : 0;
        if (current == 0) {
            if (!automatic) endVisit();
            return false;
        }
        manual = true;
        begin(current, SystemClock.uptimeMillis());
        log("BILL_MANUAL");
        schedule(320);
        return true;
    }

    private boolean refresh() { return readEvents(WechatBillRoute.LIMIT_MS); }

    private boolean readEvents(long initialSpan) {
        long now = System.currentTimeMillis();
        if (lastRead > now) return false;
        long from = route.cursor() == 0 ? now - initialSpan : Math.max(route.cursor(), lastRead - 2000);
        if (from > now) return false;
        try {
            UsageStatsManager mgr = service.getSystemService(UsageStatsManager.class);
            UsageEvents events = mgr.queryEvents(from, now + 1);
            if (events == null) return false;
            UsageEvents.Event e = new UsageEvents.Event();
            long stamp = -1;
            int index = 0;
            while (events.getNextEvent(e)) {
                if (stamp != e.getTimeStamp()) { stamp = e.getTimeStamp(); index = 0; }
                int type = e.getEventType();
                if (type != UsageEvents.Event.ACTIVITY_RESUMED && type != UsageEvents.Event.ACTIVITY_PAUSED
                        && type != UsageEvents.Event.SCREEN_NON_INTERACTIVE && type != UsageEvents.Event.KEYGUARD_SHOWN)
                    continue;
                if (!route.advance(stamp, ++index)) continue;
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    boolean wx = PKG_WECHAT.equals(e.getPackageName());
                    route.resume(wx, wx ? e.getClassName() : null, stamp);
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) route.pause();
                else route.reset();
            }
            lastRead = now;
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    private boolean awake() {
        return service.getSystemService(PowerManager.class).isInteractive()
                && !service.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void schedule(long delay) {
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, delay);
    }

    private void begin(long current, long since) {
        epoch++;
        visit = current;
        start = since;
        captures = throttles = 0;
        busy = done = useDetector = false;
    }

    private void poll() {
        if (!enabled() || direct && !cfg.webBill() || !awake() || !refresh()) { endVisit(); return; }
        long now = System.currentTimeMillis();
        long up = SystemClock.uptimeMillis();
        if (manual && (done || visit != route.webVisit(now))) {
            manual = false;
            if (!automatic) { endVisit(); return; }
        }
        if (!manual) {
            if (!(direct ? route.inWechat(now) : route.inWallet(now, continuous))) {
                if (up < bootstrapUntil) schedule(90);
                else endVisit();
                return;
            }
            bootstrapUntil = 0;
            if (route.paused()) {
                if (pausedSince == 0) pausedSince = up;
                if (up - pausedSince > 2000) { endVisit(); return; }
            } else pausedSince = 0;
            long current = direct ? route.webVisit(now) : route.candidate(now, continuous);
            if (visit != current) begin(current, up - (now - current));
        }
        if (visit == 0 || done || busy) { schedule(busy ? 100 : visit == 0 && direct ? 380 : 210); return; }
        long age = up - start;
        long target = Math.max(nextShot - start, WechatBillRoute.shotTarget(captures));
        if (age > 5500) {
            if (captures == 0) log("WX_WEB_WINDOW_SKIP");
            finish(false);
        } else if (age >= target && up >= nextShot && !AutobkOcrEngine.isBusy() && safe()) {
            busy = true;
            capture(epoch, up);
        }
        schedule(age >= target ? 85 : Math.min(100, target - age));
    }

    // No keyboard, overlay, focused system window or secondary display is accepted.
    private boolean safe() {
        if (!enabled() || !awake() || ConfirmOverlayManager.isShowing() || !cfg.trusted(PKG_WECHAT)) return false;
        if (!onlySystemWindows() || !refresh()) return false;
        long now = System.currentTimeMillis();
        if (direct && !cfg.webBill()) return false;
        return visit > 0 && visit == (manual || direct ? route.webVisit(now) : route.candidate(now, continuous));
    }

    private boolean onlySystemWindows() {
        List<AccessibilityWindowInfo> windows = service.getWindows();
        if (windows == null || windows.isEmpty()) return false;
        boolean clear = true;
        for (AccessibilityWindowInfo w : windows) {
            if (w == null) { clear = false; continue; }
            try {
                if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM || w.isFocused() || w.isActive()
                        || w.getDisplayId() != Display.DEFAULT_DISPLAY) clear = false;
            } finally { w.recycle(); }
        }
        return clear;
    }

    private void finish(boolean hit) {
        done = true;
        if (!hit && manual) Toast.makeText(service, "未识别到单笔账单，请尝试截图补记", Toast.LENGTH_SHORT).show();
    }

    private void capture(long token, long shot) {
        nextShot = shot + 380;
        AccessibilityService.TakeScreenshotCallback callback = new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onFailure(int code) {
                handler.post(() -> {
                    if (token != epoch) return;
                    busy = false;
                    if (code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && ++throttles <= 2)
                        nextShot = shot + 1050;
                    else {
                        log("WX_WALLET_BLOCKED");
                        finish(false);
                    }
                });
            }

            @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                Bitmap image = AutobkAccessibilityService.copyFrame(result);
                handler.post(() -> {
                    if (token != epoch || image == null || !safe()) {
                        if (image != null) image.recycle();
                        if (token == epoch) { busy = false; finish(false); }
                        return;
                    }
                    captures++;
                    // Cross-entry web pages must pass layout gating on EVERY frame.
                    boolean fast = direct || !useDetector;
                    AutobkOcrEngine.Callback reply = (lines, duration, error) -> {
                        if (token != epoch) return;
                        busy = false;
                        if (!safe()) { finish(false); return; }
                        handle(lines, error, shot, fast);
                    };
                    if (fast) AutobkOcrEngine.recognizeWallet(service, image, manual && !direct, reply);
                    else AutobkOcrEngine.recognize(service, image, true, reply);
                });
            }
        };
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, worker, callback);
            log(captures == 0 ? "WX_WALLET_SHOT" : "WX_WALLET_RETRY");
        } catch (RuntimeException unavailable) {
            callback.onFailure(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR);
        }
    }

    private void handle(List<String> lines, String error, long shot, boolean fast) {
        if (AutobkOcrEngine.WALLET_LIST.equals(error) && captures == 1 && !manual) {
            schedule(0); // the previous list can still be visible during the opening animation
            return;
        }
        if (AutobkOcrEngine.WALLET_LIST.equals(error) || AutobkAccessibilityService.sensitive(lines)
                || BillTrigger.blocked(BillTrigger.compact(lines))) {
            log("WX_WALLET_SKIP");
            finish(false);
            return;
        }
        if (error != null) {
            if (AutobkOcrEngine.WALLET_LOADING.equals(error)) log("WX_WALLET_LOADING");
            else if (AutobkOcrEngine.WALLET_NOT_READY.equals(error)) log("WX_WALLET_READY");
            else if (!AutobkOcrEngine.BUSY_ERROR.equals(error)) log("DETAIL_OCR_ERROR");
        } else {
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(PKG_WECHAT)).parse(
                    new CaptureEvent(PKG_WECHAT, WechatBillRoute.WEB, lines,
                            ParsedRecord.CH_OCR, manual ? System.currentTimeMillis() : visit), cfg.getWhitelistPackages());
            if (r != null) {
                finish(true);
                AutobkStore store = new AutobkStore(service);
                store.logBillTiming(shot - start, SystemClock.uptimeMillis() - shot);
                if (fast && !manual) store.log("WX_WALLET_FAST");
                store.log("WX_WALLET_HIT");
                ConfirmOverlayManager.dispatchCandidate(service, r, cfg, store, start, true);
                return;
            }
            String text = BillTrigger.compact(lines);
            log(lines.isEmpty() ? "BILL_OCR_EMPTY"
                    : !BillTrigger.evidence(PKG_WECHAT, text) ? "WX_WALLET_FIELDS"
                    : !BillTrigger.settled(text) ? "WX_WALLET_STATUS" : "WX_WALLET_MISS");
        }
        // A blank WebView isn't a recognition failure. Keep the cheap recognizer
        // for the first populated frame even if loading took multiple captures.
        if (direct && captures >= 2 && AutobkOcrEngine.WALLET_NOT_READY.equals(error)) {
            log("WX_WEB_LAYOUT_SKIP");
            finish(false);
            return;
        }
        useDetector = !direct && captures >= 2 && !AutobkOcrEngine.WALLET_LOADING.equals(error)
                && !AutobkOcrEngine.BUSY_ERROR.equals(error);
        if (!fast || manual || captures >= 5) finish(false);
        else schedule(0);
    }

    private void log(String tag) {
        if (cfg.isDebugLogEnabled()) new AutobkStore(service).log(tag);
    }
}
