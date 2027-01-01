package app.shipiao.autobk;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
    private static final long TRUST_CACHE_TTL_MS = 60_000L;

    private static final class TrustCacheEntry {
        final boolean trusted;
        final long expiresAtMs;
        TrustCacheEntry(boolean trusted, long expiresAtMs) {
            this.trusted = trusted;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class MerchantRulesCache {
        final String rawLegacy;
        final String rawRules;
        final Map<String, RuleEngine.MerchantRule> rules;
        MerchantRulesCache(String rawLegacy, String rawRules, Map<String, RuleEngine.MerchantRule> rules) {
            this.rawLegacy = rawLegacy;
            this.rawRules = rawRules;
            this.rules = rules;
        }
    }

    private static final ConcurrentHashMap<String, TrustCacheEntry> TRUST_CACHE = new ConcurrentHashMap<>();
    private static volatile MerchantRulesCache merchantRulesCache;

    private static long monotonicMs() {
        return System.nanoTime() / 1_000_000L;
    }

    /** Immediately invalidates all cached package signing trust verdicts (e.g. on package change broadcast). */
    public static void clearTrustCache() {
        TRUST_CACHE.clear();
    }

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
        for (String activity : CapturePolicy.EMBEDDED_ALIPAY_MSP_ACTIVITIES) {
            try {
                android.content.pm.ActivityInfo info = pm.getActivityInfo(
                        new android.content.ComponentName(hostPkg, activity), 0);
                if (info != null && info.isEnabled()) return true;
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
        }
        return false;
    }

    public boolean trusted(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String expected = prefs.getString("approved_" + pkg, "");
        if (expected.isEmpty()) return false;
        String cacheKey = "main|" + pkg + "|" + expected;
        long now = monotonicMs();
        TrustCacheEntry cached = TRUST_CACHE.get(cacheKey);
        if (cached != null && now < cached.expiresAtMs) {
            return cached.trusted;
        }
        boolean ok = expected.equals(identity(pkg));
        if (TRUST_CACHE.size() > 64) TRUST_CACHE.clear();
        TRUST_CACHE.put(cacheKey, new TrustCacheEntry(ok, now + TRUST_CACHE_TTL_MS));
        return ok;
    }

    /** True only when Alipay itself is trusted AND hostPkg's installed APK signer SHA-256 + MSP manifest
     *  match the locally approved pin (allowing official same-signer forward updates, blocking spoof/downgrade). */
    public boolean trustedEmbeddedHost(String hostPkg) {
        if (!CapturePolicy.isEmbeddedAlipayHost(hostPkg) || !trusted(ParsedRecord.PKG_ALIPAY)) return false;
        String expected = prefs.getString("approved_embedded_" + hostPkg, "");
        if (expected.isEmpty()) return false;
        String cacheKey = "emb|" + hostPkg + "|" + expected;
        long now = monotonicMs();
        TrustCacheEntry cached = TRUST_CACHE.get(cacheKey);
        if (cached != null && now < cached.expiresAtMs) {
            return cached.trusted;
        }
        boolean ok = CapturePolicy.matchesEmbeddedHostIdentity(expected, packageSigningIdentity(hostPkg, true));
        if (TRUST_CACHE.size() > 64) TRUST_CACHE.clear();
        TRUST_CACHE.put(cacheKey, new TrustCacheEntry(ok, now + TRUST_CACHE_TTL_MS));
        return ok;
    }

    private boolean trustedUncached(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String expected = prefs.getString("approved_" + pkg, "");
        if (expected.isEmpty()) return false;
        String cacheKey = "main|" + pkg + "|" + expected;
        boolean ok = expected.equals(identity(pkg));
        if (TRUST_CACHE.size() > 64) TRUST_CACHE.clear();
        TRUST_CACHE.put(cacheKey, new TrustCacheEntry(ok, monotonicMs() + TRUST_CACHE_TTL_MS));
        return ok;
    }

    /** Forces an uncached live verification of both Alipay and an embedded MSP host (e.g. on fresh MSP entry)
     *  and refreshes both cache entries. */
    boolean verifyTrustedEmbeddedHostNow(String hostPkg) {
        if (!CapturePolicy.isEmbeddedAlipayHost(hostPkg) || !trustedUncached(ParsedRecord.PKG_ALIPAY)) return false;
        String expected = prefs.getString("approved_embedded_" + hostPkg, "");
        if (expected.isEmpty()) return false;
        String cacheKey = "emb|" + hostPkg + "|" + expected;
        boolean ok = CapturePolicy.matchesEmbeddedHostIdentity(expected, packageSigningIdentity(hostPkg, true));
        if (TRUST_CACHE.size() > 64) TRUST_CACHE.clear();
        TRUST_CACHE.put(cacheKey, new TrustCacheEntry(ok, monotonicMs() + TRUST_CACHE_TTL_MS));
        return ok;
    }

    /** Lists all installed, enabled, non-debuggable Alibaba-ecosystem apps that declare an Alipay MSP Activity,
     *  with their display label and current pin trust status. */
    public List<Map<String, Object>> listInstalledEmbeddedHosts() {
        List<Map<String, Object>> out = new ArrayList<>();
        android.content.pm.PackageManager pm = app.getPackageManager();
        for (String host : CapturePolicy.EMBEDDED_ALIPAY_HOSTS) {
            String id = packageSigningIdentity(host, true);
            if (id.isEmpty()) continue;
            String label = host;
            try {
                android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(host, 0);
                CharSequence lbl = pm.getApplicationLabel(ai);
                if (lbl != null && lbl.length() > 0) label = lbl.toString();
            } catch (Exception ignored) {
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("pkg", host);
            item.put("label", label);
            item.put("trusted", Boolean.valueOf(trustedEmbeddedHost(host)));
            out.add(item);
        }
        return out;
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
        clearTrustCache();
        return count;
    }

    public boolean approveInstalled(String pkg) {
        String installed = identity(pkg);
        if (installed.isEmpty()) return false;
        prefs.edit().putString("approved_" + pkg, installed).apply();
        clearTrustCache();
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
        final Map<String, RuleEngine.MerchantRule> map = loadAllMerchantRulesCached();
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
        final Map<String, RuleEngine.MerchantRule> map = loadAllMerchantRulesCached();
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

    public int getMerchantRulesCount() {
        return loadAllMerchantRulesCached().size();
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

    private Map<String, RuleEngine.MerchantRule> loadAllMerchantRulesCached() {
        String rawLegacy = prefs.getString(KEY_CATEGORY_MEM, "{}");
        String rawRules = prefs.getString(KEY_MERCHANT_RULES, "{}");
        MerchantRulesCache cache = merchantRulesCache;
        if (cache != null && rawLegacy.equals(cache.rawLegacy) && rawRules.equals(cache.rawRules)) {
            return cache.rules;
        }
        Map<String, RuleEngine.MerchantRule> out = new LinkedHashMap<String, RuleEngine.MerchantRule>();
        // Seed from legacy category-only map first so existing users seamlessly keep history.
        for (Map.Entry<String, String> e : parseMemoryMap(rawLegacy).entrySet()) {
            if (e.getValue() != null && !e.getValue().isEmpty()) {
                out.put(e.getKey(), new RuleEngine.MerchantRule(e.getValue(), "", ""));
            }
        }
        try {
            Map<String, Object> parsed = MiniJson.parseObject(rawRules);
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
        Map<String, RuleEngine.MerchantRule> frozen = Collections.unmodifiableMap(out);
        merchantRulesCache = new MerchantRulesCache(rawLegacy, rawRules, frozen);
        return frozen;
    }

    public Map<String, RuleEngine.MerchantRule> loadAllMerchantRules() {
        return new LinkedHashMap<String, RuleEngine.MerchantRule>(loadAllMerchantRulesCached());
    }

    public void deleteMerchantRule(String key) {
        if (key == null || key.isEmpty()) return;
        Map<String, RuleEngine.MerchantRule> rules = loadAllMerchantRules();
        rules.remove(key);
        saveMerchantRules(rules);
        Map<String, String> legacy = loadMemoryMap();
        legacy.remove(key);
        prefs.edit().putString(KEY_CATEGORY_MEM, MiniJson.stringify(legacy)).apply();
        merchantRulesCache = null;
    }

    public void clearMerchantRules() {
        prefs.edit()
                .putString(KEY_MERCHANT_RULES, "{}")
                .putString(KEY_CATEGORY_MEM, "{}")
                .apply();
        merchantRulesCache = null;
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
        merchantRulesCache = null;
    }

    private Map<String, String> loadMemoryMap() {
        return parseMemoryMap(prefs.getString(KEY_CATEGORY_MEM, "{}"));
    }

    private static Map<String, String> parseMemoryMap(String raw) {
        Map<String, String> out = new LinkedHashMap<String, String>();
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

