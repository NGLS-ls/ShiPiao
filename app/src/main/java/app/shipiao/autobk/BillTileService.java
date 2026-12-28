package app.shipiao.autobk;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;
import android.widget.Toast;
import app.shipiao.MainActivity;

/** One explicit, foreground-only attempt when a shared container has no readable fields. */
public final class BillTileService extends TileService {
    @Override public void onClick() {
        super.onClick();
        if (isLocked()) {
            Toast.makeText(this, "请解锁后再识别账单", Toast.LENGTH_SHORT).show();
        } else if (!AutobkAccessibilityService.requestBillFromTile()) {
            Intent fallback = new Intent(this, MainActivity.class).setAction(MainActivity.OFFER_BILL_PICKER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, fallback, PendingIntent.FLAG_IMMUTABLE));
            } else {
                openPickerBeforeAndroid14(fallback);
            }
        } else if (Build.VERSION.SDK_INT < 31) {
            Toast.makeText(this, "请收起控制中心，停留在原账单页", Toast.LENGTH_SHORT).show();
        }
    }

    // The PendingIntent overload is only available on API 34 and later.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @SuppressWarnings("deprecation")
    private void openPickerBeforeAndroid14(Intent fallback) {
        startActivityAndCollapse(fallback);
    }
}
