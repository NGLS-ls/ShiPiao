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

    private static final Pattern HARD_CHECKOUT_OR_SENSITIVE = Pattern.compile(
            "输入支付密码|验证密码|支付密码|使用密码|请验证指纹|验证指纹|请按指纹|刷脸验证|面容验证|"
            + "验证码|确认付款|立即付款|立即支付|确认支付|确认转账|请确认支付|请确认转账|"
            + "待付款|待支付|支付中|付款中|付款码|向商家付钱|塞钱进红包|选择付款方式|更换付款方式");

    private static final Pattern SOFT_CHECKOUT_OR_SENSITIVE = Pattern.compile(
            "密码|指纹|面容|刷脸|免密开通|开通免密|开通刷脸");

    private static final Pattern DRAFT_AMOUNT = Pattern.compile(
            "(?:[¥￥]|CNY|RMB|人民币)\\s*(\\d{1,3}(?:,\\d{3}){0,2}(?:\\.\\d{1,2})?|\\d{1,8}(?:\\.\\d{1,2})?)(?!\\d)");

    private static final Pattern DRAFT_YUAN_AMOUNT = Pattern.compile(
            "(?<![\\d.,])(\\d{1,3}(?:,\\d{3}){0,2}(?:\\.\\d{1,2})?|\\d{1,8}(?:\\.\\d{1,2})?)\\s*元(?!/)");

    private static final Pattern DRAFT_NOISE_LINE = Pattern.compile(
            "(?:余额(?!宝)|可用额度|剩余可用|信用额度|应还|立减|优惠|原价|满\\d|减\\d|手续费|总计|合计|已省|抵扣|信贷|提供服务|分期|每期|免息|利率|%|折|券)");

    private static final Pattern DRAFT_NON_MERCHANT = Pattern.compile(
            "^(?:[×xX✕✓✔]|使用密码|请验证指纹|验证指纹|指纹支付|付款|立即付款|确认付款|立即支付|账号|账户|花呗|余额宝|账户余额|零钱|零钱通|支付宝|微信支付|完成|返回|取消|信用卡|储蓄卡|信贷.*)$");

    /** Short-lived, non-sensitive checkout summary captured strictly in memory for 300-400ms
     *  third-party Alipay/WeChat SDK flash-confirm overlays that omit the amount on the checkmark frame. */
    static final class CheckoutDraft {
        static final long TTL_MS = 60_000L;
        final String pkg;
        final long amountFen;
        final String merchant;
        final long uptimeMs;
        final long sessionId;

        CheckoutDraft(String pkg, long amountFen, String merchant, long uptimeMs) {
            this(pkg, amountFen, merchant, uptimeMs, 0L);
        }

        CheckoutDraft(String pkg, long amountFen, String merchant, long uptimeMs, long sessionId) {
            this.pkg = pkg == null ? "" : pkg;
            this.amountFen = amountFen;
            this.merchant = merchant == null ? "" : merchant;
            this.uptimeMs = uptimeMs;
            this.sessionId = sessionId;
        }

        boolean isValid(String targetPkg, long nowUptime) {
            return amountFen > 0 && pkg.equals(targetPkg)
                    && nowUptime >= uptimeMs && (nowUptime - uptimeMs) <= TTL_MS;
        }

        boolean isValidForSession(String targetPkg, long nowUptime, long expectedSessionId) {
            return isValid(targetPkg, nowUptime) && expectedSessionId > 0L && sessionId == expectedSessionId;
        }
    }

    private static final Pattern POST_BIOMETRIC_PROCESSING = Pattern.compile(
            "正在付款|正在支付|付款中|支付中|处理中|正在处理|验证中|安全校验中|指纹验证中|扣款中");

    private static final Pattern POST_BIOMETRIC_VETO = Pattern.compile(
            "输入支付密码|验证密码|支付密码|验证失败|指纹不匹配|指纹验证失败|指纹识别失败|未识别|"
            + "再试一次|请重试|已取消|取消支付|取消付款|支付失败|付款失败|交易失败|余额不足|限额|超限|"
            + "立即付款|确认付款|立即支付|确认支付|选择付款方式|更换付款方式");

    /** True only when post-biometric MSP UI explicitly indicates a cancel/failure/password-fallback or returned to checkout. */
    static boolean isPostBiometricVeto(String compact) {
        return compact != null && !compact.isEmpty() && POST_BIOMETRIC_VETO.matcher(compact).find();
    }

    /** True only when post-biometric MSP UI explicitly shows an active payment-processing state (never idle checkout/cancel). */
    static boolean isPostBiometricProcessing(String compact) {
        return compact != null && !compact.isEmpty()
                && !isPostBiometricVeto(compact)
                && POST_BIOMETRIC_PROCESSING.matcher(compact).find();
    }

    /**
     * Pure-JVM 5-step deterministic state machine for Alibaba-ecosystem embedded Alipay MSP
     * fingerprint payments where the post-payment overlay is an animated icon/short flash with no amount:
     *   1) CheckoutDraft stashed (amountFen > 0)
     *   2) Biometric dialog opened (FingerprintCheckActivity)
     *   3) Resumed into MSP processing phase (non-empty processing state >= 300ms)
     *   4) Empty-node completion android.app.Dialog displayed (>= 400ms) with zero failure/password veto
     *   5) Clean exit back to host app -> pop manual confirmation card (NEVER silent auto-commit).
     */
    static final class BiometricChain {
        static final long MIN_PROCESSING_MS = 300L;
        static final long MIN_COMPLETION_DIALOG_MS = 400L;
        static final long MAX_CHAIN_AGE_MS = 25_000L;

        private boolean biometricPaused;
        private long processingStartMs;
        private long processingLastMs;
        private long dialogStartMs;
        private boolean vetoed;

        void reset() {
            biometricPaused = false;
            processingStartMs = 0L;
            processingLastMs = 0L;
            dialogStartMs = 0L;
            vetoed = false;
        }

        void onBiometricPause(long nowMs) {
            reset();
            biometricPaused = true;
        }

        void onPostBiometricProcessing(long nowMs) {
            if (!biometricPaused || vetoed) return;
            if (processingStartMs == 0L) processingStartMs = nowMs;
            processingLastMs = nowMs;
        }

        void onCompletionDialogOpen(long nowMs) {
            if (!biometricPaused || vetoed) return;
            if (dialogStartMs == 0L) dialogStartMs = nowMs;
        }

        void veto() {
            vetoed = true;
        }

        boolean isCompleteOnExit(CheckoutDraft draft, String logicalPkg, long nowMs) {
            if (!biometricPaused || vetoed || draft == null || !draft.isValid(logicalPkg, nowMs)) return false;
            if (processingStartMs <= 0L || dialogStartMs <= 0L) return false;
            long procDur = Math.max(processingLastMs, dialogStartMs) - processingStartMs;
            long dlgDur = nowMs - dialogStartMs;
            long totalAge = nowMs - processingStartMs;
            return procDur >= MIN_PROCESSING_MS
                    && dlgDur >= MIN_COMPLETION_DIALOG_MS
                    && totalAge <= MAX_CHAIN_AGE_MS;
        }
    }

    private static final Pattern NON_PAY_WALLET_PAGE = Pattern.compile(
            "我的零钱|零钱余额|零钱通|支付分|银行卡管理|添加银行卡|亲属卡|客服中心|支付设置|"
            + "身份信息|筛选交易|查找交易|收支统计|账单列表|蚂蚁森林|花呗额度|借呗额度|"
            + "充值|提现到银行卡|账单提醒|待还款|本月账单");

    private static final Pattern FAILED_OR_PENDING = Pattern.compile(
            "支付失败|付款失败|交易失败|交易关闭|已取消|已关闭|订单已关闭|支付超时|余额不足|退款中|未支付");

    private static final Pattern WECHAT_SUCCESS = Pattern.compile(
            "支付成功|付款成功|收款成功|已收钱|转账成功|已支付|已付款");

    private static final Pattern ALIPAY_SUCCESS = Pattern.compile(
            "支付成功|付款成功|交易成功|消费成功|收款成功|扣款成功|已付款|已支付|支付完成|付款完成");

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

    /** Immediately clear cooldown when resuming from non-keypad loading/fingerprint completion
     *  so 300-400ms flash overlays can be captured without waiting 350ms. */
    void clearSensitiveImmediate() {
        sensitiveNow = false;
        lastSensitiveUptime = 0L;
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
                || lower.startsWith("com.alipay.mobile.antui.")
                || lower.startsWith("com.alipay.android.msp.")
                || lower.startsWith("com.alipay.android.app.flybird.")
                || lower.startsWith("com.alipay.mobile.verifyidentity.")
                || lower.startsWith("com.alipay.security.mobile.")
                || lower.startsWith("com.alipay.zoloz.");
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
        if (compact == null || compact.isEmpty()) return false;
        if (HARD_CHECKOUT_OR_SENSITIVE.matcher(compact).find()) return true;
        if (!SOFT_CHECKOUT_OR_SENSITIVE.matcher(compact).find()) return false;
        return !WECHAT_SUCCESS.matcher(compact).find() && !ALIPAY_SUCCESS.matcher(compact).find();
    }

    static boolean isNonPayPage(String compact) {
        return compact != null && !compact.isEmpty()
                && (NON_PAY_WALLET_PAGE.matcher(compact).find() || FAILED_OR_PENDING.matcher(compact).find());
    }

    /** True when a transient completion flash (e.g., 300-400ms Alipay SDK overlay) explicitly says
     *  "支付成功/付款成功" with no active checkout/sensitive cues, even if the amount is omitted on that frame. */
    static boolean isCompletionCueOnly(String pkg, String compact) {
        if (compact == null || compact.isEmpty()) return false;
        if (isCheckoutOrSensitive(compact) || isNonPayPage(compact)) return false;
        if (compact.contains("账单详情") || compact.contains("交易详情") || compact.contains("当前状态")
                || BillTrigger.evidence(pkg, compact)) return false;
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) return WECHAT_SUCCESS.matcher(compact).find();
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) return ALIPAY_SUCCESS.matcher(compact).find();
        return false;
    }

    private static final Pattern DRAFT_DECIMAL_ONLY = Pattern.compile(
            "^(\\d{1,3}(?:,\\d{3}){0,2}\\.\\d{1,2}|\\d{1,8}\\.\\d{1,2})$");

    /** Extract ONLY non-sensitive (amountFen, optional merchant) from an armed checkout/fingerprint sheet.
     *  Handles FlyBird split TextViews such as ["¥", "9.20"], ["¥", "9", ".20"], "9.20元", or "¥9.20".
     *  Never stores passwords, PINs, account IDs, or masked phone numbers. */
    static CheckoutDraft extractCheckoutDraft(String pkg, List<String> lines, long nowUptime, CheckoutDraft previous) {
        return extractCheckoutDraft(pkg, lines, nowUptime, previous, 0L);
    }

    static CheckoutDraft extractCheckoutDraft(String pkg, List<String> lines, long nowUptime,
                                              CheckoutDraft previous, long sessionId) {
        if (pkg == null || lines == null || lines.isEmpty()) return null;
        String compact = BillTrigger.compact(lines);
        if (isNonPayPage(compact)) return null;
        if (compact.contains("输入支付密码") || compact.contains("验证密码")) return null;
        long symFen = -1L;
        boolean symConflict = false;
        long fallbackFen = -1L;
        boolean fallbackConflict = false;
        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            if (raw == null) continue;
            String line = raw.replace('\u00A0', ' ').trim();
            if (line.isEmpty() || DRAFT_NOISE_LINE.matcher(line).find()) continue;
            boolean matchedSym = false;
            java.util.regex.Matcher m = DRAFT_AMOUNT.matcher(line);
            while (m.find()) {
                long fen = RuleEngine.parseYuanToFen(m.group(1));
                if (fen <= 0 || fen > 99_999_999_99L) continue;
                if (symFen > 0 && symFen != fen) symConflict = true;
                else symFen = fen;
                matchedSym = true;
            }
            if (matchedSym) continue;
            // Handle split currency symbol node: ["¥", "9.20"] or ["¥", "9", ".20"]
            if ("¥".equals(line) || "￥".equals(line)) {
                String next = (i + 1 < lines.size() && lines.get(i + 1) != null) ? lines.get(i + 1).trim() : "";
                String next2 = (i + 2 < lines.size() && lines.get(i + 2) != null) ? lines.get(i + 2).trim() : "";
                String combined = next;
                if (next.matches("^\\d{1,8}$") && next2.matches("^\\.\\d{1,2}$")) {
                    combined = next + next2;
                }
                long fen = RuleEngine.parseYuanToFen(combined);
                if (fen > 0 && fen <= 99_999_999_99L) {
                    if (symFen > 0 && symFen != fen) symConflict = true;
                    else symFen = fen;
                }
                continue;
            }
            // Spoken / unit-suffixed amount ("9.20元" or "支付9.20元")
            java.util.regex.Matcher ym = DRAFT_YUAN_AMOUNT.matcher(line);
            while (ym.find()) {
                long fen = RuleEngine.parseYuanToFen(ym.group(1));
                if (fen <= 0 || fen > 99_999_999_99L) continue;
                if (fallbackFen > 0 && fallbackFen != fen) fallbackConflict = true;
                else fallbackFen = fen;
            }
            // Standalone decimal amount ("9.20" when ¥ is drawn as an icon)
            if (DRAFT_DECIMAL_ONLY.matcher(line).matches()) {
                long fen = RuleEngine.parseYuanToFen(line);
                if (fen > 0 && fen <= 99_999_999_99L) {
                    if (fallbackFen > 0 && fallbackFen != fen) fallbackConflict = true;
                    else fallbackFen = fen;
                }
            } else if (line.matches("^\\d{1,8}$") && i + 1 < lines.size() && lines.get(i + 1) != null
                    && lines.get(i + 1).trim().matches("^\\.\\d{1,2}$")) {
                long fen = RuleEngine.parseYuanToFen(line + lines.get(i + 1).trim());
                if (fen > 0 && fen <= 99_999_999_99L) {
                    if (fallbackFen > 0 && fallbackFen != fen) fallbackConflict = true;
                    else fallbackFen = fen;
                }
            }
        }
        long foundFen = (!symConflict && symFen > 0) ? symFen
                : (!fallbackConflict && fallbackFen > 0) ? fallbackFen : -1L;
        if (foundFen <= 0) return null;
        String merchant = "";
        for (String raw : lines) {
            if (raw == null) continue;
            String s = raw.trim();
            if (s.length() < 2 || s.length() > 28) continue;
            if (DRAFT_NON_MERCHANT.matcher(s).matches() || DRAFT_NOISE_LINE.matcher(s).find()) continue;
            if (s.contains("¥") || s.contains("￥") || s.contains("*") || s.contains("密码")
                    || s.contains("指纹") || s.contains("付款") || s.contains("支付") || s.contains("提供服务")) continue;
            if (s.matches(".*\\d{5,}.*") || s.matches("^[+\\-−－\\d.,\\s元]+$")) continue;
            merchant = s;
            break;
        }
        if (merchant.isEmpty() && previous != null && previous.isValid(pkg, nowUptime)
                && previous.amountFen == foundFen && !previous.merchant.isEmpty()) {
            merchant = previous.merchant;
        }
        return new CheckoutDraft(pkg, foundFen, merchant, nowUptime, sessionId);
    }

    /** Strict check for a post-biometric Display-cropped completion flash (where a dimmed merchant app
     *  like Taobao sits behind the translucent Alipay checkmark dialog). Rejects any password/biometric/failure
     *  text while tolerating unrelated background product text from the host app. */
    static boolean isPostBiometricFlashSuccess(String pkg, String compact) {
        if (compact == null || compact.isEmpty()) return false;
        if (FAILED_OR_PENDING.matcher(compact).find()) return false;
        if (compact.contains("输入支付密码") || compact.contains("验证密码") || compact.contains("支付密码")
                || compact.contains("请验证指纹") || compact.contains("验证指纹") || compact.contains("使用密码")) {
            return false;
        }
        if (ParsedRecord.PKG_WECHAT.equals(pkg)) return WECHAT_SUCCESS.matcher(compact).find();
        if (ParsedRecord.PKG_ALIPAY.equals(pkg)) return ALIPAY_SUCCESS.matcher(compact).find();
        return false;
    }

    /** True when an active window's text clearly belongs to an Alipay/WeChat MSP payment sheet
     *  (used to re-bind when a cashier activity changes windowId after FingerprintCheckActivity closes). */
    static boolean looksLikeActivePaySheet(String pkg, String compact) {
        if (compact == null || compact.isEmpty()) return false;
        if (isCompletionCueOnly(pkg, compact)) return true;
        if (compact.contains("请验证指纹") || compact.contains("验证指纹")) return false;
        return compact.contains("付款中") || compact.contains("支付中") || compact.contains("正在付款")
                || compact.contains("正在支付") || compact.contains("处理中")
                || compact.contains("付款方式") || compact.contains("花呗")
                || compact.contains("使用密码") || compact.contains("确认付款")
                || (HAS_AMOUNT.matcher(compact).find() && (compact.contains("付款") || compact.contains("完成")));
    }

    /** Strict completion evidence for front-loaded pay-success screens (does NOT require 账单详情 / 支付时间). */
    static boolean isPaySuccessEvidence(String pkg, String compact) {
        if (!isCompletionCueOnly(pkg, compact)) return false;
        return HAS_AMOUNT.matcher(compact).find();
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
