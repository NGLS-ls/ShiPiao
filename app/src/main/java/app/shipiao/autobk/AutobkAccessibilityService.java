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

/** Screen work is bound to a single trusted app, window, class and settings generation. */
public final class AutobkAccessibilityService extends AccessibilityService {
    private static final int MAX_NODES = 260;
    private static final int MAX_DEPTH = 22;
    private static final long NODE_PARSE_COOLDOWN_MS = 250L;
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

    private void resetWindow() {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        attempts = 0;
        lastNodeParseMs = 0;
        lastHit = "";
        foreground = scene = "";
        windowId = -1;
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
        }
        setServiceInfo(info);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!serviceActive || event == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();
        int type = event.getEventType();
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
            if (cls.startsWith("android.widget.") && windowId == event.getWindowId()
                    && foreground.equals(pkg) && !cls.contains("Popup")) return;
            if (!CapturePolicy.allowedScene(pkg, cls) || event.getWindowId() < 0) {
                resetWindow();
                return;
            }
            if (windowId != event.getWindowId() || !foreground.equals(pkg) || !scene.equals(cls)) {
                resetWindow();
                foreground = pkg;
                scene = cls;
                windowId = event.getWindowId();
            }
        }
        if (windowId < 0 || windowId != event.getWindowId() || !foreground.equals(pkg)
                || locked()) return;
        long now = SystemClock.elapsedRealtime();
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastNodeParseMs < NODE_PARSE_COOLDOWN_MS) return;
        lastNodeParseMs = now;
        List<String> lines = new ArrayList<>();
        if (!readWindow(cfg.isNodeCaptureEnabled() ? lines : null)) return;
        if (sensitive(lines)) {
            generation++;
            scheduled = false;
            return;
        }
        if (!lines.isEmpty()) {
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(pkg)).parse(
                    new CaptureEvent(pkg, scene, lines, ParsedRecord.CH_ACCESSIBILITY, System.currentTimeMillis()), whitelist);
            if (r != null) {
                generation++;
                scheduled = false;
                attempts = 2;
                deliver(r, cfg);
                return;
            }
        }
        if (!ConfirmOverlayManager.isShowing() && cfg.isOcrCaptureEnabled() && CapturePolicy.allowScreenshot(pkg, scene)
                && !scheduled && attempts == 0)
            schedule(generation, 350);
    }

    private boolean locked() {
        android.app.KeyguardManager km = getSystemService(android.app.KeyguardManager.class);
        return km == null || km.isKeyguardLocked() || !getSystemService(android.os.PowerManager.class).isInteractive();
    }

    private static boolean sensitive(List<String> lines) {
        for (String line : lines)
            if (line.matches(".*(密码|指纹|面容|验证码|立即支付|立即付款|确认付款|塞钱进红包).*")) return true;
        return false;
    }

    private boolean readWindow(List<String> lines) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null || root.getWindowId() != windowId || root.getPackageName() == null
                    || !foreground.contentEquals(root.getPackageName())) return false;
            if (lines != null) collectText(root, lines, 0, new int[]{0});
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            if (root != null) root.recycle();
        }
    }

    private void deliver(ParsedRecord r, AutobkConfig cfg) {
        String key = r.dedupKey();
        if (lastHit.equals(key)) return;
        lastHit = key;
        ConfirmOverlayManager.dispatchCandidate(this, r, cfg, new AutobkStore(this));
    }

    private boolean valid(long ticket) {
        if (!serviceActive || ticket != generation || locked() || ConfirmOverlayManager.isShowing()
                || !CapturePolicy.allowScreenshot(foreground, scene)) return false;
        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.isOcrCaptureEnabled() || !cfg.getWhitelistPackages().contains(foreground)
                || !cfg.trusted(foreground) || !readWindow(null)) return false;
        // Before API 34, only accept a single full-screen application on the default display.
        if (Build.VERSION.SDK_INT < 34) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            boolean found = false;
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                if (w.getId() != windowId || !w.isActive() || w.getDisplayId() != Display.DEFAULT_DISPLAY) return false;
                w.getBoundsInScreen(bounds);
                found = bounds.width() >= getResources().getDisplayMetrics().widthPixels
                        && bounds.height() >= getResources().getDisplayMetrics().heightPixels * .85;
            }
            return found;
        }
        return true;
    }

    private void schedule(long ticket, long delay) {
        scheduled = true;
        mainHandler.postDelayed(() -> {
            if (ticket != generation) return;
            if (!valid(ticket)) { scheduled = false; return; }
            attempts++;
            final String pkg = foreground, cls = scene;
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
                        if (!valid(ticket)) { image.recycle(); return; }
                        AutobkOcrEngine.recognize(AutobkAccessibilityService.this, image, true,
                            (lines, elapsed, error) -> getMainExecutor().execute(() -> {
                                if (ticket != generation) return;
                                scheduled = false;
                                if (error != null || !valid(ticket) || sensitive(lines)) return;
                                AutobkConfig config = new AutobkConfig(AutobkAccessibilityService.this);
                                ParsedRecord record = new RuleEngine(config.getMerchantMemory(pkg)).parse(
                                        new CaptureEvent(pkg, cls, lines, ParsedRecord.CH_OCR, captured), config.getWhitelistPackages());
                                if (record != null) deliver(record, config);
                                else if (attempts < 2 && elapsed < 1800 && !lines.isEmpty()
                                        && android.text.TextUtils.join(" ", lines).matches(".*(加载中|请稍候|处理中).*"))
                                    schedule(ticket, 750);
                            }));
                    });
                }
                @Override public void onFailure(int code) {
                    getMainExecutor().execute(() -> {
                        if (ticket == generation) {
                            scheduled = false;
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

    private static void collectText(AccessibilityNodeInfo node, List<String> out, int depth, int[] count) {
        if (node == null || depth > MAX_DEPTH || count[0] >= MAX_NODES) return;
        if (node.isPassword()) {
            out.add("输入支付密码");
            return;
        }
        count[0]++;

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
                    collectText(child, out, depth + 1, count);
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
