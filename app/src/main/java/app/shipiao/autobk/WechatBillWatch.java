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
import java.util.List;
import java.util.concurrent.Executor;
import static app.shipiao.autobk.ParsedRecord.PKG_WECHAT;

/** Opt-in compatibility path for a wallet that disappears from the accessibility window list. */
final class WechatBillWatch {
    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AutobkConfig cfg;
    private final Executor worker;
    private long epoch, expires, processed;
    private boolean busy;

    WechatBillWatch(AccessibilityService service, Executor worker) {
        this.service = service;
        this.worker = worker;
        cfg = new AutobkConfig(service);
    }

    void stop() {
        epoch++;
        handler.removeCallbacksAndMessages(null);
        expires = 0;
        busy = false;
    }

    private boolean enabled() {
        return cfg.walletCompat() && cfg.isEnabled() && cfg.isWeChatAllowed()
                && cfg.isOcrCaptureEnabled() && cfg.usageAllowed();
    }

    void onScene(String cls) {
        if (expires != 0 || !WechatBillRoute.entry(cls) || !enabled() || !cfg.trusted(PKG_WECHAT)) return;
        if (!route().inWallet(System.currentTimeMillis())) return;
        expires = SystemClock.elapsedRealtime() + WechatBillRoute.LIMIT_MS;
        log("WX_WALLET_WATCH");
        handler.post(this::poll);
    }

    private WechatBillRoute route() {
        WechatBillRoute route = new WechatBillRoute();
        long now = System.currentTimeMillis();
        try {
            UsageStatsManager mgr = service.getSystemService(UsageStatsManager.class);
            UsageEvents events = mgr.queryEvents(now - WechatBillRoute.LIMIT_MS, now + 1);
            UsageEvents.Event e = new UsageEvents.Event();
            while (events != null && events.getNextEvent(e)) {
                switch (e.getEventType()) {
                    case UsageEvents.Event.ACTIVITY_RESUMED:
                        boolean wx = PKG_WECHAT.equals(e.getPackageName());
                        route.resume(wx, wx ? e.getClassName() : null, e.getTimeStamp());
                        break;
                    case UsageEvents.Event.ACTIVITY_PAUSED:
                        route.pause();
                        break;
                    case UsageEvents.Event.SCREEN_NON_INTERACTIVE:
                    case UsageEvents.Event.KEYGUARD_SHOWN:
                        route.reset();
                        break;
                }
            }
        } catch (RuntimeException unavailable) { route.reset(); }
        return route;
    }

    private boolean awake() {
        return service.getSystemService(PowerManager.class).isInteractive()
                && !service.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void poll() {
        if (SystemClock.elapsedRealtime() >= expires || !enabled() || !awake()) { stop(); return; }
        WechatBillRoute current = route();
        long now = System.currentTimeMillis();
        if (!current.inWallet(now)) { stop(); return; }
        long visit = current.candidate(now);
        long age = now - visit;
        if (!busy && visit > processed && age >= 580 && age < 1900 && !ConfirmOverlayManager.isShowing()) {
            if (safe(visit)) {
                processed = visit;
                busy = true;
                capture(epoch, visit, SystemClock.uptimeMillis() - age, false);
            }
        }
        handler.postDelayed(this::poll, 180);
    }

    // Default to the normal bound-window flow whenever any app window is available.
    // No keyboard, overlay, focused system window or secondary display is accepted.
    private boolean safe(long visit) {
        if (!enabled() || !awake() || ConfirmOverlayManager.isShowing() || !cfg.trusted(PKG_WECHAT)
                || SystemClock.elapsedRealtime() >= expires) return false;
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
        return clear && route().candidate(System.currentTimeMillis()) == visit;
    }

    private void capture(long token, long visit, long start, boolean retry) {
        long shot = SystemClock.uptimeMillis();
        AccessibilityService.TakeScreenshotCallback callback = new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onFailure(int code) {
                handler.post(() -> {
                    if (token != epoch) return;
                    busy = false;
                    log("WX_WALLET_BLOCKED");
                });
            }

            @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                Bitmap image = AutobkAccessibilityService.copyFrame(result);
                handler.post(() -> {
                    if (token != epoch || image == null || !safe(visit)) {
                        if (image != null) image.recycle();
                        if (token == epoch) busy = false;
                        return;
                    }
                    AutobkOcrEngine.recognize(service, image, true, (lines, duration, error) ->
                            handler.post(() -> {
                                if (token != epoch) return;
                                busy = false;
                                if (!safe(visit)) return;
                                if (error != null && !AutobkOcrEngine.BUSY_ERROR.equals(error)) {
                                    log("DETAIL_OCR_ERROR");
                                    return;
                                }
                                if (AutobkAccessibilityService.sensitive(lines)) {
                                    log("WX_WALLET_SKIP");
                                    return;
                                }
                                ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(PKG_WECHAT)).parse(
                                        new CaptureEvent(PKG_WECHAT, WechatBillRoute.WEB, lines,
                                                ParsedRecord.CH_OCR, visit), cfg.getWhitelistPackages());
                                if (r == null) {
                                    String text = BillTrigger.compact(lines);
                                    if (BillTrigger.blocked(text)) {
                                        log("WX_WALLET_SKIP");
                                        return;
                                    }
                                    log(lines.isEmpty() ? "BILL_OCR_EMPTY"
                                            : !BillTrigger.evidence(PKG_WECHAT, text) ? "WX_WALLET_FIELDS"
                                            : !BillTrigger.settled(text) ? "WX_WALLET_STATUS" : "WX_WALLET_MISS");
                                    if (!retry && System.currentTimeMillis() - visit < 3500) {
                                        long delay = Math.max(0, 1100 - (SystemClock.uptimeMillis() - shot));
                                        handler.postDelayed(() -> {
                                            if (epoch == token && !busy && safe(visit)) {
                                                busy = true;
                                                capture(token, visit, start, true);
                                            }
                                        }, delay);
                                    }
                                    return;
                                }
                                AutobkStore store = new AutobkStore(service);
                                store.logBillTiming(shot - start, SystemClock.uptimeMillis() - shot);
                                store.log("WX_WALLET_HIT");
                                ConfirmOverlayManager.dispatchCandidate(service, r, cfg, store, start, true);
                            }));
                });
            }
        };
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, worker, callback);
            log(retry ? "WX_WALLET_RETRY" : "WX_WALLET_SHOT");
        } catch (RuntimeException unavailable) {
            callback.onFailure(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR);
        }
    }

    private void log(String tag) {
        if (cfg.isDebugLogEnabled()) new AutobkStore(service).log(tag);
    }
}
