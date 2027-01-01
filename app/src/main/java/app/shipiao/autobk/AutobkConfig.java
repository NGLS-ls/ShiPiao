package app.shipiao.autobk;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Local SharedPreferences store for auto-bookkeeping configuration & merchant-category memory.
 */
public final class AutobkConfig {
    private static final String PREFS = "shipiao_autobk";

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_WL_WECHAT = "wl_wechat";
    private static final String KEY_WL_ALIPAY = "wl_alipay";
    private static final String KEY_NODE_CAPTURE = "node_capture";
    private static final String KEY_NOTIFY_CAPTURE = "notify_capture";
    private static final String KEY_OCR_CAPTURE = "ocr_capture";
    private static final String KEY_POPUP_CONFIRM = "popup_confirm";
    private static final String KEY_DUP_CONFIRM = "dup_confirm";
    private static final String KEY_UPDATE_BALANCE = "update_balance";
    private static final String KEY_DEBUG_LOG = "debug_log";
    private static final String KEY_DEDUP_SECONDS = "dedup_seconds";
    private static final String KEY_CATEGORY_MEM = "category_memory_json";
    private static final String KEY_MERCHANT_RULES = "merchant_rules_json";
    private static final String KEY_DEFAULT_LEDGER_ID = "default_ledger_id";
    private static final String KEY_PICK_LEDGER_ON_CONFIRM = "pick_ledger_on_confirm";

    private final SharedPreferences prefs;
    private final Context app;

    public AutobkConfig(Context context) {
        app = context.getApplicationContext();
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        // Replace the wider experimental mode once, preserving the user's OCR opt-in.
        if (prefs.contains("wx_web_bill")) {
            SharedPreferences.Editor migration = prefs.edit().remove("wx_web_bill");
            if (walletCompat() && prefs.getBoolean("wx_web_bill", false))
                migration.putBoolean("wx_wallet_session", true);
            migration.apply();
        }
    }

    // Local opt-in binds the installed signer set and build, not an assertion of vendor identity.
    private String identity(String pkg) {
        if (!ParsedRecord.PKG_WECHAT.equals(pkg) && !ParsedRecord.PKG_ALIPAY.equals(pkg)) return "";
        return packageSigningIdentity(pkg, false);
    }

    /** Computes version + SHA-256 APK signer digest for an installed, enabled package.
     *  When embeddedMsp is true, also rejects debuggable/test-only APKs and verifies an MSP Activity is declared. */
    private String packageSigningIdentity(String pkg, boolean embeddedMsp) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            android.content.pm.PackageManager pm = app.getPackageManager();
            android.content.pm.PackageInfo info = pm.getPackageInfo(pkg,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.signingInfo == null || info.applicationInfo == null || !info.applicationInfo.enabled) return "";
            if (embeddedMsp) {
                int flags = info.applicationInfo.flags;
                if ((flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                        || (flags & android.content.pm.ApplicationInfo.FLAG_TEST_ONLY) != 0) {
                    return "";
                }
                if (!declaresEmbeddedMspActivity(pm, pkg)) return "";
            }
            java.util.TreeSet<String> certs = new java.util.TreeSet<>();
            for (android.content.pm.Signature signer : info.signingInfo.getApkContentsSigners()) {
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(signer.toByteArray());
                certs.add(android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP));
            }
            return certs.isEmpty() ? "" : info.getLongVersionCode() + "|" + certs;
        } catch (Exception unavailable) { return ""; }
    }

    static boolean declaresEmbeddedMspActivity(android.content.pm.PackageManager pm, String hostPkg) {
        if (pm == null || hostPkg == null || hostPkg.isEmpty()) return false;
        try {
            android.content.pm.ActivityInfo info = pm.getActivityInfo(new android.content.ComponentName(
                    hostPkg, "com.alipay.android.msp.ui.views.MspContainerActivity"), 0);
            if (info != null && info.isEnabled()) return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        try {
            android.content.pm.ActivityInfo info = pm.getActivityInfo(new android.content.ComponentName(
                    hostPkg, "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity"), 0);
            if (info != null && info.isEnabled()) return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        return false;
    }

    public boolean trusted(String pkg) {
        String expected = prefs.getString("approved_" + pkg, "");
        return !expected.isEmpty() && expected.equals(identity(pkg));
    }

    /** True only when Alipay itself is trusted AND hostPkg's installed APK signer + versionCode + MSP manifest
     *  exactly match the locally approved pin recorded during explicit Alipay opt-in. */
    public boolean trustedEmbeddedHost(String hostPkg) {
        if (!CapturePolicy.isEmbeddedAlipayHost(hostPkg) || !trusted(ParsedRecord.PKG_ALIPAY)) return false;
        String expected = prefs.getString("approved_embedded_" + hostPkg, "");
        return !expected.isEmpty() && expected.equals(packageSigningIdentity(hostPkg, true));
    }

    /** Pins currently installed, non-debuggable embedded MSP hosts and clears any uninstalled host pins. */
    public int approveEmbeddedAlipayHosts() {
        SharedPreferences.Editor ed = prefs.edit();
        int count = 0;
        for (String host : CapturePolicy.EMBEDDED_ALIPAY_HOSTS) {
            String id = packageSigningIdentity(host, true);
            if (!id.isEmpty()) {
                ed.putString("approved_embedded_" + host, id);
                count++;
            } else {
                ed.remove("approved_embedded_" + host);
            }
        }
        ed.apply();
        return count;
    }

    public boolean approveInstalled(String pkg) {
        String installed = identity(pkg);
        if (installed.isEmpty()) return false;
        prefs.edit().putString("approved_" + pkg, installed).apply();
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) {
            approveEmbeddedAlipayHosts();
        }
        return true;
    }

    public boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public void setEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_ENABLED, v).apply();
    }

    public boolean isWeChatAllowed() {
        return prefs.getBoolean(KEY_WL_WECHAT, true);
    }

    public void setWeChatAllowed(boolean v) {
        prefs.edit().putBoolean(KEY_WL_WECHAT, v).apply();
    }

    public boolean isAlipayAllowed() {
        return prefs.getBoolean(KEY_WL_ALIPAY, true);
    }

    public void setAlipayAllowed(boolean v) {
        prefs.edit().putBoolean(KEY_WL_ALIPAY, v).apply();
    }

    public Set<String> getWhitelistPackages() {
        if (!isEnabled()) return Collections.emptySet();
        Set<String> set = new HashSet<String>();
        if (isWeChatAllowed()) set.add(ParsedRecord.PKG_WECHAT);
        if (isAlipayAllowed()) set.add(ParsedRecord.PKG_ALIPAY);
        return set;
    }

    public boolean isNodeCaptureEnabled() {
        return prefs.getBoolean(KEY_NODE_CAPTURE, true);
    }

    public void setNodeCaptureEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_NODE_CAPTURE, v).apply();
    }

    public boolean isNotifyCaptureEnabled() {
        return prefs.getBoolean(KEY_NOTIFY_CAPTURE, true);
    }

    public void setNotifyCaptureEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_NOTIFY_CAPTURE, v).apply();
    }

    public boolean isOcrCaptureEnabled() {
        return prefs.getBoolean(KEY_OCR_CAPTURE, false);
    }

    public void setOcrCaptureEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_OCR_CAPTURE, v).apply();
    }

    public boolean walletCompat() { return prefs.getBoolean("wx_wallet_compat", false); }

    public void setWalletCompat(boolean enabled) {
        android.content.SharedPreferences.Editor editor = prefs.edit().putBoolean("wx_wallet_compat", enabled);
        if (!enabled) editor.remove("wx_wallet_session");
        editor.apply();
    }

    public boolean walletSession() { return walletCompat() && prefs.getBoolean("wx_wallet_session", false); }

    public void setWalletSession(boolean enabled) {
        prefs.edit().putBoolean("wx_wallet_session", enabled && walletCompat()).apply();
    }

    public boolean usageAllowed() {
        android.app.AppOpsManager ops = app.getSystemService(android.app.AppOpsManager.class);
        return ops != null && ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), app.getPackageName()) == android.app.AppOpsManager.MODE_ALLOWED;
    }

    /** Default TRUE per confirmed requirement: popup confirm before booking. */
    public boolean isPopupConfirmMode() {
        return prefs.getBoolean(KEY_POPUP_CONFIRM, true);
    }

    public void setPopupConfirmMode(boolean v) {
        prefs.edit().putBoolean(KEY_POPUP_CONFIRM, v).apply();
    }

    /** Default TRUE: prompt secondary confirmation when a suspected repeat bill appears inside the dedup window. */
    public boolean isDupConfirmEnabled() {
        return prefs.getBoolean(KEY_DUP_CONFIRM, true);
    }

    public void setDupConfirmEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_DUP_CONFIRM, v).apply();
    }

    public boolean isUpdateBalanceEnabled() {
        return prefs.getBoolean(KEY_UPDATE_BALANCE, true);
    }

    public void setUpdateBalanceEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_UPDATE_BALANCE, v).apply();
    }

    boolean hasSanitizedLogs() {
        return prefs.getBoolean("diagnostics_tags_only", false);
    }

    void markLogsSanitized() {
        prefs.edit().putBoolean("diagnostics_tags_only", true).apply();
    }

    public boolean isDebugLogEnabled() {
        return prefs.getBoolean(KEY_DEBUG_LOG, false);
    }

    public void setDebugLogEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_DEBUG_LOG, v).apply();
    }

    public int getDedupWindowSeconds() {
        int s = prefs.getInt(KEY_DEDUP_SECONDS, 10);
        return Math.max(3, Math.min(60, s));
    }

    public void setDedupWindowSeconds(int seconds) {
        prefs.edit().putInt(KEY_DEDUP_SECONDS, Math.max(3, Math.min(60, seconds))).apply();
    }

    public String getDefaultLedgerId() {
        String id = prefs.getString(KEY_DEFAULT_LEDGER_ID, LedgerBridge.ID_PERSONAL);
        return (id == null || id.trim().isEmpty() || LedgerBridge.ID_DEMO.equals(id))
                ? LedgerBridge.ID_PERSONAL : id.trim();
    }

    public void setDefaultLedgerId(String ledgerId) {
        if (ledgerId == null || ledgerId.trim().isEmpty() || LedgerBridge.ID_DEMO.equals(ledgerId)) {
            ledgerId = LedgerBridge.ID_PERSONAL;
        }
        prefs.edit().putString(KEY_DEFAULT_LEDGER_ID, ledgerId.trim()).apply();
    }

    /** Whether confirmation card shows target ledger selector chips. */
    public boolean isPickLedgerOnConfirmEnabled() {
        return prefs.getBoolean(KEY_PICK_LEDGER_ON_CONFIRM, true);
    }

    public void setPickLedgerOnConfirmEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_PICK_LEDGER_ON_CONFIRM, v).apply();
    }

    public RuleEngine.CategoryMemory getCategoryMemory() {
        final Map<String, RuleEngine.MerchantRule> map = loadAllMerchantRules();
        return new RuleEngine.CategoryMemory() {
            @Override
            public String lookup(String merchantKey) {
                if (merchantKey == null || merchantKey.isEmpty()) return null;
                RuleEngine.MerchantRule r = map.get(merchantKey);
                return (r == null || r.category.isEmpty()) ? null : r.category;
            }
        };
    }

    public RuleEngine.MerchantMemory getMerchantMemory(String pkg) {
        final Map<String, RuleEngine.MerchantRule> map = loadAllMerchantRules();
        String prefix = getDefaultLedgerId() + "|" + pkg + "|";
        return new RuleEngine.MerchantMemory() {
            public RuleEngine.MerchantRule lookupRule(String key) {
                RuleEngine.MerchantRule legacy = map.get(key);
                return legacy == null ? null : new RuleEngine.MerchantRule(legacy.category, "", "");
            }
            public RuleEngine.MerchantRule lookupRule(String key, String kind) {
                RuleEngine.MerchantRule scoped = map.get(prefix + kind + "|" + key);
                return scoped != null ? scoped : lookupRule(key);
            }
        };
    }

    public void rememberMerchantRule(String ledgerId, String pkg, String kind, String merchant, String category,
                                     String accountId, String titleAlias) {
        if (merchant == null || merchant.trim().isEmpty()) return;
        String key = RuleEngine.normalizeMerchantKey(merchant);
        if (key.isEmpty()) return;
        key = ledgerId + "|" + pkg + "|" + kind + "|" + key;
        String cat = category == null ? "" : category.trim();
        String acct = accountId == null ? "" : accountId.trim();
        String alias = titleAlias == null ? "" : titleAlias.trim();
        if (cat.isEmpty() && acct.isEmpty() && alias.isEmpty()) return;

        Map<String, RuleEngine.MerchantRule> rules = loadAllMerchantRules();
        RuleEngine.MerchantRule prev = rules.get(key);
        if (prev != null) {
            if (cat.isEmpty()) cat = prev.category;
            if (acct.isEmpty()) acct = prev.accountId;
            if (alias.isEmpty()) alias = prev.titleAlias;
            rules.remove(key); // refresh LRU position
        }
        rules.put(key, new RuleEngine.MerchantRule(cat, acct, alias));
        while (rules.size() > 200) {
            String first = rules.keySet().iterator().next();
            rules.remove(first);
        }
        saveMerchantRules(rules);
    }

    public Map<String, RuleEngine.MerchantRule> loadAllMerchantRules() {
        Map<String, RuleEngine.MerchantRule> out = new LinkedHashMap<String, RuleEngine.MerchantRule>();
        // Seed from legacy category-only map first so existing users seamlessly keep history.
        for (Map.Entry<String, String> e : loadMemoryMap().entrySet()) {
            if (e.getValue() != null && !e.getValue().isEmpty()) {
                out.put(e.getKey(), new RuleEngine.MerchantRule(e.getValue(), "", ""));
            }
        }
        String raw = prefs.getString(KEY_MERCHANT_RULES, "{}");
        try {
            Map<String, Object> parsed = MiniJson.parseObject(raw);
            for (Map.Entry<String, Object> e : parsed.entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) e.getValue();
                String cat = m.get("cat") == null ? "" : String.valueOf(m.get("cat"));
                String acct = m.get("acct") == null ? "" : String.valueOf(m.get("acct"));
                String title = m.get("title") == null ? "" : String.valueOf(m.get("title"));
                RuleEngine.MerchantRule rule = new RuleEngine.MerchantRule(cat, acct, title);
                if (!rule.isEmpty()) {
                    out.put(e.getKey(), rule);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void deleteMerchantRule(String key) {
        if (key == null || key.isEmpty()) return;
        Map<String, RuleEngine.MerchantRule> rules = loadAllMerchantRules();
        rules.remove(key);
        saveMerchantRules(rules);
        Map<String, String> legacy = loadMemoryMap();
        legacy.remove(key);
        prefs.edit().putString(KEY_CATEGORY_MEM, MiniJson.stringify(legacy)).apply();
    }

    public void clearMerchantRules() {
        prefs.edit()
                .putString(KEY_MERCHANT_RULES, "{}")
                .putString(KEY_CATEGORY_MEM, "{}")
                .apply();
    }

    private void saveMerchantRules(Map<String, RuleEngine.MerchantRule> rules) {
        Map<String, Object> serialized = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, RuleEngine.MerchantRule> e : rules.entrySet()) {
            RuleEngine.MerchantRule r = e.getValue();
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            if (!r.category.isEmpty()) item.put("cat", r.category);
            if (!r.accountId.isEmpty()) item.put("acct", r.accountId);
            if (!r.titleAlias.isEmpty()) item.put("title", r.titleAlias);
            if (!item.isEmpty()) {
                serialized.put(e.getKey(), item);
            }
        }
        prefs.edit().putString(KEY_MERCHANT_RULES, MiniJson.stringify(serialized)).apply();
    }

    private Map<String, String> loadMemoryMap() {
        Map<String, String> out = new LinkedHashMap<String, String>();
        String raw = prefs.getString(KEY_CATEGORY_MEM, "{}");
        try {
            Map<String, Object> parsed = MiniJson.parseObject(raw);
            for (Map.Entry<String, Object> e : parsed.entrySet()) {
                if (e.getValue() != null) {
                    out.put(e.getKey(), String.valueOf(e.getValue()));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}

