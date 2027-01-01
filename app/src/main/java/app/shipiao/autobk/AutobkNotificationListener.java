package app.shipiao.autobk;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final long UID_CACHE_TTL_MS = 60_000L;

    private static final class UidCacheEntry {
        final int uid;
        final long expiresAtMs;
        UidCacheEntry(int uid, long expiresAtMs) {
            this.uid = uid;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final ConcurrentHashMap<String, UidCacheEntry> UID_CACHE = new ConcurrentHashMap<>();
    private static volatile boolean connected;
    private volatile AutobkConfig cachedCfg;
    private volatile AutobkStore cachedStore;

    public static boolean isConnected() {
        return connected;
    }

    public static void clearUidCache() {
        UID_CACHE.clear();
    }

    private AutobkConfig config() {
        AutobkConfig c = cachedCfg;
        if (c == null) {
            c = new AutobkConfig(this);
            cachedCfg = c;
        }
        return c;
    }

    private AutobkStore store() {
        AutobkStore s = cachedStore;
        if (s == null) {
            s = new AutobkStore(this);
            cachedStore = s;
        }
        return s;
    }

    private int cachedPackageUid(String pkg) {
        long now = System.nanoTime() / 1_000_000L;
        UidCacheEntry entry = UID_CACHE.get(pkg);
        if (entry != null && now < entry.expiresAtMs) {
            return entry.uid;
        }
        try {
            int uid = getPackageManager().getPackageUid(pkg, 0);
            if (UID_CACHE.size() > 32) UID_CACHE.clear();
            UID_CACHE.put(pkg, new UidCacheEntry(uid, now + UID_CACHE_TTL_MS));
            return uid;
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            UID_CACHE.remove(pkg);
            return -1;
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        clearUidCache();
        store().log("NOTIFY");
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

        AutobkConfig cfg = config();
        if (!cfg.isNotifyCaptureEnabled()) return;
        Set<String> whitelist = cfg.getWhitelistPackages();
        if (!whitelist.contains(pkg) || !isTrustedOpPkg(pkg, sbn.getOpPkg())
                || !android.os.Process.myUserHandle().equals(sbn.getUser()) || !cfg.trusted(pkg)) return;
        int pkgUid = cachedPackageUid(pkg);
        if (pkgUid < 0 || pkgUid != sbn.getUid()) return;

        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle extras = n.extras;
        CharSequence titleCs = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence bigCs = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence textCs = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs == null ? "" : titleCs.toString().trim();
        String body = (bigCs != null && bigCs.length() > 0 ? bigCs : (textCs == null ? "" : textCs)).toString().trim();

        // Lightweight pre-screen BEFORE loading merchant rules or hashing tokens.
        if (!RuleEngine.mightBePaymentNotification(pkg, title, body)) {
            if (cfg.isDebugLogEnabled() && looksPaymentDebugCandidate(title, body)) {
                store().log(HAS_DIGIT.matcher(title + body).find() ? "NOTIFY_MISS" : "NOTIFY_NO_AMOUNT");
            }
            return;
        }

        // Exact notification instance dedup (FlowLedger Ledger.kt)
        String token = sha256(sbn.getKey() + "|" + sbn.getPostTime());
        synchronized (SEEN_TOKENS) {
            if (SEEN_TOKENS.contains(token)) return;
        }

        RuleEngine engine = new RuleEngine(cfg.getMerchantMemory(pkg));
        ParsedRecord record = engine.parseNotification(pkg, title, body, System.currentTimeMillis(), whitelist);
        AutobkStore store = store();
        if (record == null) {
            if (cfg.isDebugLogEnabled() && looksPaymentDebugCandidate(title, body)) {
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

    private static boolean looksPaymentDebugCandidate(String title, String body) {
        return title.contains("支付") || title.contains("收款")
                || title.contains("交易") || title.contains("退款")
                || title.contains("支付宝") || title.contains("服务通知")
                || body.contains("动账") || body.contains("支出") || body.contains("退款")
                || body.contains("花呗") || body.contains("余额宝");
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

