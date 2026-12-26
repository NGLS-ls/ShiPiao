package app.shipiao.autobk;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Handles quick action buttons on confirmation notifications (Confirm / Ignore).
 */
public final class ConfirmActionReceiver extends BroadcastReceiver {
    public static final String ACTION_CONFIRM = "app.shipiao.autobk.ACTION_CONFIRM";
    public static final String ACTION_IGNORE = "app.shipiao.autobk.ACTION_IGNORE";
    public static final String EXTRA_RECORD_ID = "record_id";
    public static final String EXTRA_NOTIFY_ID = "notify_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String recordId = intent.getStringExtra(EXTRA_RECORD_ID);
        int notifyId = intent.getIntExtra(EXTRA_NOTIFY_ID, 0);

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && notifyId != 0) {
            nm.cancel(notifyId);
        }

        AutobkStore store = new AutobkStore(context);
        ParsedRecord record = store.findById(recordId);
        if (record == null || ParsedRecord.STATUS_SAVED.equals(record.status) || ParsedRecord.STATUS_IGNORED.equals(record.status)) return;

        if (ACTION_CONFIRM.equals(action)) {
            // Old notifications must also go through the current ledger and duplicate checks.
            context.startActivity(new Intent(context, ConfirmDialogActivity.class)
                    .putExtra(ConfirmDialogActivity.EXTRA_RECORD_ID, record.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (ACTION_IGNORE.equals(action)) {
            if (store.transitionPendingStatus(record.id, ParsedRecord.STATUS_IGNORED)) {
                SharedDedup.INSTANCE.markSettled(record);
                store.log("UI");
                Toast.makeText(context, "已忽略该笔记录", Toast.LENGTH_SHORT).show();
            }
        }
    }
}

