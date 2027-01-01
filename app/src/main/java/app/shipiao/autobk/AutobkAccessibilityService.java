package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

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
    private static final long[] DETAIL_RECHECK_MS = {90, 210, 340, 480, 630, 800, 1020, 1320, 2100};
    private static final long BILL_QUIET_MS = 45;
    private static final long DETAIL_REARM_MS = 4000L;
    private static final long[] PACKET_RECHECK_MS = {100, 350, 710, 1250, 2600};
    private static final long[] PACKET_BLOCKED_MS = {90, 170, 380, 850};
    private static final long[] PAY_RECOVERY_RECHECK_MS = {
            120, 260, 420, 600, 800, 1000, 1200, 1400, 1650, 1900, 2200,
            2500, 2800, 3200, 3600, 4200, 5000, 6500, 8500, 11000, 14000};
    private static final long DEFERRED_PAY_TTL_MS = 30_000L;
    private static final long DRAFT_CONFIRM_GRACE_MS = 450L;
    private static final long BIO_CHAIN_NOTIFY_GRACE_MS = 1200L;
    private static final long BIO_CHAIN_NO_NOTIFY_GRACE_MS = 280L;
    private static final long SUSPENDED_WATCHDOG_MS = 140L;
    private static final String DBG_TAG = "ShiPiaoPayDbg";
    private static final Pattern SENSITIVE_PATTERN = Pattern.compile(
            "密码|指纹|面容|验证码|立即支付|立即付款|确认付款|塞钱进红包");
    private static volatile AutobkAccessibilityService instance;
    private volatile boolean serviceActive;

    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Handler draftHandler = new Handler(Looper.getMainLooper());
    private final Handler suspendHandler = new Handler(Looper.getMainLooper());
    private final PaySuccessGate payGate = new PaySuccessGate();
    private final PaySuccessGate.BiometricChain bioChain = new PaySuccessGate.BiometricChain();
    private volatile long generation;
    private int windowId = -1;
    private String foreground = "", windowPkg = "", scene = "";
    private String lastTrackedPkg = "", lastTrackedCls = "";
    private int suspendedPayWindowId = -1;
    private int suspendedOverlayWindowId = -1;
    private String suspendedPayPkg = "", suspendedPayWindowPkg = "", suspendedPayScene = "";
    private long suspendedPayUntilUptime;
    private boolean suspendedFromBiometricOrLoading;
    private long postBiometricUntilUptime;
    private boolean postBiometricDialogBound;
    private final android.graphics.Rect boundDialogBounds = new android.graphics.Rect();
    private PaySuccessGate.CheckoutDraft checkoutDraft;
    private PaySuccessGate.CheckoutDraft pendingDraftConfirm;
    private boolean pendingDraftFromBioChain;
    private boolean loggedDraftStashed;
    private ParsedRecord deferredPayRecord;
    private long deferredPayUntilUptime;
    private long lastNodeParseMs;
    private int attempts;
    private boolean scheduled;
    private String lastHit = "";
    private boolean detailRechecks;
    private int blockedRetries;
    private boolean reportedWindowMiss;
    private long detailStartedMs;
    private long packetEventUptime;
    private long billEventUptime;
    private long billReadUptime;
    private long billShotUptime;
    private boolean manualBill;
    private boolean waitingForBill;
    private boolean rejectedContainer;
    private boolean reportedTitle;
    private boolean nativeTitle;
    private boolean alipayWebContent;
    private boolean inputPresent;
    private long lastPacketEntryUptime;
    private long requestMs;
    private boolean conservativeSpacing;
    private final Runnable trailingRead = () -> readDetail(generation);
    private WechatBillWatch walletWatch;
    private boolean screenReceiverRegistered;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!serviceActive || walletWatch == null) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) walletWatch.screenOff();
            else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())
                    || Intent.ACTION_USER_PRESENT.equals(intent.getAction())) walletWatch.unlocked();
        }
    };

    public static boolean isConnected() {
        return instance != null;
    }

    // TileService is bound by SystemUI. Its click grants one read of this visit only.
    static boolean requestBillFromTile() {
        AutobkAccessibilityService svc = instance;
        if (svc == null || !svc.serviceActive || svc.locked() || ConfirmOverlayManager.isShowing()) return false;
        if (!CapturePolicy.billDetail(svc.foreground, svc.scene) || !svc.boundWindowListed()) {
            if (svc.walletWatch == null) svc.walletWatch = new WechatBillWatch(svc, svc.ocrExecutor);
            if (!svc.walletWatch.requestManual()) return false;
            if (Build.VERSION.SDK_INT >= 31) svc.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            return true;
        }
        AutobkConfig cfg = new AutobkConfig(svc);
        if (!cfg.isOcrCaptureEnabled() || !cfg.getWhitelistPackages().contains(svc.foreground)
                || !cfg.trusted(svc.foreground)) return false;
        svc.resetVisit();
        svc.manualBill = true;
        svc.billEventUptime = SystemClock.uptimeMillis();
        svc.scheduled = true;
        long ticket = svc.generation;
        if (Build.VERSION.SDK_INT >= 31) svc.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        svc.mainHandler.postDelayed(() -> svc.awaitBillWindow(ticket, 0), 350);
        return true;
    }

    // A previous wallet may still be cached when a different app exposes no events.
    // The panel can be focused, so require presence now and recheck focus after collapse.
    private boolean boundWindowListed() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return false;
        boolean found = false;
        for (AccessibilityWindowInfo w : windows) {
            if (w == null) continue;
            try {
                if (w.getId() == windowId && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION)
                    found = true;
            } finally {
                w.recycle();
            }
        }
        return found;
    }

    private void awaitBillWindow(long ticket, int attempt) {
        if (ticket != generation || !manualBill) return;
        if (valid(ticket)) {
            new AutobkStore(this).log("BILL_MANUAL");
            schedule(ticket, 0);
        } else if (attempt < 8 && !locked()) {
            mainHandler.postDelayed(() -> awaitBillWindow(ticket, attempt + 1), 200);
        } else {
            finishManual("未能确认原账单窗口，请分享账单截图补记");
        }
    }

    private void finishManual(String message) {
        manualBill = scheduled = false;
        attempts = 2;
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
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
        if (!screenReceiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenReceiver, filter);
            screenReceiverRegistered = true;
        }
        AutobkConfig config = new AutobkConfig(this);
        if (config.walletSession() && config.isEnabled()) {
            walletWatch = new WechatBillWatch(this, ocrExecutor);
            walletWatch.reconnect();
        }
        // Load the UI classes and themed resources off the first bill's critical path.
        Looper.myQueue().addIdleHandler(() -> {
            if (serviceActive && !new AutobkConfig(this).getWhitelistPackages().isEmpty()) {
                new android.widget.EditText(this);
                new android.widget.Button(this);
            }
            return false;
        });
        new AutobkStore(this).log("SERVICE_CONNECTED");
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (walletWatch != null) walletWatch.stop();
        serviceActive = false;
        instance = null;
        clearSuspendedPay();
        clearCheckoutState();
        resetWindow();
        ConfirmOverlayManager.dismissOverlay();
        new AutobkStore(this).log("SERVICE_DISCONNECTED");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (screenReceiverRegistered) unregisterReceiver(screenReceiver);
        if (walletWatch != null) walletWatch.stop();
        serviceActive = false;
        instance = null;
        clearSuspendedPay();
        clearCheckoutState();
        resetWindow();
        ConfirmOverlayManager.dismissOverlay();
        ocrExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        if (walletWatch != null) walletWatch.stop();
        clearSuspendedPay();
        clearCheckoutState();
        resetWindow();
    }

    private boolean isDetail() {
        return CapturePolicy.packetDetail(scene) || CapturePolicy.billDetail(foreground, scene) || payContainer();
    }

    private boolean sharedBill() {
        return CapturePolicy.sharedBillContainer(foreground, scene);
    }

    private boolean payContainer() {
        return CapturePolicy.payResultContainer(foreground, scene);
    }

    private boolean allowPayScreenshot() {
        return payContainer() && payGate.readyForGuardedOcr(SystemClock.uptimeMillis());
    }

    /** Lets WechatBillWatch respect node-level sensitive/blocked/already-handled verdicts
     *  on devices (e.g. Android 14-16) where WeChat MMWebViewUI exposes an active app window. */
    boolean isWalletWindowBlocked(int winId) {
        if (winId < 0 || winId != windowId || !ParsedRecord.PKG_WECHAT.equals(foreground)) return false;
        return inputPresent || rejectedContainer || !lastHit.isEmpty();
    }

    private void resetWindow() {
        resetVisit();
        foreground = windowPkg = scene = "";
        windowId = -1;
        postBiometricDialogBound = false;
        boundDialogBounds.setEmpty();
    }

    private void resetVisit() {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        detailRechecks = false;
        reportedWindowMiss = false;
        detailStartedMs = 0;
        packetEventUptime = 0;
        billEventUptime = 0;
        billReadUptime = 0;
        rejectedContainer = waitingForBill = manualBill = nativeTitle = reportedTitle = false;
        conservativeSpacing = false;
        blockedRetries = 0;
        attempts = 0;
        lastNodeParseMs = 0;
        lastHit = "";
    }

    private void pauseSensitiveWindow(boolean blockOcr) {
        manualBill = false;
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        detailRechecks = false;
        attempts = blockOcr ? 2 : 0;
    }

    /** Pause active capture while checkout/password cues are visible on a shared pay container,
     *  without permanently killing recovery once the screen flips in-place to "支付成功". */
    private void pausePaySensitive(long nowUptime) {
        payGate.markSensitive(nowUptime);
        manualBill = false;
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        detailRechecks = false;
        attempts = 0;
        long ticket = generation;
        for (long delay : PAY_RECOVERY_RECHECK_MS) {
            mainHandler.postDelayed(() -> readDetail(ticket), delay);
        }
    }

    private void updatePayProvenance(String pkg, String cls, AutobkConfig cfg) {
        long now = SystemClock.uptimeMillis();
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            if (WechatBillRoute.SERVICES.equals(cls) || WechatBillRoute.BALANCE.equals(cls)
                    || WechatBillRoute.LQT.equals(cls)) {
                payGate.reset();
                return;
            }
            if (PaySuccessGate.isWeChatPayProvenance(false, pkg, cls)) {
                boolean wasArmed = payGate.isArmed(now);
                payGate.arm(now);
                if (!wasArmed && cfg.isDebugLogEnabled()) trace("PAY_ARMED");
                return;
            }
        }
        if (CapturePolicy.payResultContainer(pkg, cls)) {
            armPayGateIfProvenance(pkg, cls, cfg);
        }
    }

    private void armPayGateIfProvenance(String pkg, String cls, AutobkConfig cfg) {
        long now = SystemClock.uptimeMillis();
        boolean arm = false;
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) {
            if ("com.alipay.android.msp.ui.views.MspContainerActivity".equals(cls)
                    || "com.alipay.android.msp.ui.views.MspUniRenderActivity".equals(cls)
                    || "com.alipay.android.msp.ui.views.MspWebActivity".equals(cls)
                    || "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity".equals(cls)) {
                arm = true;
            }
        } else if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            if ("com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet_core.ui.WalletPaidOrderUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI".equals(cls)) {
                arm = true;
            } else if ("com.tencent.mm.framework.app.UIPageFragmentActivity".equals(cls)
                    || "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI".equals(cls)
                    || "com.tencent.mm.plugin.lite.ui.WxaLiteAppLiteUI".equals(cls)) {
                boolean fromExternal = !lastTrackedPkg.isEmpty() && !ParsedRecord.PKG_WECHAT.equals(lastTrackedPkg);
                if (PaySuccessGate.isWeChatPayProvenance(fromExternal, lastTrackedPkg, lastTrackedCls)
                        || (lastTrackedCls.isEmpty() && lastTrackedPkg.isEmpty())
                        || hasRecentWeChatPayProvenanceInUsage(cfg)) {
                    arm = true;
                }
            }
        }
        if (arm) {
            boolean wasArmed = payGate.isArmed(now);
            payGate.arm(now);
            if (!wasArmed && cfg.isDebugLogEnabled()) trace("PAY_ARMED");
        }
    }

    /** Optional 1ms UsageStats fallback when transparent proxy activities (WXPayEntryActivity / OrderHandlerUI)
     *  deliver their accessibility events late or get coalesced by the OEM framework. */
    private boolean hasRecentWeChatPayProvenanceInUsage(AutobkConfig cfg) {
        if (!cfg.usageAllowed()) return false;
        try {
            android.app.usage.UsageStatsManager mgr = getSystemService(android.app.usage.UsageStatsManager.class);
            if (mgr == null) return false;
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents events = mgr.queryEvents(now - 20_000L, now + 1);
            if (events == null) return false;
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            boolean sawProvenance = false;
            while (events.getNextEvent(e)) {
                if (e.getEventType() != android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) continue;
                String p = e.getPackageName();
                String c = e.getClassName();
                if (ParsedRecord.PKG_WECHAT.equals(p)) {
                    if (WechatBillRoute.SERVICES.equals(c) || WechatBillRoute.BALANCE.equals(c)
                            || WechatBillRoute.LQT.equals(c)) {
                        sawProvenance = false;
                    } else if (PaySuccessGate.isWeChatPayProvenance(false, p, c)) {
                        sawProvenance = true;
                    }
                }
            }
            return sawProvenance;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void maybeFlushDeferredPayOverlay() {
        if (deferredPayRecord == null) return;
        long now = SystemClock.uptimeMillis();
        if (now > deferredPayUntilUptime) {
            deferredPayRecord = null;
            deferredPayUntilUptime = 0;
            return;
        }
        if (ConfirmOverlayManager.isShowing() || locked()) return;
        final ParsedRecord pending = deferredPayRecord;
        deferredPayRecord = null;
        deferredPayUntilUptime = 0;
        mainHandler.postDelayed(() -> {
            if (!serviceActive || ConfirmOverlayManager.isShowing() || locked()) return;
            ParsedRecord latest = new AutobkStore(this).findById(pending.id);
            if (latest != null && ParsedRecord.STATUS_PENDING.equals(latest.status)) {
                ConfirmOverlayManager.showConfirm(this, latest);
            }
        }, 220L);
    }

    private void captureWindowBounds(int targetWinId, android.graphics.Rect out) {
        out.setEmpty();
        if (targetWinId < 0) return;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return;
        for (AccessibilityWindowInfo w : windows) {
            if (w == null) continue;
            try {
                if (w.getId() == targetWinId) {
                    w.getBoundsInScreen(out);
                    return;
                }
            } finally {
                try { w.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Composites a potentially translucent dialog bitmap onto an opaque background so DBNet
     *  never sees alpha=0 premultiplied black pixels, and optionally crops a full-display fallback
     *  shot to the dialog's bounds (excluding any background bottom checkout bar). */
    private Bitmap preparePayBitmap(Bitmap raw, boolean fromDisplayFallback) {
        if (raw == null || raw.isRecycled()) return null;
        int w = raw.getWidth();
        int h = raw.getHeight();
        int left = 0, top = 0, cw = w, ch = h;
        if (fromDisplayFallback && w >= 400 && h >= 800) {
            if (!boundDialogBounds.isEmpty()
                    && boundDialogBounds.width() >= 80 && boundDialogBounds.height() >= 60
                    && boundDialogBounds.height() < Math.round(h * 0.85f)) {
                left = Math.max(0, boundDialogBounds.left);
                top = Math.max(0, boundDialogBounds.top);
                cw = Math.min(w - left, boundDialogBounds.width());
                ch = Math.min(h - top, boundDialogBounds.height());
            } else {
                // Crop to bottom-half Alipay MSP sheet region (y=42%..95%) to eliminate upper
                // merchant product text (speeds up PP-OCRv5 >2x) while excluding bottom gesture bar.
                top = Math.round(h * 0.42f);
                ch = Math.max(120, Math.round(h * 0.53f));
            }
        }
        Bitmap out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(out);
        canvas.drawColor(android.graphics.Color.WHITE);
        canvas.drawBitmap(raw, new android.graphics.Rect(left, top, left + cw, top + ch),
                new android.graphics.Rect(0, 0, cw, ch), null);
        raw.recycle();
        return out;
    }

    private static int sampleNonUniformPct(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() < 4 || bmp.getHeight() < 4) return 0;
        int w = bmp.getWidth(), h = bmp.getHeight();
        int base = bmp.getPixel(0, 0);
        int diff = 0, total = 0;
        int stepX = Math.max(1, w / 24);
        int stepY = Math.max(1, h / 24);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                total++;
                if (bmp.getPixel(x, y) != base) diff++;
            }
        }
        return total == 0 ? 0 : (diff * 100) / total;
    }
    private void clearSuspendedPay() {
        suspendHandler.removeCallbacksAndMessages(null);
        suspendedPayWindowId = -1;
        suspendedOverlayWindowId = -1;
        suspendedPayPkg = suspendedPayWindowPkg = suspendedPayScene = "";
        suspendedPayUntilUptime = 0L;
        suspendedFromBiometricOrLoading = false;
    }

    private void dbg(String msg) {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        android.util.Log.d(DBG_TAG, msg);
        if (ocrExecutor.isShutdown()) return;
        final String line = new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
                .format(new java.util.Date()) + " " + msg;
        ocrExecutor.execute(() -> {
            try {
                java.io.File dir = new java.io.File(getFilesDir(), "autobk");
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, "pay_trace.log");
                java.util.List<String> lines = new java.util.ArrayList<>();
                if (f.exists()) {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
                        String s;
                        while ((s = br.readLine()) != null) lines.add(s);
                    }
                }
                lines.add(line);
                while (lines.size() > 80) lines.remove(0);
                try (java.io.BufferedWriter bw = new java.io.BufferedWriter(
                        new java.io.OutputStreamWriter(new java.io.FileOutputStream(f, false), java.nio.charset.StandardCharsets.UTF_8))) {
                    for (String l : lines) {
                        bw.write(l);
                        bw.newLine();
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    /** Returns the active/focused application windowId belonging to targetPkg (or -1),
     *  excluding excludedWinId (e.g., the FingerprintCheckActivity dialog window). */
    private int findActiveAppWindowForPkg(String targetPkg, int excludedWinId) {
        if (targetPkg == null || targetPkg.isEmpty()) return -1;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return -1;
        int bestActive = -1;
        int bestAny = -1;
        for (AccessibilityWindowInfo w : windows) {
            if (w == null) continue;
            try {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                int id = w.getId();
                if (id < 0 || id == excludedWinId) continue;
                AccessibilityNodeInfo root = null;
                boolean pkgMatch = false;
                try {
                    root = w.getRoot();
                    pkgMatch = root != null && root.getPackageName() != null
                            && targetPkg.contentEquals(root.getPackageName());
                } catch (RuntimeException ignored) {
                } finally {
                    if (root != null) root.recycle();
                }
                if (!pkgMatch) continue;
                if (w.isActive() || w.isFocused()) bestActive = id;
                else if (bestAny < 0) bestAny = id;
            } finally {
                try { w.recycle(); } catch (Throwable ignored) {}
            }
        }
        return bestActive >= 0 ? bestActive : bestAny;
    }

    /** Fast 1ms UsageStats check for whether an Alipay MSP cashier activity is currently resumed in targetPkg. */
    private boolean isMspResumedInUsage(String targetPkg, AutobkConfig cfg) {
        if (targetPkg == null || targetPkg.isEmpty() || !cfg.usageAllowed()) return false;
        try {
            android.app.usage.UsageStatsManager mgr = getSystemService(android.app.usage.UsageStatsManager.class);
            if (mgr == null) return false;
            long end = System.currentTimeMillis();
            android.app.usage.UsageEvents events = mgr.queryEvents(end - 12_000L, end + 1000L);
            if (events == null) return false;
            android.app.usage.UsageEvents.Event ev = new android.app.usage.UsageEvents.Event();
            String latestCls = "";
            String latestPkg = "";
            while (events.hasNextEvent()) {
                events.getNextEvent(ev);
                if (ev.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) {
                    latestPkg = ev.getPackageName() == null ? "" : ev.getPackageName();
                    latestCls = ev.getClassName() == null ? "" : ev.getClassName();
                }
            }
            return targetPkg.equals(latestPkg) && CapturePolicy.isEmbeddedAlipayMspActivity(latestCls);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startSuspendedPayWatchdog() {
        suspendHandler.removeCallbacksAndMessages(null);
        suspendHandler.postDelayed(this::pollSuspendedPayResume, SUSPENDED_WATCHDOG_MS);
    }

    /** Lightweight 0-screenshot watchdog: catches cases where FingerprintCheckActivity closes back to
     *  MspContainerActivity without emitting TYPE_WINDOW_STATE_CHANGED or after windowId changed. */
    private void pollSuspendedPayResume() {
        if (!serviceActive || windowId >= 0 || suspendedPayWindowId < 0) {
            suspendHandler.removeCallbacksAndMessages(null);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now > suspendedPayUntilUptime || !payGate.isArmed(now)) {
            dbg("watchdog expire suspWin=" + suspendedPayWindowId);
            clearSuspendedPay();
            return;
        }
        if (!locked() && !ConfirmOverlayManager.isShowing()) {
            if (tryResumeSuspendedPay(now, new AutobkConfig(this))) {
                return;
            }
        }
        suspendHandler.postDelayed(this::pollSuspendedPayResume, SUSPENDED_WATCHDOG_MS);
    }

    /** Try exact suspendedPayWindowId first; if MspContainerActivity switched windowId or has empty
     *  Canvas/Lottie nodes after FingerprintCheckActivity closed, verify via active window / UsageStats. */
    private boolean tryResumeSuspendedPay(long eventTime, AutobkConfig cfg) {
        if (suspendedPayWindowId < 0 || suspendedPayPkg.isEmpty()) return false;
        String targetWinPkg = suspendedPayWindowPkg.isEmpty() ? suspendedPayPkg : suspendedPayWindowPkg;
        if (isSuspendedPayWindowActive()) {
            dbg("tryResume exact winId=" + suspendedPayWindowId);
            return resumeSuspendedPay(eventTime, cfg);
        }
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getWindowId() >= 0 && root.getPackageName() != null
                    && targetWinPkg.contentEquals(root.getPackageName())) {
                int activeId = root.getWindowId();
                List<String> lines = new ArrayList<>();
                collectText(root, lines, 0, new int[]{0}, false, false);
                String compact = BillTrigger.compact(lines);
                boolean textMatch = PaySuccessGate.isCompletionCueOnly(suspendedPayPkg, compact)
                        || PaySuccessGate.looksLikeActivePaySheet(suspendedPayPkg, compact);
                boolean overlayGoneAndMsp = activeId != suspendedOverlayWindowId
                        && !compact.contains("请验证指纹") && !compact.contains("验证指纹")
                        && isMspResumedInUsage(targetWinPkg, cfg);
                dbg("tryResume rootWin=" + activeId + " suspWin=" + suspendedPayWindowId
                        + " ovWin=" + suspendedOverlayWindowId + " lines=" + lines.size()
                        + " textMatch=" + textMatch + " mspUsage=" + overlayGoneAndMsp);
                if (textMatch || overlayGoneAndMsp) {
                    suspendedPayWindowId = activeId;
                    return resumeSuspendedPay(eventTime, cfg);
                }
            } else if (isMspResumedInUsage(targetWinPkg, cfg)) {
                int altWin = findActiveAppWindowForPkg(targetWinPkg, suspendedOverlayWindowId);
                dbg("tryResume rootNull/other altWin=" + altWin + " ovWin=" + suspendedOverlayWindowId);
                if (altWin >= 0) {
                    suspendedPayWindowId = altWin;
                    return resumeSuspendedPay(eventTime, cfg);
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (root != null) root.recycle();
        }
        return false;
    }

    private void clearDraftConfirm() {
        draftHandler.removeCallbacksAndMessages(null);
        pendingDraftConfirm = null;
        pendingDraftFromBioChain = false;
    }

    private void clearCheckoutState() {
        clearDraftConfirm();
        checkoutDraft = null;
        loggedDraftStashed = false;
        postBiometricUntilUptime = 0L;
        bioChain.reset();
    }

    /** If a 5-step embedded Alipay biometric chain finished cleanly without OCR veto,
     *  schedule a manual confirmation card (yielding to notifications if they arrive within 1.2s). */
    private void maybeArmBiometricChainOnExit(long nowUp, AutobkConfig cfg) {
        if (pendingDraftConfirm != null || checkoutDraft == null) return;
        if (!bioChain.isCompleteOnExit(checkoutDraft, checkoutDraft.pkg, nowUp)) return;
        PaySuccessGate.CheckoutDraft draft = checkoutDraft;
        bioChain.reset();
        pendingDraftConfirm = draft;
        pendingDraftFromBioChain = true;
        long grace = (cfg.isNotifyCaptureEnabled() && AutobkNotificationListener.isConnected())
                ? BIO_CHAIN_NOTIFY_GRACE_MS : BIO_CHAIN_NO_NOTIFY_GRACE_MS;
        dbg("BIO_CHAIN_ARMED grace=" + grace);
        draftHandler.removeCallbacksAndMessages(null);
        draftHandler.postDelayed(this::flushPendingDraftConfirm, grace);
    }

    /** Sanitized structural summary for Debug-only pay_trace.log (zero raw digits/text). */
    private static String lineShapes(List<String> lines) {
        if (lines == null || lines.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        int n = Math.min(lines.size(), 14);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            String s = lines.get(i) == null ? "" : lines.get(i).trim();
            boolean sym = s.contains("¥") || s.contains("￥") || s.contains("元");
            boolean dot = s.contains(".");
            boolean dig = s.matches(".*\\d.*");
            boolean pwd = s.contains("密码") || s.contains("指纹");
            sb.append(s.length()).append(sym ? "Y" : "").append(dot ? "D" : "").append(dig ? "#" : "").append(pwd ? "P" : "");
        }
        sb.append(']');
        return sb.toString();
    }

    private void stashCheckoutDraft(String logicalPkg, List<String> lines, long nowUp, AutobkConfig cfg) {
        PaySuccessGate.CheckoutDraft draft = PaySuccessGate.extractCheckoutDraft(logicalPkg, lines, nowUp, checkoutDraft);
        if (draft != null) {
            boolean changed = checkoutDraft == null || checkoutDraft.amountFen != draft.amountFen;
            checkoutDraft = draft;
            if ((changed || !loggedDraftStashed) && cfg.isDebugLogEnabled()) {
                loggedDraftStashed = true;
                trace("PAY_DRAFT_STASHED");
            }
        } else if (checkoutDraft == null && lines != null && !lines.isEmpty()) {
            dbg("draftMiss shapes=" + lineShapes(lines));
        }
    }

    /** Arm short-grace delivery of a checkout draft after explicit "支付成功/付款成功" flash.
     *  If a full result page with discounted actual amount (e.g. ¥9.99) arrives within 450ms,
     *  deliver() cancels this draft so only the exact result page is shown. */
    private void armDraftConfirm(PaySuccessGate.CheckoutDraft draft, AutobkConfig cfg) {
        long now = SystemClock.uptimeMillis();
        if (draft == null || !draft.isValid(draft.pkg, now)) return;
        if (pendingDraftConfirm != null && pendingDraftConfirm.amountFen == draft.amountFen
                && pendingDraftConfirm.pkg.equals(draft.pkg)) return;
        clearDraftConfirm();
        pendingDraftConfirm = draft;
        draftHandler.postDelayed(this::flushPendingDraftConfirm, DRAFT_CONFIRM_GRACE_MS);
    }

    private void flushPendingDraftConfirmSoon() {
        if (pendingDraftConfirm == null || pendingDraftFromBioChain) return;
        draftHandler.removeCallbacksAndMessages(null);
        draftHandler.postDelayed(this::flushPendingDraftConfirm, 120L);
    }

    private void flushPendingDraftConfirm() {
        PaySuccessGate.CheckoutDraft draft = pendingDraftConfirm;
        boolean fromBioChain = pendingDraftFromBioChain;
        clearCheckoutState();
        if (!serviceActive || draft == null || locked() || ConfirmOverlayManager.isShowing()) return;
        if (fromBioChain && ConfirmOverlayManager.wasDispatchedRecently(draft.pkg, 5_000L)) return;
        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.isNodeCaptureEnabled() || !cfg.getWhitelistPackages().contains(draft.pkg)
                || !cfg.trusted(draft.pkg)) return;
        ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(draft.pkg))
                .fromCheckoutDraft(draft, System.currentTimeMillis(), fromBioChain);
        if (r == null) return;
        if (cfg.isDebugLogEnabled()) trace(fromBioChain ? "PAY_BIO_CHAIN_CONFIRMED" : "PAY_DRAFT_CONFIRMED");
        ConfirmOverlayManager.dispatchCandidate(this, r, cfg, new AutobkStore(this), 0L, false, null);
    }

    private List<String> collectEventAndOverlayTexts(AccessibilityEvent event, String pkg) {
        List<String> out = new ArrayList<>();
        if (event != null && event.getText() != null) {
            for (CharSequence part : event.getText()) {
                if (part == null || part.length() > 1024) continue;
                for (String line : part.toString().split("\\n")) {
                    String s = line.trim();
                    if (!s.isEmpty() && out.size() < 48) out.add(s);
                }
            }
        }
        if (out.isEmpty() && event != null && event.getWindowId() >= 0 && pkg != null) {
            AccessibilityNodeInfo root = null;
            try {
                root = getRootInActiveWindow();
                if (root != null && root.getWindowId() == event.getWindowId()
                        && root.getPackageName() != null && pkg.contentEquals(root.getPackageName())) {
                    collectText(root, out, 0, new int[]{0}, false, false);
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (root != null) root.recycle();
            }
        }
        return out;
    }

    private boolean handleTransientOverlayCompletion(AccessibilityEvent event, String logicalPkg,
                                                     String hostPkg, String cls, AutobkConfig cfg) {
        long now = SystemClock.uptimeMillis();
        if (!payGate.isArmed(now) || !cfg.isNodeCaptureEnabled()) return false;
        List<String> overlayLines = collectEventAndOverlayTexts(event, hostPkg);
        if (overlayLines.isEmpty()) return false;
        String compact = BillTrigger.compact(overlayLines);
        if (PaySuccessGate.isCheckoutOrSensitive(compact)) {
            stashCheckoutDraft(logicalPkg, overlayLines, now, cfg);
            return false;
        }
        if (PaySuccessGate.isPaySuccessEvidence(logicalPkg, compact)) {
            String prevScene = scene;
            String prevFg = foreground;
            String prevWinPkg = windowPkg;
            String useCls = CapturePolicy.payResultContainer(logicalPkg, cls) ? cls
                    : (CapturePolicy.payResultContainer(logicalPkg, prevScene) ? prevScene : cls);
            ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(logicalPkg)).parse(
                    new CaptureEvent(logicalPkg, useCls, overlayLines, ParsedRecord.CH_ACCESSIBILITY, System.currentTimeMillis()),
                    cfg.getWhitelistPackages());
            if (r != null && PaySuccessGate.matchesPaySuccess(r, overlayLines)) {
                if (cfg.isDebugLogEnabled()) trace("PAY_SUCCESS_NODE");
                if (foreground.isEmpty()) foreground = logicalPkg;
                if (windowPkg.isEmpty()) windowPkg = hostPkg;
                if (scene.isEmpty()) scene = useCls;
                deliver(r, cfg);
                return true;
            }
            foreground = prevFg;
            windowPkg = prevWinPkg;
            scene = prevScene;
        }
        if (PaySuccessGate.isCompletionCueOnly(logicalPkg, compact)
                && checkoutDraft != null && checkoutDraft.isValid(logicalPkg, now)) {
            armDraftConfirm(checkoutDraft, cfg);
            return true;
        }
        return false;
    }

    private boolean isWindowStillActive(int targetWinId, String targetPkg) {
        if (targetWinId < 0 || targetPkg == null || targetPkg.isEmpty()) return false;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return false;
        boolean found = false;
        boolean blocked = false;
        for (AccessibilityWindowInfo w : windows) {
            if (w == null) continue;
            try {
                int type = w.getType();
                if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    blocked = true;
                } else if (type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    if (w.getId() == targetWinId && w.isActive()) {
                        AccessibilityNodeInfo root = null;
                        try {
                            root = w.getRoot();
                            if (root == null || root.getPackageName() == null
                                    || targetPkg.contentEquals(root.getPackageName())) {
                                found = true;
                            }
                        } catch (RuntimeException ignored) {
                            found = true;
                        } finally {
                            if (root != null) root.recycle();
                        }
                    } else if (w.isActive() || w.isFocused()) {
                        blocked = true;
                    }
                }
            } finally {
                try { w.recycle(); } catch (Throwable ignored) {}
            }
        }
        return found && !blocked;
    }

    private boolean isSuspendedPayWindowActive() {
        return isWindowStillActive(suspendedPayWindowId,
                suspendedPayWindowPkg.isEmpty() ? suspendedPayPkg : suspendedPayWindowPkg);
    }

    private boolean resumeSuspendedPay(long eventTime, AutobkConfig cfg) {
        if (suspendedPayWindowId < 0 || suspendedPayPkg.isEmpty() || suspendedPayScene.isEmpty()) return false;
        long now = SystemClock.uptimeMillis();
        if (now > suspendedPayUntilUptime || !payGate.isArmed(now)
                || !cfg.getWhitelistPackages().contains(suspendedPayPkg) || !cfg.trusted(suspendedPayPkg)) {
            clearSuspendedPay();
            return false;
        }
        String resumePkg = suspendedPayPkg;
        String resumeWinPkg = suspendedPayWindowPkg.isEmpty() ? suspendedPayPkg : suspendedPayWindowPkg;
        String resumeScene = suspendedPayScene;
        int resumeWinId = suspendedPayWindowId;
        boolean fastOcr = suspendedFromBiometricOrLoading;
        resetWindow();
        foreground = resumePkg;
        windowPkg = resumeWinPkg;
        scene = resumeScene;
        windowId = resumeWinId;
        clearSuspendedPay();
        if (fastOcr) {
            payGate.clearSensitiveImmediate();
            postBiometricUntilUptime = now + 8_000L;
        } else {
            payGate.clearSensitive();
        }
        if (cfg.isDebugLogEnabled()) trace("PAY_RESUMED");
        startDetail(eventTime > 0 ? eventTime : now, cfg);
        // Inspect Accessibility Nodes immediately (0ms, 0 screenshots) so 300-400ms
        // Alipay/WeChat flash completion overlays are caught before auto-dismissing.
        inspectWindow(cfg, true, java.util.Collections.emptyList());
        long ticket = generation;
        mainHandler.postDelayed(() -> readDetail(ticket), 120L);
        mainHandler.postDelayed(() -> readDetail(ticket), 260L);
        mainHandler.postDelayed(() -> readDetail(ticket), PaySuccessGate.SENSITIVE_COOLDOWN_MS);
        return true;
    }

    private void applyWhitelistConfig() {
        if (walletWatch != null) walletWatch.stop();
        clearSuspendedPay();
        clearCheckoutState();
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
                        | AccessibilityEvent.TYPE_WINDOWS_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            if (cfg.isNotifyCaptureEnabled()) info.eventTypes |= AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
            Set<String> listenPkgs = new java.util.HashSet<>(apps);
            if (apps.contains(ParsedRecord.PKG_ALIPAY)
                    && (cfg.isNodeCaptureEnabled() || cfg.isOcrCaptureEnabled())) {
                listenPkgs.addAll(CapturePolicy.EMBEDDED_ALIPAY_HOSTS);
            }
            info.packageNames = listenPkgs.toArray(new String[0]);
        } else {
            info.packageNames = new String[0];
        }
        setServiceInfo(info);
        if (!apps.isEmpty() && !ocrExecutor.isShutdown())
            ocrExecutor.execute(() -> {
                if (cfg.isNodeCaptureEnabled()) new RuleEngine();
                if (cfg.isOcrCaptureEnabled()) AutobkOcrEngine.warmUp(getApplicationContext());
            });
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!serviceActive || event == null) return;
        // System window metadata is only useful for invalidating an existing visit
        // or re-binding an underlying pay container after a password/loading dialog closes.
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (postBiometricDialogBound && windowId >= 0 && !isWindowStillActive(windowId, windowPkg)) {
                maybeArmBiometricChainOnExit(SystemClock.uptimeMillis(), new AutobkConfig(this));
            }
            if (pendingDraftConfirm != null) {
                String activeWinPkg = windowPkg.isEmpty() ? pendingDraftConfirm.pkg : windowPkg;
                String suspWinPkg = suspendedPayWindowPkg.isEmpty() ? pendingDraftConfirm.pkg : suspendedPayWindowPkg;
                if (!isWindowStillActive(windowId, activeWinPkg)
                        && (suspendedPayWindowId < 0 || !isWindowStillActive(suspendedPayWindowId, suspWinPkg))) {
                    flushPendingDraftConfirmSoon();
                }
            }
            if (windowId < 0 && suspendedPayWindowId >= 0) {
                long now = SystemClock.uptimeMillis();
                if (now > suspendedPayUntilUptime || !payGate.isArmed(now)) {
                    clearSuspendedPay();
                } else if (!locked() && !ConfirmOverlayManager.isShowing()) {
                    tryResumeSuspendedPay(event.getEventTime(), new AutobkConfig(this));
                }
                return;
            }
            if (windowId < 0 || event.getWindowId() != windowId || !CapturePolicy.billDetail(foreground, scene)) return;
            if ((event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0) resetWindow();
            else if ((event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_TITLE) != 0) {
                resetVisit();
                startDetail(event.getEventTime(), new AutobkConfig(this));
            }
            return;
        }
        if (event.getPackageName() == null) return;
        String eventPkg = event.getPackageName().toString();
        boolean embeddedHost = CapturePolicy.isEmbeddedAlipayHost(eventPkg);
        String pkg = embeddedHost ? ParsedRecord.PKG_ALIPAY : eventPkg;
        int type = event.getEventType();
        if (embeddedHost && type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && ConfirmOverlayManager.isShowing()) return;
        // Keep the framework timeout at zero: a subsequent pane event can otherwise
        // replace the Activity event. Throttle content locally before querying the signer.
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (windowId < 0 && suspendedPayWindowId >= 0 && suspendedPayWindowPkg.equals(eventPkg)) {
                AutobkConfig cfg = new AutobkConfig(this);
                if (event.getWindowId() == suspendedPayWindowId) {
                    if (!resumeSuspendedPay(event.getEventTime(), cfg)) return;
                } else if (!tryResumeSuspendedPay(event.getEventTime(), cfg)) {
                    return;
                }
            }
            if (windowId < 0 || windowId != event.getWindowId() || !windowPkg.equals(eventPkg)) return;
            long interval = (sharedBill() || payContainer()) && !rejectedContainer && lastHit.isEmpty()
                    ? BILL_QUIET_MS : NODE_PARSE_COOLDOWN_MS;
            long remaining = interval - (SystemClock.elapsedRealtime() - lastNodeParseMs);
            if (remaining > 0 && !((sharedBill() || payContainer()) && (event.isPassword()
                    || "android.widget.EditText".contentEquals(String.valueOf(event.getClassName()))
                    || (event.getText().size() >= 4 && new AutobkConfig(this).isNodeCaptureEnabled())))) {
                if ((lastHit.isEmpty() || sharedBill() || payContainer()) && isDetail() && !mainHandler.hasCallbacks(trailingRead))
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
            // Strict fence for embedded Alipay MSP hosts (Taobao/Eleme/Gaode/Xianyu):
            // drop all host shopping/browsing activities in O(1) with 0 node reads & 0 screenshots.
            if (embeddedHost) {
                boolean isMspAct = CapturePolicy.isEmbeddedAlipayMspActivity(cls);
                boolean inActiveMsp = (windowId >= 0 && windowPkg.equals(eventPkg))
                        || (suspendedPayWindowId >= 0 && suspendedPayWindowPkg.equals(eventPkg));
                if (!isMspAct && (!inActiveMsp || !CapturePolicy.isEmbeddedAlipayMspOverlay(cls))) {
                    // Underlying Taobao page (e.g. TTDetailActivity) can fire delayed background events while
                    // translucent MspContainerActivity or FingerprintCheckActivity is still active!
                    if (inActiveMsp) {
                        boolean nonMspNowActive = event.getWindowId() >= 0
                                && isWindowStillActive(event.getWindowId(), eventPkg);
                        if (!nonMspNowActive
                                || (windowId >= 0 && isWindowStillActive(windowId, eventPkg))
                                || (suspendedPayWindowId >= 0 && isSuspendedPayWindowActive())) {
                            return;
                        }
                    }
                    if (pendingDraftConfirm != null) flushPendingDraftConfirmSoon();
                    else if (inActiveMsp) maybeArmBiometricChainOnExit(SystemClock.uptimeMillis(), cfg);
                    if (inActiveMsp) {
                        clearSuspendedPay();
                        if (pendingDraftConfirm == null) {
                            checkoutDraft = null;
                            bioChain.reset();
                        }
                        resetWindow();
                    }
                    return;
                }
            }
            if (ParsedRecord.PKG_WECHAT.equals(pkg) && cfg.walletCompat()
                    && (WechatBillRoute.entry(cls) || walletWatch != null)) {
                if (walletWatch == null) walletWatch = new WechatBillWatch(this, ocrExecutor);
                walletWatch.onScene(cls);
            }
            if (windowId < 0 && suspendedPayWindowId >= 0 && event.getWindowId() == suspendedPayWindowId
                    && suspendedPayWindowPkg.equals(eventPkg) && !PaySuccessGate.isPayExitActivity(cls)) {
                if (resumeSuspendedPay(event.getEventTime(), cfg)) {
                    cls = scene;
                }
            }
            if (windowId >= 0 && windowId == event.getWindowId() && windowPkg.equals(eventPkg)
                    && (CapturePolicy.paneUpdate(cls)
                        || (sharedBill() && "android.webkit.WebView".equals(cls))
                        || (payContainer() && !PaySuccessGate.isPayExitActivity(cls)
                            && !CapturePolicy.allowedScene(pkg, cls)
                            && !CapturePolicy.sharedBillContainer(pkg, cls)
                            && !CapturePolicy.payResultContainer(pkg, cls)))) {
                if (!sharedBill() && !payContainer()) return;
                cls = scene;
            }
            boolean isPayScene = embeddedHost
                    ? CapturePolicy.isEmbeddedAlipayMspActivity(cls)
                    : CapturePolicy.payResultContainer(pkg, cls);
            updatePayProvenance(pkg, cls, cfg);
            if (!isPayScene) {
                maybeFlushDeferredPayOverlay();
            }
            if ((!CapturePolicy.allowedScene(pkg, cls) && !CapturePolicy.sharedBillContainer(pkg, cls) && !isPayScene)
                    || event.getWindowId() < 0) {
                long now = SystemClock.uptimeMillis();
                if (handleTransientOverlayCompletion(event, pkg, eventPkg, cls, cfg)) {
                    return;
                }
                // Post-biometric completion popup: e.g. Alipay/Taobao pops an empty-node android.app.Dialog
                // showing an animated checkmark + "付款成功" for ~0.5-1.0s right after FingerprintCheckActivity closes!
                // Instead of pausing it as a password dialog, bind it for immediate guarded OCR (FLAG_SECURE &
                // sensitive-node guards still block any password keypad with 0 bitmaps).
                if (payContainer() && windowId >= 0 && lastHit.isEmpty()
                        && windowPkg.equals(eventPkg) && event.getWindowId() >= 0
                        && "android.app.Dialog".equals(cls)
                        && postBiometricUntilUptime > now && payGate.isArmed(now)) {
                    List<String> dlgLines = collectEventAndOverlayTexts(event, eventPkg);
                    String dlgCompact = BillTrigger.compact(dlgLines);
                    if (dlgLines.isEmpty() && !PaySuccessGate.isCheckoutOrSensitive(dlgCompact)) {
                        String keepFg = foreground;
                        String keepWinPkg = windowPkg;
                        String keepScene = scene;
                        dbg("POST_BIO_DIALOG_BIND winId=" + event.getWindowId() + " prevWin=" + windowId
                                + " draftSet=" + (checkoutDraft != null));
                        resetWindow();
                        foreground = keepFg;
                        windowPkg = keepWinPkg;
                        scene = keepScene;
                        windowId = event.getWindowId();
                        postBiometricDialogBound = true;
                        bioChain.onCompletionDialogOpen(now);
                        captureWindowBounds(windowId, boundDialogBounds);
                        dbg("POST_BIO_DIALOG_BOUNDS=" + boundDialogBounds.toShortString());
                        payGate.clearSensitiveImmediate();
                        startDetail(event.getEventTime(), cfg);
                        inspectWindow(cfg, true, java.util.Collections.emptyList());
                        return;
                    }
                }
                // Transparent pay containers (WxaLiteAppTransparentLiteUI) sit above OrderHandlerUI & LauncherUI;
                // ignore delayed/background events from underlying inactive windows while our bound pay window is still active!
                if (payContainer() && windowId >= 0 && windowPkg.equals(eventPkg)
                        && isWindowStillActive(windowId, windowPkg)) {
                    if (lastHit.isEmpty() && !scheduled && attempts == 0 && payGate.readyForGuardedOcr(now)) {
                        readDetail(generation);
                    }
                    return;
                }
                // Transient password / biometric / loading dialog over an active pay container:
                // pause capture with 0 screenshots, but remember the underlying window to re-bind on dismiss!
                if (payContainer() && windowId >= 0 && lastHit.isEmpty()
                        && windowPkg.equals(eventPkg) && !PaySuccessGate.isPayExitActivity(cls)
                        && (PaySuccessGate.isTransientPayOverlay(cls) || event.getWindowId() >= 0)
                        && payGate.isArmed(now)) {
                    if (postBiometricDialogBound && cls != null && cls.contains("CashDeskActivity")) {
                        maybeArmBiometricChainOnExit(now, cfg);
                    }
                    suspendedPayWindowId = windowId;
                    suspendedOverlayWindowId = event.getWindowId();
                    suspendedPayPkg = foreground;
                    suspendedPayWindowPkg = windowPkg;
                    suspendedPayScene = scene;
                    suspendedPayUntilUptime = now + 60_000L;
                    String clsLower = cls == null ? "" : cls.toLowerCase(java.util.Locale.ROOT);
                    suspendedFromBiometricOrLoading = clsLower.contains("fingerprint")
                            || clsLower.contains("biometric")
                            || clsLower.contains("verifyidentity")
                            || clsLower.contains("loading");
                    if (clsLower.contains("fingerprint") || clsLower.contains("biometric") || clsLower.contains("verifyidentity")) {
                        if (checkoutDraft != null) bioChain.onBiometricPause(now);
                    } else if (clsLower.contains("pwd") || clsLower.contains("password")) {
                        bioChain.veto();
                    }
                    dbg("PAY_DIALOG_PAUSE cls=" + cls + " suspWin=" + suspendedPayWindowId
                            + " ovWin=" + suspendedOverlayWindowId + " draftSet=" + (checkoutDraft != null));
                    payGate.markSensitive(now);
                    if (cfg.isDebugLogEnabled()) trace("PAY_DIALOG_PAUSE");
                    resetWindow();
                    startSuspendedPayWatchdog();
                    return;
                }
                if (PaySuccessGate.isPayExitActivity(cls)
                        || (!windowPkg.isEmpty() && !windowPkg.equals(eventPkg))
                        || (!suspendedPayWindowPkg.isEmpty() && !suspendedPayWindowPkg.equals(eventPkg))) {
                    dbg("clearSusp exit=" + PaySuccessGate.isPayExitActivity(cls)
                            + " cls=" + cls + " winPkg=" + windowPkg + " suspPkg=" + suspendedPayWindowPkg + " evPkg=" + eventPkg);
                    clearSuspendedPay();
                    if (pendingDraftConfirm != null) flushPendingDraftConfirmSoon();
                    else if (PaySuccessGate.isPayExitActivity(cls)) checkoutDraft = null;
                }
                // On Android 12 devices (e.g., vivo V1981A) where WeChat hides pay-result windows (windowId < 0),
                // delegate guarded WechatPaySuccessLayout OCR to WechatBillWatch when payGate is armed.
                if (isPayScene && event.getWindowId() < 0 && ParsedRecord.PKG_WECHAT.equals(pkg)
                        && payGate.isArmed(now) && cfg.walletCompat()) {
                    if (walletWatch == null) walletWatch = new WechatBillWatch(this, ocrExecutor);
                    walletWatch.onPaySuccessCandidate(cls);
                }
                if (!embeddedHost && !CapturePolicy.paneUpdate(cls) && !PaySuccessGate.isTransientPayOverlay(cls)) {
                    lastTrackedPkg = pkg;
                    lastTrackedCls = cls;
                }
                // A recent chat/preview event is a timing hint only, never capture authorization.
                if (ParsedRecord.PKG_WECHAT.equals(pkg) && (cls.endsWith(".LuckyMoneyNewReceiveUI")
                        || cls.endsWith(".ChattingUI") || cls.endsWith(".LauncherUI")))
                    lastPacketEntryUptime = event.getEventTime();
                if (cfg.isDebugLogEnabled() && ParsedRecord.PKG_WECHAT.equals(pkg)) {
                    if (CapturePolicy.sharedBillContainer(pkg, cls)) new AutobkStore(this).log("BILL_NO_WINDOW");
                    else if (CapturePolicy.packetDetail(cls)) new AutobkStore(this).log("PACKET_NO_WINDOW");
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
                    && (CapturePolicy.packetDetail(cls) || CapturePolicy.billDetail(pkg, cls) || isPayScene);
            if (retryDetail || windowId != event.getWindowId() || !windowPkg.equals(eventPkg) || !scene.equals(cls)) {
                resetWindow();
                foreground = pkg;
                windowPkg = eventPkg;
                scene = cls;
                windowId = event.getWindowId();
                if (!embeddedHost && !CapturePolicy.paneUpdate(cls)) {
                    lastTrackedPkg = pkg;
                    lastTrackedCls = cls;
                }
            }
        }
        if (windowId < 0 || windowId != event.getWindowId() || !windowPkg.equals(eventPkg)
                || locked()) return;
        if ((sharedBill() || payContainer())
                && (event.isPassword() || "android.widget.EditText".contentEquals(String.valueOf(event.getClassName())))) {
            if (payContainer()) pausePaySensitive(SystemClock.uptimeMillis());
            else pauseSensitiveWindow(true);
            return;
        }
        if (manualBill) return;
        startDetail(event.getEventTime(), cfg);
        List<String> hints = new ArrayList<>();
        if ((sharedBill() || payContainer()) && cfg.isNodeCaptureEnabled()
                && SystemClock.uptimeMillis() - event.getEventTime() <= 1000) {
            for (CharSequence part : event.getText()) {
                if (part == null || part.length() > 2048) continue;
                for (String line : part.toString().split("\\n")) {
                    if (hints.size() == MAX_NODES) break;
                    if (!line.trim().isEmpty()) hints.add(line.trim());
                }
            }
        }
        inspectWindow(cfg, payContainer(), hints);
    }

    private void startDetail(long eventTime, AutobkConfig cfg) {
        boolean packet = CapturePolicy.packetDetail(scene);
        if (isDetail() && !rejectedContainer && !detailRechecks && lastHit.isEmpty()) {
            detailRechecks = true;
            detailStartedMs = SystemClock.elapsedRealtime();
            if (packet) packetEventUptime = eventTime;
            else billEventUptime = eventTime;
            if (cfg.isDebugLogEnabled()) trace(packet ? "PACKET_OPEN"
                    : sharedBill() ? "BILL_CONTAINER"
                    : (payContainer() && !CapturePolicy.billDetail(foreground, scene)) ? "PAY_OPEN" : "BILL_OPEN");
            long ticket = generation;
            for (long delay : packet ? PACKET_RECHECK_MS : DETAIL_RECHECK_MS) {
                mainHandler.postDelayed(() -> readDetail(ticket), delay);
            }
        }
    }

    private void readDetail(long ticket) {
        if (!serviceActive || ticket != generation || !isDetail()
                || (!lastHit.isEmpty() && !sharedBill()) || locked() || ConfirmOverlayManager.isShowing()) return;
        // A slow WebView read can make several timers expire in the same main-loop turn.
        if (sharedBill()) {
            long remaining = BILL_QUIET_MS - (SystemClock.elapsedRealtime() - lastNodeParseMs);
            if (remaining > 0) {
                if (!mainHandler.hasCallbacks(trailingRead)) mainHandler.postDelayed(trailingRead, remaining);
                return;
            }
        }
        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.getWhitelistPackages().contains(foreground) || !cfg.trusted(foreground)) return;
        if (!cfg.isNodeCaptureEnabled() && (!cfg.isOcrCaptureEnabled() || scheduled || attempts > 0)) return;
        inspectWindow(cfg, true, java.util.Collections.emptyList());
    }

    private void inspectWindow(AutobkConfig cfg, boolean refresh, List<String> hints) {
        mainHandler.removeCallbacks(trailingRead);
        String pkg = foreground;
        lastNodeParseMs = SystemClock.elapsedRealtime();
        List<String> lines = new ArrayList<>();
        billReadUptime = SystemClock.uptimeMillis();
        if (!readWindow(cfg.isNodeCaptureEnabled() ? lines : null, refresh)) {
            if (payContainer() && cfg.isNodeCaptureEnabled() && !hints.isEmpty()) {
                String hc = BillTrigger.compact(hints);
                long nowUp = SystemClock.uptimeMillis();
                if (!PaySuccessGate.isCheckoutOrSensitive(hc)) {
                    if (PaySuccessGate.isPaySuccessEvidence(pkg, hc) && parseNodes(cfg, hints, true)) return;
                    if (PaySuccessGate.isCompletionCueOnly(pkg, hc)
                            && checkoutDraft != null && checkoutDraft.isValid(pkg, nowUp)) {
                        armDraftConfirm(checkoutDraft, cfg);
                        return;
                    }
                }
            }
            if (detailRechecks && !reportedWindowMiss && cfg.isDebugLogEnabled()) {
                reportedWindowMiss = true;
                new AutobkStore(this).log("DETAIL_ROOT_UNAVAILABLE");
            }
            return;
        }
        boolean shared = sharedBill();
        boolean pay = payContainer();
        String text = (shared || pay) ? BillTrigger.compact(lines) : "";
        String hintCompact = (shared || pay) ? BillTrigger.compact(hints) : "";
        boolean paySensitive = pay
                ? (inputPresent || PaySuccessGate.isCheckoutOrSensitive(text) || PaySuccessGate.isCheckoutOrSensitive(hintCompact))
                : (inputPresent || sensitive(lines) || sensitive(hints));
        if (paySensitive) {
            if (pay) {
                long nowUp = SystemClock.uptimeMillis();
                if (cfg.isNodeCaptureEnabled() && !lines.isEmpty()) {
                    stashCheckoutDraft(pkg, lines, nowUp, cfg);
                }
                if (postBiometricUntilUptime > nowUp) {
                    if (inputPresent || text.contains("输入支付密码") || text.contains("验证密码")
                            || text.contains("支付失败") || text.contains("付款失败") || text.contains("余额不足")) {
                        bioChain.veto();
                    } else if (!lines.isEmpty()) {
                        bioChain.onPostBiometricProcessing(nowUp);
                    }
                }
                dbg("inspect paySensitive lines=" + lines.size() + " input=" + inputPresent
                        + " draftSet=" + (checkoutDraft != null));
                pausePaySensitive(nowUp);
            } else {
                pauseSensitiveWindow(false);
            }
            return;
        }
        if (pay) {
            if (cfg.isNodeCaptureEnabled() && !lines.isEmpty()
                    && !PaySuccessGate.isCompletionCueOnly(pkg, text)) {
                stashCheckoutDraft(pkg, lines, SystemClock.uptimeMillis(), cfg);
            }
            dbg("inspect payOpen lines=" + lines.size() + " hints=" + hints.size()
                    + " doneCue=" + PaySuccessGate.isCompletionCueOnly(pkg, text)
                    + " draftSet=" + (checkoutDraft != null));
            payGate.clearSensitive();
            if (!shared && PaySuccessGate.isNonPayPage(text)) return;
        }
        if (shared) lastNodeParseMs = SystemClock.elapsedRealtime();
        if (shared && (BillTrigger.blocked(text) || BillTrigger.blocked(hintCompact))) {
            // List animations can deliver hundreds of content events. Cancel all
            // pending captures once, but keep the read throttle until a page change.
            if (!rejectedContainer) {
                resetVisit();
                rejectedContainer = true;
                if (cfg.isDebugLogEnabled()) trace("BILL_SKIP_PAGE");
            }
            lastNodeParseMs = SystemClock.elapsedRealtime();
            return;
        }
        boolean proof = shared && BillTrigger.evidence(pkg, text);
        boolean payProof = pay && PaySuccessGate.isPaySuccessEvidence(pkg, text);
        if (rejectedContainer) {
            if (!proof && !payProof && !nativeTitle && !BillTrigger.evidence(pkg, hintCompact)) return;
            rejectedContainer = false;
            startDetail(billReadUptime, cfg);
        }
        if (nativeTitle && !reportedTitle && cfg.isDebugLogEnabled()) {
            reportedTitle = true;
            trace("BILL_TITLE_READY");
        }
        if (!lines.isEmpty() && (!shared || proof || payProof) && parseNodes(cfg, lines, false)) return;
        if (pay && !lines.isEmpty() && cfg.isNodeCaptureEnabled()
                && PaySuccessGate.isCompletionCueOnly(pkg, text)
                && checkoutDraft != null && checkoutDraft.isValid(pkg, SystemClock.uptimeMillis())) {
            armDraftConfirm(checkoutDraft, cfg);
            return;
        }
        // Do not merge fragments from a previous transaction into the current page.
        if (shared && !proof && !hints.isEmpty() && (lines.isEmpty() || nativeTitle)
                && BillTrigger.evidence(pkg, hintCompact)
                && parseNodes(cfg, hints, true)) return;
        if (shared && !proof && !nativeTitle && !(pay && payGate.isArmed(SystemClock.uptimeMillis()))) {
            if (!lastHit.isEmpty() || scheduled) resetVisit();
            if (!waitingForBill && cfg.isDebugLogEnabled()) trace("BILL_WAIT_FIELDS");
            waitingForBill = true;
            return;
        }
        if (ConfirmOverlayManager.isShowing() || !cfg.isOcrCaptureEnabled() || scheduled || attempts != 0) return;
        long elapsed = SystemClock.elapsedRealtime() - detailStartedMs;
        if (CapturePolicy.packetDetail(scene)) {
            schedule(generation, PacketTiming.first(elapsed, Build.VERSION.SDK_INT < 34,
                    packetEventUptime, lastPacketEntryUptime));
        } else if (CapturePolicy.billDetail(pkg, scene) && (!shared || proof || nativeTitle)) {
            schedule(generation, Math.max(0, (shared && !proof ? 240 : 120) - elapsed));
        } else if (pay && payGate.isArmed(SystemClock.uptimeMillis())) {
            long nowUp = SystemClock.uptimeMillis();
            if (!payGate.readyForGuardedOcr(nowUp)) {
                long ticket = generation;
                mainHandler.postDelayed(() -> readDetail(ticket), PaySuccessGate.SENSITIVE_COOLDOWN_MS);
            } else {
                long ocrDelay = postBiometricDialogBound ? 40L
                        : ParsedRecord.PKG_ALIPAY.equals(pkg) ? Math.max(0, 60 - elapsed) : Math.max(0, 180 - elapsed);
                schedule(generation, ocrDelay);
            }
        } else if (CapturePolicy.allowScreenshot(pkg, scene)) {
            schedule(generation, 350);
        }
    }

    private boolean parseNodes(AutobkConfig cfg, List<String> lines, boolean event) {
        ParsedRecord r = new RuleEngine(cfg.getMerchantMemory(foreground)).parse(
                new CaptureEvent(foreground, scene, lines, ParsedRecord.CH_ACCESSIBILITY, System.currentTimeMillis()),
                cfg.getWhitelistPackages());
        if (r == null) return false;
        if (sharedBill() && cfg.isDebugLogEnabled() && !lastHit.equals(BillTrigger.visitKey(r))) {
            logBillTiming(billReadUptime, event ? "BILL_EVENT_MATCH" : "BILL_NODE_MATCH");
        } else if (payContainer() && cfg.isDebugLogEnabled()) {
            trace("PAY_SUCCESS_NODE");
        }
        deliver(r, cfg);
        return true;
    }

    private void trace(String tag) {
        if (!ocrExecutor.isShutdown()) ocrExecutor.execute(() -> new AutobkStore(this).log(tag));
    }

    private void logBillTiming(long readStart, String tag) {
        long start = billEventUptime;
        long end = SystemClock.uptimeMillis();
        // Diagnostics must not delay posting the card. No text, IDs or amounts.
        if (!ocrExecutor.isShutdown()) ocrExecutor.execute(() -> {
            AutobkStore store = new AutobkStore(this);
            store.log(tag);
            if (start > 0 && readStart >= start) store.logBillTiming(readStart - start, end - readStart);
        });
    }

    static android.graphics.Rect physicalDisplayBounds(Context ctx) {
        android.view.WindowManager wm = ctx.getSystemService(android.view.WindowManager.class);
        if (wm != null) {
            android.graphics.Rect max = wm.getMaximumWindowMetrics().getBounds();
            if (max.width() > 0 && max.height() > 0) return max;
        }
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return new android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    private boolean locked() {
        android.app.KeyguardManager km = getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        return km == null || km.isKeyguardLocked() || pm == null || !pm.isInteractive();
    }

    static boolean sensitive(List<String> lines) {
        if (lines == null) return false;
        for (String line : lines)
            if (line != null && SENSITIVE_PATTERN.matcher(line).find()) return true;
        return false;
    }

    private boolean readWindow(List<String> lines, boolean refresh) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            String expectedPkg = windowPkg.isEmpty() ? foreground : windowPkg;
            if (root == null || root.getWindowId() != windowId || root.getPackageName() == null
                    || !expectedPkg.contentEquals(root.getPackageName())) return false;
            nativeTitle = alipayWebContent = inputPresent = false;
            // XRiver's list exposes many off-screen rows and updates continuously.
            // Reject it by native title before touching any transaction row.
            if (sharedBill() && ParsedRecord.PKG_ALIPAY.equals(foreground)
                    && (lines != null || manualBill) && isAlipayList(root)) {
                if (lines != null) lines.add("账单列表");
                else inputPresent = true;
                return true;
            }
            if (lines != null || manualBill) collectText(root, lines, 0, new int[]{0}, refresh, sharedBill());
            nativeTitle &= alipayWebContent;
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            if (root != null) root.recycle();
        }
    }

    private static boolean isAlipayList(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> titles = root.findAccessibilityNodeInfosByViewId(BillTrigger.ALIPAY_TITLE_ID);
        boolean list = false;
        for (AccessibilityNodeInfo title : titles) {
            try {
                if (title.isVisibleToUser() && "账单".equals(String.valueOf(title.getText()))) list = true;
            } finally { title.recycle(); }
        }
        return list;
    }

    private void deliver(ParsedRecord r, AutobkConfig cfg) {
        boolean bill = CapturePolicy.billDetail(foreground, scene)
                && (!payContainer() || r.timestampMs != r.capturedAtMs || !r.tradeNo.isEmpty());
        boolean pay = payContainer() && !bill;
        String key = bill ? BillTrigger.visitKey(r) : r.dedupKey();
        if (lastHit.equals(key)) return;
        if (bill && ConfirmOverlayManager.isShowing()) return;
        clearSuspendedPay();
        clearCheckoutState();
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        scheduled = false;
        attempts = PaySuccessGate.MAX_PAY_ATTEMPTS;
        manualBill = false;
        if (bill && !lastHit.isEmpty()) billEventUptime = SystemClock.uptimeMillis();
        lastHit = key;
        ConfirmOverlayManager.OverlayBlockedCallback onBlocked = !pay ? null : candidate -> {
            deferredPayRecord = candidate;
            deferredPayUntilUptime = SystemClock.uptimeMillis() + DEFERRED_PAY_TTL_MS;
            if (cfg.isDebugLogEnabled()) trace("PAY_DEFERRED");
        };
        ConfirmOverlayManager.dispatchCandidate(this, r, cfg, new AutobkStore(this),
                bill ? billEventUptime : packetEventUptime, bill, onBlocked);
    }

    private boolean valid(long ticket) { return valid(ticket, false); }

    private boolean valid(long ticket, boolean beforeShot) {
        boolean payGuard = allowPayScreenshot();
        if (!serviceActive || ticket != generation || locked() || ConfirmOverlayManager.isShowing()
                || (!sharedBill() && !payGuard && !CapturePolicy.allowScreenshot(foreground, scene))) return false;
        AutobkConfig cfg = new AutobkConfig(this);
        List<String> proof = (sharedBill() || payGuard) && cfg.isNodeCaptureEnabled() ? new ArrayList<>() : null;
        long readStart = SystemClock.uptimeMillis();
        if (!cfg.isOcrCaptureEnabled() || !cfg.getWhitelistPackages().contains(foreground)
                || !cfg.trusted(foreground) || !readWindow(proof, false) || inputPresent) return false;
        String text = proof == null ? "" : BillTrigger.compact(proof);
        if (payGuard) {
            if (PaySuccessGate.isCheckoutOrSensitive(text) || PaySuccessGate.isNonPayPage(text)) {
                return false;
            }
            if (beforeShot && proof != null && PaySuccessGate.isPaySuccessEvidence(foreground, text)) {
                billReadUptime = readStart;
                if (parseNodes(cfg, proof, false)) return false;
            }
        }
        if (sharedBill()) {
            boolean billReady = !sensitive(proof) && BillTrigger.mayCapture(foreground, text, nativeTitle, manualBill);
            if (!billReady && !payGuard) return false;
            // The body may have loaded during the OCR countdown. Reuse this read
            // rather than starting a screenshot and waiting for the next timer.
            if (beforeShot && !manualBill && proof != null && BillTrigger.evidence(foreground, text)) {
                billReadUptime = readStart;
                if (parseNodes(cfg, proof, false)) return false;
            }
        }
        // Before API 34, only accept a single full-screen application on the default display.
        if (Build.VERSION.SDK_INT < 34) {
            android.graphics.Rect bounds = new android.graphics.Rect();
            android.graphics.Rect displayBounds = physicalDisplayBounds(this);
            boolean found = false;
            boolean disallowed = false;
            List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return false;
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w == null) continue;
                try {
                    if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) {
                        if (w.isActive() || w.isFocused()) disallowed = true;
                        continue;
                    }
                    if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                        w.getBoundsInScreen(bounds);
                        if (!WechatBillRoute.isIgnorableEdgeOverlay(w.isFocused(), w.isActive(),
                                bounds.width(), bounds.height(), displayBounds.width(), displayBounds.height())) {
                            disallowed = true;
                        }
                        continue;
                    }
                    if (disallowed) continue;
                    boolean alipayHalfSheet = payGuard && ParsedRecord.PKG_ALIPAY.equals(foreground);
                    if (w.getId() != windowId || !w.isActive() || w.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        if (!(alipayHalfSheet && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                                && !w.isActive() && !w.isFocused())) {
                            disallowed = true;
                        }
                        continue;
                    }
                    w.getBoundsInScreen(bounds);
                    float minW = alipayHalfSheet ? .85f : .95f;
                    float minH = alipayHalfSheet ? .30f : .85f;
                    found = bounds.width() >= displayBounds.width() * minW
                            && bounds.height() >= displayBounds.height() * minH;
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
        if (manualBill) {
            finishManual("窗口已变化，已取消截图识别");
            return;
        }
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
                           List<String> lines, long elapsed, String error, boolean payOcr) {
        boolean packet = CapturePolicy.packetDetail(cls);
        boolean sameVisit = ticket == generation;
        if (sameVisit) scheduled = false;
        if (!sameVisit) {
            // Alipay 3rd-party SDK sheets often auto-close back to the merchant app while PP-OCRv5 is still running.
            // If we already captured a valid pay-success frame, deliver it instead of discarding it!
            if (payOcr && serviceActive && !locked() && error == null && lines != null && !lines.isEmpty()) {
                String compactLate = BillTrigger.compact(lines);
                AutobkConfig cfgLate = new AutobkConfig(this);
                boolean flashOk = postBiometricUntilUptime > SystemClock.uptimeMillis()
                        && PaySuccessGate.isPostBiometricFlashSuccess(pkg, compactLate);
                dbg("handleOcrLate lines=" + lines.size() + " flashOk=" + flashOk
                        + " draftSet=" + (checkoutDraft != null));
                if (!PaySuccessGate.isCheckoutOrSensitive(compactLate) && !PaySuccessGate.isNonPayPage(compactLate)) {
                    ParsedRecord lateRec = new RuleEngine(cfgLate.getMerchantMemory(pkg)).parse(
                            new CaptureEvent(pkg, cls, lines, ParsedRecord.CH_OCR, captured),
                            cfgLate.getWhitelistPackages());
                    if (lateRec != null && PaySuccessGate.matchesPaySuccess(lateRec, lines)) {
                        if (cfgLate.isDebugLogEnabled()) trace("PAY_SUCCESS_OCR");
                        clearCheckoutState();
                        ConfirmOverlayManager.dispatchCandidate(this, lateRec, cfgLate, new AutobkStore(this), 0L, false, null);
                        return;
                    }
                }
                if ((flashOk || PaySuccessGate.isCompletionCueOnly(pkg, compactLate))
                        && checkoutDraft != null && checkoutDraft.isValid(pkg, SystemClock.uptimeMillis())) {
                    armDraftConfirm(checkoutDraft, cfgLate);
                    flushPendingDraftConfirmSoon();
                }
            }
            return;
        }
        if (!valid(ticket)) {
            // Same guard if window closed just before valid(ticket) check completed on a payOcr frame.
            if (payOcr && serviceActive && !locked() && error == null && lines != null && !lines.isEmpty()) {
                String compactLate = BillTrigger.compact(lines);
                AutobkConfig cfgLate = new AutobkConfig(this);
                boolean flashOk = (postBiometricDialogBound || postBiometricUntilUptime > SystemClock.uptimeMillis())
                        && PaySuccessGate.isPostBiometricFlashSuccess(pkg, compactLate);
                dbg("handleOcrInvalid lines=" + lines.size() + " flashOk=" + flashOk
                        + " draftSet=" + (checkoutDraft != null));
                if (!PaySuccessGate.isCheckoutOrSensitive(compactLate) && !PaySuccessGate.isNonPayPage(compactLate)) {
                    ParsedRecord lateRec = new RuleEngine(cfgLate.getMerchantMemory(pkg)).parse(
                            new CaptureEvent(pkg, cls, lines, ParsedRecord.CH_OCR, captured),
                            cfgLate.getWhitelistPackages());
                    if (lateRec != null && PaySuccessGate.matchesPaySuccess(lateRec, lines)) {
                        if (cfgLate.isDebugLogEnabled()) trace("PAY_SUCCESS_OCR");
                        deliver(lateRec, cfgLate);
                        return;
                    }
                }
                if ((flashOk || PaySuccessGate.isCompletionCueOnly(pkg, compactLate))
                        && checkoutDraft != null && checkoutDraft.isValid(pkg, SystemClock.uptimeMillis())) {
                    armDraftConfirm(checkoutDraft, cfgLate);
                    flushPendingDraftConfirmSoon();
                    return;
                }
            }
            blocked(ticket);
            return;
        }
        if (payOcr && (AutobkOcrEngine.PAY_LOADING.equals(error) || AutobkOcrEngine.PAY_NOT_READY.equals(error))) {
            if (new AutobkConfig(this).isDebugLogEnabled()) trace("PAY_OCR_READY");
            long nextDelay = PaySuccessGate.payRetryDelayMs(attempts, AutobkOcrEngine.PAY_LOADING.equals(error));
            if (nextDelay >= 0 && payGate.readyForGuardedOcr(SystemClock.uptimeMillis())) {
                schedule(ticket, nextDelay);
            }
            return;
        }
        if (error != null) {
            if (isDetail()) new AutobkStore(this).log("DETAIL_OCR_ERROR");
            if (manualBill) {
                finishManual("本次识别失败，请稍后重试");
                return;
            }
            if (packet) retryPacket(ticket, false);
            else if (attempts < 2 && isDetail()
                    && AutobkOcrEngine.BUSY_ERROR.equals(error)) schedule(ticket, 1050);
            return;
        }
        String compact = BillTrigger.compact(lines);
        boolean flashSuccess = payOcr && postBiometricDialogBound
                && PaySuccessGate.isPostBiometricFlashSuccess(pkg, compact);
        if (flashSuccess && checkoutDraft != null && checkoutDraft.isValid(pkg, SystemClock.uptimeMillis())) {
            dbg("handleOcr FLASH_HIT lines=" + lines.size());
            armDraftConfirm(checkoutDraft, new AutobkConfig(this));
            return;
        }
        if (payOcr ? PaySuccessGate.isCheckoutOrSensitive(compact) : sensitive(lines)) {
            if (payOcr && (compact.contains("输入支付密码") || compact.contains("验证密码") || compact.contains("请验证指纹"))) {
                bioChain.veto();
            }
            if (payOcr) pausePaySensitive(SystemClock.uptimeMillis());
            else pauseSensitiveWindow(true);
            return;
        }
        if (payOcr && PaySuccessGate.isNonPayPage(compact)) {
            bioChain.veto();
            attempts = PaySuccessGate.MAX_PAY_ATTEMPTS;
            return;
        }
        AutobkConfig config = new AutobkConfig(this);
        ParsedRecord record = new RuleEngine(config.getMerchantMemory(pkg)).parse(
                new CaptureEvent(pkg, cls, lines, ParsedRecord.CH_OCR, captured), config.getWhitelistPackages());
        if (payOcr && record != null && !PaySuccessGate.matchesPaySuccess(record, lines)) {
            record = null;
        }
        if (payOcr && record == null && PaySuccessGate.isCompletionCueOnly(pkg, compact)
                && checkoutDraft != null && checkoutDraft.isValid(pkg, SystemClock.uptimeMillis())) {
            armDraftConfirm(checkoutDraft, config);
            return;
        }
        if (payOcr) {
            dbg("handleOcr payOcr lines=" + (lines == null ? -1 : lines.size())
                    + " rec=" + (record != null) + " doneCue=" + PaySuccessGate.isCompletionCueOnly(pkg, compact)
                    + " draftSet=" + (checkoutDraft != null));
            if (config.isDebugLogEnabled()) {
                trace(record != null ? "PAY_SUCCESS_OCR" : "PAY_OCR_MISS");
            }
        } else if (config.isDebugLogEnabled() && !packet && isDetail() && record != null) {
            logBillTiming(billShotUptime, "BILL_OCR_MATCH");
        } else if (config.isDebugLogEnabled() && isDetail()) {
            String prefix = packet ? "PACKET_" : "BILL_";
            new AutobkStore(this).log(prefix + (record != null
                    ? "OCR_MATCH" : lines.isEmpty() ? "OCR_EMPTY" : "OCR_MISS"));
        }
        if (record != null) deliver(record, config);
        else if (manualBill) finishManual("未匹配完整的账单详情，请核对页面");
        else if (packet) retryPacket(ticket, android.text.TextUtils.join("", lines)
                .replaceAll("\\s+", "").contains("红包"));
        else if (payOcr) {
            long nextDelay = (postBiometricDialogBound && attempts < 3)
                    ? 180L
                    : PaySuccessGate.payRetryDelayMs(attempts, false);
            if (nextDelay >= 0 && payGate.readyForGuardedOcr(SystemClock.uptimeMillis())) {
                schedule(ticket, nextDelay);
            }
        } else if (attempts < 2) {
            boolean loading = android.text.TextUtils.join(" ", lines)
                    .matches(".*(加载中|请稍候|处理中).*");
            if (isDetail()) schedule(ticket, 1050);
            else if (loading && elapsed < 1800) schedule(ticket, 750);
        }
    }

    static Bitmap copyFrame(ScreenshotResult result) {
        try (HardwareBuffer hb = result.getHardwareBuffer()) {
            if (hb == null) return null;
            Bitmap hardware = null;
            try {
                hardware = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
            } catch (IllegalArgumentException ignored) {
                // Some Android 14-16 HDR/wide-gamut surfaces report color spaces rejected by wrapHardwareBuffer.
            }
            if (hardware == null) {
                try {
                    hardware = Bitmap.wrapHardwareBuffer(hb, null);
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
            }
            if (hardware == null) return null;
            try { return hardware.copy(Bitmap.Config.ARGB_8888, false); }
            finally { hardware.recycle(); }
        } catch (RuntimeException ex) { return null; }
    }

    private void schedule(long ticket, long delay) {
        scheduled = true;
        mainHandler.postDelayed(() -> {
            if (ticket != generation) return;
            if (!valid(ticket, true)) {
                blocked(ticket);
                return;
            }
            attempts++;
            requestMs = SystemClock.elapsedRealtime();
            if (CapturePolicy.billDetail(foreground, scene)) billShotUptime = SystemClock.uptimeMillis();
            final String pkg = foreground, cls = scene;
            final boolean packet = CapturePolicy.packetDetail(cls);
            final boolean payOcr = CapturePolicy.payResultContainer(pkg, cls)
                    && (!CapturePolicy.sharedBillContainer(pkg, cls) || (!nativeTitle && !manualBill));
            final boolean useDisplayFallback = payOcr && postBiometricDialogBound;
            final long captured = System.currentTimeMillis();
            TakeScreenshotCallback callback = new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    if (!serviceActive || ticket != generation) {
                        try (HardwareBuffer ignored = result.getHardwareBuffer()) {}
                        return;
                    }
                    final Bitmap rawImage = copyFrame(result);
                    if (rawImage == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                    final Bitmap image = (payOcr && postBiometricDialogBound)
                            ? preparePayBitmap(rawImage, useDisplayFallback)
                            : rawImage;
                    if (image == null) { onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); return; }
                    if (payOcr) {
                        dbg("shotOk disp=" + useDisplayFallback + " bmp=" + image.getWidth() + "x" + image.getHeight()
                                + " varPct=" + sampleNonUniformPct(image));
                    }
                    getMainExecutor().execute(() -> {
                        if (!valid(ticket)) {
                            blocked(ticket);
                            image.recycle();
                            return;
                        }
                        AutobkOcrEngine.Callback parsed = (lines, elapsed, error) ->
                                getMainExecutor().execute(() -> handleOcr(ticket, pkg, cls, captured, lines, elapsed, error, payOcr));
                        if (packet) {
                            AutobkOcrEngine.recognizePacket(AutobkAccessibilityService.this, image, parsed);
                        } else if (payOcr) {
                            AutobkOcrEngine.recognizePaySuccess(AutobkAccessibilityService.this, image,
                                    ParsedRecord.PKG_WECHAT.equals(pkg), parsed);
                        } else {
                            AutobkOcrEngine.recognize(AutobkAccessibilityService.this, image, true, parsed);
                        }
                    });
                }
                @Override public void onFailure(int code) {
                    getMainExecutor().execute(() -> {
                        if (ticket == generation) {
                            scheduled = false;
                            if (payOcr) dbg("shotFail code=" + code + " winId=" + windowId);
                            if (manualBill) {
                                finishManual("当前画面无法截图，请分享账单截图补记");
                                return;
                            }
                            if (payOcr && Build.VERSION.SDK_INT >= 34
                                    && code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                                // Password/biometric keypad sets FLAG_SECURE on Android 14-16; keep waiting
                                // cleanly (0 bitmap allocated) until WeChat drops FLAG_SECURE on "支付成功".
                                payGate.markSensitive(SystemClock.uptimeMillis());
                                if (new AutobkConfig(AutobkAccessibilityService.this).isDebugLogEnabled()) {
                                    trace("PAY_SECURE_WAIT");
                                }
                                if (SystemClock.elapsedRealtime() - detailStartedMs < 25_000L) {
                                    attempts = Math.max(0, attempts - 1);
                                    mainHandler.postDelayed(() -> {
                                        if (ticket != generation || scheduled || !lastHit.isEmpty()) return;
                                        payGate.clearSensitive();
                                        schedule(ticket, PaySuccessGate.SENSITIVE_COOLDOWN_MS);
                                    }, 850L);
                                }
                                return;
                            }
                            if (payOcr && (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                    || code == ERROR_TAKE_SCREENSHOT_INVALID_WINDOW
                                    || code == ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                                    && attempts < PaySuccessGate.MAX_PAY_ATTEMPTS) {
                                schedule(ticket, 1050);
                                return;
                            }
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
                if (Build.VERSION.SDK_INT >= 34 && !useDisplayFallback) takeScreenshotOfWindow(windowId, ocrExecutor, callback);
                else takeScreenshot(Display.DEFAULT_DISPLAY, ocrExecutor, callback);
            } catch (RuntimeException error) { callback.onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR); }
        }, delay);
    }

    private void collectText(AccessibilityNodeInfo node, List<String> out, int depth, int[] count, boolean refresh,
                             boolean shared) {
        if (node == null || depth > MAX_DEPTH || count[0] >= MAX_NODES) return;
        // A cached child can still be the placeholder when the final event was missed.
        // Limit synchronous refreshes to the header, never a whole participant list.
        int index = count[0]++;
        // Each refresh is synchronous IPC. A WebView exposes virtual children and
        // refreshes its subtree on content events. Do not refresh 32 wrappers per pass.
        boolean alipayWebView = shared && ParsedRecord.PKG_ALIPAY.equals(foreground)
                && "com.alipay.mywebview.sdk.WebView".contentEquals(String.valueOf(node.getClassName()));
        if (refresh && (shared ? index == 0 || alipayWebView || "android.webkit.WebView".equals(String.valueOf(node.getClassName()))
                : index < 32) && !node.refresh()) return;
        // Some XRiver pages mount an empty accessibility provider before the DOM
        // becomes readable. Ask it for the timestamp label once to prime virtual nodes.
        if (alipayWebView && !refresh && out != null && node.getChildCount() == 0 && !waitingForBill) {
            List<AccessibilityNodeInfo> labels = node.findAccessibilityNodeInfosByText("支付时间");
            for (AccessibilityNodeInfo label : labels) label.recycle();
        }
        if (node.isPassword() || ((shared || manualBill) && node.isEditable())) {
            inputPresent = true;
            return;
        }

        if (shared && node.getPackageName() != null && !foreground.contentEquals(node.getPackageName())) return;
        boolean readable = out != null && (!shared || node.isVisibleToUser());
        CharSequence text = readable ? node.getText() : null;
        if (alipayWebView && readable) alipayWebContent = true;
        if (shared && ParsedRecord.PKG_ALIPAY.equals(foreground) && node.isVisibleToUser()
                && "android.widget.TextView".contentEquals(String.valueOf(node.getClassName()))
                && BillTrigger.ALIPAY_TITLE_ID.equals(node.getViewIdResourceName())
                && BillTrigger.detailTitle(text)) nativeTitle = true;
        if (text != null && text.length() > 0) {
            String s = text.toString().trim();
            if (!s.isEmpty()) out.add(s);
        } else if (readable) {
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
                    collectText(child, out, depth + 1, count, refresh, shared);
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
