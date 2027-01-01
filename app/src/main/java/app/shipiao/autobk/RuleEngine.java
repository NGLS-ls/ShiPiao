package app.shipiao.autobk;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FlowLedger-inspired rule engine for WeChat (com.tencent.mm) and Alipay (com.eg.android.AlipayGphone).
 * Combines:
 *   1. Strict notification title & channel gate (from FlowLedger Ledger.kt)
 *   2. Action + Amount proximity & strict noise/ignore filtering (from FlowLedger Payment.java & Receipt.java)
 *   3. NFKC normalization & BigDecimal exact-cents parsing
 *   4. Label + toShop merchant extraction with generic/sensitive filtering (from FlowLedger Merchants.kt)
 *   5. Anti-self-pollution guard (ignores our own overlay/toast text)
 */
public final class RuleEngine {
    public interface CategoryMemory {
        String lookup(String merchantKey);
    }

    /** Upgraded auto-correction rule: remembers category, accountId, and display title alias per merchant. */
    public static final class MerchantRule {
        public final String category;
        public final String accountId;
        public final String titleAlias;

        public MerchantRule(String category, String accountId, String titleAlias) {
            this.category = category == null ? "" : category.trim();
            this.accountId = accountId == null ? "" : accountId.trim();
            this.titleAlias = titleAlias == null ? "" : titleAlias.trim();
        }

        public boolean isEmpty() {
            return category.isEmpty() && accountId.isEmpty() && titleAlias.isEmpty();
        }
    }

    public interface MerchantMemory {
        MerchantRule lookupRule(String merchantKey);
        default MerchantRule lookupRule(String merchantKey, String kind) { return lookupRule(merchantKey); }
    }

    public static String normalizeMerchantKey(String merchant) {
        if (merchant == null) return "";
        return merchant.toLowerCase(Locale.ROOT).replaceAll("[\\s·•*()（）\\[\\]【】_\\-]+", "");
    }

    // Consume the complete number. Never let a grouped prefix win over an ungrouped amount.
    private static final String NUMBER = "(?:\\d{1,3}(?:,\\d{3}){1,2}|\\d{1,8})(?:\\.\\d{1,2})?(?!\\d|[.,]\\d)";
    private static final String SIGN = "[+−－\\-]";
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(" + SIGN + "?)\\s*(?:[¥￥]|CNY|RMB|人民币)\\s*(" + SIGN + "?" + NUMBER + ")");
    private static final Pattern OCR_CURRENCY_AMOUNT = Pattern.compile(
            "(?<![A-Za-z])(?:Y|羊|夫)\\s*(" + SIGN + "?" + NUMBER + ")");
    private static final Pattern FOREIGN = Pattern.compile("(?:[$€£]|USD|EUR|HKD|JPY|GBP|港币|美元|日元|欧元)\\s*[+\\-]?\\s*\\d", Pattern.CASE_INSENSITIVE);

    private static final Pattern OCR_COMMA_DECIMAL = Pattern.compile(
            "(?<![\\d,])(\\d{1,6}),(\\d{2})(?!\\d)");

    private static final Pattern OCR_LOOKALIKE_NUM = Pattern.compile(
            "([¥￥])\\s*([+−－\\-]?[0-9OoIlS,.]{2,12})");

    private static final Pattern YUAN_UNIT_AMOUNT = Pattern.compile(
            "(?<![\\d.,])(" + SIGN + "?" + NUMBER + ")\\s*元");
    private static final Pattern STANDALONE_AMOUNT = Pattern.compile("^(" + SIGN + "?" + NUMBER + ")$");
    private static final Pattern INLINE_SIGNED_AMOUNT = Pattern.compile(
            "(?<![\\d.,])(" + SIGN + ")\\s*[¥￥]?\\s*(" + NUMBER + ")");
    private static final Pattern PRIMARY_FIELD = Pattern.compile("实付(?:金额)?|实际支付|实际付款|支付金额|付款金额|交易金额|到账金额|收款金额");
    private static final Pattern REFUND_FIELD = Pattern.compile("退款金额|已退款|退款成功|退款到账|已退回");
    private static final Pattern OTHER_FIELD = Pattern.compile("原价|优惠|立减|可用额度|余额|手续费|总计|合计|已省|抵扣|订单金额");
    private static final Pattern STATUS_BAR = Pattern.compile("(?i)^(?:[0-9.: ]+)?(?:KB/s|MB/s|B/s|5GA?|4G|Wi-?Fi)(?:\\s.*)?$");

    private static final Pattern TRADE_NO_PATTERN = Pattern.compile(
            "(?:交易单号|交易号|流水号)\\s*[:：]?\\s*([A-Za-z0-9\\-]{10,48})(?![A-Za-z0-9\\-])");
    private static final Pattern ORDER_NO_PATTERN = Pattern.compile(
            "(?<!商家)(?<!商户)订单号\\s*[:：]?\\s*([A-Za-z0-9\\-]{10,48})(?![A-Za-z0-9\\-])");

    // FlowLedger Merchants.kt patterns
    private static final Pattern MERCHANT_LABEL = Pattern.compile(
            "(?:商户名称|商家名称|商户全称|交易商户|交易对方|对方账户|收款方全称|收款方|商品说明|商品|商户|商家)\\s*[:：]\\s*([^，,。；;\\r\\n|【】]{1,40})");

    private static final Pattern MERCHANT_TO_SHOP = Pattern.compile(
            "(?:向|在|付款给)\\s*([^，,。；;\\r\\n]{2,32}?)(?:支付成功|付款成功|成功支付|成功付款|消费人民币|支付了|付款了|$)");

    private static final Pattern OCR_DECIMAL_SPACES = Pattern.compile("(\\d)\\s*([.,])\\s*(\\d{2})(?!\\d)");

    // FlowLedger Payment.java & Receipt.java noise / context guards
    private static final Pattern AMOUNT_NOISE_LINE = Pattern.compile(
            "(?:余额(?!宝)|可用额度|剩余可用|信用额度|累计收益|昨日收益|总资产|总金额|积分抵扣|积分|立减|优惠|已省|红包抵扣|手续费|原价|合计|总计|累计|本月|月支出|月收入|满\\d|减\\d|限\\d|已记账)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TIME_LABEL_PREFIX = Pattern.compile(
            "(?:支付时间|交易时间|创建时间|转账时间|收款时间|付款时间|退款时间|扣款时间|完成时间|下单时间|发出时间|领取时间)\\s*[:：]?\\s*(.*)$");

    private static final Pattern FULL_DATE_TIME = Pattern.compile(
            "(20\\d{2})\\s*[-/年.]\\s*(\\d{1,2})\\s*[-/月.]\\s*(\\d{1,2})\\s*(?:日\\s*|\\s+)(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?:\\s*[:：]\\s*(\\d{2}))?");

    private static final Pattern SHORT_DATE_TIME = Pattern.compile(
            "(?<!\\d)(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日\\s+(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?:\\s*[:：]\\s*(\\d{2}))?");

    private static final Pattern DATE_LIKE = Pattern.compile(
            "\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}|\\d{1,2}:\\d{2}");

    private static final Pattern SELF_POLLUTION = Pattern.compile(
            "(?:已记账\\s*(?:[:：]|[¥￥])|检测到一笔交易|确认入账|仍要入账|拾票自动记账|未找到拾票账本文件|记账失败[:：]|OCR\\s*端侧自检|已忽略该笔记录)");

    private static final Pattern HARD_NEGATIVE_STATES = Pattern.compile(
            "(?:支付请求|待付款|支付中|未成功|失败后|应付|请支付|请付款|待扣款|预扣|登录码|验证码|动态码|支付失败|付款失败|交易关闭|已取消|取消支付|未支付|待支付|订单已关闭|支付超时|退款失败|输入支付密码|验证密码|请确认转账|确认付款|立即付款|请输入金额|塞钱进红包|余额不足|预授权|提醒您|请勿|测试消息)");

    private static final Pattern NON_PAYMENT_APP_NOISE = Pattern.compile(
            "(?:Discord|Telegram|official公告|官方公告|自助认证台|SHEERID|https?://\\S{6,})", Pattern.CASE_INSENSITIVE);

    private static final Pattern MARKETING_NOISE = Pattern.compile(
            "(?:领取优惠|签到领|摇优惠|免费领|最高立减|最高可领|限时福利|广告|推广|点击领取|去使用|去看看|马上抢|优惠券)");

    private static final Pattern MERCHANT_SENSITIVE = Pattern.compile(
            "(?:\\d{7}|验证码|订单号|交易号|交易单号|卡号|余额|尾号|https?://|@|支付成功|付款成功|交易成功|人民币|[¥￥])");

    private static final Pattern ALIPAY_EXPENSE_ACTIONS = Pattern.compile(
            "(?:支付成功|付款成功|交易成功|消费成功|成功扣款|支付支出|成功支付|成功付款|已支付|已付款|消费支出|消费人民币|扣款成功|支出人民币|快捷支付支出|自动扣款|免密支付|付款给|元的支出|一笔\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?\\s*元(?:的)?支出)");

    private static final Pattern ALIPAY_NOTIF_NOISE = Pattern.compile(
            "(?:账单提醒|还款提醒|本月账单|下月账单|待还款|应还|最后还款日|账单已出|信用额度|可用额度|支付红包|消费红包|立减红包|红包待领取|免息额度|借呗额度|花呗额度|瓜分红包)");

    private static final Pattern ALIPAY_NOTIF_COMPLETION = Pattern.compile(
            "(?:支付成功|付款成功|交易成功|消费成功|扣款成功|成功支付|成功付款|成功扣款|已支付|已付款|已扣款|"
            + "动账提醒|交易提醒|支出提醒|收款提醒|退款提醒|花呗消费|余额宝支出|余额支出|快捷支付|"
            + "(?:支出|付款|扣款|消费|收钱|收款)\\s*[¥￥]?\\s*\\d|"
            + "一笔\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?\\s*元(?:的)?(?:支出|退款|收入|收款)|"
            + "收款成功|收钱到账|已收款|收钱码收款|到账\\d|已到账|转账到账|转出成功|转入成功|"
            + "退款成功|退款到账|已退款|元退款|还款成功)");

    private static final Pattern NOTIF_PROMO_CLAUSE = Pattern.compile(
            "[，,。；;]?\\s*(?:点击领取|点此领取|点此查看|点击查看|确认收货的订单请及时还款|立即领取)[^。；;!！]*");

    private static final Pattern PAY_SUCCESS_PROMO_CUTOFF = Pattern.compile(
            "(?:支金豆|体验金|一键领|免费领|去看看|蚂蚁保|满\\d+(?:\\.\\d+)?元可用|购.{1,16}券|优惠券|限时福利|签到领|摇一摇|立即领取)");

    private static final Pattern PAY_SUCCESS_DISCOUNT_LINE = Pattern.compile(
            "(?:立减|优惠|抵扣|已省|红包|满减|随机立减)");

    private static final Set<String> CHROME_WORDS = new HashSet<String>(Arrays.asList(
            "完成", "回首页", "返回商家", "返回", "确定", "知道了", "查看账单", "查看详情", "商家服务",
            "一键领", "免费领", "去看看", "支金豆", "体验金", "蚂蚁保", "支付宝随机立减", "随机立减",
            "使用密码", "请验证指纹", "付款", "账号", "账户", "信贷",
            "交易提醒", "动账提醒", "退款提醒", "支出提醒", "收款提醒",
            "支付方式", "付款方式", "优惠", "已优惠", "微信支付", "支付宝", "支付宝支付", "财付通",
            "支付成功", "付款成功", "交易成功", "消费成功", "收款成功", "转账成功", "充值成功",
            "提现成功", "退款成功", "退款到账", "已退款", "已支付", "已付款", "已收款", "已收钱",
            "已存入零钱", "已转入余额", "收钱到账", "微信支付凭证", "微信收款助手", "服务通知",
            "账单详情", "交易详情", "当前状态", "支付时间", "转账时间", "收款时间", "交易时间",
            "创建时间", "交易单号", "商户单号", "订单号", "商品", "收款方", "备注", "转账说明",
            "更多服务", "联系商家", "对订单有疑惑", "常见问题", "电子回单", "开发票", "收款方备注",
            "付款方留言", "继续转账", "再记一笔", "消费", "支出", "收入", "全部账单", "去记账",
            "商家优惠", "平台优惠", "立减金", "查看商家", "我的账单", "支付凭证", "服务消息",
            "商户消费", "商家", "商户", "银行卡", "个人收款码", "扫码支付", "其他", "未知", "未分类",
            "查看交易详情", "申请电子凭证", "转入成功", "转出成功", "还款成功", "已还款",
            "支付成功!", "付款成功!", "交易成功!", "支付成功！", "付款成功！", "交易成功！",
            "全部账单", "账单", "服务号", "公众号", "微信", "通讯录", "发现", "我"
    ));

    private static final Set<String> PAYMENT_METHODS_NOISE = new HashSet<String>(Arrays.asList(
            "零钱", "零钱通", "余额", "余额宝", "花呗", "信用卡", "储蓄卡", "亲属卡", "找人代付",
            "微信零钱", "支付宝余额", "账户余额"
    ));

    private static final Pattern WECHAT_NOTIF_TITLE = Pattern.compile(
            "^(?:微信支付|微信支付凭证|微信收款助手|微信收款商业版)(?:[\\s:：·\\-(\\[（【].*)?$");

    private static final Pattern WECHAT_SERVICE_NOTIF_TITLE = Pattern.compile(
            "^服务通知(?:[\\s:：·\\-(\\[（【].*)?$");

    private static final Pattern WECHAT_SERVICE_NOTIF_BODY = Pattern.compile(
            "(?:微信支付|微信支付凭证|微信收款|付款成功|支付成功|收款成功|收款到账|已存入零钱|付款金额|收款金额|扣费凭证|扣款凭证|支付凭证)");

    private static boolean isWeChatPaymentNotification(String title, String body) {
        if (title == null || title.isEmpty()) return false;
        if (WECHAT_NOTIF_TITLE.matcher(title).matches()) return true;
        return WECHAT_SERVICE_NOTIF_TITLE.matcher(title).matches()
                && body != null && WECHAT_SERVICE_NOTIF_BODY.matcher(body).find();
    }

    /** Lightweight zero-allocation pre-screen for notifications before loading merchant rules. */
    public static boolean mightBePaymentNotification(String packageName, String title, String body) {
        if (packageName == null) return false;
        String cleanTitle = normalizeOne(title);
        String cleanBody = normalizeOne(body);
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return false;
        if (ParsedRecord.PKG_WECHAT.equals(packageName)) {
            return isWeChatPaymentNotification(cleanTitle, cleanBody);
        }
        if (ParsedRecord.PKG_ALIPAY.equals(packageName)) {
            String combined = cleanTitle + "\n" + cleanBody;
            return !ALIPAY_NOTIF_NOISE.matcher(combined).find()
                    && ALIPAY_NOTIF_COMPLETION.matcher(combined).find();
        }
        return false;
    }

    private final CategoryMemory categoryMemory;
    private final MerchantMemory merchantMemory;

    public RuleEngine() {
        this((MerchantMemory) null);
    }

    public RuleEngine(final CategoryMemory categoryMemory) {
        this.categoryMemory = categoryMemory;
        this.merchantMemory = categoryMemory == null ? null : new MerchantMemory() {
            @Override
            public MerchantRule lookupRule(String merchantKey) {
                String cat = categoryMemory.lookup(merchantKey);
                return (cat == null || cat.isEmpty()) ? null : new MerchantRule(cat, "", "");
            }
        };
    }

    public RuleEngine(MerchantMemory merchantMemory) {
        this.categoryMemory = null;
        this.merchantMemory = merchantMemory;
    }

    /**
     * FlowLedger-aligned strict notification parser.
     * Prevents fake chat messages or official-account push previews from being misread as payments.
     */
    public ParsedRecord parseNotification(String packageName, String title, String body,
                                          long timestampMs, Set<String> whitelist) {
        if (whitelist == null || !whitelist.contains(packageName)) return null;
        String cleanTitle = normalizeOne(title);
        String cleanBody = normalizeOne(body);
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return null;

        if (ParsedRecord.PKG_WECHAT.equals(packageName)) {
            if (!isWeChatPaymentNotification(cleanTitle, cleanBody)) {
                return null;
            }
        } else if (ParsedRecord.PKG_ALIPAY.equals(packageName)) {
            String combined = cleanTitle + "\n" + cleanBody;
            if (ALIPAY_NOTIF_NOISE.matcher(combined).find()) {
                return null;
            }
            if (!ALIPAY_NOTIF_COMPLETION.matcher(combined).find()) {
                return null;
            }
        }

        List<String> lines = new ArrayList<String>();
        if (!cleanTitle.isEmpty()) lines.add(cleanTitle);
        if (!cleanBody.isEmpty()) {
            for (String part : cleanBody.split("\\r?\\n")) {
                String p = part.trim();
                if (!p.isEmpty()) lines.add(p);
            }
        }
        if (ParsedRecord.PKG_ALIPAY.equals(packageName)) {
            // Strip appended marketing/action suffixes (e.g. "点击领取2个支付宝积分", "点此查看账单详情！")
            // from verified completion notifications so they never poison amount/noise filters.
            List<String> cleaned = new ArrayList<String>(lines.size());
            for (String l : lines) {
                String c = NOTIF_PROMO_CLAUSE.matcher(l).replaceAll("").trim();
                cleaned.add(c.isEmpty() ? l : c);
            }
            lines = cleaned;
        }
        return parse(new CaptureEvent(packageName, "notification", lines,
                ParsedRecord.CH_NOTIFICATION, timestampMs), whitelist);
    }

    public ParsedRecord parse(CaptureEvent event, Set<String> whitelist) {
        if (event == null || whitelist == null || !whitelist.contains(event.packageName)) {
            return null;
        }
        if (event.texts.isEmpty()) return null;

        boolean image = ParsedRecord.CH_IMAGE.equals(event.channel);
        boolean isOcr = image || ParsedRecord.CH_OCR.equals(event.channel);
        List<String> lines = normalizeLines(event.texts, isOcr);
        if (lines.isEmpty()) return null;
        if (ParsedRecord.CH_ACCESSIBILITY.equals(event.channel) && ParsedRecord.PKG_ALIPAY.equals(event.packageName)
                && CapturePolicy.billDetail(event.packageName, event.className)) BillTrigger.normalizeAlipayNodes(lines);
        if (isOcr && ParsedRecord.PKG_WECHAT.equals(event.packageName)
                && (image || CapturePolicy.packetDetail(event.className))) {
            // Correct labels only on a complete outgoing detail line. Never guess digits.
            for (int i = 0; i < lines.size(); i++) {
                String compact = lines.get(i).replaceAll("\\s+", "");
                if (compact.matches("^[|丨]?已存入雯钱,?可用于发[红紅]包[>〉]?$"))
                    lines.set(i, "已存入零钱,可用于发红包");
                Matcher receipt = OCR_PACKET_WAITING.matcher(compact);
                if (receipt.matches()) lines.set(i, "红包金额" + receipt.group(1).replace(',', '.') + "元,等待对方领取");
            }
        }

        if (isOcr) {
            // Join numeric continuations only under an explicit transaction-ID label.
            for (int i=0; i<lines.size(); i++) {
                String line = lines.get(i).replaceAll("\\s+", "");
                if (!line.matches("^[|丨]?(交易单号|交易号|流水号|退款单号)[:：]?\\d*$")) continue;
                if (i+1<lines.size() && lines.get(i+1).trim().matches("[0-9 ]+"))
                    line += lines.remove(i+1).replace(" ", "");
                lines.set(i, line);
            }
        }
        String joined = joinLines(lines);

        // 1. Block our own overlay/toast text and obvious non-payment screens (e.g. Discord/URLs).
        if (SELF_POLLUTION.matcher(joined).find()) {
            return null;
        }
        if (isOcr && NON_PAYMENT_APP_NOISE.matcher(joined).find()) {
            return null;
        }
        // Reject WeChat Official Account feed / chat list screenshots (real incident on vivo 8.0.80)
        if (isOcr && ParsedRecord.PKG_WECHAT.equals(event.packageName)
                && (joined.contains("服务号") || joined.contains("公众号"))
                && !containsAny(joined, "当前状态", "账单详情", "交易单号", "商户单号")) {
            return null;
        }

        boolean shared = CapturePolicy.sharedBillContainer(event.packageName, event.className);
        boolean payContainer = CapturePolicy.payResultContainer(event.packageName, event.className);
        boolean paySuccessMode = false;
        if (shared) {
            String text = BillTrigger.compact(lines);
            boolean billEvidence = BillTrigger.evidence(event.packageName, text);
            boolean isBill = (ParsedRecord.CH_ACCESSIBILITY.equals(event.channel) || ParsedRecord.CH_OCR.equals(event.channel))
                    && billEvidence && BillTrigger.settled(text)
                    && extractTransactionTimeMs(lines, event.timestampMs, true) > 0;
            if (!isBill) {
                if (!billEvidence && payContainer
                        && (ParsedRecord.CH_ACCESSIBILITY.equals(event.channel) || ParsedRecord.CH_OCR.equals(event.channel))
                        && PaySuccessGate.isPaySuccessEvidence(event.packageName, text)) {
                    paySuccessMode = true;
                } else {
                    return null;
                }
            }
        } else if (!ParsedRecord.CH_NOTIFICATION.equals(event.channel)) {
            if (!payContainer && CapturePolicy.excluded(event.className)) return null;
            if (CapturePolicy.billDetail(event.packageName, event.className)
                    && !BillTrigger.settled(BillTrigger.compact(lines))) return null;
            if (payContainer && !CapturePolicy.allowedScene(event.packageName, event.className)) {
                String text = BillTrigger.compact(lines);
                if (!PaySuccessGate.isPaySuccessEvidence(event.packageName, text)) return null;
                paySuccessMode = true;
            }
        }
        if (FOREIGN.matcher(joined).find() || HARD_NEGATIVE_STATES.matcher(joined).find()
                || containsAny(joined, "立即支付", "请确认支付", "待收款", "待对方确认收款", "转账已发起",
                    "等待收款", "待领取转账", "付款中", "交易失败", "交易取消", "交易已关闭", "退款中",
                    "收款中", "尚未付款", "未付款", "尚未到账", "未到账", "支付密码", "还款提醒")) return null;

        ParsedRecord result;
        if (ParsedRecord.PKG_WECHAT.equals(event.packageName)) {
            result = parseWeChat(event, lines, joined, isOcr);
        } else if (ParsedRecord.PKG_ALIPAY.equals(event.packageName)) {
            result = parseAlipay(event, lines, joined, isOcr, paySuccessMode);
        } else return null;
        if (paySuccessMode) {
            return PaySuccessGate.matchesPaySuccess(result, lines) ? result : null;
        }
        return shared && !BillTrigger.matches(result, lines) ? null : result;
    }

    private ParsedRecord parseWeChat(CaptureEvent event, List<String> lines, String joined, boolean isOcr) {
        boolean isNotif = ParsedRecord.CH_NOTIFICATION.equals(event.channel);
        boolean isBillDetail = containsAny(joined, "当前状态", "账单详情", "交易详情");
        boolean isReceipt = containsAny(joined,
                "收款成功", "已收款", "已收钱", "已存入零钱", "收款到账", "收到转账", "向你转账", "收款金额");
        boolean isRefund = containsAny(joined, "退款成功", "已退款", "退款到账", "已全额退款", "全额退款", "部分退款");
        boolean isRepay = containsAny(joined, "信用卡还款", "还信用卡", "微粒贷还款", "还款成功");
        boolean isNeutralTransfer = containsAny(joined,
                "零钱通转入", "零钱通转出", "转入零钱通", "转出到零钱", "零钱充值", "充值成功", "零钱提现", "提现成功", "已发起提现");
        boolean image = ParsedRecord.CH_IMAGE.equals(event.channel);
        if ((image || CapturePolicy.billDetail(event.packageName, event.className))
                && joined.contains("退款状态") && joined.contains("微信红包")) {
            return parsePacketRefund(event, lines, joined);
        }
        boolean detail = CapturePolicy.packetDetail(event.className)
                || (image && ("SelectedPacketImage".equals(event.className)
                    || containsAny(joined, "红包", "紅包")
                    || (!isBillDetail && !containsAny(joined, "收款成功", "收款到账", "支付成功")
                        && containsAny(joined, "已存入零钱", "已存入零线"))));
        // A user-selected image is never a live payment event. A bill must pass the
        // dedicated schema; do not fall through to ordinary packet totals on failure.
        if ((image || CapturePolicy.allowedScene(event.packageName, event.className)
                || CapturePolicy.sharedBillContainer(event.packageName, event.className))
                && isBillDetail && containsAny(joined, "微信红包", "红包详情")) {
            return parsePacketBill(event, lines, joined, isOcr);
        }
        if (isNotif && !isWeChatPaymentNotification(lines.get(0), joined)) return null;
        boolean packet = detail || containsAny(joined, "你发的红包", "我发的红包", "微信红包", "发出的红包", "收到的红包", "个红包共", "群红包", "拼手气红包");
        boolean isRedPacketIn = packet && containsAny(joined, "已存入零钱", "已存入你的零钱", "已存入我的零钱",
                "你领取了", "你已领取", "我领取了", "已收入零钱", "已存入钱包");
        // Bundled Chinese OCR can read 钱 as 线. Accept only this full receipt line
        // inside a known detail window, never on a chat, draft or notification.
        if (detail && isOcr && !isRedPacketIn) {
            for (String line : lines) {
                if (line.replace(" ", "").matches("^已存入零线(,?(可直接使用|可用于发[红紅]+包)[>〉]?)?$")) {
                    isRedPacketIn = true;
                    break;
                }
            }
        }
        boolean isRedPacketOut = packet && containsAny(joined, "已存入对方零钱", "对方已领取", "等待对方领取",
                "发出的红包", "红包已发出", "你发的红包", "我发的红包");
        if (detail && isRefund) return null;
        if (packet && !isRefund) {
            if (containsAny(joined, "已过期", "已退还", "已退回", "已撤回")) return null;
            if (!isRedPacketIn && !isRedPacketOut && detail && isOcr)
                return claimedSinglePacket(event, lines, joined);
            if (isRedPacketIn == isRedPacketOut) return null;
            return parsePacket(event, lines, joined, isRedPacketIn, isOcr);
        }

        boolean isWeChatNotifPay = isNotif && containsAny(joined,
                "付款金额", "消费金额", "扣费金额", "收款金额", "微信支付凭证", "收款通知", "动账提醒", "扣款凭证", "支付凭证");
        if (!isBillDetail && !isWeChatNotifPay && !containsAny(joined, "支付成功", "付款成功", "成功支付", "成功付款", "交易成功",
                "消费成功", "成功扣款", "扣款成功", "已支付", "已付款", "支付完成", "已扣费", "收款成功",
                "已收款", "收款到账", "已存入零钱", "已收钱", "已到账", "还款成功", "转入成功", "转出成功",
                "退款成功", "已退款", "退款到账", "已全额退款", "充值成功", "提现成功", "支付支出", "消费支出")) return null;

        if (MARKETING_NOISE.matcher(joined).find() && !isBillDetail && !isReceipt && !isRefund && !joined.contains("支付成功")) {
            return null;
        }

        String type = ParsedRecord.TYPE_EXPENSE;
        String forcedCategory = null;
        if (isRepay) {
            type = ParsedRecord.TYPE_TRANSFER;
            forcedCategory = "repay";
        } else if (isNeutralTransfer) {
            type = ParsedRecord.TYPE_TRANSFER;
            forcedCategory = "transfer";
        } else if (isRefund) {
            type = ParsedRecord.TYPE_INCOME;
            forcedCategory = "refund";
        } else if (isReceipt) {
            type = ParsedRecord.TYPE_INCOME;
            if (joined.contains("红包")) forcedCategory = "redpacket";
        }

        int anchorLine = findAnchorLine(lines, isBillDetail);
        AmountHit amountHit = extractAmount(transactionAmounts(lines, isRefund), isOcr, isBillDetail, isNotif, anchorLine);
        if (amountHit == null || amountHit.amountFen <= 0) {
            return null;
        }
        if (isBillDetail && amountHit.explicitSign == 0 && !isRefund && !isReceipt
                && !containsAny(joined, "支付成功", "已支付", "已付款", "交易成功", "付款成功",
                        "成功支付", "扣款成功", "还款成功", "转入成功", "转出成功", "已到账", "消费成功")) return null;
        if (isBillDetail && amountHit.explicitSign == '+' && !isNeutralTransfer && !isRepay) {
            type = ParsedRecord.TYPE_INCOME;
        } else if (isBillDetail && amountHit.explicitSign == '-' && !isNeutralTransfer && !isRepay && !isRefund) {
            type = ParsedRecord.TYPE_EXPENSE;
        }

        String merchant = extractMerchant(lines, anchorLine, joined);
        String tradeNo = isRefund ? refundNo(joined) : extractTradeNo(joined);
        long recordTimeMs = extractTransactionTimeMs(lines, event.timestampMs);
        MerchantRule memRule = lookupMerchantRule(merchant, isRefund ? "refund" : type);
        String category = resolveCategory(merchant, joined, type, forcedCategory, memRule);
        String title = (memRule != null && !memRule.titleAlias.isEmpty())
                ? memRule.titleAlias
                : buildTitle(merchant, type, category, joined, isRefund, isRepay, isNeutralTransfer);
        String accountId = rememberedAccount(event.packageName, memRule);

        int confidence = computeConfidence(isOcr, isBillDetail, amountHit.highConfidence, !merchant.isEmpty(), !tradeNo.isEmpty());
        String note = buildDefaultNote(event.channel, isRepay, isNeutralTransfer, isRefund, tradeNo);

        return new ParsedRecord(
                "ab-" + UUID.randomUUID().toString().substring(0, 12),
                event.packageName,
                "微信",
                type,
                amountHit.amountFen,
                "CNY",
                merchant,
                title,
                category,
                note,
                tradeNo,
                event.channel,
                "",
                recordTimeMs,
                confidence,
                ParsedRecord.STATUS_PENDING,
                accountId,
                false, "", event.timestampMs, verifiedPayment(event, lines, tradeNo, recordTimeMs));
    }

    // Correct observed low-contrast label errors only on a complete outgoing line.
    private static final String WAITING_PREFIX = "^[|丨]?红包[金全][额額颜]";
    private static final String WAITING_AMOUNT = "[:：]?[¥￥]?(\\d{1,8}[.,]\\d{2})元[,，]?等[待侍传]对方[领領]取$";
    private static final Pattern OCR_PACKET_WAITING = Pattern.compile(WAITING_PREFIX + WAITING_AMOUNT);
    // A gray digit may merge with 额, sometimes producing an extra 額 instead.
    static final Pattern WAITING_ROW = Pattern.compile(WAITING_PREFIX + "額?" + WAITING_AMOUNT);

    static List<String> verifyWaiting(List<String> base, String raw, List<String> readings) {
        int pos = base.indexOf(raw);
        Matcher first = WAITING_ROW.matcher(raw.replaceAll("\\s+", ""));
        if (pos < 0 || pos != base.lastIndexOf(raw) || !first.matches() || readings.size() > 4)
            return Collections.emptyList();
        String original = first.group(1).replace(',', '.');
        Map<String, Integer> votes = new java.util.HashMap<>();
        for (String line : readings) {
            Matcher read = OCR_PACKET_WAITING.matcher(line.replaceAll("\\s+", ""));
            if (read.matches()) votes.merge(read.group(1).replace(',', '.'), 1, Integer::sum);
        }
        // Require a majority of the four scales to restore a missing leading digit.
        // Never change a digit or choose between conflicting transactions.
        if (votes.isEmpty()) return Collections.emptyList();
        Map.Entry<String, Integer> best = Collections.max(votes.entrySet(), Map.Entry.comparingByValue());
        String accepted = best.getKey();
        if (accepted.equals(original)) {
            if (best.getValue() < 2 || Collections.frequency(votes.values(), best.getValue()) > 1)
                return Collections.emptyList();
        } else if (best.getValue() < 3 || accepted.length() != original.length() + 1
                || !accepted.endsWith(original)) return Collections.emptyList();
        List<String> result = new ArrayList<>(base);
        result.set(pos, "红包金额" + accepted + "元,等待对方领取");
        return result;
    }

    private static final Pattern PACKET_TOTAL = Pattern.compile(
            "(?:个红包共|红包总额|红包金额|发出金额|共计|共)[:：]?\\s*(?:[¥￥]?\\s*" + NUMBER + "\\s*/\\s*)?[¥￥]?\\s*(" + NUMBER + ")\\s*元?");
    private static final Pattern PERSONAL_AMOUNT = Pattern.compile(
            "^(?:你已领取|你领取了|我领取了|领取金额|收到金额|红包金额|已存入零钱)?[:：]?\\s*[¥￥]?\\s*(" + NUMBER + ")\\s*元?$");

    // ML Kit sometimes sees the small 元 beside the gold amount as punctuation.
    private static final Pattern RECEIVED_OCR_AMOUNT = Pattern.compile("^([0-9]{1,8}\\.\\d{2})(?:[.,-]|\\.\\.)$");
    private static final Pattern GOLD_OCR_UNIT = Pattern.compile("^(\\d{1,8}\\.\\d{2})[Aa:]$");
    // OCR may omit 共 or duplicate 元. Both amounts must still independently agree to the cent.
    private static final Pattern CLAIMED_TOTAL = Pattern.compile("^[|丨]?1个红包共?(\\d{1,8}\\.\\d{2})元$");
    private static final Pattern CLAIMED_ROW = Pattern.compile("^(?:[^\\d元¥￥]{0,32})(\\d{1,8}\\.\\d{2})(?:元{1,2}|テ元?)$");
    private static final Pattern CLAIMED_TIME = Pattern.compile("^(?:[01]?\\d|2[0-3]):[0-5]\\d$");
    static final Pattern MISSING_PACKET_POINT = Pattern.compile("^[|丨]?1个红包共?(\\d{3,10})元$");

    // Never infer cents by division. A second read must explicitly see a decimal, with
    // identical digits, and the participant row must independently show the same amount.
    static List<String> restorePacketPoint(List<String> base, String raw, List<String> reread) {
        int pos = base.indexOf(raw);
        if (pos < 0 || pos + 3 != base.size() || pos != base.lastIndexOf(raw) || reread.size() != 1) return base;
        Matcher before = MISSING_PACKET_POINT.matcher(raw.replaceAll("\\s+", ""));
        Matcher after = CLAIMED_TOTAL.matcher(reread.get(0).replaceAll("\\s+", ""));
        Matcher row = CLAIMED_ROW.matcher(base.get(pos + 1).replaceAll("\\s+", ""));
        if (!before.matches() || !after.matches() || !row.matches()
                || !before.group(1).equals(after.group(1).replace(".", ""))
                || !row.group(1).equals(after.group(1))) return base;
        List<String> repaired = new ArrayList<>(base);
        repaired.set(pos, reread.get(0));
        return repaired;
    }

    // After a direct gift is claimed WeChat drops the outgoing label. Require the full
    // one-person layout, never a group total. The direction remains subject to review.
    private ParsedRecord claimedSinglePacket(CaptureEvent event, List<String> lines, String text) {
        if (containsAny(text, "群红包", "拼手气", "已抢完", "手气最佳", "领取记录", "退款", "退回",
                "待领取", "未领取", "零钱", "零线", "收到", "收入", "回复表情", "可用于", "交易单号")) return null;
        boolean header = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).replaceAll("\\s+", "");
            Matcher total = CLAIMED_TOTAL.matcher(line.replace(',', '.'));
            if (total.matches()) {
                if (!header || i + 3 != lines.size()) return null;
                Matcher row = CLAIMED_ROW.matcher(lines.get(i + 1).replaceAll("\\s+", ""));
                if (!row.matches() || !row.group(1).equals(total.group(1))
                        || !CLAIMED_TIME.matcher(lines.get(i + 2).trim()).matches()) return null;
                long fen = parseYuanToFen(total.group(1));
                if (fen <= 0) return null;
                ParsedRecord r = packetRecord(event, lines, text, false, true, fen);
                return r.withEdits(r.type, fen, r.category, "单人红包（请核对收支）", "", r.status);
            }
            if (line.endsWith("的红包") || line.endsWith("的紅包")) header = true;
            else if (line.matches(".*(?:\\d[.,]\\d|\\d元|个红包|[¥￥]).*")) return null;
        }
        return null;
    }

    private static final Pattern BILL_DEBIT = Pattern.compile(
            "^[|丨]?[-−－][¥￥]?(" + NUMBER + ")元?$");
    private static final Pattern BILL_HEADER = Pattern.compile("^[|丨]?微信红包([-—−]?)(发给|来自).+$");

    private static final Pattern BILL_CREDIT = Pattern.compile("^[|丨]?\\+[¥￥]?(" + NUMBER + ")元?$");

    private ParsedRecord parsePacketRefund(CaptureEvent event, List<String> lines, String text) {
        if (!BillTrigger.packetRefund(BillTrigger.compact(lines))) return null;
        String number = refundNo(text);
        long time = extractTransactionTimeMs(lines, event.timestampMs, true);
        if (time <= 0 || number.isEmpty()) return null;
        long fen = 0;
        for (String line : lines) {
            String value = line.replaceAll("\\s+", "");
            if (value.contains("退款状态")) break;
            Matcher amount = BILL_CREDIT.matcher(value);
            if (!amount.matches()) continue;
            if (fen != 0 || !amount.group(1).matches("\\d{1,8}\\.\\d{2}")) return null;
            fen = parseYuanToFen(amount.group(1));
        }
        if (fen <= 0) return null;
        ParsedRecord refund = new ParsedRecord("ab-" + UUID.randomUUID(), event.packageName, "微信",
                ParsedRecord.TYPE_INCOME, fen, "CNY", "微信红包", "微信红包退款", "refund",
                "微信红包退款", number, event.channel, "", time, 75, ParsedRecord.STATUS_PENDING,
                "", false, "", event.timestampMs, false);
        return BillTrigger.matches(refund, lines) ? refund : null;
    }

    private ParsedRecord parsePacketBill(CaptureEvent event, List<String> lines, String text, boolean ocr) {
        String compact = text.replaceAll("\\s+", "");
        boolean paymentMethod = compact.contains("支付方式") || (ocr && compact.contains("支付万式"));
        boolean credit = compact.contains("当前状态已存入零钱")
                && containsAny(compact, "收款时间", "领取时间") && !compact.contains("支付成功");
        boolean debit = compact.contains("当前状态支付成功") && compact.contains("支付时间")
                && paymentMethod && !compact.contains("已存入零钱");
        boolean detailLabel = compact.contains("红包详情") || (ocr && compact.contains("红包详信"));
        if (credit == debit || !detailLabel || !compact.contains("交易单号")
                || containsAny(compact, "已退款", "退款成功", "退款到账", "已退回", "已退还", "已撤回",
                        "已过期", "部分退款")) return null;
        long fen = 0;
        boolean header = false;
        for (String line : lines) {
            String value = line.replaceAll("\\s+", "");
            if (value.contains("当前状态")) break;
            // Keep the signed amount and the matching status mandatory even when OCR
            // drops the separator between 微信红包 and 发给/来自.
            Matcher title = BILL_HEADER.matcher(value);
            if (title.matches()) {
                if (header || (!ocr && title.group(1).isEmpty()) || credit != title.group(2).equals("来自"))
                    return null;
                header = true;
                continue;
            }
            if (!header) {
                if (value.contains("微信红包") || BILL_DEBIT.matcher(value).matches()
                        || BILL_CREDIT.matcher(value).matches()) return null;
                continue;
            }
            Matcher signed = (credit ? BILL_CREDIT : BILL_DEBIT).matcher(value);
            if (!signed.matches() || fen != 0) return null;
            fen = parseYuanToFen(signed.group(1));
            if (fen <= 0) return null;
        }
        if (fen <= 0) return null;
        return packetRecord(event, lines, text, credit, ocr, fen);
    }

    // A participant list may include the group total and dozens of other people's amounts.
    // Read only the personal header, or an explicitly outgoing total.
    private ParsedRecord parsePacket(CaptureEvent event, List<String> lines, String text,
                                            boolean incoming, boolean ocr) {
        long fen = 0;
        boolean listStarted = false;
        boolean packetOcr = ocr && (CapturePolicy.packetDetail(event.className)
                || ParsedRecord.CH_IMAGE.equals(event.channel));
        for (String line : lines) {
            String compact = line.replaceAll("\\s+", "");
            if (!incoming) {
                Matcher total = PACKET_TOTAL.matcher(compact);
                if (total.find()) {
                    if (packetOcr && !total.group(1).matches("\\d{1,8}\\.\\d{2}")) return null;
                    long amount = parseYuanToFen(total.group(1));
                    if (amount <= 0 || (fen > 0 && fen != amount)) return null;
                    fen = amount;
                    listStarted = true;
                    continue;
                }
            }
            if (containsAny(compact, "领取记录", "手气最佳", "个红包", "共计", "红包总额", "已抢完")
                    || compact.startsWith("已领取") || compact.startsWith("共")) listStarted = true;
            if (listStarted) continue;
            if (incoming && packetOcr
                    && containsAny(text, "已存入零钱", "已存入零线")) {
                Matcher gold = RECEIVED_OCR_AMOUNT.matcher(compact);
                if (gold.matches()) compact = gold.group(1);
                else if (containsAny(text, "可用于发红包", "可用于发紅包")) {
                    Matcher unit = GOLD_OCR_UNIT.matcher(compact);
                    if (unit.matches()) compact = unit.group(1);
                }
            }
            Matcher mine = PERSONAL_AMOUNT.matcher(compact);
            if (!mine.matches() || !containsAny(compact, ".", "¥", "￥", "元")) continue;
            if (packetOcr && !mine.group(1).matches("\\d{1,8}\\.\\d{2}")) return null;
            long amount = parseYuanToFen(mine.group(1));
            if (amount <= 0 || (fen > 0 && fen != amount)) return null;
            fen = amount;
        }
        if (fen <= 0) return null;
        return packetRecord(event, lines, text, incoming, ocr, fen);
    }

    private ParsedRecord packetRecord(CaptureEvent event, List<String> lines, String text,
                                      boolean incoming, boolean ocr, long fen) {
        String no = extractTradeNo(text);
        String type = incoming ? ParsedRecord.TYPE_INCOME : ParsedRecord.TYPE_EXPENSE;
        String merchant = "微信红包";
        String account = rememberedAccount(event.packageName, lookupMerchantRule(merchant, type));
        long occurred = extractTransactionTimeMs(lines, event.timestampMs);
        Matcher time = Pattern.compile((incoming ? "(?:领取时间|收款时间)" : "(?:发出时间|支付时间)")
                + "\\s*[:：]?\\s*([^\\n]+)").matcher(text);
        long confirmedTime = time.find() ? parseFullDateTimeOnly(time.group(1),
                event.timestampMs - 120_000L, event.timestampMs + 5_000L) : -1L;
        boolean verified = CapturePolicy.packetDetail(event.className) && confirmedTime > 0
                && !no.isEmpty() && text.replaceAll("[\\s:：]", "").contains("交易单号" + no);
        if (confirmedTime > 0) occurred = confirmedTime;
        String title = incoming ? "收到微信红包" : "发出微信红包";
        return new ParsedRecord("ab-" + UUID.randomUUID(), event.packageName, "微信",
                type, fen, "CNY", merchant, title, incoming ? "redpacket" : "social", title, no, event.channel, "",
                occurred, ocr ? 75 : 85, ParsedRecord.STATUS_PENDING, account, false, "", event.timestampMs, verified);
    }

    private static String rememberedAccount(String pkg, MerchantRule rule) {
        if (rule == null) return "";
        if (ParsedRecord.PKG_ALIPAY.equals(pkg) && "wx".equals(rule.accountId)
                || ParsedRecord.PKG_WECHAT.equals(pkg) && "ali".equals(rule.accountId)) return "";
        return rule.accountId;
    }

    private static String refundNo(String joined) {
        Matcher m = Pattern.compile("(?:退款单号|退款流水号)\\s*[:：]?\\s*([A-Za-z0-9-]{10,48})(?![A-Za-z0-9-])").matcher(joined);
        return m.find() ? m.group(1) : "";
    }

    // Keep line positions for OCR proximity. A label only applies up to the next field.
    private static List<String> transactionAmounts(List<String> lines, boolean refund) {
        Pattern field = refund ? REFUND_FIELD : PRIMARY_FIELD;
        List<String> selected = new ArrayList<>(java.util.Collections.nCopies(lines.size(), ""));
        boolean found = false;
        int priority = 0;
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = field.matcher(lines.get(i));
            while (m.find()) {
                String tail = lines.get(i).substring(m.end()).replaceFirst("^[\\s:：]+", "");
                if (tail.isEmpty() && i + 1 < lines.size()) tail = lines.get(i+1);
                for (Pattern bound : new Pattern[]{OTHER_FIELD, PRIMARY_FIELD, REFUND_FIELD}) {
                    Matcher end = bound.matcher(tail);
                    if (end.find()) tail = tail.substring(0, end.start());
                }
                tail = tail.trim();
                if (tail.isEmpty() || !tail.matches(".*\\d.*")) continue;
                int rank = m.group().startsWith("实") || m.group().equals("退款金额") ? 2 : 1;
                if (rank < priority) continue;
                if (rank > priority) java.util.Collections.fill(selected, "");
                if (!selected.get(i).isEmpty() && !tail.equals(selected.get(i))) return java.util.Collections.emptyList();
                priority = rank;
                selected.set(i, tail);
                found = true;
            }
        }
        if (found) return selected;
        if (refund && PRIMARY_FIELD.matcher(joinLines(lines)).find()) return java.util.Collections.emptyList();
        return lines;
    }

    /** Build a confirmed expense ParsedRecord from a checkout draft after explicit completion cue
     *  or verified 5-step biometric chain (always popup-confirm, verifiedPayment=false). */
    ParsedRecord fromCheckoutDraft(PaySuccessGate.CheckoutDraft draft, long capturedMs) {
        return fromCheckoutDraft(draft, capturedMs, false);
    }

    ParsedRecord fromCheckoutDraft(PaySuccessGate.CheckoutDraft draft, long capturedMs, boolean biometricChain) {
        if (draft == null || draft.amountFen <= 0) return null;
        String merchant = cleanMerchant(draft.merchant);
        String source = ParsedRecord.PKG_WECHAT.equals(draft.pkg) ? "微信"
                : ParsedRecord.PKG_ALIPAY.equals(draft.pkg) ? "支付宝" : "";
        if (source.isEmpty()) return null;
        MerchantRule memRule = lookupMerchantRule(merchant, ParsedRecord.TYPE_EXPENSE);
        String category = resolveCategory(merchant, merchant, ParsedRecord.TYPE_EXPENSE, null, memRule);
        String title = (memRule != null && !memRule.titleAlias.isEmpty())
                ? memRule.titleAlias
                : buildTitle(merchant, ParsedRecord.TYPE_EXPENSE, category, merchant, false, false, false);
        String accountId = rememberedAccount(draft.pkg, memRule);
        String note = biometricChain
                ? "自动记账(指纹付款待确认)"
                : buildDefaultNote(ParsedRecord.CH_ACCESSIBILITY, false, false, false, "");
        return new ParsedRecord(
                "ab-" + UUID.randomUUID().toString().substring(0, 12),
                draft.pkg,
                source,
                ParsedRecord.TYPE_EXPENSE,
                draft.amountFen,
                "CNY",
                merchant,
                title,
                category,
                note,
                "",
                ParsedRecord.CH_ACCESSIBILITY,
                "",
                capturedMs,
                biometricChain ? 72 : 80,
                ParsedRecord.STATUS_PENDING,
                accountId,
                false, "", capturedMs, false);
    }

    private ParsedRecord parseAlipay(CaptureEvent event, List<String> lines, String joined, boolean isOcr, boolean paySuccessMode) {
        boolean isNotif = ParsedRecord.CH_NOTIFICATION.equals(event.channel);
        if (isNotif && ALIPAY_NOTIF_NOISE.matcher(joined).find() && !ALIPAY_NOTIF_COMPLETION.matcher(joined).find()) {
            return null;
        }
        boolean isBillDetail = !isNotif && containsAny(joined, "账单详情", "交易详情");
        boolean isStrongRefund = containsAny(joined, "退款成功", "退款到账", "已退款", "已全额退款")
                || (isNotif && (containsAny(joined, "退款提醒", "元退款") || joined.matches("(?s).*收到一笔.*退款.*")));
        boolean isRefund = isStrongRefund || containsAny(joined, "已退回", "原路退回成功", "退款已退回");
        boolean isRepay = containsAny(joined, "花呗还款", "信用卡还款", "借呗还款", "账单还款", "还款成功", "主动还款");
        boolean isNeutralTransfer = containsAny(joined,
                "余额宝转入", "余额宝转出", "转入余额宝", "余额宝充值", "提现到银行卡", "充值成功", "提现成功", "转入成功");
        boolean isReceipt = containsAny(joined,
                "收款成功", "收钱到账", "已收款", "向你转账", "收钱码收款", "已到账");
        boolean isExpense = ALIPAY_EXPENSE_ACTIONS.matcher(joined).find();

        if (!isBillDetail && !ALIPAY_NOTIF_COMPLETION.matcher(joined).find() && !isRefund && !containsAny(joined, "转出成功", "提现成功", "充值成功")) {
            return null;
        }
        if (MARKETING_NOISE.matcher(joined).find() && !isBillDetail && !isReceipt && !isRefund
                && !isNotif
                && !joined.contains("支付成功") && !joined.contains("交易成功") && !joined.contains("付款成功")) {
            return null;
        }

        String type = ParsedRecord.TYPE_EXPENSE;
        String forcedCategory = null;
        if (isRepay) {
            type = ParsedRecord.TYPE_TRANSFER;
            forcedCategory = "repay";
        } else if (isNeutralTransfer) {
            type = ParsedRecord.TYPE_TRANSFER;
            forcedCategory = "transfer";
        } else if (isRefund) {
            type = ParsedRecord.TYPE_INCOME;
            forcedCategory = "refund";
        } else if (isReceipt && !isExpense) {
            type = ParsedRecord.TYPE_INCOME;
        }

        List<String> parseLines = lines;
        int anchorLine = findAnchorLine(parseLines, isBillDetail);
        if (paySuccessMode && !isBillDetail && anchorLine >= 0) {
            parseLines = trimPaySuccessPromoFooter(lines, anchorLine);
        }
        AmountHit amountHit = (paySuccessMode && !isBillDetail && !isRefund)
                ? extractPaySuccessAmount(parseLines, isOcr, anchorLine)
                : extractAmount(transactionAmounts(parseLines, isRefund), isOcr, isBillDetail, isNotif, anchorLine);
        if (amountHit == null || amountHit.amountFen <= 0) {
            return null;
        }
        if (isBillDetail && amountHit.explicitSign == 0 && !isRefund && !isReceipt
                && !containsAny(joined, "支付成功", "已支付", "已付款", "交易成功", "付款成功",
                        "成功支付", "扣款成功", "还款成功", "转入成功", "转出成功", "已到账", "消费成功")) return null;
        if (isBillDetail && amountHit.explicitSign == '+' && !isNeutralTransfer && !isRepay) {
            type = ParsedRecord.TYPE_INCOME;
        } else if (isBillDetail && amountHit.explicitSign == '-' && !isNeutralTransfer && !isRepay && !isStrongRefund) {
            type = ParsedRecord.TYPE_EXPENSE;
            if ("refund".equals(forcedCategory)) forcedCategory = null;
        }

        String parseJoined = (parseLines == lines) ? joined : joinLines(parseLines);
        String merchant = extractMerchant(parseLines, anchorLine, parseJoined);
        String tradeNo = isRefund ? refundNo(joined) : extractTradeNo(joined);
        long recordTimeMs = extractTransactionTimeMs(parseLines, event.timestampMs);
        MerchantRule memRule = lookupMerchantRule(merchant, isRefund ? "refund" : type);
        String category = resolveCategory(merchant, parseJoined, type, forcedCategory, memRule);
        String title = (memRule != null && !memRule.titleAlias.isEmpty())
                ? memRule.titleAlias
                : buildTitle(merchant, type, category, parseJoined, isRefund, isRepay, isNeutralTransfer);
        String accountId = rememberedAccount(event.packageName, memRule);

        int confidence = computeConfidence(isOcr, isBillDetail, amountHit.highConfidence, !merchant.isEmpty(), !tradeNo.isEmpty());
        String note = buildDefaultNote(event.channel, isRepay, isNeutralTransfer, isRefund, tradeNo);

        return new ParsedRecord(
                "ab-" + UUID.randomUUID().toString().substring(0, 12),
                event.packageName,
                "支付宝",
                type,
                amountHit.amountFen,
                "CNY",
                merchant,
                title,
                category,
                note,
                tradeNo,
                event.channel,
                "",
                recordTimeMs,
                confidence,
                ParsedRecord.STATUS_PENDING,
                accountId,
                false, "", event.timestampMs, verifiedPayment(event, lines, tradeNo, recordTimeMs));
    }

    /** Truncate bottom coupon/ad recommendation cards on live Alipay pay-success screens. */
    private static List<String> trimPaySuccessPromoFooter(List<String> lines, int anchorLine) {
        int cut = lines.size();
        for (int i = anchorLine + 1; i < lines.size(); i++) {
            if (PAY_SUCCESS_PROMO_CUTOFF.matcher(lines.get(i)).find()) {
                cut = i;
                break;
            }
        }
        return cut == lines.size() ? lines : lines.subList(0, cut);
    }

    /**
     * Extract the real paid hero amount on Alipay pay-success pages that also display an itemized
     * breakdown (e.g., hero "¥9.99" followed by merchant "¥10.00" and discount "-¥0.01").
     */
    private static AmountHit extractPaySuccessAmount(List<String> lines, boolean isOcr, int anchorLine) {
        if (anchorLine >= 0) {
            int heroEnd = Math.min(lines.size() - 1, anchorLine + 2);
            AmountHit hero = null;
            int heroIdx = -1;
            for (int i = anchorLine; i <= heroEnd; i++) {
                String line = lines.get(i);
                if (line.contains("付款方式") || line.contains("支付方式")) break;
                if (PAY_SUCCESS_DISCOUNT_LINE.matcher(line).find()) continue;
                Matcher m = CURRENCY_AMOUNT.matcher(line);
                if (m.find()) {
                    if (m.find()) return null;
                    m.reset();
                    m.find();
                    char sign = leadingSign(m.group(1) + m.group(2));
                    long fen = parseYuanToFen(m.group(2));
                    if (sign == '-' || fen <= 0 || fen > 99_999_999_99L) continue;
                    // Must be a clean hero line (standalone ¥9.99 or inline with 支付成功/付款成功),
                    // NOT a merchant original-price breakdown row.
                    String stripped = line.replace(m.group(0), "").replaceAll("[\\s·•支付成功付款交易]+", "");
                    if (stripped.isEmpty()) {
                        if (hero != null && hero.amountFen != fen) return null;
                        hero = new AmountHit(fen, sign, true);
                        heroIdx = i;
                        break;
                    }
                } else if (i > anchorLine && (lines.get(i - 1).equals("¥") || lines.get(i - 1).equals("￥"))) {
                    Matcher sm = STANDALONE_AMOUNT.matcher(line);
                    if (sm.matches() && line.contains(".")) {
                        long fen = parseYuanToFen(sm.group(1));
                        if (fen > 0 && fen <= 99_999_999_99L) {
                            hero = new AmountHit(fen, (char) 0, true);
                            heroIdx = i;
                            break;
                        }
                    }
                }
            }
            if (hero != null) {
                boolean hasDiscount = false;
                boolean hasUnexpectedConflict = false;
                for (int i = heroIdx + 1; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (PAY_SUCCESS_DISCOUNT_LINE.matcher(line).find()) {
                        hasDiscount = true;
                        continue;
                    }
                    Matcher m = CURRENCY_AMOUNT.matcher(line);
                    while (m.find()) {
                        char sign = leadingSign(m.group(1) + m.group(2));
                        long fen = parseYuanToFen(m.group(2));
                        if (sign == '-') {
                            hasDiscount = true;
                        } else if (fen > 0 && fen != hero.amountFen) {
                            if (fen < hero.amountFen) hasUnexpectedConflict = true;
                        }
                    }
                }
                if (!hasUnexpectedConflict && (hasDiscount || heroIdx <= anchorLine + 2)) {
                    return hero;
                }
            }
        }
        return extractAmount(transactionAmounts(lines, false), isOcr, false, false, anchorLine);
    }

    private static String normalizeOne(String raw) {
        if (raw == null) return "";
        return Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .replace('\u00A0', ' ')
                .replace('，', ',')
                .replace('．', '.')
                .replace('。', '.')
                .trim();
    }

    static List<String> normalizeLines(List<String> raw, boolean isOcr) {
        List<String> out = new ArrayList<String>();
        for (String line : raw) {
            String s = normalizeOne(line);
            if (isOcr) {
                s = fixOcrAmountArtifacts(s);
            }
            if (!s.isEmpty() && s.length() <= 240) {
                out.add(s);
            }
        }
        return out;
    }

    private static String fixOcrAmountArtifacts(String s) {
        if (s == null || s.isEmpty()) return "";
        String fixed = OCR_DECIMAL_SPACES.matcher(s).replaceAll("$1$2$3");
        // Fix OCR digit lookalikes (O/o->0, I/l->1, S->5) strictly inside ¥-prefixed amount tokens
        Matcher lm = OCR_LOOKALIKE_NUM.matcher(fixed);
        StringBuffer sb = new StringBuffer();
        while (lm.find()) {
            String sym = lm.group(1);
            String num = lm.group(2)
                    .replace('O', '0').replace('o', '0')
                    .replace('I', '1').replace('l', '1')
                    .replace('S', '5');
            lm.appendReplacement(sb, Matcher.quoteReplacement(sym + num));
        }
        lm.appendTail(sb);
        fixed = sb.toString();
        // Fix OCR mistaking decimal '.' for ',' when exactly 2 trailing digits (e.g. ¥18,50 -> ¥18.50)
        if (fixed.contains("¥") || fixed.contains("￥") || fixed.matches("^[+−－\\-]?\\d{1,6},\\d{2}$")) {
            if (!fixed.matches(".*\\d,\\d{3}.*")) {
                fixed = OCR_COMMA_DECIMAL.matcher(fixed).replaceAll("$1.$2");
            }
        }
        return fixed;
    }

    /**
     * Extracts explicit transaction timestamp from bill/receipt lines (e.g. "支付时间 2026年12月20日 14:32:18").
     * Falls back to capture timestamp if no valid in-range timestamp is present.
     */
    public static long extractTransactionTimeMs(List<String> lines, long fallbackMs) {
        return extractTransactionTimeMs(lines, fallbackMs, false);
    }

    private static long extractTransactionTimeMs(List<String> lines, long fallbackMs, boolean requireBillTime) {
        if (lines == null || lines.isEmpty()) return fallbackMs;
        long refMs = fallbackMs > 0 ? fallbackMs : System.currentTimeMillis();
        long minValid = refMs - 5L * 366L * 24L * 60L * 60L * 1000L;
        long maxValid = refMs + 15L * 60L * 1000L;

        boolean refund = REFUND_FIELD.matcher(joinLines(lines)).find();
        long best = -1;
        int priority = -1;
        for (int i = 0; i < lines.size(); i++) {
            Matcher lm = TIME_LABEL_PREFIX.matcher(lines.get(i));
            if (!lm.find()) continue;
            String label = lm.group();
            if (requireBillTime && (label.startsWith("创建时间") || label.startsWith("下单时间"))) continue;
            int rank = label.startsWith("退款时间") ? (refund ? 4 : 0)
                    : label.startsWith("创建时间") || label.startsWith("下单时间") ? 0
                    : label.startsWith("交易时间") ? 1 : 2;
            long ts = parseDateTimeCandidate(lm.group(1), refMs, minValid, maxValid);
            if (ts <= 0 && lm.group(1).trim().isEmpty() && i + 1 < lines.size())
                ts = parseDateTimeCandidate(lines.get(i + 1), refMs, minValid, maxValid);
            if (ts > 0 && rank > priority) { priority = rank; best = ts; }
        }
        if (best > 0) return best;
        if (requireBillTime) return -1L;

        // Pass 2: unlabeled full date-time (YYYY-MM-DD HH:mm[:ss] or YYYY年MM月DD日 HH:mm)
        for (String line : lines) {
            long ts = parseFullDateTimeOnly(line, minValid, maxValid);
            if (ts > 0) return ts;
        }
        return fallbackMs;
    }

    private static final Pattern JOINED_DATE_TIME = Pattern.compile(
            "^(20\\d{2}-\\d{2}-\\d{2})(\\d{2}:\\d{2}:\\d{2})$");

    private static long parseDateTimeCandidate(String text, long refMs, long minValid, long maxValid) {
        if (text == null || text.isEmpty()) return -1L;
        // Only restore an omitted separator in an explicitly labelled, fixed-width field.
        text = JOINED_DATE_TIME.matcher(text.trim()).replaceFirst("$1 $2");
        long full = parseFullDateTimeOnly(text, minValid, maxValid);
        if (full > 0) return full;
        Matcher sm = SHORT_DATE_TIME.matcher(text);
        if (sm.find()) {
            Calendar refCal = Calendar.getInstance();
            refCal.setTimeInMillis(refMs);
            int year = refCal.get(Calendar.YEAR);
            int month = Integer.parseInt(sm.group(1));
            int day = Integer.parseInt(sm.group(2));
            int hour = Integer.parseInt(sm.group(3));
            int minute = Integer.parseInt(sm.group(4));
            int sec = sm.group(5) != null ? Integer.parseInt(sm.group(5)) : 0;
            long ts = buildValidMillis(year, month, day, hour, minute, sec);
            if (ts > maxValid) {
                ts = buildValidMillis(year - 1, month, day, hour, minute, sec);
            }
            if (ts >= minValid && ts <= maxValid) return ts;
        }
        return -1L;
    }

    private static long parseFullDateTimeOnly(String text, long minValid, long maxValid) {
        if (text == null || text.isEmpty()) return -1L;
        Matcher fm = FULL_DATE_TIME.matcher(text);
        if (fm.find()) {
            int year = Integer.parseInt(fm.group(1));
            int month = Integer.parseInt(fm.group(2));
            int day = Integer.parseInt(fm.group(3));
            int hour = Integer.parseInt(fm.group(4));
            int minute = Integer.parseInt(fm.group(5));
            int sec = fm.group(6) != null ? Integer.parseInt(fm.group(6)) : 0;
            long ts = buildValidMillis(year, month, day, hour, minute, sec);
            if (ts >= minValid && ts <= maxValid) return ts;
        }
        return -1L;
    }

    private static long buildValidMillis(int year, int month, int day, int hour, int minute, int sec) {
        if (month < 1 || month > 12 || day < 1 || day > 31
                || hour < 0 || hour > 23 || minute < 0 || minute > 59 || sec < 0 || sec > 59) {
            return -1L;
        }
        try {
            Calendar cal = Calendar.getInstance();
            cal.setLenient(false);
            cal.set(Calendar.YEAR, year);
            cal.set(Calendar.MONTH, month - 1);
            cal.set(Calendar.DAY_OF_MONTH, day);
            cal.set(Calendar.HOUR_OF_DAY, hour);
            cal.set(Calendar.MINUTE, minute);
            cal.set(Calendar.SECOND, sec);
            cal.set(Calendar.MILLISECOND, 0);
            return cal.getTimeInMillis();
        } catch (IllegalArgumentException e) {
            return -1L;
        }
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private static int findAnchorLine(List<String> lines, boolean isBillDetail) {
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (containsAny(l, "支付成功", "付款成功", "交易成功", "消费成功", "扣款成功",
                    "收款成功", "转账成功", "退款成功", "退款到账", "已全额退款", "已退款",
                    "还款成功", "转入成功", "已支付", "已付款", "已收款", "已存入零钱",
                    "已存入对方零钱", "等待对方领取", "对方已领取", "发出的红包", "红包已发出",
                    "1个红包共", "个红包共", "微信红包",
                    "微信支付凭证", "账单详情", "交易详情", "当前状态")) {
                return i;
            }
        }
        return isBillDetail ? 0 : -1;
    }

    private static final class AmountHit {
        final long amountFen;
        final char explicitSign;
        final boolean highConfidence;

        AmountHit(long amountFen, char explicitSign, boolean highConfidence) {
            this.amountFen = amountFen;
            this.explicitSign = explicitSign;
            this.highConfidence = highConfidence;
        }
    }

    private static AmountHit extractAmount(List<String> lines, boolean isOcr, boolean isBillDetail,
                                           boolean isNotif, int anchorLine) {
        AmountHit best = null;
        int bestScore = -1;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            boolean isNoiseLine = AMOUNT_NOISE_LINE.matcher(line).find()
                    && !line.contains("实付") && !line.contains("交易金额")
                    && !line.contains("支付金额") && !line.contains("付款金额");
            if (isNoiseLine || STATUS_BAR.matcher(line).matches()) continue;
            Matcher currencies = CURRENCY_AMOUNT.matcher(line);
            if (currencies.find() && currencies.find()) return null;

            if (DATE_LIKE.matcher(line).find() && !line.contains("¥") && !line.contains("￥") && !line.contains("元")) {
                continue;
            }

            // Proximity check for OCR (prevents matching unrelated amounts far from payment anchor!)
            int dist = anchorLine >= 0 ? Math.abs(i - anchorLine) : 99;
            if (isOcr && !isBillDetail && anchorLine >= 0 && dist > 4) {
                continue;
            }
            int proxBonus = (dist <= 3) ? 20 : 0;

            // 1. Currency symbol prefixed (¥ / ￥ / CNY / RMB / 人民币)
            Matcher m = CURRENCY_AMOUNT.matcher(line);
            while (m.find()) {
                String token = m.group(2);
                if (!m.group(1).isEmpty() && leadingSign(token) != 0) return null;
                char sign = leadingSign(m.group(1) + token);
                long fen = parseYuanToFen(token);
                if (fen > 0 && fen <= 99_999_999_99L) {
                    int score = 100 + proxBonus;
                    if (line.contains("实付") || line.contains("支付") || line.contains("付款")
                            || line.contains("收款") || line.contains("退款") || line.contains("扣款")) {
                        score += 18;
                    }
                    if (token.indexOf('.') >= 0) score += 10;
                    if (best != null && fen != best.amountFen) return null;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new AmountHit(fen, sign, true);
                    }
                }
            }

            // 2. OCR fuzzy currency glyph (e.g., "Y 18.50" or "羊18.50")
            if (isOcr) {
                Matcher om = OCR_CURRENCY_AMOUNT.matcher(line);
                while (om.find()) {
                    String token = om.group(1);
                    char sign = leadingSign(token);
                    long fen = parseYuanToFen(token);
                    if (fen > 0 && fen <= 99_999_999_99L) {
                        int score = 92 + proxBonus;
                        if (best != null && fen != best.amountFen) return null;
                        if (score > bestScore) {
                            bestScore = score;
                            best = new AmountHit(fen, sign, true);
                        }
                    }
                }
            }

            // 3. "XX.XX 元" (very common in WeChat/Alipay notifications)
            Matcher ym = YUAN_UNIT_AMOUNT.matcher(line);
            while (ym.find()) {
                String token = ym.group(1);
                char sign = leadingSign(token);
                long fen = parseYuanToFen(token);
                if (fen > 0 && fen <= 99_999_999_99L) {
                    int score = 88 + proxBonus;
                    if (isNotif || line.contains("支付") || line.contains("付款") || line.contains("收款")
                            || line.contains("退款") || line.contains("到账") || line.contains("转账")) {
                        score += 18;
                    }
                    if (best != null && fen != best.amountFen) return null;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new AmountHit(fen, sign, true);
                    }
                }
            }

            // 4. Signed amount inside bill detail line (e.g. "瑞幸咖啡 -18.50")
            if (isBillDetail) {
                Matcher im = INLINE_SIGNED_AMOUNT.matcher(line);
                while (im.find()) {
                    char sign = normalizeSign(im.group(1).charAt(0));
                    long fen = parseYuanToFen(im.group(2));
                    if (fen > 0 && fen <= 99_999_999_99L) {
                        int score = 95 + proxBonus;
                        if (best != null && fen != best.amountFen) return null;
                        if (score > bestScore) {
                            bestScore = score;
                            best = new AmountHit(fen, sign, true);
                        }
                    }
                }
            }

            // 5. Standalone prominent decimal line (e.g. "-38.50" or "128.00")
            Matcher sm = STANDALONE_AMOUNT.matcher(line);
            if (sm.matches() && line.contains(".")) {
                String token = sm.group(1);
                char sign = leadingSign(token);
                long fen = parseYuanToFen(token);
                if (fen > 0 && fen <= 99_999_999_99L) {
                    int score = (isBillDetail ? 86 : 70) + proxBonus;
                    if (sign == '-' || sign == '+') score += 12;
                    if (i > 0 && (lines.get(i - 1).equals("¥") || lines.get(i - 1).equals("￥"))) {
                        score += 35;
                    }
                    if (best != null && fen != best.amountFen) return null;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new AmountHit(fen, sign, score >= 85);
                    }
                }
            }
        }
        return best;
    }

    private static char normalizeSign(char c) {
        if (c == '+') return '+';
        if (c == '-' || c == '−' || c == '－') return '-';
        return 0;
    }

    private static char leadingSign(String token) {
        if (token == null || token.isEmpty()) return 0;
        return normalizeSign(token.charAt(0));
    }

    static long parseYuanToFen(String raw) {
        if (raw == null) return -1;
        String s = normalizeOne(raw);
        if (!s.matches(SIGN + "?" + NUMBER)) return -1;
        s = s.replace(",", "");
        if (s.startsWith("+") || s.startsWith("-") || s.startsWith("−") || s.startsWith("－")) {
            s = s.substring(1).trim();
        }
        if (!s.matches("\\d{1,8}(?:\\.\\d{1,2})?")) return -1;
        try {
            return new BigDecimal(s).movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return -1;
        }
    }

    private static String extractTradeNo(String joined) {
        Matcher m = TRADE_NO_PATTERN.matcher(joined);
        if (m.find()) return m.group(1);
        Matcher order = ORDER_NO_PATTERN.matcher(joined);
        return order.find() ? order.group(1) : "";
    }

    private static String extractMerchant(List<String> lines, int anchorIdx, String joined) {
        if (joined.contains("账单详情") && joined.contains("付款方式") && joined.contains("交易成功")) {
            String header = cleanMerchant(BillTrigger.merchantAboveAmount(lines));
            if (!header.isEmpty()) return header;
        }
        // 1. FlowLedger Merchants.kt label pattern ("商户名称：xxx", "收款方：xxx", etc.)
        for (String line : lines) {
            Matcher m = MERCHANT_LABEL.matcher(line);
            if (m.find()) {
                String raw = m.group(1).trim().split("\\s+(?:金额|时间|商品|支付方式|订单号|交易时间|付款方式)[:：]")[0];
                String cand = cleanMerchant(raw);
                if (!cand.isEmpty()) return cand;
            }
        }

        // 2. FlowLedger toShop pattern ("向xxx支付成功", "付款给xxx")
        Matcher ts = MERCHANT_TO_SHOP.matcher(joined);
        while (ts.find()) {
            String cand = cleanMerchant(ts.group(1));
            if (!cand.isEmpty()) return cand;
        }

        // 3. Key on line i, value on line i+1 (common on WeChat/Alipay bill details)
        for (int i = 0; i < lines.size() - 1; i++) {
            String key = lines.get(i).replace(":", "").trim();
            if (key.equals("收款方") || key.equals("商户全称") || key.equals("商户名称")
                    || key.equals("商家名称") || key.equals("付款给") || key.equals("交易对象")
                    || key.equals("交易对方") || key.equals("对方账户") || key.equals("商品")
                    || key.equals("商品说明") || key.equals("收款方全称")) {
                String cand = cleanMerchant(lines.get(i + 1));
                if (!cand.isEmpty()) return cand;
            }
        }

        // 4. Heuristic: concise merchant line (prefer lines right after payment anchor)
        int startIdx = anchorIdx >= 0 ? anchorIdx + 1 : 0;
        for (int pass = 0; pass < 2; pass++) {
            int from = (pass == 0) ? startIdx : 0;
            int to = (pass == 0) ? lines.size() : Math.max(0, startIdx);
            for (int i = from; i < to; i++) {
                String cand = cleanMerchant(lines.get(i));
                if (cand.isEmpty() || cand.length() < 2 || cand.length() > 28) continue;
                if (cand.matches(".*\\d{4}[-/年]\\d{1,2}.*")) continue;
                if (cand.matches("[+\\-−－¥￥\\d.,\\s元]+")) continue;
                if (cand.matches("^[a-z0-9_\\-.\\s]+$")) continue;
                if (cand.contains("单号") || cand.contains("方式") || cand.contains("时间") || cand.contains("状态")) continue;
                if (cand.contains("成功") || cand.contains("凭证") || cand.contains("优惠") || cand.contains("立减")) continue;
                if (cand.equals("4G") || cand.equals("5G") || cand.equals("LTE") || cand.equals("WIFI")) continue;
                return cand;
            }
        }
        return "";
    }

    private static String cleanMerchant(String s) {
        if (s == null) return "";
        String c = normalizeOne(s)
                .replaceAll("^(?:付款给|向|在|收款方全称|收款方|商户全称|商户名称|商家名称|交易对方|商品说明|商品)[:：]?\\s*", "")
                .replaceAll("\\s*(?:付款成功|支付成功|交易成功|消费成功|已完成|已收款|成功支付).*$", "")
                .replaceAll("\\s*(?:[¥￥]|CNY|RMB|人民币)\\s*[\\d,.]+.*$", "")
                .replaceAll("\\s*\\d+(?:\\.\\d{1,2})?\\s*元.*$", "")
                .trim();
        if (c.length() < 2 || c.length() > 40) return "";
        if (CHROME_WORDS.contains(c) || PAYMENT_METHODS_NOISE.contains(c)) return "";
        if (MERCHANT_SENSITIVE.matcher(c).find()) return "";
        if (c.matches("^[\\d.,+\\-−－¥￥\\s/:：]+$")) return "";
        if (DATE_LIKE.matcher(c).find() && c.length() < 22) return "";
        return c;
    }

    private MerchantRule lookupMerchantRule(String merchant, String kind) {
        if (merchant == null || merchant.isEmpty()) return null;
        String key = normalizeMerchantKey(merchant);
        if (key.isEmpty()) return null;
        if (merchantMemory != null) {
            return merchantMemory.lookupRule(key, kind);
        }
        if (categoryMemory != null) {
            String cat = categoryMemory.lookup(key);
            return (cat == null || cat.isEmpty()) ? null : new MerchantRule(cat, "", "");
        }
        return null;
    }

    ParsedRecord imageRow(String pkg, String title, long fen, boolean income, long at, long captured) {
        String type = income ? ParsedRecord.TYPE_INCOME : ParsedRecord.TYPE_EXPENSE;
        boolean packet = title.startsWith("微信红包");
        String merchant = packet ? "微信红包" : title;
        MerchantRule memory = lookupMerchantRule(merchant, type);
        String category = resolveCategory(merchant, title, type, packet ? (income ? "redpacket" : "social") : null, memory);
        String source = ParsedRecord.PKG_WECHAT.equals(pkg) ? "微信" : ParsedRecord.PKG_ALIPAY.equals(pkg) ? "支付宝" : "账单截图";
        return new ParsedRecord("ab-"+UUID.randomUUID(),pkg,source,type,fen,"CNY",merchant,title,category,"","",
                ParsedRecord.CH_IMAGE,"",at,75,ParsedRecord.STATUS_PENDING,rememberedAccount(pkg,memory),false,"",captured,false);
    }

    private String resolveCategory(String merchant, String joined, String type, String forcedCategory, MerchantRule memRule) {
        if (forcedCategory != null && !forcedCategory.isEmpty()) {
            return forcedCategory;
        }
        if (memRule != null && !memRule.category.isEmpty() && (ParsedRecord.isValidCategoryForType(type, memRule.category) || memRule.category.startsWith("cat_"))) {
            return memRule.category;
        }
        String text = ((merchant == null ? "" : merchant) + " " + joined).toLowerCase(Locale.ROOT);
        if (ParsedRecord.TYPE_TRANSFER.equals(type)) {
            if (containsAny(text, "还款", "花呗", "信用卡", "借呗", "微粒贷")) return "repay";
            return "transfer";
        }
        if (ParsedRecord.TYPE_INCOME.equals(type)) {
            if (containsAny(text, "退款", "退回")) return "refund";
            if (containsAny(text, "红包")) return "redpacket";
            if (containsAny(text, "工资", "薪资", "发薪")) return "salary";
            if (containsAny(text, "奖金", "补贴", "津贴")) return "bonus";
            if (containsAny(text, "理财", "收益", "分红", "利息")) return "invest";
            return "side";
        }
        if (containsAny(text, "咖啡", "瑞幸", "luckin", "星巴克", "starbucks", "喜茶", "霸王茶姬", "奶茶", "蜜雪", "茶百道", "奈雪", "库迪")) return "drink";
        if (containsAny(text, "美团", "饿了么", "餐饮", "饭店", "面馆", "小吃", "麦当劳", "肯德基", "kfc", "汉堡", "火锅", "海底捞", "食堂", "早餐", "午餐", "晚餐", "烘焙", "面包", "饺子", "烧烤", "煎饼", "沙县", "餐厅", "外卖", "烤肉", "拉面")) return "food";
        if (containsAny(text, "地铁", "公交", "滴滴", "打车", "出租", "高德打车", "哈啰", "青桔", "美团单车", "铁路", "12306", "高铁", "火车", "加油", "中石化", "中石油", "停车", "高速", "etc", "顺风车")) return "transport";
        if (containsAny(text, "移动", "联通", "电信", "广电", "话费", "流量", "宽带")) return "telecom";
        if (containsAny(text, "超市", "便利店", "罗森", "全家", "7-eleven", "711", "永辉", "盒马", "山姆", "大润发", "菜市场", "生活", "日用", "水电", "物业", "快递", "丰巢", "菜鸟")) return "daily";
        if (containsAny(text, "淘宝", "天猫", "京东", "拼多多", "唯品会", "得物", "服饰", "鞋", "商城", "百货", "旗舰店")) return "shopping";
        if (containsAny(text, "苹果", "apple", "icloud", "chatgpt", "openai", "claude", "github", "steam", "腾讯云", "阿里云", "数码", "电脑", "手机")) return "digital";
        if (containsAny(text, "房租", "租金", "燃气", "电费", "水费", "供暖", "自如", "链家")) return "housing";
        if (containsAny(text, "医院", "药店", "诊所", "药房", "挂号", "体检", "牙科", "医疗")) return "health";
        if (containsAny(text, "电影", "猫眼", "淘票票", "bilibili", "爱奇艺", "腾讯视频", "优酷", "网易云", "qq音乐", "spotify", "ktv", "游戏", "门票")) return "fun";
        if (containsAny(text, "书店", "得到", "课程", "学费", "培训", "教育", "考试")) return "learning";
        if (containsAny(text, "健身", "keep", "游泳", "球馆", "运动")) return "sport";
        if (containsAny(text, "红包", "转账", "礼金", "请客", "聚餐")) return "social";
        if (containsAny(text, "携程", "去哪儿", "飞猪", "酒店", "民宿", "机票", "航空", "景区")) return "travel";
        return "daily";
    }

    private static String buildTitle(String merchant, String type, String category, String joined,
                                     boolean isRefund, boolean isRepay, boolean isNeutralTransfer) {
        if (!merchant.isEmpty()) return merchant;
        if (isRefund) return "退款";
        if (isRepay) return "还款";
        if (isNeutralTransfer) {
            if (joined.contains("提现")) return "提现";
            if (joined.contains("充值")) return "充值";
            return "内部转账";
        }
        if (joined.contains("红包")) return "红包";
        if (joined.contains("转账")) return "转账";
        return ParsedRecord.categoryLabel(category);
    }

    private static String buildDefaultNote(String channel, boolean isRepay, boolean isNeutralTransfer,
                                           boolean isRefund, String tradeNo) {
        StringBuilder sb = new StringBuilder();
        sb.append("自动记账(").append(ParsedRecord.channelLabel(channel)).append(")");
        if (isRepay) sb.append("·还款");
        else if (isNeutralTransfer) sb.append("·中性转账");
        else if (isRefund) sb.append("·退款");
        if (!tradeNo.isEmpty()) sb.append(" 单号:").append(tradeNo);
        return sb.toString();
    }

    private static boolean verifiedPayment(CaptureEvent event, List<String> lines, String tradeNo, long occurred) {
        if (!ParsedRecord.CH_ACCESSIBILITY.equals(event.channel)
                || !CapturePolicy.allowedScene(event.packageName, event.className)
                || !event.className.matches(".*(?:WalletPayUI|WalletOrderInfoUI|PaySuccessActivity|PayResultActivity)$")
                || tradeNo.isEmpty() || !lines.contains("支付成功")) return false;
        String joined = joinLines(lines);
        if (containsAny(joined, "账单详情", "交易详情", "红包", "退款", "还款", "转账", "优惠", "原价")) return false;
        if (!joined.replaceAll("[\\s:：]", "").contains("交易单号" + tradeNo)) return false;
        Matcher time = Pattern.compile("支付时间\\s*[:：]?\\s*([^\\n]+)").matcher(joined);
        if (!time.find() || parseFullDateTimeOnly(time.group(1), event.timestampMs - 120_000L,
                event.timestampMs + 5_000L) != occurred) return false;
        Matcher amount = CURRENCY_AMOUNT.matcher(joined);
        return amount.find() && !amount.find();
    }

    private static int computeConfidence(boolean isOcr, boolean isBillDetail, boolean highAmount,
                                         boolean hasMerchant, boolean hasTradeNo) {
        int score = isOcr ? 65 : 75;
        if (isBillDetail) score += 10;
        if (highAmount) score += 10;
        if (hasMerchant) score += 5;
        if (hasTradeNo) score += 5;
        return Math.min(99, score);
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}

