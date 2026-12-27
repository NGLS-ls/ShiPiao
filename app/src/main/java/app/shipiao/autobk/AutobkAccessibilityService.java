package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** Screen work is bound to a single trusted app, window, class and settings generation. */
public final class AutobkAccessibilityService extends AccessibilityService {
    private static final int MAX_NODES = 260;
    private static final int MAX_DEPTH = 22;
    private static final long NODE_PARSE_COOLDOWN_MS = 250L;
    // Relative to the first detail event. The amount may appear after the open animation
    // without a final content event, including on views that draw text directly.
    private static final long[] DETAIL_RECHECK_MS = {320, 850, 1650, 2800};
    private static final long DETAIL_REARM_MS = 4000L;
    private static final long[] PACKET_RECHECK_MS = {100, 350, 710, 1250, 2600};
    private static final long[] PACKET_BLOCKED_MS = {90, 170, 380, 850};
    private static final Pattern SENSITIVE_PATTERN = Pattern.compile(
            "密码|指纹|面容|验证码|立即支付|立即付款|确认付款|塞钱进红包");
    private static volatile AutobkAccessibilityService instance;
    private volatile boolean serviceActive;

    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile long generation;
    private int windowId = -1;
    private String foreground = "", scene = "";
    private long lastNodeParseMs;
    private int attempts;
    private boolean scheduled;
    private String lastHit = "";
    private boolean detailRechecks;
    private int blockedRetries;
    private boolean reportedWindowMiss;
    private long detailStartedMs;
    private long packetEventUptime;
    private long lastPacketEntryUptime;
    private long requestMs;
    private boolean conservativeSpacing;
    private final Runnable trailingRead = () -> readDetail(generation);

    public static boolean isConnected() {
        return instance != null;
    }

    public static void refreshServiceConfig() {
        AutobkAccessibilityService svc = instance;
        if (svc != null) {
            svc.applyWhitelistConfig();
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        serviceActive = true;
        instance = this;
        applyWhitelistConfig();
        new AutobkStore(this).log("SERVICE_CONNECTED");
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        serviceActive = false;
        instance = null;
        resetWindow();
        ConfirmOverlayManager.dismissOverlay();
        new AutobkStore(this).log("SERVICE_DISCONNECTED");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        serviceActive = false;
        instance = null;
        resetWindow();
        ConfirmOverlayManager.dismissOverlay();
        ocrExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        resetWindow();
    }

    private boolean isDetail() {
        return CapturePolicy.packetDetail(scene) || CapturePolicy.wechatBillDetail(foreground, scene);
    }

    private void resetWindow() {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        detailRechecks = false;
        reportedWindowMiss = false;
        detailStartedMs = 0;
        packetEventUptime = 0;
        conservativeSpacing = false;
        blockedRetries = 0;
        attempts = 0;
        lastNodeParseMs = 0;
        lastHit = "";
        foreground = scene = "";
        windowId = -1;
    }

    private void pauseSensitiveWindow(boolean blockOcr) {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        detailRechecks = false;
        attempts = blockOcr ? 2 : 0;
    }

    private void applyWhitelistConfig() {
        resetWindow();
        AutobkConfig cfg = new AutobkConfig(this);
        Set<String> apps = new java.util.HashSet<>(cfg.getWhitelistPackages());
        apps.removeIf(pkg -> !cfg.trusted(pkg));
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        info.eventTypes = 0;
        if (!apps.isEmpty()) {
            if (cfg.isNodeCaptureEnabled() || cfg.isOcrCaptureEnabled())
                info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            if (cfg.isNotifyCaptureEnabled()) info.eventTypes |= AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
            info.packageNames = apps.toArray(new String[0]);
        } else {
            info.packageNames = new String[0];
        }
        setServiceInfo(info);
        if (apps.contains(ParsedRecord.PKG_WECHAT) && cfg.isOcrCaptureEnabled() && !ocrExecutor.isShutdown())
            ocrExecutor.execute(() -> AutobkOcrEngine.warmUp(getApplicationContext()));
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!serviceActive || event == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        int type = event.getEventType();
        // Keep the framework timeout at zero: a subsequent pane event can otherwise
        // replace the Activity event. Throttle content locally before querying the signer.
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (windowId < 0 || windowId != event.getWindowId() || !foreground.equals(pkg)) return;
            long remaining = NODE_PARSE_COOLDOWN_MS - (SystemClock.elapsedRealtime() - lastNodeParseMs);
            if (remaining > 0) {
                if (lastHit.isEmpty() && isDetail() && !mainHandler.hasCallbacks(trailingRead))
                    mainHandler.postDelayed(trailingRead, remaining);
                return;
            }
        } else if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;
        AutobkConfig cfg = new AutobkConfig(this);
        Set<String> whitelist = cfg.getWhitelistPackages();
        if (!whitelist.contains(pkg) || !cfg.trusted(pkg)) return;
        if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (!cfg.isNotifyCaptureEnabled() || AutobkNotificationListener.isConnected()
                    || !(event.getParcelableData() instanceof android.app.Notification)) return;
            List<CharSequence> parts = event.getText();
            if (parts == null || parts.size() < 2) return;
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(pkg)).parseNotification(pkg,
                    String.valueOf(parts.get(0)), android.text.TextUtils.join("\n", parts.subList(1, parts.size())),
                    System.currentTimeMillis(), whitelist);
            if (r != null) ConfirmOverlayManager.dispatchCandidate(this, r, cfg, new AutobkStore(this));
            return;
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String cls = String.valueOf(event.getClassName());
            if (windowId >= 0 && windowId == event.getWindowId() && foreground.equals(pkg)
                    && CapturePolicy.paneUpdate(cls)) return;
            if (!CapturePolicy.allowedScene(pkg, cls) || event.getWindowId() < 0) {
                // A recent chat/preview event is a timing hint only, never capture authorization.
                if (ParsedRecord.PKG_WECHAT.equals(pkg) && (cls.endsWith(".LuckyMoneyNewReceiveUI")
                        || cls.endsWith(".ChattingUI") || cls.endsWith(".LauncherUI")))
                    lastPacketEntryUptime = event.getEventTime();
                if (cfg.isDebugLogEnabled() && ParsedRecord.PKG_WECHAT.equals(pkg)) {
                    if (CapturePolicy.packetDetail(cls)) new AutobkStore(this).log("PACKET_NO_WINDOW");
                    else if (cls.endsWith(".LuckyMoneyNewReceiveUI")) new AutobkStore(this).log("PACKET_PREVIEW");
                    else if (detailRechecks && lastHit.isEmpty()) new AutobkStore(this).log("DETAIL_LEFT");
                }
                resetWindow();
                return;
            }
            // A reused activity can regain focus without an intervening event from
            // another whitelisted app. Re-arm only an exhausted, unmatched detail.
            boolean retryDetail = detailRechecks && lastHit.isEmpty() && !scheduled
                    && SystemClock.elapsedRealtime() - detailStartedMs > DETAIL_REARM_MS
                    && (CapturePolicy.packetDetail(cls) || CapturePolicy.wechatBillDetail(pkg, cls));
            if (retryDetail || windowId != event.getWindowId() || !foreground.equals(pkg) || !scene.equals(cls)) {
                resetWindow();
                foreground = pkg;
                scene = cls;
                windowId = event.getWindowId();
            }
        }
        if (windowId < 0 || windowId != event.getWindowId() || !foreground.equals(pkg)
                || locked()) return;
        boolean packet = CapturePolicy.packetDetail(scene);
        if (isDetail() && !detailRechecks && lastHit.isEmpty()) {
            detailRechecks = true;
            detailStartedMs = SystemClock.elapsedRealtime();
            if (packet) packetEventUptime = event.getEventTime();
            if (cfg.isDebugLogEnabled()) new AutobkStore(this).log(packet ? "PACKET_OPEN" : "BILL_OPEN");
            long ticket = generation;
            for (long delay : packet ? PACKET_RECHECK_MS : DETAIL_RECHECK_MS) {
                mainHandler.postDelayed(() -> readDetail(ticket), delay);
            }
        }
        inspectWindow(cfg, false);
    }

    private void readDetail(long ticket) {
        if (!serviceActive || ticket != generation || !isDetail()
                || !lastHit.isEmpty() || locked() || ConfirmOverlayManager.isShowing()) return;
        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.getWhitelistPackages().contains(foreground) || !cfg.trusted(foreground)) return;
        if (!cfg.isNodeCaptureEnabled() && (!cfg.isOcrCaptureEnabled() || scheduled || attempts > 0)) return;
        inspectWindow(cfg, true);
    }

    private void inspectWindow(AutobkConfig cfg, boolean refresh) {
        mainHandler.removeCallbacks(trailingRead);
        String pkg = foreground;
        lastNodeParseMs = SystemClock.elapsedRealtime();
        List<String> lines = new ArrayList<>();
        if (!readWindow(cfg.isNodeCaptureEnabled() ? lines : null, refresh)) {
            if (detailRechecks && !reportedWindowMiss && cfg.isDebugLogEnabled()) {
                reportedWindowMiss = true;
                new AutobkStore(this).log("DETAIL_ROOT_UNAVAILABLE");
            }
            return;
        }
        if (sensitive(lines)) {
            pauseSensitiveWindow(false);
            return;
        }
        if (!lines.isEmpty()) {
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(pkg)).parse(
                    new CaptureEvent(pkg, scene, lines, ParsedRecord.CH_ACCESSIBILITY, System.currentTimeMillis()),
                    cfg.getWhitelistPackages());
            if (r != null) {
                deliver(r, cfg);
                return;
            }
        }
        if (!ConfirmOverlayManager.isShowing() && cfg.isOcrCaptureEnabled() && CapturePolicy.allowScreenshot(pkg, scene)
                && !scheduled && attempts == 0)
            schedule(generation, CapturePolicy.packetDetail(scene)
                    ? PacketTiming.first(SystemClock.elapsedRealtime() - detailStartedMs, Build.VERSION.SDK_INT < 34,
                            packetEventUptime, lastPacketEntryUptime) : 350);
    }

    private boolean locked() {
        android.app.KeyguardManager km = getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        return km == null || km.isKeyguardLocked() || pm == null || !pm.isInteractive();
    }

    private static boolean sensitive(List<String> lines) {
        if (lines == null) return false;
        for (String line : lines)
            if (line != null && SENSITIVE_PATTERN.matcher(line).find()) return true;
        return false;
    }

    private boolean readWindow(List<String> lines, boolean refresh) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null || root.getWindowId() != windowId || root.getPackageName() == null
                    || !foreground.contentEquals(root.getPackageName())) return false;
            if (lines != null) collectText(root, lines, 0, new int[]{0}, refresh);
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            if (root != null) root.recycle();
        }
    }

    private void deliver(ParsedRecord r, AutobkConfig cfg) {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        attempts = 2;
        String key = r.dedupKey();
        if (lastHit.equals(key)) return;
        lastHit = key;
        ConfirmOverlayManager.dispatchCandidate(this, r, cfg, new AutobkStore(this), packetEventUptime);
    }

    private boolean valid(long ticket) {
        if (!serviceActive || ticket != generation || locked() || ConfirmOverlayManager.isShowing()
                || !CapturePolicy.allowScreenshot(foreground, scene)) return false;
        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.isOcrCaptureEnabled() || !cfg.getWhitelistPackages().contains(foreground)
                || !cfg.trusted(foreground) || !readWindow(null, false)) return false;
        // Before API 34, only accept a single full-screen application on the default display.
        if (Build.VERSION.SDK_INT < 34) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            boolean found = false;
            boolean disallowed = false;
            List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return false;
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w == null) continue;
                try {
                    if (disallowed || w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                    if (w.getId() != windowId || !w.isActive() || w.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        disallowed = true;
                        continue;
                    }
                    w.getBoundsInScreen(bounds);
                    found = bounds.width() >= getResources().getDisplayMetrics().widthPixels
                            && bounds.height() >= getResources().getDisplayMetrics().heightPixels * .85;
                } finally {
                    try { w.recycle(); } catch (Throwable ignored) {}
                }
            }
            return !disallowed && found;
        }
        return true;
    }

    // The window can change between requesting a screenshot and receiving its result.
    // Retry only within the same generation; every attempt rechecks all capture guards.
    private void blocked(long ticket) {
        if (ticket != generation) return;
        scheduled = false;
        if (!isDetail()) return;
        new AutobkStore(this).log("DETAIL_OCR_BLOCKED");
        if (CapturePolicy.packetDetail(scene)) {
            if (blockedRetries < PACKET_BLOCKED_MS.length && attempts < 4 && !locked()
                    && !ConfirmOverlayManager.isShowing()) {
                schedule(ticket, PACKET_BLOCKED_MS[blockedRetries++]);
            } else if (blockedRetries >= PACKET_BLOCKED_MS.length) {
                attempts = 4;
            }
            return;
        }
        if (blockedRetries < 2 && attempts < 2 && !locked() && !ConfirmOverlayManager.isShowing()) {
            blockedRetries++;
            schedule(ticket, 650L * blockedRetries);
        } else if (blockedRetries >= 2) {
            attempts = 2;
        }
    }

    private void retryPacket(long ticket, boolean packetText) {
        long now = SystemClock.elapsedRealtime();
        long delay = PacketTiming.next(attempts, now - detailStartedMs, now - requestMs,
                Build.VERSION.SDK_INT == 30 || conservativeSpacing, packetText);
        if (delay < 0) return;
        if (attempts < 3) {
            schedule(ticket, delay);
            return;
        }
        // An activity event can still rearm the detail before this last silent redraw.
        mainHandler.postDelayed(() -> {
            if (ticket != generation || scheduled || !lastHit.isEmpty() || attempts != 3) return;
            if (!valid(ticket)) return;
            new AutobkStore(this).log("PACKET_LATE_READ");
            schedule(ticket, 0);
        }, delay);
    }

    private void handleOcr(long ticket, String pkg, String cls, long captured,
                           List<String> lines, long elapsed, String error) {
        boolean packet = CapturePolicy.packetDetail(cls);
        if (ticket != generation) return;
        scheduled = false;
        if (!valid(ticket)) { blocked(ticket); return; }
        if (error != null) {
            if (isDetail()) new AutobkStore(this).log("DETAIL_OCR_ERROR");
            if (packet) retryPacket(ticket, false);
            else if (attempts < 2 && isDetail()
                    && AutobkOcrEngine.BUSY_ERROR.equals(error)) schedule(ticket, 1050);
            return;
        }
        if (sensitive(lines)) {
            pauseSensitiveWindow(true);
            return;
        }
        AutobkConfig config = new AutobkConfig(this);
        ParsedRecord record = new RuleEngine(config.getMerchantMemory(pkg)).parse(
                new CaptureEvent(pkg, cls, lines, ParsedRecord.CH_OCR, captured), config.getWhitelistPackages());
        if (config.isDebugLogEnabled() && isDetail()) {
            String prefix = packet ? "PACKET_" : "BILL_";
            new AutobkStore(this).log(prefix + (record != null
                    ? "OCR_MATCH" : lines.isEmpty() ? "OCR_EMPTY" : "OCR_MISS"));
        }
        if (record != null) deliver(record, config);
        else if (packet) retryPacket(ticket, android.text.TextUtils.join("", lines)
                .replaceAll("\\s+", "").contains("红包"));
        else if (attempts < 2) {
            boolean loading = android.text.TextUtils.join(" ", lines)
                    .matches(".*(加载中|请稍候|处理中).*");
            if (isDetail()) schedule(ticket, 1050);
            else if (loading && elapsed < 1800) schedule(ticket, 750);
        }
    }

    private void schedule(long ticket, long delay) {
        scheduled = true;
        mainHandler.postDelayed(() -> {
            if (ticket != generation) return;
            if (!valid(ticket)) {
                blocked(ticket);
                return;
            }
            attempts++;
            requestMs = SystemClock.elapsedRealtime();
            final String pkg = foreground, cls = scene;
            final boolean packet = CapturePolicy.packetDetail(cls);
            final long captured = System.currentTimeMillis();
            TakeScreenshotCallback callback = new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    Bitmap soft = null;
                    try (HardwareBuffer hb = result.getHardwareBuffer()) {
                        if (!serviceActive || ticket != generation) return;
                        if (hb == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                        Bitmap hardware = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                        if (hardware == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                        try { soft = hardware.copy(Bitmap.Config.ARGB_8888, false); }
                        finally { hardware.recycle(); }
                    } catch (RuntimeException ex) {
                        onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR);
                        return;
                    }
                    if (soft == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                    final Bitmap image = soft;
                    getMainExecutor().execute(() -> {
                        if (!valid(ticket)) {
                            blocked(ticket);
                            image.recycle();
                            return;
                        }
                        AutobkOcrEngine.Callback parsed = (lines, elapsed, error) ->
                                getMainExecutor().execute(() -> handleOcr(ticket, pkg, cls, captured, lines, elapsed, error));
                        if (packet) {
                            AutobkOcrEngine.recognizePacket(AutobkAccessibilityService.this, image, parsed);
                        } else {
                            AutobkOcrEngine.recognize(AutobkAccessibilityService.this, image, true, parsed);
                        }
                    });
                }
                @Override public void onFailure(int code) {
                    getMainExecutor().execute(() -> {
                        if (ticket == generation) {
                            scheduled = false;
                            if (packet && code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && !conservativeSpacing) {
                                conservativeSpacing = true;
                                attempts--;
                                schedule(ticket, 1050);
                            } else if (packet && code == ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) {
                                retryPacket(ticket, false);
                            } else if (!packet && attempts < 2 && code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                    && isDetail()) schedule(ticket, 1050);
                            new AutobkStore(AutobkAccessibilityService.this).log("OCR_ERR");
                        }
                    });
                }
            };
            try {
                if (Build.VERSION.SDK_INT >= 34) takeScreenshotOfWindow(windowId, ocrExecutor, callback);
                else takeScreenshot(Display.DEFAULT_DISPLAY, ocrExecutor, callback);
            } catch (RuntimeException error) { callback.onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); }
        }, delay);
    }

    private static void collectText(AccessibilityNodeInfo node, List<String> out, int depth, int[] count, boolean refresh) {
        if (node == null || depth > MAX_DEPTH || count[0] >= MAX_NODES) return;
        // A cached child can still be the placeholder when the final event was missed.
        // Limit synchronous refreshes to the header, never a whole participant list.
        int index = count[0]++;
        if (refresh && index < 32 && !node.refresh()) return;
        if (node.isPassword()) {
            out.add("输入支付密码");
            return;
        }

        CharSequence text = node.getText();
        if (text != null && text.length() > 0) {
            String s = text.toString().trim();
            if (!s.isEmpty()) out.add(s);
        } else {
            CharSequence desc = node.getContentDescription();
            if (desc != null && desc.length() > 0) {
                String s = desc.toString().trim();
                if (!s.isEmpty()) out.add(s);
            }
        }

        int children = node.getChildCount();
        for (int i = 0; i < children && count[0] < MAX_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    collectText(child, out, depth + 1, count, refresh);
                } finally {
                    try {
                        child.recycle();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }
}
