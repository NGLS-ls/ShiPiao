package app.shipiao.autobk;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Classify the foreground activity before collecting any text. */
public final class CapturePolicy {
    /** Curated Alibaba/Alipay ecosystem apps that embed Alipay's in-process MSP cashier
     *  (MspContainerActivity / MspUniRenderActivity / MspWebActivity / FlyBirdWindowActivity).
     *  Non-MSP activities in these hosts are dropped in O(1) with 0 node reads and 0 screenshots. */
    static final Set<String> EMBEDDED_ALIPAY_HOSTS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "com.taobao.taobao",
            "com.tmall.wireless",
            "me.ele",
            "com.taobao.idlefish",
            "com.autonavi.minimap",
            "com.taobao.trip",
            "com.cainiao.wireless",
            "com.alibaba.wireless",
            "com.taobao.litetao",
            "com.alibaba.android.rimet",
            "com.antgroup.aijk.android",
            "com.aliyun.tongyi"
    )));

    /** Single source of truth for all 4 embedded Alipay MSP cashier activities. */
    public static final String[] EMBEDDED_ALIPAY_MSP_ACTIVITIES = new String[]{
            "com.alipay.android.msp.ui.views.MspContainerActivity",
            "com.alipay.android.msp.ui.views.MspUniRenderActivity",
            "com.alipay.android.msp.ui.views.MspWebActivity",
            "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity"
    };

    private CapturePolicy() {}

    public static boolean isEmbeddedAlipayHost(String pkg) {
        return pkg != null && EMBEDDED_ALIPAY_HOSTS.contains(pkg);
    }

    /** Exact Alipay MSP cashier activities that may run embedded inside an Alibaba-ecosystem host app. */
    public static boolean isEmbeddedAlipayMspActivity(String cls) {
        if (cls == null) return false;
        for (String msp : EMBEDDED_ALIPAY_MSP_ACTIVITIES) {
            if (msp.equals(cls)) return true;
        }
        return false;
    }

    /** Pure-JVM S1 safety gate: read-only sensitive scan ALWAYS runs regardless of nodes toggle;
     *  node parsing runs ONLY when nodes=true and the window is not sensitive/editable/password. */
    public static boolean shouldBlockScreenshotOnScan(boolean payContainer, boolean inputPresent,
                                                      boolean hasSensitiveWords, boolean hasPayCheckoutOrSensitive) {
        if (inputPresent) return true;
        return payContainer ? hasPayCheckoutOrSensitive : hasSensitiveWords;
    }

    /** Pure-JVM S1 helper: password fields always block; editable inputs block on shared/manual bill pages,
     *  and on pay containers only when actively visible & focused (prevents unfocused promo/remark EditText on
     *  a payment-success page from breaking auto-bookkeeping). */
    public static boolean shouldBlockEditableInput(boolean isPassword, boolean isEditable,
                                                   boolean sharedBill, boolean manualBill, boolean payContainer) {
        return shouldBlockEditableInput(isPassword, isEditable, true, true, sharedBill, manualBill, payContainer);
    }

    public static boolean shouldBlockEditableInput(boolean isPassword, boolean isEditable,
                                                   boolean visibleToUser, boolean focused,
                                                   boolean sharedBill, boolean manualBill, boolean payContainer) {
        if (isPassword) return true;
        if (!isEditable) return false;
        if (sharedBill || manualBill) return true;
        return payContainer && visibleToUser && focused;
    }

    /** Pure-JVM helper: compares a pinned embedded host identity ("<minVersionCode>|<certs>") against
     *  the current installed identity ("<curVersionCode>|<certs>"). Allows official same-signer forward
     *  app-store updates while blocking spoofed/re-signed or downgraded APKs. */
    public static boolean matchesEmbeddedHostIdentity(String expectedPin, String currentIdentity) {
        if (expectedPin == null || expectedPin.isEmpty() || currentIdentity == null || currentIdentity.isEmpty()) {
            return false;
        }
        int sepExp = expectedPin.indexOf('|');
        int sepCur = currentIdentity.indexOf('|');
        if (sepExp <= 0 || sepCur <= 0) return false;
        String expCerts = expectedPin.substring(sepExp + 1);
        String curCerts = currentIdentity.substring(sepCur + 1);
        if (expCerts.isEmpty() || !expCerts.equals(curCerts)) return false;
        try {
            long expVer = Long.parseLong(expectedPin.substring(0, sepExp));
            long curVer = Long.parseLong(currentIdentity.substring(0, sepCur));
            return curVer >= expVer;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    /** Pure-JVM S1 helper: node-based transaction parsing is only allowed when nodes=true and lines are non-empty. */
    public static boolean shouldParseNodes(boolean nodesEnabled, boolean hasLines) {
        return nodesEnabled && hasLines;
    }

    /** Transient Alipay SDK overlays (biometric verification, AntUI dialogs, MSP sub-windows)
     *  that may appear over an already-active embedded MSP cashier inside a host app. */
    public static boolean isEmbeddedAlipayMspOverlay(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String lower = cls.toLowerCase(Locale.ROOT);
        return lower.startsWith("com.alipay.")
                || lower.startsWith("com.taobao.tao.alipay.")
                || lower.startsWith("android.app.")
                || lower.startsWith("android.widget.")
                || lower.startsWith("android.view.")
                || lower.startsWith("androidx.");
    }

    private static String scene(String cls) {
        if (cls == null) return "";
        return cls.substring(cls.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }
    public static boolean excluded(String cls) {
        return scene(cls).matches(".*(chatting|chatui|launcher|brandservice|contact|searchui|appbrand|"
                + "prepare|beforedetail|luckymoneynewreceive|walletpwd|password|settings|webview|"
                + "cashier|nebula|render|mallindex|walletbalance).*");
    }
    // A child pane can update an already-bound window, but cannot authorize a new one.
    public static boolean paneUpdate(String cls) {
        return "android.view.View".equals(cls) || "android.view.ViewGroup".equals(cls)
                || (cls != null && cls.startsWith("android.widget.") && !cls.contains("Popup"));
    }
    public static boolean packetDetail(String cls) {
        return scene(cls).matches("luckymoney(?:new|group|receive|nothook)?detail(?:ui|activity)");
    }
    public static boolean wechatBillDetail(String pkg, String cls) {
        return ParsedRecord.PKG_WECHAT.equals(pkg) &&
                scene(cls).matches("(?:walletbill|wallettransaction|bill)detail(?:ui|activity)");
    }
    // These containers also host unrelated pages. A match only binds a window.
    public static boolean sharedBillContainer(String pkg, String cls) {
        return (ParsedRecord.PKG_WECHAT.equals(pkg)
                && "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI".equals(cls))
                || (ParsedRecord.PKG_ALIPAY.equals(pkg)
                && "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity".equals(cls));
    }

    // Shared checkout + pay-result containers. Never unconditionally screenshot; must pass PaySuccessGate.
    public static boolean payResultContainer(String pkg, String cls) {
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            return "com.tencent.mm.framework.app.UIPageFragmentActivity".equals(cls)
                    || "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI".equals(cls)
                    || "com.tencent.mm.plugin.lite.ui.WxaLiteAppLiteUI".equals(cls)
                    || "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet_core.ui.WalletPaidOrderUI".equals(cls)
                    || "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI".equals(cls);
        }
        return ParsedRecord.PKG_ALIPAY.equals(pkg)
                && ("com.alipay.android.msp.ui.views.MspContainerActivity".equals(cls)
                || "com.alipay.android.msp.ui.views.MspUniRenderActivity".equals(cls)
                || "com.alipay.android.msp.ui.views.MspWebActivity".equals(cls)
                || "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity".equals(cls)
                || "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity".equals(cls)
                || "com.alipay.mobile.nebulacore.ui.H5Activity".equals(cls)
                || "com.alipay.mobile.nebulax.integration.mpaas.activity.NebulaActivity".equals(cls));
    }

    public static boolean billDetail(String pkg, String cls) {
        return sharedBillContainer(pkg, cls) || wechatBillDetail(pkg, cls)
                || (ParsedRecord.PKG_ALIPAY.equals(pkg)
                && scene(cls).matches("(?:bill|trade|transaction)detail(?:activity|ui)"));
    }

    public static boolean allowedScene(String pkg, String cls) {
        if (excluded(cls)) return false;
        String name = scene(cls);
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            return packetDetail(cls) || name.matches("(walletpay|walletorder|walletbill|wallettransaction|"
                    + "remittance|collect|receipt|billdetail|paysuccess|offlinepay)[a-z0-9]*(ui|activity)")
                    || name.equals("uipagefragmentactivity");
        }
        return ParsedRecord.PKG_ALIPAY.equals(pkg) &&
                name.matches("(paysuccess|payresult|paymentresult|billdetail|transactiondetail|receipt|"
                        + "tradedetail|traderesult|collectresult|mspresult)[a-z0-9]*(activity|ui)");
    }
    public static boolean mayAutoCommit(ParsedRecord r) {
        // Never post OCR, transfers, historical details or unbound accounts silently.
        return ParsedRecord.CH_ACCESSIBILITY.equals(r.channel)
                && (ParsedRecord.TYPE_EXPENSE.equals(r.type) || (r.isPacket() && ParsedRecord.TYPE_INCOME.equals(r.type)))
                && !r.accountId.isEmpty() && !r.possibleDuplicate && !r.tradeNo.isEmpty()
                && !r.merchant.isEmpty() && "CNY".equals(r.currency)
                && Math.abs(r.capturedAtMs - r.timestampMs) <= 120_000L
                && r.verifiedPayment;
    }

    public static boolean allowScreenshot(String pkg, String cls) {
        return allowedScene(pkg, cls) && !scene(cls).equals("uipagefragmentactivity");
    }
}
