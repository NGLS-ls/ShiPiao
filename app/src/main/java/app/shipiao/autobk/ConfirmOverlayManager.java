package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Presents the confirmation popup card over payment apps when SYSTEM_ALERT_WINDOW is granted,
 * and gracefully degrades to an interactive heads-up notification otherwise.
 */
public final class ConfirmOverlayManager {
    private static final String CHANNEL_ID = "shipiao_autobk_confirm";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile View currentView;
    private static volatile WindowManager currentWm;
    private static volatile long lastUiInteractionMs = 0L;
    private static volatile long lastDispatchedUptimeMs = 0L;
    private static volatile String lastDispatchedPkg = "";

    private ConfirmOverlayManager() {}

    public static boolean isShowing() {
        return currentView != null;
    }

    static boolean wasDispatchedRecently(String pkg, long withinMs) {
        if (pkg == null || !pkg.equals(lastDispatchedPkg) || lastDispatchedUptimeMs <= 0L) return false;
        long delta = android.os.SystemClock.uptimeMillis() - lastDispatchedUptimeMs;
        return delta >= 0L && delta <= withinMs;
    }

    public static long getLastUiInteractionMs() {
        return lastUiInteractionMs;
    }

    public static void markUiInteraction() {
        lastUiInteractionMs = android.os.SystemClock.elapsedRealtime();
    }

    interface OverlayBlockedCallback {
        void onOverlayBlocked(ParsedRecord candidate);
    }

    /**
     * Unified candidate dispatch used by AccessibilityService and NotificationListenerService.
     * Supports optional secondary confirmation for suspected duplicate transactions.
     */
    public static void dispatchCandidate(Context context, ParsedRecord record, AutobkConfig cfg, AutobkStore store) {
        dispatchCandidate(context, record, cfg, store, 0, false, null);
    }

    static void dispatchCandidate(Context context, ParsedRecord record, AutobkConfig cfg,
                                  AutobkStore store, long detailEventUptime, boolean bill) {
        dispatchCandidate(context, record, cfg, store, detailEventUptime, bill, null);
    }

    static void dispatchCandidate(Context context, ParsedRecord record, AutobkConfig cfg,
                                  AutobkStore store, long detailEventUptime, boolean bill,
                                  OverlayBlockedCallback onBlocked) {
        if (record == null || !cfg.getWhitelistPackages().contains(record.sourcePkg) || !cfg.trusted(record.sourcePkg)) return;
        if ((ParsedRecord.CH_OCR.equals(record.channel) && !cfg.isOcrCaptureEnabled())
                || (ParsedRecord.CH_NOTIFICATION.equals(record.channel) && !cfg.isNotifyCaptureEnabled())
                || (ParsedRecord.CH_ACCESSIBILITY.equals(record.channel) && !cfg.isNodeCaptureEnabled())) return;
        long windowMs = cfg.getDedupWindowSeconds() * 1000L;
        boolean dupConfirm = cfg.isDupConfirmEnabled();
        DedupCache.Decision decision = SharedDedup.INSTANCE.evaluateAt(
                record, windowMs, dupConfirm, isShowing(), android.os.SystemClock.elapsedRealtime());

        if (decision == DedupCache.Decision.SKIP_TRADE_NO
                || decision == DedupCache.Decision.SKIP_BURST
                || decision == DedupCache.Decision.SKIP_WINDOW) {
            store.log("DEDUP");
            return;
        }

        String targetId = record.ledgerId.isEmpty() ? cfg.getDefaultLedgerId() : record.ledgerId;
        // If this dated bill detail matches an already-booked tradeNo or recently saved front-loaded
        // pay-success entry (even with device-vs-server clock skew), backfill its tradeNo and skip re-popup.
        if (bill && !record.tradeNo.isEmpty()
                && LedgerCodec.reconcileBookedBill(LedgerBridge.file(context, targetId), record)) {
            SharedDedup.INSTANCE.recordTradeNo(record, android.os.SystemClock.elapsedRealtime());
            store.log("PAY_RECONCILED");
            return;
        }
        boolean possibleDup = decision == DedupCache.Decision.POSSIBLE_DUPLICATE;
        try {
            possibleDup |= LedgerCodec.hasSimilar(LedgerBridge.file(context, targetId), record, windowMs);
        } catch (Exception e) {
            possibleDup = true;
        }
        ParsedRecord candidate = record.withLedgerId(targetId).withPossibleDuplicate(possibleDup);
        lastDispatchedPkg = candidate.sourcePkg;
        lastDispatchedUptimeMs = android.os.SystemClock.uptimeMillis();
        store.log(possibleDup ? "HIT_DUP" : "HIT");

        // Always confirm suspected duplicates instead of silently double-booking
        if (cfg.isPopupConfirmMode() || possibleDup || !CapturePolicy.mayAutoCommit(candidate)) {
            showConfirm(context, candidate, detailEventUptime, bill, onBlocked);
        } else {
            if (!store.upsert(candidate)) {
                SharedDedup.INSTANCE.clear();
                MAIN.post(() -> Toast.makeText(context, "记录保存失败，请手工核对", Toast.LENGTH_LONG).show());
                return;
            }
            LedgerCodec.AppendResult res = LedgerBridge.commitRecord(context, candidate, false);
            if (res.success) {
                SharedDedup.INSTANCE.markSettled(candidate);
            } else {
                // Never silently drop a failed auto-commit: surface notification so user can retry
                postConfirmNotification(context.getApplicationContext(),
                        candidate.withStatus(ParsedRecord.STATUS_FAILED));
            }
        }
    }

    public static void showConfirm(final Context context, final ParsedRecord record) {
        showConfirm(context, record, 0, false, null);
    }

    private static void showConfirm(final Context context, final ParsedRecord record, long detailEventUptime,
                                    boolean bill, final OverlayBlockedCallback onBlocked) {
        final boolean isA11y = context instanceof AccessibilityService;
        final Context overlayCtx = isA11y ? context : context.getApplicationContext();
        final Context appCtx = context.getApplicationContext();
        final AutobkStore store = new AutobkStore(appCtx);
        if (!store.upsert(record)) {
            SharedDedup.INSTANCE.clear();
            MAIN.post(() -> Toast.makeText(appCtx, "待确认记录保存失败，请检查存储并手动核对", Toast.LENGTH_LONG).show());
            return;
        }

        if (isA11y || canDrawOverlays(appCtx)) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (isShowing() || !showOverlayCard(overlayCtx, record, isA11y, detailEventUptime, bill)) {
                        postConfirmNotification(appCtx, record);
                        if (onBlocked != null) onBlocked.onOverlayBlocked(record);
                    }
                }
            });
        } else {
            postConfirmNotification(appCtx, record);
            if (onBlocked != null) onBlocked.onOverlayBlocked(record);
        }
    }

    public static boolean canDrawOverlays(Context context) {
        return Settings.canDrawOverlays(context);
    }

    public static void dismissOverlay() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissOverlayNow();
        } else {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    dismissOverlayNow();
                }
            });
        }
    }

    private static void dismissOverlayNow() {
        if (currentView != null && currentWm != null) {
            try {
                currentWm.removeView(currentView);
            } catch (Throwable ignored) {
            }
        }
        currentView = null;
        currentWm = null;
        markUiInteraction();
    }

    private static boolean showOverlayCard(final Context ctx, final ParsedRecord record, boolean useA11yOverlay,
                                           long detailEventUptime, boolean bill) {
        try {
            dismissOverlayNow();
            final WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return false;

            final AutobkStore store = new AutobkStore(ctx);
            View card = ConfirmUiBuilder.buildCard(ctx, record, new ConfirmUiBuilder.Listener() {
                @Override
                public void onConfirm(ParsedRecord edited, Runnable onFailure) {
                    LedgerCodec.AppendResult res = LedgerBridge.commitRecord(ctx, edited, true);
                    if (res.success) {
                        SharedDedup.INSTANCE.markSettled(edited);
                        dismissOverlay();
                        Toast.makeText(ctx,
                                res.message(edited),
                                Toast.LENGTH_SHORT).show();
                    } else {
                        if (onFailure != null) onFailure.run();
                        Toast.makeText(ctx, "记账失败: " + res.error, Toast.LENGTH_LONG).show();
                    }
                }

                @Override
                public void onIgnore(ParsedRecord r) {
                    dismissOverlay();
                    if (store.transitionPendingStatus(r.id, ParsedRecord.STATUS_IGNORED)) {
                        SharedDedup.INSTANCE.markSettled(r);
                        store.log("UI");
                    }
                }

                @Override
                public void onDefer(ParsedRecord r) {
                    dismissOverlay();
                    if (store.transitionPendingStatus(r.id, ParsedRecord.STATUS_PENDING)) {
                        postConfirmNotification(ctx, r);
                    }
                }
            });

            FrameLayout wrapper = new FrameLayout(ctx);
            int pad = ConfirmUiBuilder.dp(ctx, 14);
            wrapper.setClipToPadding(false);
            wrapper.setPadding(pad, pad, pad, pad);
            wrapper.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

            int type = useA11yOverlay ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    Math.min(wm.getCurrentWindowMetrics().getBounds().width(), ConfirmUiBuilder.dp(ctx, 500)),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

            boolean measure = detailEventUptime > 0 && (bill || record.isPacket()) && new AutobkConfig(ctx).isDebugLogEnabled();
            if (measure) lp.flags |= WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
            wm.addView(wrapper, lp);
            if (measure) {
                // Frame commit, not just addView. Event timestamps and uptimeMillis share a clock.
                wrapper.getViewTreeObserver().registerFrameCommitCallback(() ->
                        store.logDetailFrame(bill, android.os.SystemClock.uptimeMillis() - detailEventUptime));
            }
            currentView = wrapper;
            currentWm = wm;
            store.log("UI");
            return true;
        } catch (Throwable t) {
            new AutobkStore(ctx).log("UI_ERR");
            return false;
        }
    }

    public static void postConfirmNotification(Context ctx, ParsedRecord record) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        ensureChannel(nm);

        int rawHash = record.id.hashCode() & 0x7FFFFFFF;
        int notifyId = rawHash == 0 ? 1 : rawHash;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        String encodedId = android.net.Uri.encode(record.id);

        Intent openIntent = new Intent(ctx, ConfirmDialogActivity.class);
        openIntent.setData(android.net.Uri.parse("shipiao://confirm/" + encodedId + "/open"));
        openIntent.putExtra(ConfirmDialogActivity.EXTRA_RECORD_ID, record.id);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(ctx, notifyId, openIntent, flags);

        Intent ignoreIntent = new Intent(ctx, ConfirmActionReceiver.class);
        ignoreIntent.setAction(ConfirmActionReceiver.ACTION_IGNORE);
        ignoreIntent.setData(android.net.Uri.parse("shipiao://confirm/" + encodedId + "/ignore"));
        ignoreIntent.putExtra(ConfirmActionReceiver.EXTRA_RECORD_ID, record.id);
        ignoreIntent.putExtra(ConfirmActionReceiver.EXTRA_NOTIFY_ID, notifyId);
        PendingIntent ignorePi = PendingIntent.getBroadcast(ctx, notifyId, ignoreIntent, flags);

        String title = (record.possibleDuplicate ? "疑似重复 · " : "")
                + record.sourceName + " " + ParsedRecord.typeLabel(record.type)
                + " ¥" + record.amountYuanString();
        String text = (record.title.isEmpty() ? "" : record.title + " · ")
                + ParsedRecord.categoryLabel(record.category)
                + " · " + ParsedRecord.channelLabel(record.channel)
                + (record.possibleDuplicate ? "（近期有同金额记录，请确认）" : "（点击编辑或确认）");

        Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ID);
        nb.setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .addAction(0, "核对入账", contentPi)
                .addAction(0, "忽略", ignorePi);
        nb.setCategory(Notification.CATEGORY_MESSAGE);
        nb.setVisibility(Notification.VISIBILITY_PRIVATE);
        try { nm.notify(notifyId, nb.build()); } catch (SecurityException ignored) { /* Pending in history. */ }
    }

    private static void ensureChannel(NotificationManager nm) {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "拾票自动记账确认", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("检测到微信/支付宝交易后弹出确认通知");
        ch.enableVibration(true);
        nm.createNotificationChannel(ch);
    }
}
