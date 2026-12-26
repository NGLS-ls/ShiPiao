import app.shipiao.autobk.CaptureEvent;
import app.shipiao.autobk.LedgerCodec;
import app.shipiao.autobk.DedupCache;
import app.shipiao.autobk.MiniJson;
import app.shipiao.autobk.ParsedRecord;
import app.shipiao.autobk.RuleEngine;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-JVM verification suite for RuleEngine, DedupCache, MiniJson, and LedgerCodec.
 */
public final class AutobkUnitTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        Set<String> wl = new HashSet<String>(Arrays.asList(
                ParsedRecord.PKG_WECHAT, ParsedRecord.PKG_ALIPAY));
        RuleEngine engine = new RuleEngine(new RuleEngine.CategoryMemory() {
            @Override
            public String lookup(String merchantKey) {
                if ("测试记忆商户".equals(merchantKey)) return "learning";
                return null;
            }
        });

        long t0 = 1766540000000L;

        // 1. WeChat pay success (expense)
        ParsedRecord r1 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("支付成功", "瑞幸咖啡", "¥18.50", "完成", "交易单号：420000248820261224001"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx pay success", r1);
        assertEq("wx type", ParsedRecord.TYPE_EXPENSE, r1.type);
        assertEq("wx fen", 1850L, r1.amountFen);
        assertEq("wx cat", "drink", r1.category);
        assertEq("wx merchant", "瑞幸咖啡", r1.merchant);
        assertEq("wx tradeNo", "420000248820261224001", r1.tradeNo);

        // 1b. WeChat with ActionBar app title above anchor must still extract merchant
        ParsedRecord r1b = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("mock-wechat", "支付成功", "瑞幸咖啡", "¥18.50", "交易单号：420000248820261224002", "完成"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx bar title ignored", r1b);
        assertEq("wx merchant after anchor", "瑞幸咖啡", r1b.merchant);

        // 2. WeChat thousands comma amount
        ParsedRecord r2 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("支付成功", "京东商城", "¥1,234.56", "支付方式", "招商银行储蓄卡"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx thousands", r2);
        assertEq("wx thousands fen", 123456L, r2.amountFen);
        assertEq("wx thousands cat", "shopping", r2.category);

        // 3. WeChat receipt (income)
        ParsedRecord r3 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "ReceiptUI",
                Arrays.asList("收款成功", "已存入零钱", "¥88.00", "张三"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx receipt", r3);
        assertEq("wx receipt type", ParsedRecord.TYPE_INCOME, r3.type);
        assertEq("wx receipt fen", 8800L, r3.amountFen);

        // 4. WeChat red packet in
        ParsedRecord r4 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LuckyMoneyUI",
                Arrays.asList("已存入零钱", "微信红包", "18.80"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx redpacket in", r4);
        assertEq("wx rp type", ParsedRecord.TYPE_INCOME, r4.type);
        assertEq("wx rp cat", "redpacket", r4.category);

        // 5. WeChat refund
        ParsedRecord r5 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "BillDetailUI",
                Arrays.asList("账单详情", "当前状态", "已退款", "美团外卖", "+32.40", "商户单号: RF202612240001"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx refund", r5);
        assertEq("wx refund type", ParsedRecord.TYPE_INCOME, r5.type);
        assertEq("wx refund cat", "refund", r5.category);
        assertEq("wx refund fen", 3240L, r5.amountFen);

        // 6. WeChat neutral credit card repay
        ParsedRecord r6 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "PayUI",
                Arrays.asList("信用卡还款", "还款成功", "¥2,000.00"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx repay", r6);
        assertEq("wx repay type", ParsedRecord.TYPE_TRANSFER, r6.type);
        assertEq("wx repay cat", "repay", r6.category);

        // 7. WeChat neutral Lingqiantong transfer
        ParsedRecord r7 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "PayUI",
                Arrays.asList("零钱通转入", "转入成功", "¥500.00"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("wx transfer", r7);
        assertEq("wx transfer type", ParsedRecord.TYPE_TRANSFER, r7.type);
        assertEq("wx transfer cat", "transfer", r7.category);

        // 8. Alipay payment success
        ParsedRecord r8 = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "PaySuccessActivity",
                Arrays.asList("支付成功", "付款给 麦当劳", "¥37.10", "优惠¥3.00", "订单号：2026122422001400123"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("ali pay", r8);
        assertEq("ali type", ParsedRecord.TYPE_EXPENSE, r8.type);
        assertEq("ali fen", 3710L, r8.amountFen);
        assertEq("ali cat", "food", r8.category);
        assertEq("ali merchant", "麦当劳", r8.merchant);

        // 9. Alipay Huabei repayment (neutral transfer)
        ParsedRecord r9 = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "RepayActivity",
                Arrays.asList("花呗还款", "还款成功", "¥820.00"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("ali huabei", r9);
        assertEq("ali huabei type", ParsedRecord.TYPE_TRANSFER, r9.type);
        assertEq("ali huabei cat", "repay", r9.category);

        // 10. Alipay Yu'ebao transfer
        ParsedRecord r10 = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "FundActivity",
                Arrays.asList("余额宝转入", "转入成功", "¥1,000.00"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("ali yeb", r10);
        assertEq("ali yeb type", ParsedRecord.TYPE_TRANSFER, r10.type);
        assertEq("ali yeb cat", "transfer", r10.category);

        // 11. Alipay notification channel
        ParsedRecord r11 = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "notification",
                Arrays.asList("支付宝通知", "你已成功支付15.00元给上海地铁"),
                ParsedRecord.CH_NOTIFICATION, t0), wl);
        assertNotNull("ali notif", r11);
        assertEq("ali notif fen", 1500L, r11.amountFen);
        assertEq("ali notif cat", "transport", r11.category);

        // 12. OCR glitch tolerance ("Y 23 . 50")
        ParsedRecord r12 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "ocr",
                Arrays.asList("支付成功", "瑞幸咖啡", "Y 23 . 50", "交易单号: 420000999920261224"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("ocr glitch", r12);
        assertEq("ocr glitch fen", 2350L, r12.amountFen);
        assertEq("ocr glitch cat", "drink", r12.category);

        // 13. Category memory override
        ParsedRecord r13 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("支付成功", "测试记忆商户", "¥99.00"),
                ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("cat memory", r13);
        assertEq("cat memory override", "learning", r13.category);

        // 14. Negative rejections (ZERO false positives!)
        assertNull("non-whitelist rejected", engine.parse(new CaptureEvent("com.example.other", "Pay",
                Arrays.asList("支付成功", "¥10.00"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("disabled whitelist rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "Pay",
                Arrays.asList("支付成功", "¥10.00"), ParsedRecord.CH_ACCESSIBILITY, t0), Collections.<String>emptySet()));
        assertNull("chat message rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "ChatUI",
                Arrays.asList("张三", "昨晚吃饭花了128.50元", "下次AA"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("promo noise rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "Promo",
                Arrays.asList("领取优惠", "最高立减88.00元", "立即领取"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("failed pay rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("支付失败", "余额不足", "¥50.00"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("password dialog rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("输入支付密码", "¥50.00", "立即付款"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("closed trade rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "Bill",
                Arrays.asList("交易关闭", "¥120.00"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("balance only rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "Wallet",
                Arrays.asList("支付宝余额", "可用额度 ¥20,000.00"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));

        // 15. DedupCache tests
        DedupCache dedup = new DedupCache();
        assertTrue("first not dup", !dedup.isDuplicateAndRecord(r1, 10_000L));
        assertTrue("same tradeNo dup", dedup.isDuplicateAndRecord(r1, 10_000L));
        ParsedRecord r1Later = new ParsedRecord("ab-2", r1.sourcePkg, r1.sourceName, r1.type, r1.amountFen,
                r1.currency, r1.merchant, r1.title, r1.category, r1.note, "", r1.channel, "", t0 + 2_000L, 90, "pending");
        assertTrue("same amount within 3s dup", dedup.isDuplicateAndRecord(r1Later, 10_000L));
        ParsedRecord r1MuchLater = new ParsedRecord("ab-3", r1.sourcePkg, r1.sourceName, r1.type, r1.amountFen,
                r1.currency, r1.merchant, r1.title, r1.category, r1.note, "", r1.channel, "", t0 + 15_000L, 90, "pending");
        assertTrue("after window allowed", !dedup.isDuplicateAndRecord(r1MuchLater, 10_000L));

        // 16. MiniJson round-trip
        String sampleJson = "{\"a\":1,\"b\":2.5,\"c\":\"你好\\n世界\",\"d\":[true,false,null]}";
        Map<String, Object> parsed = MiniJson.parseObject(sampleJson);
        assertEq("minijson int", 1L, ((Number) parsed.get("a")).longValue());
        assertEq("minijson str", "你好\n世界", parsed.get("c"));
        assertEq("minijson roundtrip", sampleJson, MiniJson.stringify(parsed));

        // 17. FlowLedger + real vivo V1981A incident regressions
        assertNull("discord ocr noise rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "UIPageFragmentActivity",
                Arrays.asList("Discord", "京东快递员", "SHEERID极速学生认证", "退款", "¥20.10"),
                ParsedRecord.CH_OCR, t0), wl));
        assertNull("wechat service feed rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "BrandServiceTimelineUI",
                Arrays.asList("微信", "服务号", "公众号", "微信支付", "腾讯游戏安全中心", "退款 ¥2.60"),
                ParsedRecord.CH_OCR, t0), wl));
        assertNull("self toast ocr rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LauncherUI",
                Arrays.asList("微信", "已记账: ¥2.60 退款", "服务号"),
                ParsedRecord.CH_OCR, t0), wl));

        // Strict notification title gate (FlowLedger Ledger.kt)
        ParsedRecord rn1 = engine.parseNotification(ParsedRecord.PKG_WECHAT, "微信支付",
                "已支付¥18.50，收款方：瑞幸咖啡", t0, wl);
        assertNotNull("wx notif valid", rn1);
        assertEq("wx notif fen", 1850L, rn1.amountFen);
        assertEq("wx notif merchant", "瑞幸咖啡", rn1.merchant);
        assertEq("wx notif cat", "drink", rn1.category);

        ParsedRecord rn2 = engine.parseNotification(ParsedRecord.PKG_WECHAT, "微信支付凭证",
                "你已向星巴克支付成功¥35.00", t0, wl);
        assertNotNull("wx voucher valid", rn2);
        assertEq("wx voucher fen", 3500L, rn2.amountFen);
        assertEq("wx voucher merchant", "星巴克", rn2.merchant);

        assertNull("fake chat notif rejected", engine.parseNotification(ParsedRecord.PKG_WECHAT, "张三",
                "微信支付 支付成功 ¥18.50", t0, wl));

        // FlowLedger Payment.java action & ignore patterns
        ParsedRecord rf1 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("消费成功￥12.50", "商户名称：沙县小吃"), ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("flowledger action 1", rf1);
        assertEq("flowledger action 1 fen", 1250L, rf1.amountFen);
        assertEq("flowledger action 1 merchant", "沙县小吃", rf1.merchant);

        ParsedRecord rf2 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("成功扣款人民币55.10元", "交易对方：中国移动"), ParsedRecord.CH_ACCESSIBILITY, t0), wl);
        assertNotNull("flowledger action 2", rf2);
        assertEq("flowledger action 2 fen", 5510L, rf2.amountFen);
        assertEq("flowledger action 2 cat", "telecom", rf2.category);

        assertNull("otp rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("验证码 支付成功 32元"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("pay request rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("支付请求 支付成功16元"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("pending deduct rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("待扣款 支付成功16元"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));
        assertNull("balance mixed rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                Arrays.asList("已付款20元 可用额度300元"), ParsedRecord.CH_ACCESSIBILITY, t0), wl));

        // Baseline-grouped OCR bill detail (FlowLedger ScreenshotImport.kt)
        ParsedRecord rb1 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "UIPageFragmentActivity",
                Arrays.asList("账单详情", "霸王茶姬", "-18.50", "当前状态 支付成功", "交易单号: 4200008877665544"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("ocr bill detail", rb1);
        assertEq("ocr bill fen", 1850L, rb1.amountFen);
        assertEq("ocr bill merchant", "霸王茶姬", rb1.merchant);
        assertEq("ocr bill cat", "drink", rb1.category);

        ParsedRecord rb2 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "UIPageFragmentActivity",
                Arrays.asList("付款金额 ¥29.90", "当前状态 支付成功", "商户全称：麦当劳", "交易单号: 4200001234567890"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("ocr joined column", rb2);
        assertEq("ocr joined fen", 2990L, rb2.amountFen);
        assertEq("ocr joined merchant", "麦当劳", rb2.merchant);
        assertEq("ocr joined cat", "food", rb2.category);

        // 17b. WeChat red-packet detail OCR (LuckyMoneyNewDetailUI)
        ParsedRecord rpo1 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LuckyMoneyNewDetailUI",
                Arrays.asList("微信红包", "恭喜发财，大吉大利", "1个红包共0.01元", "对方已领取", "已存入对方零钱"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("wx sent redpacket claimed", rpo1);
        assertEq("wx sent rp type", ParsedRecord.TYPE_EXPENSE, rpo1.type);
        assertEq("wx sent rp fen", 1L, rpo1.amountFen);
        assertEq("wx sent rp cat", "social", rpo1.category);

        ParsedRecord rpo2 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LuckyMoneyNewDetailUI",
                Arrays.asList("发出的红包", "恭喜发财，大吉大利", "1个红包共8.88元", "等待对方领取"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("wx sent redpacket waiting", rpo2);
        assertEq("wx sent rp2 type", ParsedRecord.TYPE_EXPENSE, rpo2.type);
        assertEq("wx sent rp2 fen", 888L, rpo2.amountFen);
        assertEq("wx sent rp2 cat", "social", rpo2.category);

        ParsedRecord rpi1 = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LuckyMoneyNewDetailUI",
                Arrays.asList("微信红包", "恭喜发财，大吉大利", "¥18.80", "已存入零钱"),
                ParsedRecord.CH_OCR, t0), wl);
        assertNotNull("wx received redpacket", rpi1);
        assertEq("wx recv rp type", ParsedRecord.TYPE_INCOME, rpi1.type);
        assertEq("wx recv rp fen", 1880L, rpi1.amountFen);
        assertEq("wx recv rp cat", "redpacket", rpi1.category);

        assertNull("wx redpacket draft rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "LuckyMoneyNewPrepareUI",
                Arrays.asList("发红包", "总金额", "¥0.01", "塞钱进红包"),
                ParsedRecord.CH_OCR, t0), wl));

        assertNull("wx bare redpacket chat rejected", engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "ChattingUI",
                Arrays.asList("微信红包", "恭喜发财", "¥10.00"),
                ParsedRecord.CH_OCR, t0), wl));

        // 18. LedgerCodec against REAL exported shipiao_sample.json
        if (args.length >= 1) {
            File sample = new File(args[0]);
            if (sample.exists()) {
                File tmpDir = Files.createTempDirectory("autobk-ledger-test").toFile();
                File copy = new File(tmpDir, "shipiao.json");
                LedgerCodec.writeUtf8Atomic(copy, LedgerCodec.readUtf8(sample));

                Map<String, Object> before = MiniJson.parseObject(LedgerCodec.readUtf8(copy));
                int beforeCount = ((List<?>) before.get("txns")).size();
                double beforeWeChatBal = findBalance(before, "m-wechat");

                LedgerCodec.AppendResult ar1 = LedgerCodec.appendRecordToFile(copy, r1, true);
                assertTrue("ledger append ok", ar1.success && !ar1.duplicate);
                assertEq("ledger account matched wechat", "m-wechat", ar1.accountId);

                LedgerCodec.AppendResult arDup = LedgerCodec.appendRecordToFile(copy, r1, true);
                assertTrue("ledger duplicate skipped", arDup.success && arDup.duplicate);

                LedgerCodec.AppendResult arAli = LedgerCodec.appendRecordToFile(copy, r8, true);
                assertTrue("ledger append alipay ok", arAli.success && !arAli.duplicate);
                assertEq("ledger account matched alipay", "m-alipay", arAli.accountId);

                Map<String, Object> after = MiniJson.parseObject(LedgerCodec.readUtf8(copy));
                assertNull("schema still valid", LedgerCodec.validateSchema(after));
                int afterCount = ((List<?>) after.get("txns")).size();
                assertEq("ledger txn count +2", beforeCount + 2, afterCount);
                double afterWeChatBal = findBalance(after, "m-wechat");
                assertTrue("wechat balance decremented", Math.abs((beforeWeChatBal - 18.50) - afterWeChatBal) < 0.001);
                File bak = new File(tmpDir, "shipiao.json.autobk.bak");
                assertTrue("backup created", bak.exists() && bak.length() > 1000);
            }
        }

        // 19. Cleared demo ledger (methods=[]) auto-creates wallet account & always populates accountId
        {
            File tmpEmpty = Files.createTempDirectory("autobk-empty-test").toFile();
            File emptyLedger = new File(tmpEmpty, "shipiao.json");
            String clearedJson = "{\"version\":3,\"isDemo\":false,\"since\":\"2026-12-25T00:00:00.000\","
                    + "\"subs\":[],\"methods\":[],\"debts\":[],\"txns\":[],"
                    + "\"fx\":{\"base\":\"CNY\",\"toBase\":{\"CNY\":1.0},\"updatedAt\":\"2026-12-01T00:00:00.000\",\"source\":\"内置\"},"
                    + "\"settings\":{\"network\":false,\"fxAuto\":false,\"haptics\":true,\"defaultRemind\":1,\"budget\":0.0,\"autoRecord\":true,\"aiOn\":true,\"aiModel\":\"gemini-flash-latest\",\"aiBase\":\"\"},"
                    + "\"manualPaid\":[],\"autoSkip\":[]}";
            LedgerCodec.writeUtf8Atomic(emptyLedger, clearedJson);

            ParsedRecord wxEmpty = new ParsedRecord("wx-cleared-1", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 1L, "CNY", "微信红包", "红包支出", "social", "自动记账", "",
                    ParsedRecord.CH_OCR, "红包", t0, 80, ParsedRecord.STATUS_PENDING);
            LedgerCodec.AppendResult er1 = LedgerCodec.appendRecordToFile(emptyLedger, wxEmpty, true);
            assertTrue("empty ledger wechat append ok", er1.success && !er1.duplicate);
            assertEq("empty ledger created m-wechat", "m-wechat", er1.accountId);

            ParsedRecord aliEmpty = new ParsedRecord("ali-cleared-1", ParsedRecord.PKG_ALIPAY, "支付宝",
                    ParsedRecord.TYPE_EXPENSE, 1250L, "CNY", "麦当劳", "麦当劳", "food", "自动记账", "",
                    ParsedRecord.CH_ACCESSIBILITY, "付款成功", t0 + 1000, 90, ParsedRecord.STATUS_PENDING);
            LedgerCodec.AppendResult er2 = LedgerCodec.appendRecordToFile(emptyLedger, aliEmpty, true);
            assertTrue("empty ledger alipay append ok", er2.success && !er2.duplicate);
            assertEq("empty ledger created m-alipay", "m-alipay", er2.accountId);

            Map<String, Object> parsedEmpty = MiniJson.parseObject(LedgerCodec.readUtf8(emptyLedger));
            @SuppressWarnings("unchecked")
            List<Object> eMethods = (List<Object>) parsedEmpty.get("methods");
            @SuppressWarnings("unchecked")
            List<Object> eTxns = (List<Object>) parsedEmpty.get("txns");
            assertEq("empty ledger now has 2 methods", 2, eMethods.size());
            assertEq("empty ledger now has 2 txns", 2, eTxns.size());
            assertTrue("empty ledger wechat balance -0.01", Math.abs(findBalance(parsedEmpty, "m-wechat") - (-0.01)) < 0.001);
            assertTrue("empty ledger alipay balance -12.50", Math.abs(findBalance(parsedEmpty, "m-alipay") - (-12.50)) < 0.001);
            for (Object to : eTxns) {
                @SuppressWarnings("unchecked")
                Map<String, Object> tm = (Map<String, Object>) to;
                assertNull("empty ledger txn schema valid", LedgerCodec.validateTxn(tm));
            }

            // 19b. Repair existing broken ledger (empty methods + ab-* txn missing accountId)
            File brokenLedger = new File(tmpEmpty, "broken.json");
            String brokenJson = "{\"version\":3,\"isDemo\":false,\"since\":\"2026-12-25T00:00:00.000\","
                    + "\"subs\":[],\"methods\":[],\"debts\":[],"
                    + "\"txns\":[{\"id\":\"ab-old-1\",\"type\":\"expense\",\"amount\":0.01,\"currency\":\"CNY\","
                    + "\"category\":\"social\",\"time\":\"2026-12-25T08:40:31.000\",\"title\":\"红包支出\","
                    + "\"note\":\"微信自动记账\",\"createdAt\":\"2026-12-25T08:40:31.000\"}],"
                    + "\"fx\":{\"base\":\"CNY\",\"toBase\":{\"CNY\":1.0},\"updatedAt\":\"2026-12-01T00:00:00.000\",\"source\":\"内置\"},"
                    + "\"settings\":{},\"manualPaid\":[],\"autoSkip\":[]}";
            LedgerCodec.writeUtf8Atomic(brokenLedger, brokenJson);
            LedgerCodec.RepairResult rr = LedgerCodec.repairMissingAccountIds(brokenLedger);
            assertTrue("repair ok", rr.success);
            assertEq("repair count 1", 1, rr.repairedCount);
            assertEq("repair created 1 account", 1, rr.createdAccounts);
            Map<String, Object> repairedDoc = MiniJson.parseObject(LedgerCodec.readUtf8(brokenLedger));
            @SuppressWarnings("unchecked")
            Map<String, Object> fixedTxn = (Map<String, Object>) ((List<Object>) repairedDoc.get("txns")).get(0);
            assertEq("repaired accountId", "m-wechat", fixedTxn.get("accountId"));
            assertNull("repaired txn schema valid", LedgerCodec.validateTxn(fixedTxn));

            // Idempotent second repair run
            LedgerCodec.RepairResult rr2 = LedgerCodec.repairMissingAccountIds(brokenLedger);
            assertTrue("second repair ok", rr2.success);
            assertEq("second repair noop", 0, rr2.repairedCount);
            assertEq("second repair no new accounts", 0, rr2.createdAccounts);

            // 19c. Existing non-WeChat account + occupied m-wechat id with different icon
            File clashLedger = new File(tmpEmpty, "clash.json");
            String clashJson = "{\"version\":3,\"isDemo\":false,\"since\":\"2026-12-25T00:00:00.000\","
                    + "\"subs\":[],\"methods\":[{\"id\":\"m-wechat\",\"name\":\"招商银行\",\"kind\":\"savings\","
                    + "\"currency\":\"CNY\",\"balance\":100.0,\"icon\":\"cmb\",\"color1\":4292359243,\"color2\":4287369766,\"darkText\":false}],"
                    + "\"debts\":[],\"txns\":[],\"fx\":{\"base\":\"CNY\",\"toBase\":{\"CNY\":1.0}},"
                    + "\"settings\":{},\"manualPaid\":[],\"autoSkip\":[]}";
            LedgerCodec.writeUtf8Atomic(clashLedger, clashJson);
            LedgerCodec.AppendResult cr = LedgerCodec.appendRecordToFile(clashLedger, wxEmpty, true);
            assertTrue("clash append ok", cr.success);
            assertEq("clash created collision-free id", "m-wechat-autobk", cr.accountId);
        }

        // 20. Upgraded auto-correction: MerchantRule (category + accountId + titleAlias)
        {
            RuleEngine memEngine = new RuleEngine(new RuleEngine.MerchantMemory() {
                @Override
                public RuleEngine.MerchantRule lookupRule(String merchantKey) {
                    if ("瑞幸咖啡".equals(merchantKey)) {
                        return new RuleEngine.MerchantRule("food", "m-cmb", "工作早餐咖啡");
                    }
                    if ("测试商户".equals(merchantKey)) {
                        // Category "salary" is invalid for expense -> must fall back safely
                        return new RuleEngine.MerchantRule("salary", "m-alipay", "固定别名");
                    }
                    return null;
                }
            });
            ParsedRecord memRec = memEngine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "瑞幸咖啡", "¥15.90"), ParsedRecord.CH_ACCESSIBILITY, t0), wl);
            assertNotNull("merchant rule hit", memRec);
            assertEq("merchant rule category", "food", memRec.category);
            assertEq("merchant rule accountId", "m-cmb", memRec.accountId);
            assertEq("merchant rule titleAlias", "工作早餐咖啡", memRec.title);

            // Round-trip accountId & possibleDuplicate through toMap/fromMap
            ParsedRecord flagged = memRec.withPossibleDuplicate(true);
            ParsedRecord rt = ParsedRecord.fromMap(flagged.toMap());
            assertEq("roundtrip accountId", "m-cmb", rt.accountId);
            assertTrue("roundtrip possibleDuplicate", rt.possibleDuplicate);

            // Invalid category for type falls back without corrupting expense record
            ParsedRecord invalidCatRec = memEngine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "测试商户", "¥9.00"), ParsedRecord.CH_ACCESSIBILITY, t0), wl);
            assertNotNull("invalid cat fallback parsed", invalidCatRec);
            assertTrue("invalid cat not salary", !"salary".equals(invalidCatRec.category));
            assertEq("alias still applied", "固定别名", invalidCatRec.title);
            assertEq("account still applied", "m-alipay", invalidCatRec.accountId);

            // Ledger honors explicit valid accountId & updates its balance
            File tmpMem = Files.createTempDirectory("autobk-acct-override").toFile();
            File memLedger = new File(tmpMem, "shipiao.json");
            String memJson = "{\"version\":3,\"isDemo\":false,\"since\":\"2026-12-25T00:00:00.000\","
                    + "\"subs\":[],\"methods\":["
                    + "{\"id\":\"m-wechat\",\"name\":\"微信\",\"kind\":\"wallet\",\"currency\":\"CNY\",\"balance\":50.0,\"icon\":\"wechat\",\"color1\":4281058155,\"color2\":4278947653,\"darkText\":false},"
                    + "{\"id\":\"m-cmb\",\"name\":\"招商银行\",\"kind\":\"savings\",\"currency\":\"CNY\",\"balance\":200.0,\"icon\":\"cmb\",\"color1\":4292359243,\"color2\":4287369766,\"darkText\":false}"
                    + "],\"debts\":[],\"txns\":[],\"fx\":{\"base\":\"CNY\",\"toBase\":{\"CNY\":1.0}},\"settings\":{},\"manualPaid\":[],\"autoSkip\":[]}";
            LedgerCodec.writeUtf8Atomic(memLedger, memJson);
            LedgerCodec.AppendResult mr = LedgerCodec.appendRecordToFile(memLedger, memRec, true);
            assertTrue("override acct append ok", mr.success && !mr.duplicate);
            assertEq("override acct used m-cmb", "m-cmb", mr.accountId);
            Map<String, Object> memAfter = MiniJson.parseObject(LedgerCodec.readUtf8(memLedger));
            assertTrue("cmb balance decremented", Math.abs(findBalance(memAfter, "m-cmb") - 184.10) < 0.001);
            assertTrue("wechat balance untouched", Math.abs(findBalance(memAfter, "m-wechat") - 50.0) < 0.001);
            assertEq("listAccounts returns 2", 2, LedgerCodec.listAccounts(memLedger).size());
        }

        // 21. DedupCache secondary confirmation mode (dupConfirmEnabled=true vs false)
        {
            DedupCache dc = new DedupCache();
            ParsedRecord rp1 = new ParsedRecord("rp-1", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 1L, "CNY", "微信红包", "红包", "social", "", "",
                    ParsedRecord.CH_OCR, "红包", t0, 80, ParsedRecord.STATUS_PENDING);
            ParsedRecord rpEcho = new ParsedRecord("rp-echo", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 1L, "CNY", "微信红包", "红包", "social", "", "",
                    ParsedRecord.CH_OCR, "红包", t0 + 500, 80, ParsedRecord.STATUS_PENDING);
            ParsedRecord rpAfterSettled = new ParsedRecord("rp-2", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 1L, "CNY", "微信红包", "红包", "social", "", "",
                    ParsedRecord.CH_OCR, "红包", t0 + 1200, 80, ParsedRecord.STATUS_PENDING);
            ParsedRecord rpLater = new ParsedRecord("rp-3", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 1L, "CNY", "微信红包", "红包", "social", "", "",
                    ParsedRecord.CH_OCR, "红包", t0 + 5000, 80, ParsedRecord.STATUS_PENDING);

            assertEq("first accepted", DedupCache.Decision.ACCEPT,
                    dc.evaluateAndRecord(rp1, 10_000L, true, false));
            assertEq("overlay open skips echo", DedupCache.Decision.SKIP_BURST,
                    dc.evaluateAndRecord(rpEcho, 10_000L, true, true));
            assertEq("unsettled burst skipped", DedupCache.Decision.SKIP_BURST,
                    dc.evaluateAndRecord(rpEcho, 10_000L, true, false));

            // User confirms first red packet -> immediate second ¥0.01 red packet MUST ask secondary confirm!
            dc.markSettled(rp1);
            assertEq("second redpacket after settled prompts dup confirm", DedupCache.Decision.POSSIBLE_DUPLICATE,
                    dc.evaluateAndRecord(rpAfterSettled, 10_000L, true, false));

            // Even unsettled after BURST_TTL_MS -> prompts secondary confirm when dupConfirm is ON
            assertEq("repeat after burst prompts dup confirm", DedupCache.Decision.POSSIBLE_DUPLICATE,
                    dc.evaluateAndRecord(rpLater, 10_000L, true, false));

            // Turning dupConfirm OFF restores silent dedup
            assertEq("dupConfirm off skips silently", DedupCache.Decision.SKIP_WINDOW,
                    dc.evaluateAndRecord(rpLater, 10_000L, false, false));

            // Exact same tradeNo is ALWAYS skipped even when dupConfirm is ON
            ParsedRecord tn1 = new ParsedRecord("tn-1", ParsedRecord.PKG_ALIPAY, "支付宝",
                    ParsedRecord.TYPE_EXPENSE, 990L, "CNY", "店A", "店A", "daily", "", "202612250000123456",
                    ParsedRecord.CH_ACCESSIBILITY, "ok", t0, 95, ParsedRecord.STATUS_PENDING);
            ParsedRecord tn2 = new ParsedRecord("tn-2", ParsedRecord.PKG_ALIPAY, "支付宝",
                    ParsedRecord.TYPE_EXPENSE, 990L, "CNY", "店A", "店A", "daily", "", "202612250000123456",
                    ParsedRecord.CH_OCR, "ok", t0 + 5000, 85, ParsedRecord.STATUS_PENDING);
            assertEq("tradeNo first accepted", DedupCache.Decision.ACCEPT,
                    dc.evaluateAndRecord(tn1, 10_000L, true, false));
            dc.markSettled(tn1);
            assertEq("same tradeNo always skipped", DedupCache.Decision.SKIP_TRADE_NO,
                    dc.evaluateAndRecord(tn2, 10_000L, true, false));

            // New tradeNo arriving while overlay is showing (SKIP_BURST) must NOT be permanently banned
            ParsedRecord tn3 = new ParsedRecord("tn-3", ParsedRecord.PKG_ALIPAY, "支付宝",
                    ParsedRecord.TYPE_EXPENSE, 990L, "CNY", "店A", "店A", "daily", "", "202612250000999999",
                    ParsedRecord.CH_ACCESSIBILITY, "ok", t0 + 1000, 95, ParsedRecord.STATUS_PENDING);
            assertEq("new tradeNo during overlay is burst skipped", DedupCache.Decision.SKIP_BURST,
                    dc.evaluateAndRecord(tn3, 10_000L, true, true));
            assertEq("new tradeNo NOT banned after overlay closes", DedupCache.Decision.POSSIBLE_DUPLICATE,
                    dc.evaluateAndRecord(tn3, 10_000L, true, false));
        }

        // 22. Alipay false-positive & misclassification regressions
        {
            assertNull("alipay bill reminder notif rejected", engine.parseNotification(
                    ParsedRecord.PKG_ALIPAY, "花呗", "花呗本月账单2500.00元，请按时还款", t0, wl));
            assertNull("alipay promo redpacket notif rejected", engine.parseNotification(
                    ParsedRecord.PKG_ALIPAY, "支付宝", "您有100.00元支付红包待领取", t0, wl));

            ParsedRecord aliArrival = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "PaySuccessActivity",
                    Arrays.asList("交易成功", "麦当劳", "¥35.00", "款项预计实时到账"),
                    ParsedRecord.CH_ACCESSIBILITY, t0), wl);
            assertNotNull("alipay expense with arrival copy parsed", aliArrival);
            assertEq("alipay expense not misclassified as income", ParsedRecord.TYPE_EXPENSE, aliArrival.type);

            ParsedRecord aliReturnPolicy = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "PaySuccessActivity",
                    Arrays.asList("支付成功", "淘宝商城", "¥68.00", "支持原路退回"),
                    ParsedRecord.CH_ACCESSIBILITY, t0), wl);
            assertNotNull("alipay expense with return policy parsed", aliReturnPolicy);
            assertEq("alipay return policy not misclassified as refund", ParsedRecord.TYPE_EXPENSE, aliReturnPolicy.type);
        }

        // 23. LedgerCodec adjusted flag & missing-FX safety
        {
            File tmpFx = Files.createTempDirectory("autobk-fx-guard").toFile();
            File fxLedger = new File(tmpFx, "fx.json");
            LedgerCodec.writeUtf8Atomic(fxLedger,
                    "{\"version\":3,\"methods\":[{\"id\":\"eur\",\"currency\":\"EUR\",\"balance\":100.0,\"track\":true}],"
                            + "\"txns\":[],\"rates\":{\"CNY\":1.0}}");
            ParsedRecord cnyOnEur = new ParsedRecord("fx-1", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 5000L, "CNY", "咖啡", "咖啡", "drink", "", "",
                    ParsedRecord.CH_ACCESSIBILITY, "ok", t0, 90, ParsedRecord.STATUS_PENDING, "eur", false);
            LedgerCodec.AppendResult fxRes = LedgerCodec.appendRecordToFile(fxLedger, cnyOnEur, true);
            assertTrue("missing FX append succeeds", fxRes.success);
            Map<String, Object> fxDoc = MiniJson.parseObject(LedgerCodec.readUtf8(fxLedger));
            assertTrue("EUR balance untouched without FX rate", Math.abs(findBalance(fxDoc, "eur") - 100.0) < 0.001);
            @SuppressWarnings("unchecked")
            Map<String, Object> savedTxn = (Map<String, Object>) ((List<Object>) fxDoc.get("txns")).get(0);
            assertEq("adjusted stays false when FX missing", Boolean.FALSE, savedTxn.get("adjusted"));
        }

        // 24. OCR / Bill transaction timestamp extraction (Item #7)
        {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(2026, java.util.Calendar.DECEMBER, 20, 14, 32, 18);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            long expectedFull = cal.getTimeInMillis();

            // Capture happens 6 days later (t0 ~ 2026-12-24..26), bill shows 2026-12-20 14:32:18
            long captureMs = expectedFull + 4L * 86400_000L;
            ParsedRecord timedWx = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "UIPageFragmentActivity",
                    Arrays.asList("账单详情", "瑞幸咖啡", "-18.50", "当前状态 支付成功",
                            "支付时间 2026年12月20日 14:32:18", "交易单号 4200008811223344"),
                    ParsedRecord.CH_OCR, captureMs), wl);
            assertNotNull("timed wx bill parsed", timedWx);
            assertEq("timed wx bill timestamp matches receipt", expectedFull, timedWx.timestampMs);

            // Next-line labeled timestamp in Alipay
            java.util.Calendar cal2 = java.util.Calendar.getInstance();
            cal2.set(2026, java.util.Calendar.DECEMBER, 19, 8, 5, 0);
            cal2.set(java.util.Calendar.MILLISECOND, 0);
            long expectedNextLine = cal2.getTimeInMillis();
            ParsedRecord timedAli = engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY, "BillDetailActivity",
                    Arrays.asList("账单详情", "麦当劳", "-32.00", "交易成功", "创建时间", "2026-12-19 08:05"),
                    ParsedRecord.CH_OCR, captureMs), wl);
            assertNotNull("timed alipay next-line parsed", timedAli);
            assertEq("timed alipay next-line timestamp", expectedNextLine, timedAli.timestampMs);

            // Future / impossible date falls back safely to captureMs
            long futureFallback = RuleEngine.extractTransactionTimeMs(
                    Arrays.asList("支付时间 2029-05-01 12:00:00"), captureMs);
            assertEq("future date falls back", captureMs, futureFallback);
            long invalidDateFallback = RuleEngine.extractTransactionTimeMs(
                    Arrays.asList("支付时间 2026-02-31 12:00:00"), captureMs);
            assertEq("invalid date falls back", captureMs, invalidDateFallback);
        }

        // 25. OCR digit accuracy guards (status bar noise, comma-decimal, lookalikes)
        {
            ParsedRecord noisyOcr = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("19:04", "24.0 KB/s 5G 5GA", "支付成功", "瑞幸咖啡", "¥18,50", "完成"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("noisy ocr comma-decimal parsed", noisyOcr);
            assertEq("noisy ocr ignores KB/s and fixes comma-decimal", 1850L, noisyOcr.amountFen);

            ParsedRecord lookalikeOcr = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "星巴克", "¥l2.5O", "完成"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("ocr lookalike parsed", lookalikeOcr);
            assertEq("ocr lookalike l->1 O->0", 1250L, lookalikeOcr.amountFen);

            ParsedRecord thousandOcr = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "苹果商店", "¥1,234.56", "完成"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("ocr thousands intact", thousandOcr);
            assertEq("ocr thousands preserved", 123456L, thousandOcr.amountFen);
        }

        // 26. DedupCache historical timestamp safety (viewing past receipt)
        {
            DedupCache histDedup = new DedupCache();
            long pastMs = t0 - 3L * 86400_000L;
            ParsedRecord hist1 = new ParsedRecord("h-1", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 2500L, "CNY", "瑞幸咖啡", "瑞幸咖啡", "drink", "", "",
                    ParsedRecord.CH_OCR, "ok", pastMs, 85, ParsedRecord.STATUS_PENDING);
            ParsedRecord hist2 = new ParsedRecord("h-2", ParsedRecord.PKG_WECHAT, "微信",
                    ParsedRecord.TYPE_EXPENSE, 2500L, "CNY", "瑞幸咖啡", "瑞幸咖啡", "drink", "", "",
                    ParsedRecord.CH_OCR, "ok", pastMs + 2000L, 85, ParsedRecord.STATUS_PENDING);
            assertEq("historical first accepted", DedupCache.Decision.ACCEPT,
                    histDedup.evaluateAndRecord(hist1, 10_000L, false, false));
            assertEq("historical repeat deduped (window)", DedupCache.Decision.SKIP_WINDOW,
                    histDedup.evaluateAndRecord(hist2, 10_000L, false, false));
            assertEq("historical repeat burst with dupConfirm", DedupCache.Decision.SKIP_BURST,
                    histDedup.evaluateAndRecord(hist2, 10_000L, true, false));
        }

        // 27. Escaped sign character class regression ("123.45", "¥123.45", "-45.67", "A12.34")
        {
            ParsedRecord plainMulti = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "瑞幸咖啡", "123.45", "完成"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("unsigned 123.45 parsed", plainMulti);
            assertEq("unsigned 123.45 not truncated to 23.45", 12345L, plainMulti.amountFen);

            ParsedRecord curMulti = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                    Arrays.asList("支付成功", "瑞幸咖啡", "¥123.45", "完成"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("currency 123.45 parsed", curMulti);
            assertEq("currency 123.45 exact", 12345L, curMulti.amountFen);

            ParsedRecord negAmt = engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT, "UIPageFragmentActivity",
                    Arrays.asList("账单详情", "麦当劳", "-45.67", "当前状态 支付成功"),
                    ParsedRecord.CH_OCR, t0), wl);
            assertNotNull("signed -45.67 parsed", negAmt);
            assertEq("signed -45.67 exact", 4567L, negAmt.amountFen);

            assertNull("prefixed letter A12.34 rejected as bare amount", engine.parse(
                    new CaptureEvent(ParsedRecord.PKG_WECHAT, "WalletPayUI",
                            Arrays.asList("支付成功", "瑞幸咖啡", "A12.34", "完成"),
                            ParsedRecord.CH_OCR, t0), wl));
        }

        System.out.println("RESULT: passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    @SuppressWarnings("unchecked")
    private static double findBalance(Map<String, Object> doc, String id) {
        List<Object> methods = (List<Object>) doc.get("methods");
        for (Object o : methods) {
            Map<String, Object> m = (Map<String, Object>) o;
            if (id.equals(String.valueOf(m.get("id")))) {
                return ((Number) m.get("balance")).doubleValue();
            }
        }
        return Double.NaN;
    }

    private static void assertTrue(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    private static void assertNotNull(String name, Object o) {
        assertTrue(name + " (not null)", o != null);
    }

    private static void assertNull(String name, Object o) {
        assertTrue(name + " (is null, got=" + o + ")", o == null);
    }

    private static void assertEq(String name, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL: " + name + " expected=" + expected + " actual=" + actual);
        }
    }
}

