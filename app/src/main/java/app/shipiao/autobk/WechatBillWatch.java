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
    private WalletLabels labels;
    private boolean blankStart;
    private long bootstrapUntil, epoch, visit, start, nextShot, pausedSince;
    private int captures, throttles, misses;
    private boolean automatic, continuous, waiting, manual, busy, done;
    private long lastRead;
    private String lastReceipt;
    private String lastPixels;
    private boolean reconnectOnUnlock;
    private boolean suspendedByScreenOff;
    private boolean receiptHintSeen;

    WechatBillWatch(AccessibilityService service, Executor worker) {
        this.service = service;
        this.worker = worker;
        cfg = new AutobkConfig(service);
    }

    void stop() {
        if (automatic) log("WX_WALLET_END");
        epoch++;
        handler.removeCallbacks(tick); // queued frame callbacks must still recycle their images
        route = null;
        labels = null;
        automatic = continuous = waiting = manual = busy = false;
        lastReceipt = lastPixels = null;
        reconnectOnUnlock = false;
        suspendedByScreenOff = false;
        receiptHintSeen = false;
        bootstrapUntil = lastRead = pausedSince = visit = 0;
    }

    private boolean enabled() {
        return cfg.walletCompat() && cfg.isEnabled() && cfg.isWeChatAllowed()
                && cfg.isOcrCaptureEnabled() && cfg.usageAllowed();
    }

    void onScene(String cls) {
        if (manual) return;
        if (automatic) {
            if (waiting || WechatBillRoute.entry(cls) || WechatBillRoute.WEB.equals(cls)) schedule(0);
            return;
        }
        if (WechatBillRoute.entry(cls)) startWatch(false, WechatBillRoute.walletNode(cls));
    }

    // Rebind only replays a recent, complete wallet path. A standalone WebView never arms the watch.
    void reconnect() {
        if (!cfg.walletSession() || automatic || manual) return;
        reconnectOnUnlock = !awake();
        if (!reconnectOnUnlock) startWatch(true, false);
    }

    private void startWatch(boolean reconnect, boolean fromWalletNode) {
        if (!enabled() || !awake() || !cfg.trusted(PKG_WECHAT)) return;
        continuous = cfg.walletSession();
        route = new WechatBillRoute(continuous);
        if (reconnect) {
            if (!readEvents(WechatBillRoute.RETURN_MS) || !route.reachedList()) {
                stop();
                return;
            }
        } else if (fromWalletNode) {
            // User may have lingered in MallIndexUIv2 for >60s before tapping Wallet.
            readEvents(WechatBillRoute.BOOTSTRAP_LOOKBACK_MS);
        }
        automatic = true;
        // UsageStats can trail the accessibility event that starts this check.
        bootstrapUntil = reconnect ? 0 : SystemClock.uptimeMillis() + 1000;
        log("WX_WALLET_WATCH");
        schedule(0);
    }

    void screenOff() {
        if (!automatic || !continuous || !route.reachedList()) { stop(); return; }
        suspendedByScreenOff = true;
        route.suspend(System.currentTimeMillis());
        pauseVisit();
        handler.removeCallbacks(tick);
    }

    void unlocked() {
        if (!awake()) return;
        if (reconnectOnUnlock) reconnect();
        else if (automatic && waiting) {
            if (suspendedByScreenOff && refresh() && route.suspended(System.currentTimeMillis()) && onlySystemWindows()) {
                route.resumeFromUnlock(System.currentTimeMillis());
            }
            suspendedByScreenOff = false;
            schedule(0);
        }
    }

    private void pauseVisit() {
        if (!waiting) log("WX_WALLET_PAUSE");
        waiting = true;
        labels = null;
        manual = false;
        pausedSince = 0;
        if (visit != 0) begin(0, 0);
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
        long current = refresh() ? route.webVisitForTile(System.currentTimeMillis()) : 0;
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
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) route.pause(stamp);
                else route.suspend(stamp);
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
        captures = throttles = misses = 0;
        blankStart = false;
        receiptHintSeen = false;
        if (current != 0) {
            boolean restored = !manual && route.restoredVisit(current);
            if (!restored) lastPixels = null;
            if (restored || labels == null || labels.previous != null)
                labels = new WalletLabels(lastPixels);
        }
        busy = done = false;
    }

    private void poll() {
        if (!enabled()) { stop(); return; }
        if (!awake()) { screenOff(); return; }
        if (!refresh()) { stop(); return; }
        long now = System.currentTimeMillis();
        long up = SystemClock.uptimeMillis();
        if (manual && (done || visit != route.webVisitForTile(now))) {
            manual = false;
            if (!automatic) { stop(); return; }
        }
        if (!manual) {
            if (route.paused() && route.inWallet(now, continuous)) {
                if (pausedSince == 0) pausedSince = up;
                if (up - pausedSince > 2000) route.suspend(now);
            } else pausedSince = 0;
            if (route.suspended(now)) {
                pauseVisit();
                schedule(route.returnCheckDelay(now));
                return;
            }
            if (!route.inWallet(now, continuous)) {
                if (up < bootstrapUntil) schedule(100);
                else stop();
                return;
            }
            if (waiting) {
                log("WX_WALLET_RESUME");
                waiting = false;
            }
            bootstrapUntil = 0;
            long current = route.candidate(now, continuous);
            if (visit != current) begin(current, current == 0 ? 0 : up - (now - current));
        }
        if (visit == 0 || done || busy) {
            schedule(manual && done ? 0 : busy ? 220 : route.idleDelay(now));
            return;
        }
        long age = up - start;
        long target = Math.max(nextShot - start,
                WechatBillRoute.shotTarget(captures, route.restoredVisit(visit), blankStart));
        if (age > 5500) {
            if (captures == 0) log("WX_WALLET_WINDOW_SKIP");
            finish(false);
        } else if (age >= target && up >= nextShot && !AutobkOcrEngine.isBusy() && safe()) {
            busy = true;
            capture(epoch, SystemClock.uptimeMillis());
        }
        schedule(age >= target ? 120 : target - age);
    }

    // No keyboard, overlay, focused system window or secondary display is accepted.
    private boolean safe() {
        if (!enabled() || !awake() || ConfirmOverlayManager.isShowing() || !cfg.trusted(PKG_WECHAT)) return false;
        if (!onlySystemWindows() || !refresh()) return false;
        long now = System.currentTimeMillis();
        return visit > 0 && visit == (manual ? route.webVisitForTile(now) : route.candidate(now, continuous));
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

    private void discardFrame() {
        busy = false;
        log("WX_WALLET_DISCARD");
        // The recents animation can temporarily put a window above the restored
        // bill after takeScreenshot. Never process that image or its result.
        // poll() rechecks consent, route, foreground and the original deadline.
        if (!manual && route.restoredVisit(visit) && captures < 5) schedule(0);
        else finish(false);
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
                    if (token != epoch) {
                        if (image != null) image.recycle();
                        return;
                    }
                    captures++;
                    if (image == null) {
                        busy = false;
                        log("WX_WALLET_BLOCKED");
                        finish(false);
                        return;
                    }
                    if (!safe()) {
                        image.recycle();
                        discardFrame();
                        return;
                    }
                    // A restored shared WebView must pass layout checks before any OCR.
                    // Never run full-screen DET fallback on a populated non-bill page without receipt geometry hints.
                    boolean allowFallback = manual || (!route.restoredVisit(visit) && misses >= 2 && receiptHintSeen);
                    boolean fast = !allowFallback;
                    long readStart = SystemClock.uptimeMillis();
                    AutobkOcrEngine.Callback reply = (lines, duration, error) -> {
                        if (token != epoch) return;
                        busy = false;
                        if (!safe()) { discardFrame(); return; }
                        if (cfg.isDebugLogEnabled())
                            new AutobkStore(service).logBillSample(shot - start, readStart - shot, duration);
                        handle(lines, error, shot, fast);
                    };
                    AutobkOcrEngine.recognizeWallet(service, image, allowFallback, labels, reply);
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
        if (AutobkOcrEngine.WALLET_UNCHANGED.equals(error)) {
            log("WX_WALLET_UNCHANGED");
            finish(true);
            return;
        }
        if (AutobkOcrEngine.WALLET_LIST.equals(error) && captures == 1 && !manual && shot - start < 700) {
            schedule(0); // the previous list can still be visible during the opening animation
            return;
        }
        if (AutobkOcrEngine.WALLET_LIST.equals(error)) {
            if (!manual) route.markOnList();
            log("WX_WALLET_SKIP");
            finish(false);
            return;
        }
        if (AutobkAccessibilityService.sensitive(lines)
                || BillTrigger.blocked(BillTrigger.compact(lines))) {
            log("WX_WALLET_SKIP");
            finish(false);
            return;
        }
        if (error != null) {
            if (AutobkOcrEngine.WALLET_LOADING.equals(error)) log("WX_WALLET_LOADING");
            else if (AutobkOcrEngine.WALLET_HINT.equals(error)) {
                receiptHintSeen = true;
                log("WX_WALLET_READY");
            } else if (AutobkOcrEngine.WALLET_NOT_READY.equals(error)) log("WX_WALLET_READY");
            else if (!AutobkOcrEngine.BUSY_ERROR.equals(error)) log("DETAIL_OCR_ERROR");
        } else {
            receiptHintSeen = true;
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(PKG_WECHAT)).parse(
                    new CaptureEvent(PKG_WECHAT, WechatBillRoute.WEB, lines,
                            ParsedRecord.CH_OCR, manual ? System.currentTimeMillis() : visit), cfg.getWhitelistPackages());
            if (r != null) {
                finish(true);
                // Short-lived in-memory key, scoped to this chain. Never suppress
                // by amount alone; a different receipt can have the same amount.
                String key = BillTrigger.visitKey(r);
                lastPixels = !manual && fast && continuous && !r.tradeNo.isEmpty() ? labels.current : null;
                if (!manual && route.restoredVisit(visit) && key.equals(lastReceipt)) {
                    log("DEDUP");
                    return;
                }
                lastReceipt = !r.tradeNo.isEmpty() || r.timestampMs != r.capturedAtMs ? key : null;
                AutobkStore store = new AutobkStore(service);
                store.logWalletHit(shot - start, SystemClock.uptimeMillis() - shot, fast && !manual);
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
        boolean loading = AutobkOcrEngine.WALLET_LOADING.equals(error)
                || AutobkOcrEngine.BUSY_ERROR.equals(error);
        if (captures == 1 && AutobkOcrEngine.WALLET_LOADING.equals(error)) blankStart = true;
        // An opening animation can also have rows without a usable receipt.
        // Don't spend a fallback attempt until it has had time to settle.
        boolean layoutNotReady = AutobkOcrEngine.WALLET_NOT_READY.equals(error)
                || AutobkOcrEngine.WALLET_HINT.equals(error);
        if (!loading && !(layoutNotReady && shot - start < 700)) misses++;
        if (misses >= 2 && AutobkOcrEngine.WALLET_NOT_READY.equals(error) && !receiptHintSeen) {
            // Circuit-break populated non-bill pages (FAQ / help / articles) without full-screen OCR.
            log("WX_WALLET_SKIP");
            finish(false);
            return;
        }
        if (route.restoredVisit(visit) && misses >= 2 && layoutNotReady) {
            log("WX_WALLET_SKIP");
            finish(false);
            return;
        }
        if ((!fast && !loading) || manual || captures >= 5) finish(false);
        else schedule(0);
    }

    private void log(String tag) {
        if (cfg.isDebugLogEnabled()) new AutobkStore(service).log(tag);
    }
}
