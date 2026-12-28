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
    private final AutobkConfig cfg;
    private final Executor worker;
    private WechatBillRoute route;
    private long bootstrapUntil, epoch, visit, start, nextShot, pausedSince;
    private int captures, throttles;
    private boolean automatic, continuous, manual, busy, done, useDetector;

    WechatBillWatch(AccessibilityService service, Executor worker) {
        this.service = service;
        this.worker = worker;
        cfg = new AutobkConfig(service);
    }

    void stop() {
        epoch++;
        handler.removeCallbacks(tick); // queued frame callbacks must still recycle their images
        route = null;
        automatic = manual = busy = false;
        pausedSince = visit = 0;
    }

    private boolean enabled() {
        return cfg.walletCompat() && cfg.isEnabled() && cfg.isWeChatAllowed()
                && cfg.isOcrCaptureEnabled() && cfg.usageAllowed();
    }

    void onScene(String cls) {
        if (!WechatBillRoute.entry(cls) || !enabled() || !cfg.trusted(PKG_WECHAT)) return;
        if (automatic && refresh() && route.inWallet(System.currentTimeMillis(), continuous)) return;
        stop();
        route = new WechatBillRoute();
        automatic = true;
        continuous = cfg.walletSession();
        // UsageStats can trail the accessibility event that starts this check.
        bootstrapUntil = SystemClock.uptimeMillis() + 1000;
        log("WX_WALLET_WATCH");
        schedule(0);
    }

    boolean requestManual() {
        if (!enabled() || !awake() || !cfg.trusted(PKG_WECHAT) || busy || manual) return false;
        if (route == null) {
            route = new WechatBillRoute();
            // Only on a tile click, look back for an unchanged foreground Activity.
            // Do not start an automatic watch from this history.
            if (!readEvents(WechatBillRoute.LIMIT_MS) || route.cursor() == 0 && !readEvents(86_400_000L)) {
                stop();
                return false;
            }
        }
        long current = refresh() ? route.manualVisit(System.currentTimeMillis()) : 0;
        if (current == 0) {
            if (!automatic) stop();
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
        long from = route.cursor() == 0 ? now - initialSpan : route.cursor();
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
        if (!enabled() || !awake() || !refresh()) { stop(); return; }
        long now = System.currentTimeMillis();
        long up = SystemClock.uptimeMillis();
        if (manual && (done || visit != route.manualVisit(now))) {
            manual = false;
            if (!automatic) { stop(); return; }
        }
        if (!manual) {
            if (!route.inWallet(now, continuous)) {
                if (up < bootstrapUntil) schedule(90);
                else stop();
                return;
            }
            bootstrapUntil = 0;
            if (route.paused()) {
                if (pausedSince == 0) pausedSince = up;
                if (up - pausedSince > 2000) { stop(); return; }
            } else pausedSince = 0;
            long current = route.candidate(now, continuous);
            if (visit != current) begin(current, up - (now - current));
        }
        if (visit == 0 || done || busy) { schedule(busy ? 100 : 210); return; }
        long age = up - start;
        long target = Math.max(nextShot - start, WechatBillRoute.shotTarget(captures));
        if (age > 5500) {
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
        if (!clear || !refresh()) return false;
        long now = System.currentTimeMillis();
        return visit > 0 && visit == (manual ? route.manualVisit(now) : route.candidate(now, continuous));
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
                    boolean fast = !useDetector;
                    AutobkOcrEngine.Callback reply = (lines, duration, error) -> {
                        if (token != epoch) return;
                        busy = false;
                        if (!safe()) { finish(false); return; }
                        handle(lines, error, shot, fast);
                    };
                    if (fast) AutobkOcrEngine.recognizeWallet(service, image, manual, reply);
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
        useDetector = captures >= 2 && !AutobkOcrEngine.WALLET_LOADING.equals(error)
                && !AutobkOcrEngine.BUSY_ERROR.equals(error);
        if (!fast || manual || captures >= 5) finish(false);
        else schedule(0);
    }

    private void log(String tag) {
        if (cfg.isDebugLogEnabled()) new AutobkStore(service).log(tag);
    }
}
