package app.shipiao.autobk;

import java.util.Locale;

/** Classify the foreground activity before collecting any text. */
public final class CapturePolicy {
    private CapturePolicy() {}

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
