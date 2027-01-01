package app.shipiao.autobk;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * FlowLedger-aligned NotificationListenerService fallback channel.
 * - Uses strict title filtering for WeChat ("微信支付"/"微信支付凭证"/"微信收款助手"/"微信收款商业版")
 * - Prefers EXTRA_BIG_TEXT over EXTRA_TEXT
 * - Deduplicates exact notifications via SHA-256(sbn.key | sbn.postTime)
 * - Never logs raw private chat notification bodies
 */
public final class AutobkNotificationListener extends NotificationListenerService {
    private static final Set<String> SEEN_TOKENS = new LinkedHashSet<String>();
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");
    private static volatile boolean connected;

    public static boolean isConnected() {
        return connected;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        new AutobkStore(this).log("NOTIFY");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        connected = false;
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.isOngoing()) return;
        String pkg = sbn.getPackageName();
        if (pkg == null) return;

        AutobkConfig cfg = new AutobkConfig(this);
        if (!cfg.isNotifyCaptureEnabled()) return;
        Set<String> whitelist = cfg.getWhitelistPackages();
        if (!whitelist.contains(pkg) || !isTrustedOpPkg(pkg, sbn.getOpPkg())
                || !android.os.Process.myUserHandle().equals(sbn.getUser()) || !cfg.trusted(pkg)) return;
        try {
            if (getPackageManager().getPackageUid(pkg, 0) != sbn.getUid()) return;
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) { return; }

        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle extras = n.extras;
        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence bigCs = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs == null ? "" : titleCs.toString().trim();
        String body = (bigCs != null && bigCs.length() > 0 ? bigCs : (textCs == null ? "" : textCs)).toString().trim();

        // Exact notification instance dedup (FlowLedger Ledger.kt)
        String token = sha256(sbn.getKey() + "|" + sbn.getPostTime());
        synchronized (SEEN_TOKENS) {
            if (SEEN_TOKENS.contains(token)) return;
        }

        RuleEngine engine = new RuleEngine(cfg.getMerchantMemory(pkg));
        ParsedRecord record = engine.parseNotification(pkg, title, body, System.currentTimeMillis(), whitelist);
        AutobkStore store = new AutobkStore(this);
        if (record == null) {
            if (cfg.isDebugLogEnabled() && (title.contains("支付") || title.contains("收款")
                    || title.contains("交易") || title.contains("退款")
                    || title.contains("支付宝") || title.contains("服务通知")
                    || body.contains("动账") || body.contains("支出") || body.contains("退款")
                    || body.contains("花呗") || body.contains("余额宝"))) {
                store.log(HAS_DIGIT.matcher(title + body).find() ? "NOTIFY_MISS" : "NOTIFY_NO_AMOUNT");
            }
            return;
        }

        synchronized (SEEN_TOKENS) {
            SEEN_TOKENS.add(token);
            while (SEEN_TOKENS.size() > 256) {
                String first = SEEN_TOKENS.iterator().next();
                SEEN_TOKENS.remove(first);
            }
        }

        ConfirmOverlayManager.dispatchCandidate(this, record, cfg, store);
    }

    /** Allow direct posts (opPkg == pkg) as well as OS/OEM push delegation (e.g. ColorOS/MIUI/OriginOS/HMS
     *  delivering Alipay/WeChat push notifications via opPkg="android" or system push agent),
     *  while sbn.getUid() == getPackageUid(pkg) strictly guarantees package authenticity. */
    private boolean isTrustedOpPkg(String pkg, String opPkg) {
        if (pkg.equals(opPkg) || "android".equals(opPkg)) return true;
        if (opPkg == null || opPkg.isEmpty()) return false;
        try {
            android.content.pm.ApplicationInfo ai = getPackageManager().getApplicationInfo(opPkg, 0);
            int sysMask = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            return (ai.flags & sysMask) != 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(String.format("%02x", Integer.valueOf(b & 0xFF)));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(input.hashCode());
        }
    }
}

