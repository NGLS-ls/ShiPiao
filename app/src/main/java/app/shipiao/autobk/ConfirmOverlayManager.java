package app.shipiao.autobk;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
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

    private ConfirmOverlayManager() {}

    public static boolean isShowing() {
        return currentView != null;
    }

    public static long getLastUiInteractionMs() {
        return lastUiInteractionMs;
    }

    public static void markUiInteraction() {
        lastUiInteractionMs = android.os.SystemClock.elapsedRealtime();
    }

    /**
     * Unified candidate dispatch used by AccessibilityService and NotificationListenerService.
     * Supports optional secondary confirmation for suspected duplicate transactions.
     */
    public static void dispatchCandidate(Context context, ParsedRecord record, AutobkConfig cfg, AutobkStore store) {
        if (record == null || !cfg.getWhitelistPackages().contains(record.sourcePkg)) return;
        long windowMs = cfg.getDedupWindowSeconds() * 1000L;
        boolean dupConfirm = cfg.isDupConfirmEnabled();
        DedupCache.Decision decision = SharedDedup.INSTANCE.evaluateAndRecord(
                record, windowMs, dupConfirm, isShowing());

        if (decision == DedupCache.Decision.SKIP_TRADE_NO
                || decision == DedupCache.Decision.SKIP_BURST
                || decision == DedupCache.Decision.SKIP_WINDOW) {
            if (cfg.isDebugLogEnabled()) {
                store.log("DEDUP", "跳过重复(" + decision.name() + "): "
                        + record.sourceName + " ¥" + record.amountYuanString()
                        + " (" + ParsedRecord.channelLabel(record.channel) + ")");
            }
            return;
        }

        boolean possibleDup = (decision == DedupCache.Decision.POSSIBLE_DUPLICATE);
        ParsedRecord candidate = possibleDup ? record.withPossibleDuplicate(true) : record;
        if (candidate.ledgerId == null || candidate.ledgerId.isEmpty()) {
            candidate = candidate.withLedgerId(LedgerBridge.resolveWritableLedgerId(context, cfg.getDefaultLedgerId()));
        }
        store.log(possibleDup ? "HIT_DUP" : "HIT",
                candidate.sourceName + " " + ParsedRecord.typeLabel(candidate.type)
                        + " ¥" + candidate.amountYuanString()
                        + " [" + ParsedRecord.categoryLabel(candidate.category) + "] "
                        + ParsedRecord.channelLabel(candidate.channel)
                        + (possibleDup ? " (疑似重复·二次确认)" : "")
                        + " 置信=" + candidate.confidence + "%");

        // Always confirm suspected duplicates instead of silently double-booking
        if (cfg.isPopupConfirmMode() || possibleDup) {
            showConfirm(context, candidate);
        } else {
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
        final boolean isA11y = context instanceof AccessibilityService;
        final Context overlayCtx = isA11y ? context : context.getApplicationContext();
        final Context appCtx = context.getApplicationContext();
        final AutobkStore store = new AutobkStore(appCtx);
        store.upsert(record);

        if (isA11y || canDrawOverlays(appCtx)) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (!showOverlayCard(overlayCtx, record, isA11y)) {
                        postConfirmNotification(appCtx, record);
                    }
                }
            });
        } else {
            postConfirmNotification(appCtx, record);
        }
    }

    public static boolean canDrawOverlays(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context);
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

    private static boolean showOverlayCard(final Context ctx, final ParsedRecord record, boolean useA11yOverlay) {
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
                                "已记账: ¥" + edited.amountYuanString() + "（" + ParsedRecord.categoryLabel(edited.category) + "）",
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
                        store.log("UI", "悬浮窗忽略: " + r.sourceName + " ¥" + r.amountYuanString());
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
            wrapper.setPadding(pad, ConfirmUiBuilder.dp(ctx, 44), pad, ConfirmUiBuilder.dp(ctx, 12));
            wrapper.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

            int type;
            if (useA11yOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            } else {
                type = WindowManager.LayoutParams.TYPE_PHONE;
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

            wm.addView(wrapper, lp);
            currentView = wrapper;
            currentWm = wm;
            store.log("UI", "已弹出悬浮确认卡片(" + (useA11yOverlay ? "A11Y" : "OVL") + "): "
                    + record.sourceName + " ¥" + record.amountYuanString());
            return true;
        } catch (Throwable t) {
            new AutobkStore(ctx).log("UI_ERR", "悬浮窗失败，降级通知: " + t.getMessage());
            return false;
        }
    }

    public static void postConfirmNotification(Context ctx, ParsedRecord record) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(nm);

        int rawHash = record.id.hashCode() & 0x7FFFFFFF;
        int notifyId = rawHash == 0 ? 1 : rawHash;
        int mutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | mutFlag;
        String encodedId = android.net.Uri.encode(record.id);

        Intent openIntent = new Intent(ctx, ConfirmDialogActivity.class);
        openIntent.setData(android.net.Uri.parse("shipiao://confirm/" + encodedId + "/open"));
        openIntent.putExtra(ConfirmDialogActivity.EXTRA_RECORD_ID, record.id);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(ctx, notifyId, openIntent, flags);

        Intent confirmIntent = new Intent(ctx, ConfirmActionReceiver.class);
        confirmIntent.setAction(ConfirmActionReceiver.ACTION_CONFIRM);
        confirmIntent.setData(android.net.Uri.parse("shipiao://confirm/" + encodedId + "/confirm"));
        confirmIntent.putExtra(ConfirmActionReceiver.EXTRA_RECORD_ID, record.id);
        confirmIntent.putExtra(ConfirmActionReceiver.EXTRA_NOTIFY_ID, notifyId);
        PendingIntent confirmPi = PendingIntent.getBroadcast(ctx, notifyId, confirmIntent, flags);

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

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);
        nb.setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .addAction(0, "确认入账", confirmPi)
                .addAction(0, "忽略", ignorePi);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            nb.setCategory(Notification.CATEGORY_MESSAGE);
            nb.setVisibility(Notification.VISIBILITY_PRIVATE);
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            nb.setPriority(Notification.PRIORITY_HIGH);
        }
        nm.notify(notifyId, nb.build());
    }

    private static void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "拾票自动记账确认", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("检测到微信/支付宝交易后弹出确认通知");
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
    }
}

