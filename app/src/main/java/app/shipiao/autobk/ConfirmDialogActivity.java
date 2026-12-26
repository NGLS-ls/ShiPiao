package app.shipiao.autobk;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/**
 * Translucent modal confirmation dialog used when overlay permission is missing or when
 * tapping a pending record / confirmation notification.
 */
public final class ConfirmDialogActivity extends Activity {
    public static final String EXTRA_RECORD_ID = "record_id";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.parseColor("#66000000")));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        String recordId = getIntent() != null ? getIntent().getStringExtra(EXTRA_RECORD_ID) : null;
        final AutobkStore store = new AutobkStore(this);
        final ParsedRecord record = store.findById(recordId);
        if (record == null || ParsedRecord.STATUS_SAVED.equals(record.status) || ParsedRecord.STATUS_IGNORED.equals(record.status)) {
            Toast.makeText(this, "未找到该笔待确认记录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setPadding(ConfirmUiBuilder.dp(this, 16), ConfirmUiBuilder.dp(this, 24),
                ConfirmUiBuilder.dp(this, 16), ConfirmUiBuilder.dp(this, 24));
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        View card = ConfirmUiBuilder.buildCard(this, record, new ConfirmUiBuilder.Listener() {
            @Override
            public void onConfirm(ParsedRecord edited, Runnable onFailure) {
                LedgerCodec.AppendResult res = LedgerBridge.commitRecord(ConfirmDialogActivity.this, edited, true);
                ConfirmOverlayManager.markUiInteraction();
                if (res.success) {
                    SharedDedup.INSTANCE.markSettled(edited);
                    Toast.makeText(ConfirmDialogActivity.this,
                            "已记账: ¥" + edited.amountYuanString() + "（" + ParsedRecord.categoryLabel(edited.category) + "）",
                            Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    if (onFailure != null) onFailure.run();
                    Toast.makeText(ConfirmDialogActivity.this, "记账失败: " + res.error, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onIgnore(ParsedRecord r) {
                if (store.transitionPendingStatus(r.id, ParsedRecord.STATUS_IGNORED)) {
                    SharedDedup.INSTANCE.markSettled(r);
                    store.log("UI", "已忽略: " + r.sourceName + " ¥" + r.amountYuanString());
                }
                finish();
            }

            @Override
            public void onDefer(ParsedRecord r) {
                store.transitionPendingStatus(r.id, ParsedRecord.STATUS_PENDING);
                finish();
            }
        });
        card.setClickable(true);

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(card, cp);
        setContentView(root);
    }
}

