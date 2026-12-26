package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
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
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Primary capture channel: Android AccessibilityService with strict whitelist filtering
 * (WeChat + Alipay) and FlowLedger-informed smart OCR fallback:
 *  - Skips non-payment WeChat windows (LauncherUI, BrandServiceTimelineUI, ChattingUI, LuckyMoneyNewPrepareUI, etc.)
 *  - Delays takeScreenshot() ~550ms after window transition so animations settle (no Discord/prev-app capture!)
 *  - Retries once at +950ms if the first frame is blank/loading on a payment page
 *  - Uses shorter cross-activity cooldown (1200ms) so fast transitions into payment screens are never starved
 *  - Skips OCR while our own confirmation overlay or post-commit Toast is visible
 */
public final class AutobkAccessibilityService extends AccessibilityService {
    private static final int MAX_NODES = 260;
    private static final int MAX_DEPTH = 22;
    private static final long OCR_COOLDOWN_SAME_CLASS_MS = 2000L;
    private static final long OCR_COOLDOWN_NEW_CLASS_MS = 700L;
    private static final long OCR_SETTLE_DELAY_MS = 350L;
    private static final long[] OCR_PROBE_DELAYS_MS = new long[]{350L, 1100L, 2200L, 3600L};
    private static final long SELF_UI_GUARD_MS = 1800L;
    private static final long NODE_PARSE_COOLDOWN_MS = 250L;

    private static volatile AutobkAccessibilityService instance;
    private volatile boolean serviceActive;

    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingOcrRunnable;
    private String pendingOcrClass = "";
    private long lastNodeParseMs = 0L;
    private long lastOcrTriggerMs = 0L;
    private String lastOcrClassName = "";
    private String lastEmptyLogClass = "";
    private String lastClassName = "";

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
        new AutobkStore(this).log("A11Y", "无障碍自动记账服务已连接");
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        serviceActive = false;
        instance = null;
        cancelPendingOcr();
        ConfirmOverlayManager.dismissOverlay();
        new AutobkStore(this).log("A11Y", "无障碍服务已断开");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        serviceActive = false;
        instance = null;
        cancelPendingOcr();
        ConfirmOverlayManager.dismissOverlay();
        ocrExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
    }

    private void cancelPendingOcr() {
        if (pendingOcrRunnable != null) {
            mainHandler.removeCallbacks(pendingOcrRunnable);
            pendingOcrRunnable = null;
            pendingOcrClass = "";
        }
    }

    private void applyWhitelistConfig() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) info = new AccessibilityServiceInfo();
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    | AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 120;
            info.flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            info.packageNames = new String[]{ParsedRecord.PKG_WECHAT, ParsedRecord.PKG_ALIPAY};
            setServiceInfo(info);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();

        AutobkConfig cfg = new AutobkConfig(this);
        Set<String> whitelist = cfg.getWhitelistPackages();
        if (!whitelist.contains(pkg)) return;

        int eventType = event.getEventType();
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getClassName() != null) {
            String cn = event.getClassName().toString();
            // Ignore transient system/view class names so we keep the real Activity class
            if (!isTransientViewClass(cn)) {
                lastClassName = cn;
            }
        }

        AutobkStore store = new AutobkStore(this);
        RuleEngine engine = new RuleEngine(cfg.getMerchantMemory());

        // Handle notification/toast stream using FlowLedger-aligned strict notification parser
        if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (!cfg.isNotifyCaptureEnabled()) return;
            // Avoid double-parsing if dedicated NotificationListenerService is already connected
            if (AutobkNotificationListener.isConnected()) return;
            List<String> texts = new ArrayList<String>();
            if (event.getText() != null) {
                for (CharSequence cs : event.getText()) {
                    if (cs != null && cs.length() > 0) texts.add(cs.toString());
                }
            }
            if (!texts.isEmpty()) {
                String title = texts.get(0);
                StringBuilder body = new StringBuilder();
                for (int i = 1; i < texts.size(); i++) {
                    if (body.length() > 0) body.append('\n');
                    body.append(texts.get(i));
                }
                ParsedRecord nr = engine.parseNotification(pkg, title, body.toString(),
                        System.currentTimeMillis(), whitelist);
                if (nr != null) {
                    handleCandidate(nr, cfg, store);
                }
            }
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastNodeParseMs < NODE_PARSE_COOLDOWN_MS) {
            return;
        }
        lastNodeParseMs = now;

        // Don't read our own overlay card
        if (ConfirmOverlayManager.isShowing()) return;

        if (!cfg.isNodeCaptureEnabled() && !cfg.isOcrCaptureEnabled()) return;
        List<String> nodeTexts = new ArrayList<String>();
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null) {
                CharSequence rootPkg = root.getPackageName();
                if (rootPkg != null && !pkg.equals(rootPkg.toString())) {
                    return;
                }
                collectText(root, nodeTexts, 0, new int[]{0});
            }
        } catch (Throwable ignored) {
        } finally {
            if (root != null) {
                try {
                    root.recycle();
                } catch (Throwable ignored) {
                }
            }
        }

        boolean nodeParsed = false;
        if (cfg.isNodeCaptureEnabled() && !nodeTexts.isEmpty()) {
            ParsedRecord rec = engine.parse(new CaptureEvent(pkg, lastClassName, nodeTexts,
                    ParsedRecord.CH_ACCESSIBILITY, System.currentTimeMillis()), whitelist);
            if (rec != null) {
                nodeParsed = true;
                cancelPendingOcr();
                handleCandidate(rec, cfg, store);
            }
        }

        if (cfg.isDebugLogEnabled() && nodeTexts.isEmpty() && eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String sc = shortClass(lastClassName);
            if (!sc.equals(lastEmptyLogClass)) {
                lastEmptyLogClass = sc;
                store.log("A11Y", "空节点(微信屏蔽): " + pkg + " / " + sc);
            }
        } else if (!nodeTexts.isEmpty()) {
            lastEmptyLogClass = "";
        }

        // Bundled ML Kit Chinese OCR fallback (Android 11+ / API 30+)
        if (!nodeParsed && cfg.isOcrCaptureEnabled() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (now - ConfirmOverlayManager.getLastUiInteractionMs() < SELF_UI_GUARD_MS) {
                return;
            }
            if (!shouldTriggerOcr(pkg, nodeTexts, lastClassName, eventType)) {
                return;
            }
            boolean isNewClass = !lastClassName.equals(lastOcrClassName);
            long cooldown = isNewClass ? OCR_COOLDOWN_NEW_CLASS_MS : OCR_COOLDOWN_SAME_CLASS_MS;
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || now - lastOcrTriggerMs >= cooldown) {
                scheduleOcr(pkg, lastClassName, OCR_SETTLE_DELAY_MS, 0);
            }
        }
    }

    private void scheduleOcr(final String pkg, final String cls, long delayMs, final int probeIndex) {
        if (!serviceActive) return;
        // Never cancel-starve an already scheduled OCR for the SAME activity class
        // (WeChat emits duplicate TYPE_WINDOW_STATE_CHANGED events for UIPageFragmentActivity!).
        if (pendingOcrRunnable != null && cls.equals(pendingOcrClass)) {
            return;
        }
        cancelPendingOcr();
        pendingOcrClass = cls;
        pendingOcrRunnable = new Runnable() {
            @Override
            public void run() {
                pendingOcrRunnable = null;
                pendingOcrClass = "";
                if (!serviceActive) return;
                AutobkConfig cfg = new AutobkConfig(AutobkAccessibilityService.this);
                if (!cfg.isOcrCaptureEnabled() || ConfirmOverlayManager.isShowing()) return;
                if (SystemClock.elapsedRealtime() - ConfirmOverlayManager.getLastUiInteractionMs() < SELF_UI_GUARD_MS) {
                    return;
                }
                Set<String> whitelist = cfg.getWhitelistPackages();
                if (!whitelist.contains(pkg)) return;
                if (!cls.equals(lastClassName)) return;
                AccessibilityNodeInfo active = null;
                try {
                    active = getRootInActiveWindow();
                    if (active != null) {
                        CharSequence activePkg = active.getPackageName();
                        if (activePkg != null && !pkg.equals(activePkg.toString())) {
                            return;
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (active != null) {
                        try {
                            active.recycle();
                        } catch (Throwable ignored) {
                        }
                    }
                }

                lastOcrTriggerMs = SystemClock.elapsedRealtime();
                lastOcrClassName = cls;
                AutobkStore store = new AutobkStore(AutobkAccessibilityService.this);
                RuleEngine engine = new RuleEngine(cfg.getMerchantMemory());
                triggerScreenshotOcr(pkg, cls, whitelist, cfg, store, engine, probeIndex);
            }
        };
        mainHandler.postDelayed(pendingOcrRunnable, delayMs);
    }

    private static boolean isTransientViewClass(String cn) {
        String s = shortClass(cn).toLowerCase(Locale.ROOT);
        return s.length() <= 3
                || s.contains("framelayout")
                || s.contains("linearlayout")
                || s.contains("relativelayout")
                || s.contains("textview")
                || s.contains("dialog")
                || s.contains("toast")
                || s.contains("popupwindow");
    }

    private static boolean shouldTriggerOcr(String pkg, List<String> nodeTexts, String cls, int eventType) {
        String shortLower = shortClass(cls).toLowerCase(Locale.ROOT);

        // Hard-skip known NON-payment WeChat windows (learned from vivo V1981A real logs!)
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            if (shortLower.contains("launcherui")
                    || shortLower.contains("brandservice")
                    || shortLower.contains("chattingui")
                    || shortLower.contains("luckymoneynewprepare")
                    || shortLower.contains("luckymoneyprepare")
                    || shortLower.contains("luckymoneynewreceive")
                    || shortLower.contains("luckymoneybeforedetail")
                    || shortLower.contains("selectcontact")
                    || shortLower.contains("searchui")
                    || shortLower.contains("contactinfo")
                    || shortLower.contains("mainsettingsui")
                    || shortLower.contains("commonsettingsui")
                    || shortLower.contains("mallindex")
                    || shortLower.contains("walletbalance")
                    || shortLower.contains("appbrand")) {
                return false;
            }
            // Known WeChat Pay / Bill / RedPacket Detail / Remittance / UIPageFragmentActivity windows
            // Deliberately excludes generic WebView/Flutter/LiteApp article browsers to avoid high-frequency OCR drain.
            boolean isWeChatPayWindow = shortLower.contains("uipagefragment")
                    || shortLower.contains("walletpay")
                    || shortLower.contains("walletorder")
                    || shortLower.contains("walletpwd")
                    || shortLower.contains("remittance")
                    || shortLower.contains("luckymoneydetail")
                    || shortLower.contains("luckymoneynewdetail")
                    || shortLower.contains("luckymoneynothook")
                    || shortLower.contains("collect")
                    || shortLower.contains("offline")
                    || shortLower.contains("bill")
                    || shortLower.contains("pay")
                    || shortLower.contains("canvas")
                    || shortLower.contains("mock");
            if (isWeChatPayWindow) return true;
        }

        // Alipay payment / bill windows
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) {
            if (shortLower.contains("pay") || shortLower.contains("bill") || shortLower.contains("receipt")
                    || shortLower.contains("cashier") || shortLower.contains("msp") || shortLower.contains("launcher")
                    || shortLower.contains("render") || shortLower.contains("nebulax") || shortLower.contains("mock")) {
                return true;
            }
        }

        // Empty/very sparse node tree on unknown activity inside whitelist
        if (nodeTexts.size() <= 3 && eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return true;
        }

        // Page contains explicit payment anchor word but node regex failed
        for (String t : nodeTexts) {
            if (t.contains("支付成功") || t.contains("付款成功") || t.contains("交易成功")
                    || t.contains("收款成功") || t.contains("账单详情") || t.contains("退款成功")) {
                return true;
            }
        }
        return false;
    }

    private void triggerScreenshotOcr(final String pkg, final String cls, final Set<String> whitelist,
                                      final AutobkConfig cfg, final AutobkStore store, final RuleEngine engine,
                                      final int probeIndex) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
            takeScreenshot(Display.DEFAULT_DISPLAY, ocrExecutor, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    Bitmap bmp = null;
                    try (HardwareBuffer hb = result.getHardwareBuffer()) {
                        if (!serviceActive || hb == null) return;
                        ColorSpace cs = result.getColorSpace();
                        bmp = Bitmap.wrapHardwareBuffer(hb, cs);
                        if (bmp != null) {
                            Bitmap soft = bmp.copy(Bitmap.Config.ARGB_8888, false);
                            bmp.recycle();
                            bmp = soft;
                        }
                    } catch (Throwable t) {
                        if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                        store.log("OCR_ERR", "截图转换失败: " + t.getMessage());
                        return;
                    }
                    if (bmp == null) return;
                    AutobkOcrEngine.recognize(AutobkAccessibilityService.this, bmp, true,
                            new AutobkOcrEngine.Callback() {
                                @Override
                                public void onResult(List<String> lines, long elapsedMs, String error) {
                                    if (error != null) {
                                        if (cfg.isDebugLogEnabled()) {
                                            store.log("OCR_ERR", pkg + " " + error);
                                        }
                                        return;
                                    }
                                    if (cfg.isDebugLogEnabled()) {
                                        StringBuilder preview = new StringBuilder();
                                        int lim = Math.min(lines.size(), 6);
                                        for (int i = 0; i < lim; i++) {
                                            if (i > 0) preview.append('/');
                                            preview.append(lines.get(i));
                                        }
                                        store.log("OCR", pkg + " [" + shortClass(cls) + "] "
                                                + lines.size() + " 行 (" + elapsedMs + "ms): " + preview);
                                    }
                                    ParsedRecord rec = engine.parse(new CaptureEvent(
                                            pkg, cls, lines, ParsedRecord.CH_OCR, System.currentTimeMillis()), whitelist);
                                    if (rec != null) {
                                        handleCandidate(rec, cfg, store);
                                    } else {
                                        if (cfg.isDebugLogEnabled()) {
                                            store.log("OCR_MISS", pkg + " [" + shortClass(cls) + "] 未命中规则");
                                        }
                                        // Adaptive multi-probe follow-up strictly gated to explicit payment windows
                                        // or sparse/transitional payment states (password/fingerprint/loading -> "支付成功"),
                                        // avoiding continuous OCR on static non-payment screens.
                                        final int nextProbe = probeIndex + 1;
                                        if (serviceActive && nextProbe < OCR_PROBE_DELAYS_MS.length
                                                && shouldFollowUpOcrProbe(pkg, cls, lines)) {
                                            final long nextDelay = Math.max(450L,
                                                    OCR_PROBE_DELAYS_MS[nextProbe] - OCR_PROBE_DELAYS_MS[probeIndex]);
                                            mainHandler.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    if (serviceActive && cls.equals(lastClassName) && !ConfirmOverlayManager.isShowing()) {
                                                        scheduleOcr(pkg, cls, nextDelay, nextProbe);
                                                    }
                                                }
                                            });
                                        }
                                    }
                                }
                            });
                }

                @Override
                public void onFailure(int errorCode) {
                    if (cfg.isDebugLogEnabled()) {
                        store.log("OCR_ERR", "takeScreenshot 失败 code=" + errorCode);
                    }
                }
            });
        } catch (Throwable t) {
            if (cfg.isDebugLogEnabled()) {
                store.log("OCR_ERR", "调用截屏异常: " + t.getMessage());
            }
        }
    }

    private static boolean shouldFollowUpOcrProbe(String pkg, String cls, List<String> lines) {
        if (lines == null || lines.size() <= 4) return true;
        String lower = shortClass(cls).toLowerCase(Locale.ROOT);
        boolean explicitPayScreen = lower.contains("walletpay")
                || lower.contains("walletpwd")
                || lower.contains("uipagefragment")
                || lower.contains("remittance")
                || lower.contains("cashier")
                || lower.contains("msp")
                || (ParsedRecord.PKG_ALIPAY.equals(pkg) && lower.contains("pay"));
        if (!explicitPayScreen) return false;
        for (String line : lines) {
            if (line == null) continue;
            if (line.contains("支付密码") || line.contains("输入密码") || line.contains("确认支付")
                    || line.contains("立即付款") || line.contains("立即支付") || line.contains("指纹")
                    || line.contains("面容") || line.contains("付款中") || line.contains("支付中")
                    || line.contains("支付方式") || line.contains("请稍候") || line.contains("加载中")) {
                return true;
            }
        }
        return false;
    }

    private void handleCandidate(ParsedRecord record, AutobkConfig cfg, AutobkStore store) {
        ConfirmOverlayManager.dispatchCandidate(this, record, cfg, store);
    }

    private static void collectText(AccessibilityNodeInfo node, List<String> out, int depth, int[] count) {
        if (node == null || depth > MAX_DEPTH || count[0] >= MAX_NODES) return;
        if (node.isPassword()) return;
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

    private static String shortClass(String cls) {
        if (cls == null) return "";
        int idx = cls.lastIndexOf('.');
        return idx >= 0 ? cls.substring(idx + 1) : cls;
    }
}

