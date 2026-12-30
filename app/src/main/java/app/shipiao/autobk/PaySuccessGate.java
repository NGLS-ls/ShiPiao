package app.shipiao.autobk;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-JVM state machine and text evidence gate for front-loaded payment completion screens
 * (WeChat UIPageFragmentActivity / WalletOrderInfoNewUI / WalletOfflineCoinPurseUI and
 * Alipay MspContainerActivity / FlyBirdWindowActivity / XRiverActivity).
 *
 * Strictly separates checkout/password states from completed payment receipts so sensitive
 * password screens are NEVER screenshotted, while in-place checkout -> success flips recover immediately.
 */
final class PaySuccessGate {
    static final long ARMED_TTL_MS = 90_000L;
    static final long SENSITIVE_COOLDOWN_MS = 350L;
    static final int MAX_PAY_ATTEMPTS = 10;

    private static final Pattern CHECKOUT_OR_SENSITIVE = Pattern.compile(
            "输入支付密码|验证密码|密码|指纹|面容|刷脸|验证码|确认付款|立即付款|立即支付|确认支付|确认转账|"
            + "请确认支付|请确认转账|待付款|待支付|支付中|付款中|付款码|向商家付钱|塞钱进红包|"
            + "选择付款方式|更换付款方式|免密开通|开通免密|开通刷脸");

    private static final Pattern NON_PAY_WALLET_PAGE = Pattern.compile(
            "我的零钱|零钱余额|零钱通|支付分|银行卡管理|添加银行卡|亲属卡|客服中心|支付设置|"
            + "身份信息|筛选交易|查找交易|收支统计|账单列表|蚂蚁森林|花呗额度|借呗额度|"
            + "充值|提现到银行卡|账单提醒|待还款|本月账单");

    private static final Pattern FAILED_OR_PENDING = Pattern.compile(
            "支付失败|付款失败|交易失败|交易关闭|已取消|已关闭|订单已关闭|支付超时|余额不足|退款中|未支付");

    private static final Pattern WECHAT_SUCCESS = Pattern.compile(
            "支付成功|付款成功|收款成功|已收钱|转账成功|已支付|已付款");

    private static final Pattern ALIPAY_SUCCESS = Pattern.compile(
            "支付成功|付款成功|交易成功|消费成功|收款成功|扣款成功|已付款|已支付");

    private static final Pattern HAS_AMOUNT = Pattern.compile(
            "(?:[¥￥]|CNY|RMB|人民币)\\s*[+−－-]?\\s*\\d{1,8}(?:,\\d{3})*(?:\\.\\d{1,2})?"
            + "|(?<![\\d.])\\d{1,8}(?:,\\d{3})*\\.\\d{2}(?:\\s*元)?(?!\\d)"
            + "|(?:支出|收入|付款|支付|实付)[:：]?\\s*\\d{1,8}(?:\\.\\d{1,2})?\\s*元");

    private long armedUntilUptime;
    private long lastSensitiveUptime;
    private boolean sensitiveNow;

    void reset() {
        armedUntilUptime = 0L;
        lastSensitiveUptime = 0L;
        sensitiveNow = false;
    }

    /** Arm payment-completion monitoring from checkout cues or payment entry provenance. */
    void arm(long nowUptime) {
        if (nowUptime > 0) armedUntilUptime = nowUptime + ARMED_TTL_MS;
    }

    /** Record active password/checkout state without killing the session; flips cleanly on completion. */
    void markSensitive(long nowUptime) {
        sensitiveNow = true;
        lastSensitiveUptime = nowUptime;
        arm(nowUptime);
    }

    /** Clear active sensitive state once password/checkout cues vanish from the window. */
    void clearSensitive() {
        sensitiveNow = false;
    }

    boolean isArmed(long nowUptime) {
        return armedUntilUptime > 0 && nowUptime <= armedUntilUptime;
    }

    boolean isSensitiveActive(long nowUptime) {
        return sensitiveNow || (lastSensitiveUptime > 0 && nowUptime >= lastSensitiveUptime
                && nowUptime - lastSensitiveUptime < SENSITIVE_COOLDOWN_MS);
    }

    boolean readyForGuardedOcr(long nowUptime) {
        return isArmed(nowUptime) && !isSensitiveActive(nowUptime);
    }

    /** Provenance activities that legitimately precede a WeChat Pay completion screen
     *  (never ordinary MallIndexUIv2 wallet browsing or Chats/Moments). */
    static boolean isWeChatPayProvenance(boolean fromExternalApp, String pkg, String cls) {
        if (fromExternalApp) {
            if (pkg == null || pkg.isEmpty()) return false;
            String p = pkg.toLowerCase(Locale.ROOT);
            // Exclude launchers, SystemUI, Settings, and ShiPiao itself.
            if (p.contains("launcher") || p.equals("com.android.systemui")
                    || p.equals("com.android.settings") || p.startsWith("app.shipiao")) return false;
            return true;
        }
        if (!ParsedRecord.PKG_WECHAT.equals(pkg) || cls == null) return false;
        String name = cls.substring(cls.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return name.contains("scan")
                || name.startsWith("appbrand")
                || name.contains("offlinecoinpurse")
                || name.contains("walletpay")
                || name.contains("walletorder")
                || name.contains("remittance")
                || name.contains("orderhandler")
                || name.contains("wxpayentry");
    }

    /** Destination activities that clearly exit an in-progress payment container. */
    static boolean isPayExitActivity(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String name = cls.substring(cls.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return name.contains("launcher")
                || name.contains("chatting")
                || name.contains("mallindex")
                || name.contains("mmwebview")
                || name.contains("walletbalance")
                || name.contains("walletlqt")
                || name.contains("snstimeline")
                || name.contains("finder")
                || name.contains("contact")
                || name.contains("setting");
    }

    /** Transient in-app dialogs/overlays (password sheets, loading spinners, biometric prompts,
     *  Kinda/LiteApp/Flutter sub-windows) that temporarily cover an active pay-result container. */
    static boolean isTransientPayOverlay(String cls) {
        if (cls == null || cls.isEmpty() || isPayExitActivity(cls)) return false;
        String lower = cls.toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('.') + 1);
        return name.contains("dialog")
                || name.contains("popup")
                || name.contains("sheet")
                || name.contains("progress")
                || name.contains("loading")
                || name.contains("pwd")
                || name.contains("password")
                || name.contains("biometric")
                || name.contains("fingerprint")
                || name.contains("face")
                || name.contains("keyboard")
                || name.contains("toast")
                || name.contains("kinda")
                || name.contains("flutter")
                || lower.startsWith("android.app.")
                || lower.startsWith("android.widget.")
                || lower.startsWith("android.view.")
                || lower.startsWith("androidx.")
                || lower.startsWith("io.flutter.")
                || lower.startsWith("com.tencent.kinda.")
                || lower.startsWith("com.tencent.mm.ui.base.")
                || lower.startsWith("com.tencent.mm.ui.widget.")
                || lower.startsWith("com.tencent.mm.plugin.lite.")
                || lower.startsWith("com.tencent.mm.plugin.wallet")
                || lower.startsWith("com.alipay.mobile.antui.");
    }

    /** Progressive backoff for guarded 5ms pay-success layout checks (~11s total coverage). */
    static long payRetryDelayMs(int attempts, boolean loading) {
        if (attempts >= MAX_PAY_ATTEMPTS) return -1L;
        if (loading) {
            switch (attempts) {
                case 1: return 380L;
                case 2: return 520L;
                case 3: return 680L;
                case 4: return 850L;
                default: return 1050L;
            }
        }
        switch (attempts) {
            case 1: return 420L;
            case 2: return 650L;
            case 3: return 850L;
            case 4: return 1050L;
            default: return 1200L;
        }
    }

    static boolean isCheckoutOrSensitive(String compact) {
        return compact != null && !compact.isEmpty() && CHECKOUT_OR_SENSITIVE.matcher(compact).find();
    }

    static boolean isNonPayPage(String compact) {
        return compact != null && !compact.isEmpty()
                && (NON_PAY_WALLET_PAGE.matcher(compact).find() || FAILED_OR_PENDING.matcher(compact).find());
    }

    /** Strict completion evidence for front-loaded pay-success screens (does NOT require 账单详情 / 支付时间). */
    static boolean isPaySuccessEvidence(String pkg, String compact) {
        if (compact == null || compact.isEmpty()) return false;
        if (isCheckoutOrSensitive(compact) || isNonPayPage(compact)) return false;
        if (compact.contains("账单详情") || compact.contains("交易详情") || compact.contains("当前状态")
                || BillTrigger.evidence(pkg, compact)) return false;
        if (!HAS_AMOUNT.matcher(compact).find()) return false;
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) {
            return WECHAT_SUCCESS.matcher(compact).find();
        }
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) {
            return ALIPAY_SUCCESS.matcher(compact).find();
        }
        return false;
    }

    /** Final cross-check on a ParsedRecord extracted from a shared checkout/result container. */
    static boolean matchesPaySuccess(ParsedRecord record, List<String> lines) {
        if (record == null || lines == null || lines.isEmpty() || record.amountFen <= 0) return false;
        String compact = BillTrigger.compact(lines);
        if (!isPaySuccessEvidence(record.sourcePkg, compact)) return false;
        // Reject neutral transfers/repayments/withdrawals on live pay-success screens unless explicitly matched elsewhere.
        return ParsedRecord.TYPE_EXPENSE.equals(record.type) || ParsedRecord.TYPE_INCOME.equals(record.type);
    }
}
