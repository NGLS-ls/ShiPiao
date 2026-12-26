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
            LedgerCodec.AppendResult res = LedgerBridge.commitRecord(context, record, true);
            if (res.success) {
                SharedDedup.INSTANCE.markSettled(record);
                Toast.makeText(context,
                        "已记账: ¥" + record.amountYuanString() + "（" + ParsedRecord.categoryLabel(record.category) + "）",
                        Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(context, "记账失败: " + res.error, Toast.LENGTH_LONG).show();
            }
        } else if (ACTION_IGNORE.equals(action)) {
            if (store.transitionPendingStatus(record.id, ParsedRecord.STATUS_IGNORED)) {
                SharedDedup.INSTANCE.markSettled(record);
                store.log("UI", "已忽略: " + record.sourceName + " ¥" + record.amountYuanString());
                Toast.makeText(context, "已忽略该笔记录", Toast.LENGTH_SHORT).show();
            }
        }
    }
}

