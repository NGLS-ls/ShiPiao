package app.shipiao.autobk;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import static app.shipiao.autobk.ParsedRecord.*;

public final class BillTriggerTest {
    private static final String WX = "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI";
    private static final String ALI = "com.alipay.mobile.nebulax.xriver.activity.XRiverActivity";
    private static final long NOW = java.time.LocalDateTime.of(2026,12,28,14,0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final String NODES = "云服务|支出0.24元|交易成功|支付时间|2026-12-17 20:12:03|付款方式|花呗|商品说明|示例商品|账单管理|账单分类|账单详情";
    private static final String IMAGE = "账单详情|天猫|漫花**店|-3.01|交易成功|支付时间 2026-12-1417:03:37|付款方式 花呗|交易详情|更多|账单分类 日用百货";
    private static final String DEBIT = "微信红包-发给示例|-1.00|当前状态|支付成功|红包详情|支付时间|2026年12月26日 09:30:43|支付方式|零钱|交易单号|12345678901234567890";
    private static int count;

    private static ParsedRecord parse(String pkg, String scene, String channel, String fields, long time) {
        return new RuleEngine().parse(new CaptureEvent(pkg,scene,Arrays.asList(fields.split("\\|")),channel,time),
                Collections.singleton(pkg));
    }

    private static ParsedRecord ali(String fields) {
        return parse(PKG_ALIPAY, ALI, CH_ACCESSIBILITY, fields, NOW);
    }

    private static void check(boolean test, String name) {
        if (!test) throw new AssertionError(name);
        count++;
    }

    private static WechatBillRoute wallet(boolean detail) {
        WechatBillRoute route = new WechatBillRoute(true);
        route.resume(true, WechatBillRoute.SERVICES, 100);
        route.pause();
        route.resume(true, WechatBillRoute.WALLET, 200);
        route.pause();
        route.resume(true, WX, 300);
        if (detail) {
            route.pause();
            route.resume(true, WX, 400);
        }
        return route;
    }

    private static void checkWalletSessions() {
        WechatBillRoute route = wallet(false);
        check(route.reachedList() && route.candidate(700_000,true)==0, "list remains a list after 10 minutes");
        route.pause();
        route.resume(false, null, 700_010);
        check(route.suspended(700_020) && route.webVisit(700_020)==0, "other app cannot capture");
        check(route.returnCheckDelay(700_020) < route.returnCheckDelay(760_100), "background backoff");
        route.resume(true, WX, 750_000);
        check(route.candidate(750_000,true)==0, "return to list after switching");
        route.pause();
        route.resume(true, WX, 750_100);
        check(route.candidate(750_101,true)==750_100, "next detail after list resume");
        route = wallet(true);
        route.pause();
        route.resume(false, null, 500);
        route.resume(false, null, 600);
        check(!route.inWallet(650,true) && route.candidate(650,true)==0, "pending image invalidated");
        route.resume(true, WX, 300_500);
        check(route.restoredVisit(300_500) && route.candidate(300_501,true)==300_500, "five minute return");
        route.pause();
        route.resume(true, WX, 300_600);
        check(!route.restoredVisit(300_600), "subsequent detail is a fresh visit");
        route.suspend(300_700);
        check(route.candidate(300_701,true)==0 && route.webVisit(300_701)==0, "no capture during lock");
        route.resume(true, WX, 301_000);
        check(route.restoredVisit(301_000) && route.candidate(301_000,true)==301_000, "unlock restores verified route");
        route = wallet(true);
        route.suspend(500);
        route.resume(false,null,500_000);
        check(route.returnCheckDelay(600_499)==1 && route.returnCheckDelay(600_500)==0, "other apps cannot extend timeout");
        route.resume(true, WX, 600_500);
        check(route.candidate(600_501,true)==0 && !route.reachedList(), "expired session cannot restart");
        route = wallet(true);
        route.suspend(500);
        route.resume(true, "com.tencent.mm.ui.LauncherUI", 600);
        route.pause();
        route.resume(true, WX, 700);
        check(route.candidate(701,true)==0, "chat or unrelated page after app switch");
        route = new WechatBillRoute(true);
        route.resume(true, WechatBillRoute.SERVICES, 100);
        route.suspend(200);
        route.resume(true, WX, 300);
        route.pause();
        route.resume(true, WX, 400);
        check(!route.reachedList() && route.candidate(401,true)==0, "incomplete path cannot resume");

        // P1-1: Back to Wallet from bill list/detail must preserve session (step -> 2), not reset.
        route = wallet(true);
        route.pause(410);
        route.resume(true, WechatBillRoute.WALLET, 420);
        check(route.inWallet(430, true) && route.candidate(430, true) == 0, "back to wallet stays in session");
        route.pause(440);
        route.resume(true, WX, 450);
        check(route.reachedList() && route.candidate(455, true) == 0, "re-enter bill list from wallet");
        route.pause(460);
        route.resume(true, WX, 470);
        check(route.candidate(475, true) == 470, "re-enter bill detail after wallet roundtrip");

        // P1-1: Wallet -> Balance (零钱) -> 零钱明细 -> 详情 must stay in wallet session.
        route = new WechatBillRoute(true);
        route.resume(true, WechatBillRoute.SERVICES, 1000);
        route.pause(1010);
        route.resume(true, WechatBillRoute.WALLET, 1020);
        route.pause(1030);
        route.resume(true, WechatBillRoute.BALANCE, 1040);
        route.pause(1050);
        route.resume(true, WX, 1060);
        check(route.reachedList() && route.candidate(1065, true) == 0, "balance list reached");
        route.pause(1070);
        route.resume(true, WX, 1080);
        check(route.candidate(1085, true) == 1080, "balance detail candidate");

        // P1-1: markOnList() prevents list-after-detail from triggering false restored shot after app switch.
        route = wallet(true);
        route.pause(410);
        route.resume(true, WX, 420); // back to list -> step became 5
        route.markOnList();          // layout confirmed list -> step back to 3
        route.pause(430);
        route.resume(false, null, 440);
        route.resume(true, WX, 900); // return to list
        check(route.candidate(905, true) == 0, "returned list stays silent after markOnList");
        route.pause(910);
        route.resume(true, WX, 920); // open next detail
        check(route.candidate(925, true) == 920, "next detail fires after marked list");

        // P2-1: Quick Settings pull-down may pause MMWebViewUI briefly before TileService.onClick().
        route = new WechatBillRoute();
        route.resume(true, WX, 2000);
        route.pause(2100);
        check(route.webVisit(2200) == 0 && route.webVisitForTile(2200) == 2000, "tile allows brief shade pause");
        check(route.webVisitForTile(8000) == 0, "tile expires stale pause");

        // P2-2: Direct unlock onto unchanged WebView without fresh ACTIVITY_RESUMED.
        route = wallet(true);
        route.suspend(500);
        check(route.resumeFromUnlock(1500) && route.restoredVisit(1500) && route.candidate(1505, true) == 1500,
                "unlock restores suspended bill without activity event");

        // Cross-OEM window target selection (Android 12 vivo hidden app window vs Android 14-16 RMX5010 visible WeChat window).
        check(WechatBillRoute.selectCaptureTarget(0, -2, false, false, false) == WechatBillRoute.TARGET_DISPLAY,
                "hidden app window falls back to display capture");
        check(WechatBillRoute.selectCaptureTarget(1, 1124, false, true, false) == 1124,
                "single active full-screen WeChat window selects windowId");
        check(WechatBillRoute.selectCaptureTarget(1, 1124, false, true, true) == WechatBillRoute.TARGET_INVALID,
                "service-blocked sensitive/handled WeChat window rejected");
        check(WechatBillRoute.selectCaptureTarget(1, 1124, false, false, false) == WechatBillRoute.TARGET_INVALID,
                "non-WeChat, PiP, or non-fullscreen app window rejected");
        check(WechatBillRoute.selectCaptureTarget(2, 1124, false, true, false) == WechatBillRoute.TARGET_INVALID,
                "split-screen multiple app windows rejected");
        check(WechatBillRoute.selectCaptureTarget(1, 1124, true, true, false) == WechatBillRoute.TARGET_INVALID,
                "IME keyboard or focused system shade rejected");

        // OEM omitted ACTIVITY_PAUSED (consecutive ACTIVITY_RESUMED of MMWebViewUI >= 250ms apart on HarmonyOS/HyperOS).
        route = wallet(false);
        route.resume(true, WX, 600); // omitted pause between list @ 300 and detail @ 600
        check(route.candidate(605, true) == 600, "omitted pause between list and detail still advances");
        route = wallet(false);
        route.resume(true, WX, 400); // duplicate burst < 250ms must NOT falsely advance
        check(route.candidate(405, true) == 0, "short duplicate resume without pause rejected");

        // Tiny unfocused edge overlays (floating Accessibility button / Edge Panel / Smart Sidebar) allowed;
        // focused or large overlays rejected.
        check(WechatBillRoute.isIgnorableEdgeOverlay(false, false, 48, 180, 1264, 2780),
                "tiny unfocused edge handle ignored");
        check(!WechatBillRoute.isIgnorableEdgeOverlay(true, false, 48, 180, 1264, 2780),
                "focused overlay rejected");
        check(!WechatBillRoute.isIgnorableEdgeOverlay(false, false, 600, 1200, 1264, 2780),
                "large screen-covering overlay rejected");
    }

    public static void main(String[] args) throws Exception {
        checkWalletSessions();
        WechatBillRoute path = new WechatBillRoute();
        check(!WechatBillRoute.entry(WX), "generic web page must not start usage polling");
        path.resume(true, WX, 10);
        path.pause();
        path.resume(true, WX, 20);
        check(!path.inWallet(30, false), "two unrelated pages");
        path.resume(true, WechatBillRoute.SERVICES, 100);
        path.pause();
        path.resume(true, WechatBillRoute.WALLET, 200);
        path.pause();
        path.resume(true, WX, 300);
        check(path.inWallet(350, false) && path.candidate(350, false)==0, "wallet list alone");
        path.pause();
        path.resume(true, WX, 400);
        check(path.candidate(500, false)==400, "nested webview");
        check(path.candidate(399, false)==0 && path.candidate(60101, false)==0, "clock jump and expiration");
        check(path.candidate(3_600_000, true)==400, "continuous wallet after an hour");
        check(path.candidate(399, true)==0, "continuous still rejects clock changes");
        path.pause();
        path.resume(true, WX, 475);
        check(path.candidate(500, true)==475, "replace previous visit before OCR finishes");
        path.pause();
        check(path.webVisit(510)==0 && path.candidate(510, true)==0, "no paused tile or automatic capture");
        check(path.candidate(510, false)==0, "activity paused during OCR");
        path.resume(false, WX, 600);
        path.resume(true, WX, 700);
        check(!path.inWallet(701, false), "switch apps invalidates");
        check(path.candidate(701, true)==0 && path.webVisit(120000)==700, "only tile after switching back");
        path.resume(true, WechatBillRoute.SERVICES, 800);
        path.pause();
        path.resume(true, "com.tencent.mm.ui.LauncherUI", 900);
        check(!path.inWallet(901, false), "leaving wallet");
        check(!path.inWallet(901, true) && path.webVisit(901)==0, "continuous ends outside wallet");
        path.resume(true, WechatBillRoute.SERVICES, 950);
        path.reset();
        check(!path.inWallet(960, false), "screen locked");
        check(!path.inWallet(960, true) && path.webVisit(960)==0, "lock invalidates session and tile");
        check(path.advance(970,1) && !path.advance(970,1) && path.advance(970,2), "pause/resume share timestamp");
        check(!path.advance(969,1) && path.advance(990,1) && path.cursor()==990, "ignore old events");
        check(WechatBillRoute.shotTarget(0,false,false) < 500 && WechatBillRoute.shotTarget(1,false,false) < 1000,
                "two early opportunities for a ready detail");
        check(WechatBillRoute.shotTarget(0,true,false) < 200, "early check on a restored page");
        check(WechatBillRoute.shotTarget(1,false,true) > 1000, "skip a redundant blank frame");
        for (boolean blank : new boolean[]{false,true}) {
            for (int i=1; i<5; i++)
                check(WechatBillRoute.shotTarget(i,false,blank) - WechatBillRoute.shotTarget(i-1,false,blank) >= 380,
                        "space wallet requests");
            check(WechatBillRoute.shotTarget(4,false,blank) >= 2900,"slow page retains a late check");
        }
        path.resume(true, WX, 2000);
        check(path.webVisit(3_602_000)==2000 && path.candidate(3_602_000, true)==0,
                "a direct WebView cannot arm automatic capture");
        check(path.inWechat(3_602_000), "foreground check, no wallet chain");
        path.pause();
        check(path.webVisit(3_602_001)==0, "cancel stale web frame on pause");
        path.resume(true, "com.tencent.mm.ui.LauncherUI", 3_602_010);
        check(path.inWechat(3_602_011) && path.webVisit(3_602_011)==0, "do not screenshot chats");
        path.pause();
        path.resume(true, WX, 3_602_020);
        check(path.webVisit(3_602_021)==3_602_020 && path.candidate(3_602_021, true)==0, "detail from chat");
        path.pause();
        path.resume(true, WX, 3_602_030);
        check(path.candidate(3_602_031,true)==0, "two generic web pages cannot start a watch");
        path.resume(false, WX, 3_603_000);
        check(path.webVisit(3_603_001)==0, "other app cannot impersonate WeChat");
        check(CapturePolicy.sharedBillContainer(PKG_WECHAT, WX), "wechat exact activity");
        check(CapturePolicy.sharedBillContainer(PKG_ALIPAY, ALI), "alipay exact activity");
        check(!CapturePolicy.sharedBillContainer(PKG_WECHAT, ALI), "wrong package");
        check(!CapturePolicy.sharedBillContainer(PKG_WECHAT,"other.MMWebViewUI"), "unrelated webview");
        check(!CapturePolicy.allowScreenshot(PKG_WECHAT,WX) && !CapturePolicy.allowScreenshot(PKG_ALIPAY,ALI),
                "no unconditional screenshots");
        check(CapturePolicy.billDetail(PKG_ALIPAY, "BillDetailActivity"), "native Alipay detail");
        check(!BillTrigger.mayCapture(PKG_ALIPAY, "账单详情", false, false), "title without evidence");
        check(!BillTrigger.mayCapture(PKG_WECHAT, "", false, false), "empty webview");
        check(!BillTrigger.mayCapture(PKG_WECHAT, "公众号账单详情支付时间付款方式", false, false), "article");
        check(BillTrigger.mayCapture(PKG_ALIPAY, "账单详情", true, false), "native title and web content");
        check(!BillTrigger.mayCapture(PKG_WECHAT, "", true, false), "wrong platform for title proof");
        check(BillTrigger.mayCapture(PKG_WECHAT, "", false, true), "explicit tile request");
        check(!BillTrigger.mayCapture(PKG_WECHAT, "输入密码", false, true), "manual still blocks sensitive");
        check(!BillTrigger.mayCapture(PKG_ALIPAY, "筛选交易", true, true), "manual still blocks list");
        check(ali("账单详情")==null, "loading");
        ParsedRecord node=ali(NODES);
        check(node!=null && node.amountFen==24 && TYPE_EXPENSE.equals(node.type), "Alipay spoken amount and late title");
        check("云服务".equals(node.merchant), "merchant precedes spoken amount");
        check(ali(NODES.replace("0.24","20.4")).amountFen==2040, "Alipay omits trailing zero");
        check(ali(NODES.replace("0.24","8")).amountFen==800, "whole yuan");
        check(ali(NODES.replace("0.24","0.1")).amountFen==10, "one jiao");
        check(ali(NODES.replace("支出0.24元","收入1,001.2元")).amountFen==100120, "grouped income");
        check(ali(NODES.replace("0.24","0.019"))==null, "never round extra decimals");
        check(ali(NODES.replace("0.24","7."))==null, "truncated amount");
        check(ali(NODES.replace("支出0.24元","支出2.1"))==null, "missing unit");
        check(parse(PKG_ALIPAY,ALI,CH_OCR,NODES.replace("0.24","7.5"),NOW)==null, "no OCR guessing");
        check(!CapturePolicy.mayAutoCommit(node.withAccountId("ali")), "always confirm history");
        check(TYPE_INCOME.equals(ali(NODES.replace("支出","收入").replace("付款方式","收款方式").replace("支付时间","收款时间")).type), "spoken credit");
        for(String state:new String[]{"处理中","已取消","交易关闭","待支付","支付失败","","收款成功","退款中"}) {
            check(ali(NODES.replace("交易成功",state))==null,"bad status "+state);
        }
        check(ali(NODES+"|筛选交易")==null,"list");
        check(ali(NODES+"|验证码")==null,"sensitive");
        check(ali(NODES+"|-0.24")==null,"two amounts");
        check(ali(NODES+"|实付金额 ¥20.00")==null, "conflicting primary field");
        check(ali(NODES.replace("12-17","02-31"))==null,"bad date");
        check(ali(NODES.replace("支付时间","创建时间"))==null,"creation time alone");
        check(ali(NODES+"|商家订单号 12345678901234567890").tradeNo.isEmpty(),"merchant ID");
        check(parse(PKG_ALIPAY,"BillDetailActivity",CH_OCR,IMAGE.replace("交易成功","处理中"),NOW)==null, "native pending");
        ParsedRecord ocr=parse(PKG_ALIPAY, ALI,CH_OCR,IMAGE,NOW);
        check(ocr!=null && ocr.amountFen==301 && ocr.merchant.equals("漫花**店"), "OCR merchant, not icon");
        check(LedgerCodec.formatIso(ocr.timestampMs).startsWith("2026-12-14T17:03:37"),"joined time");
        check(parse(PKG_ALIPAY,ALI,CH_OCR,IMAGE.replace("1417:","1427:"),NOW)==null,"invalid hour");
        ParsedRecord wx=parse(PKG_WECHAT,WX,CH_OCR,DEBIT,NOW);
        check(wx!=null && wx.isPacket() && wx.amountFen==100 && TYPE_EXPENSE.equals(wx.type), "sent packet bill");
        String income="微信红包-来自示例|+2.20|当前状态|已存入零钱|红包详情|收款时间|2026年12月27日 09:41:16|交易单号|12345678901234567890";
        ParsedRecord incoming=parse(PKG_WECHAT,WX,CH_ACCESSIBILITY,income,NOW);
        check(incoming!=null && incoming.isPacket() && incoming.amountFen==220 && TYPE_INCOME.equals(incoming.type), "received packet bill");
        String returned = "微信红包-退款|+1.40|退款状态 已退款|退款时间 2026年12月27日 09:41:16|退款方式 零钱|退款单号 101234567890123|原订单 查看";
        ParsedRecord refund = parse(PKG_WECHAT,WX,CH_OCR,returned,NOW);
        check(refund!=null && refund.amountFen==140 && TYPE_INCOME.equals(refund.type)
                && "refund".equals(refund.eventKind()) && "101234567890123".equals(refund.tradeNo)
                && !CapturePolicy.mayAutoCommit(refund), "completed refund only, confirmation required");
        check(BillImageParser.parse(Arrays.asList(returned.split("\\|")),new RuleEngine(),NOW).rows.size()==1, "refund import");
        for (String invalid : new String[]{returned.replace("+","-"), returned.replace("已退款","退款中"),
                returned.replace("已退款","已部分退款"),returned.replace("退款方式","支付方式"),
                returned.replace("退款时间","创建时间"),returned.replace("退款单号","交易单号"),
                returned.replace("已退款","退款失败"), returned + "|+2.40", returned + "|支付成功"}) {
            check(parse(PKG_WECHAT,WX,CH_OCR,invalid,NOW)==null, "ambiguous refund");
        }
        check(parse(PKG_WECHAT, WX,CH_OCR,DEBIT.replace("-1.00","+1.00"),NOW)==null, "wrong sign");
        check(parse(PKG_WECHAT, WX,CH_OCR,DEBIT.replace("微信红包-发给示例","便利店").replace("红包详情","账单服务"),NOW)!=null, "regular merchant");
        // P1-2 & P1-4: Large comma-grouped merchant bill with "申请退款/退款记录" in footer services must succeed!
        String largeWithFooter = "瑞幸咖啡|-1,280.50|当前状态|支付成功|商品|咖啡礼盒|支付时间|2026年12月28日 10:15:30|支付方式|零钱|交易单号|42000098765432101234|账单服务|对订单有疑惑|申请退款|转账给朋友";
        ParsedRecord largeBill = parse(PKG_WECHAT, WX, CH_OCR, largeWithFooter, NOW);
        check(largeBill != null && largeBill.amountFen == 128050 && TYPE_EXPENSE.equals(largeBill.type),
                "large comma amount with footer refund link");
        // Real transfers / repayments / withdrawals must still be rejected.
        String wxTransfer = "微信转账-转给朋友|-50.00|当前状态|对方已收钱|转账时间|2026年12月28日 10:15:30|支付方式|零钱|交易单号|42000011112222333344";
        check(parse(PKG_WECHAT, WX, CH_OCR, wxTransfer, NOW) == null, "wechat transfer still excluded");
        String wxRepay = "信用卡还款|-500.00|当前状态|还款成功|支付时间|2026年12月28日 10:15:30|支付方式|零钱|交易单号|42000011112222333345";
        check(parse(PKG_WECHAT, WX, CH_OCR, wxRepay, NOW) == null, "repayment still excluded");
        check(parse(PKG_WECHAT, "other.MMWebViewUI",CH_OCR,DEBIT,NOW)==null, "other webview rejected");
        check(!BillTrigger.visitKey(node).equals(BillTrigger.visitKey(ali(NODES.replace("20:12","20:13")))), "same window next bill");
        File file=File.createTempFile("bill-trigger", ".json");
        try {
            LedgerCodec.writeUtf8Atomic(file,"{\"version\":3,\"methods\":[],\"txns\":[],\"rates\":{\"CNY\":1}}");
            check(LedgerCodec.appendRecordToFile(file,node,true).success, "first confirmed write");
            ParsedRecord replay=parse(PKG_ALIPAY,ALI,CH_OCR,NODES.replace("支出0.24元","-0.24"),NOW+60000);
            check(LedgerCodec.hasSimilar(file,replay,10000),"cross channel historical match");
            check(!LedgerCodec.appendRecordToFile(file,replay,true).success, "no second debit");
            ParsedRecord other=parse(PKG_ALIPAY,ALI,CH_ACCESSIBILITY,NODES.replace("20:12","20:13"),NOW+60000);
            check(!LedgerCodec.hasSimilar(file,other,10000), "same amount but different transaction minute");

            // Cross-channel minute-boundary dedup: pay-success at 14:25:58 (no tradeNo) vs bill detail at 14:26:01 (with tradeNo).
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(2026, java.util.Calendar.DECEMBER, 28, 14, 25, 58);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            long payMs = cal.getTimeInMillis();
            ParsedRecord paySuccess = parse(PKG_WECHAT, "com.tencent.mm.framework.app.UIPageFragmentActivity",
                    CH_OCR, "支付成功|瑞幸咖啡|¥18.50", payMs);
            check(paySuccess != null && paySuccess.amountFen == 1850 && TYPE_EXPENSE.equals(paySuccess.type),
                    "WeChat pay-success OCR record");
            check(LedgerCodec.appendRecordToFile(file, paySuccess, true).success, "write pay-success");
            String billAtNextMin = "瑞幸咖啡|-18.50|当前状态|支付成功|商品|拿铁|支付时间|2026-12-28 14:26:01|支付方式|零钱|交易单号|42000099990000111122";
            ParsedRecord billLater = parse(PKG_WECHAT, WX, CH_OCR, billAtNextMin, payMs + 35_000L);
            check(billLater != null && billLater.amountFen == 1850, "bill detail 3s later across minute boundary");
            check(LedgerCodec.hasSimilar(file, billLater, 10_000L), "cross-channel :58->:01 dedup");

            // Real V1981A scenario: device clock +50s ahead of WeChat server + different merchant label on bill detail!
            java.util.Calendar cal2 = java.util.Calendar.getInstance();
            cal2.set(2026, java.util.Calendar.DECEMBER, 28, 15, 10, 53);
            cal2.set(java.util.Calendar.MILLISECOND, 0);
            long driftedPayMs = cal2.getTimeInMillis();
            ParsedRecord wxPayDrifted = parse(PKG_WECHAT, "com.tencent.mm.framework.app.UIPageFragmentActivity",
                    CH_OCR, "支付成功|瑞幸小店|¥22.50", driftedPayMs);
            check(wxPayDrifted != null && wxPayDrifted.amountFen == 2250, "drifted WeChat pay-success");
            check(LedgerCodec.appendRecordToFile(file, wxPayDrifted, true).success, "save drifted pay-success");
            String wxBillServerTime = "瑞幸咖啡旗舰店|-22.50|当前状态|支付成功|商品|拿铁|支付时间|2026-12-28 15:10:00|支付方式|零钱|交易单号|42000011112222333399";
            ParsedRecord wxBillDrifted = parse(PKG_WECHAT, WX, CH_OCR, wxBillServerTime, driftedPayMs + 13_000L);
            check(wxBillDrifted != null && wxBillDrifted.amountFen == 2250, "bill detail with 53s clock skew");
            check(LedgerCodec.hasSimilar(file, wxBillDrifted, 10_000L), "hasSimilar catches 53s clock skew");
            check(LedgerCodec.reconcileBookedBill(file, wxBillDrifted), "reconciles and backfills tradeNo");
            check(LedgerCodec.reconcileBookedBill(file, wxBillDrifted), "re-open matches backfilled exact tradeNo");
            // A distinct second purchase of the same amount with a DIFFERENT tradeNo must NOT be swallowed!
            String wxBillSecond = wxBillServerTime.replace("42000011112222333399", "42000099998888777766");
            ParsedRecord wxBill2 = parse(PKG_WECHAT, WX, CH_OCR, wxBillSecond, driftedPayMs + 25_000L);
            check(!LedgerCodec.reconcileBookedBill(file, wxBill2), "distinct tradeNo not swallowed after backfill");
        } finally {
            file.delete();
            new File(file+".autobk.bak").delete();
        }

        // Front-loaded PaySuccessGate FSM & provenance tests
        PaySuccessGate gate = new PaySuccessGate();
        check(!gate.isArmed(1000L) && !gate.readyForGuardedOcr(1000L), "gate starts disarmed");
        gate.markSensitive(1000L);
        check(gate.isArmed(1000L) && gate.isSensitiveActive(1000L) && !gate.readyForGuardedOcr(1000L), "sensitive blocks OCR");
        gate.clearSensitive();
        check(gate.isSensitiveActive(1200L) && !gate.readyForGuardedOcr(1200L), "cooldown still blocks OCR");
        check(!gate.isSensitiveActive(1400L) && gate.readyForGuardedOcr(1400L), "ready after 350ms cooldown");
        check(!gate.isArmed(1000L + PaySuccessGate.ARMED_TTL_MS + 1L), "arm TTL expires");

        check(!PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, WechatBillRoute.SERVICES), "MallIndexUIv2 is not pay provenance");
        check(!PaySuccessGate.isWeChatPayProvenance(true, "com.android.systemui", "Panel"), "SystemUI is not external pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(true, "com.sankuai.meituan", "OrderPayActivity"), "external app is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.scanner.ui.BaseScanUI"), "WeChat Scan is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.appbrand.ui.AppBrandUI"), "WeChat AppBrand is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"), "OfflineCoinPurse is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.remittance.ui.RemittanceBusiUI"), "RemittanceBusiUI is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.wallet_index.ui.OrderHandlerUI"), "OrderHandlerUI is pay provenance");
        check(PaySuccessGate.isWeChatPayProvenance(false, PKG_WECHAT, "com.tencent.mm.plugin.base.stub.WXPayEntryActivity"), "WXPayEntryActivity is pay provenance");

        // Transient pay overlay detection (password/biometric/loading dialogs) & extended retry backoff
        check(PaySuccessGate.isTransientPayOverlay("android.app.Dialog"), "android Dialog is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("com.tencent.mm.ui.base.p"), "WeChat loading spinner is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("com.tencent.mm.ui.widget.a.j"), "WeChat widget dialog is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("com.tencent.mm.plugin.wallet_core.ui.WalletCheckPwdUI"), "WeChat pwd UI is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("com.tencent.mm.plugin.flash.FaceFlashUI"), "WeChat face UI is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("io.flutter.embedding.android.FlutterView"), "FlutterView is transient overlay");
        check(PaySuccessGate.isTransientPayOverlay("com.tencent.kinda.framework.widget.base.MMKView"), "Kinda widget is transient overlay");
        check(PaySuccessGate.isPayExitActivity("com.tencent.mm.ui.LauncherUI"), "LauncherUI is pay exit");
        check(PaySuccessGate.isPayExitActivity(WechatBillRoute.SERVICES), "MallIndexUIv2 is pay exit");
        check(!PaySuccessGate.isPayExitActivity("com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI"), "LiteApp is not pay exit");
        check(!PaySuccessGate.isTransientPayOverlay("com.tencent.mm.ui.LauncherUI"), "LauncherUI is not transient overlay");
        check(!PaySuccessGate.isTransientPayOverlay(WechatBillRoute.SERVICES), "MallIndexUIv2 is not transient overlay");
        check(!PaySuccessGate.isTransientPayOverlay(WechatBillRoute.WEB), "MMWebViewUI is not transient overlay");
        check(PaySuccessGate.payRetryDelayMs(1, false) == 420L, "retry #1 delay");
        check(PaySuccessGate.payRetryDelayMs(5, false) == 1200L, "retry #5 delay still active");
        check(PaySuccessGate.payRetryDelayMs(PaySuccessGate.MAX_PAY_ATTEMPTS, false) == -1L, "stops at MAX_PAY_ATTEMPTS");

        // CapturePolicy invariants preserved while payResultContainer covers WeChat + Alipay pay screens
        check(!CapturePolicy.allowScreenshot(PKG_WECHAT, "com.tencent.mm.framework.app.UIPageFragmentActivity"),
                "UIPageFragmentActivity unconditional screenshot stays false");
        check(CapturePolicy.payResultContainer(PKG_WECHAT, "com.tencent.mm.framework.app.UIPageFragmentActivity"),
                "UIPageFragmentActivity is payResultContainer");
        check(CapturePolicy.payResultContainer(PKG_WECHAT, "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI"),
                "WxaLiteAppTransparentLiteUI is payResultContainer for 3rd-party WeChat Pay");
        check(!CapturePolicy.allowScreenshot(PKG_WECHAT, "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI"),
                "WxaLiteAppTransparentLiteUI unconditional screenshot stays false");
        ParsedRecord wxLitePay = parse(PKG_WECHAT, "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI",
                CH_OCR, "支付成功|美团订单|¥28.90|完成", NOW);
        check(wxLitePay != null && wxLitePay.amountFen == 2890 && TYPE_EXPENSE.equals(wxLitePay.type),
                "WeChat WxaLiteAppTransparentLiteUI 3rd-party pay-success OCR");
        check(parse(PKG_WECHAT, "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI",
                CH_OCR, "确认付款|美团订单|¥28.90|输入支付密码", NOW) == null,
                "WeChat WxaLiteAppTransparentLiteUI checkout rejected");
        check(CapturePolicy.payResultContainer(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspContainerActivity"),
                "Alipay MspContainerActivity is payResultContainer");
        check(CapturePolicy.payResultContainer(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspUniRenderActivity"),
                "Alipay MspUniRenderActivity is payResultContainer");
        check(!CapturePolicy.allowScreenshot(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspUniRenderActivity"),
                "Alipay MspUniRenderActivity unconditional screenshot stays false");
        check(CapturePolicy.payResultContainer(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspWebActivity"),
                "Alipay MspWebActivity is payResultContainer");
        check(!CapturePolicy.allowScreenshot(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspWebActivity"),
                "Alipay MspWebActivity unconditional screenshot stays false");
        check(CapturePolicy.payResultContainer(PKG_ALIPAY, "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity"),
                "Alipay FlyBirdWindowActivity is payResultContainer");

        // Alipay pay-success parsing on MspContainerActivity, MspUniRenderActivity, MspWebActivity, FlyBirdWindowActivity, and XRiverActivity
        ParsedRecord aliMsp = parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspContainerActivity",
                CH_ACCESSIBILITY, "支付成功|星巴克咖啡|¥38.00|完成", NOW);
        check(aliMsp != null && aliMsp.amountFen == 3800 && TYPE_EXPENSE.equals(aliMsp.type) && "星巴克咖啡".equals(aliMsp.merchant),
                "Alipay MspContainerActivity pay-success");
        ParsedRecord aliUni = parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspUniRenderActivity",
                CH_ACCESSIBILITY, "支付成功|瑞幸咖啡|¥19.90|完成", NOW);
        check(aliUni != null && aliUni.amountFen == 1990 && TYPE_EXPENSE.equals(aliUni.type) && "瑞幸咖啡".equals(aliUni.merchant),
                "Alipay MspUniRenderActivity pay-success");
        check(parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspUniRenderActivity",
                CH_ACCESSIBILITY, "确认付款|瑞幸咖啡|¥19.90|输入支付密码", NOW) == null,
                "Alipay MspUniRenderActivity checkout rejected");
        ParsedRecord aliMspWeb = parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspWebActivity",
                CH_OCR, "付款成功|滴滴出行|¥24.60|完成", NOW);
        check(aliMspWeb != null && aliMspWeb.amountFen == 2460 && TYPE_EXPENSE.equals(aliMspWeb.type),
                "Alipay MspWebActivity pay-success");
        check(parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspWebActivity",
                CH_OCR, "立即支付|滴滴出行|¥24.60", NOW) == null,
                "Alipay MspWebActivity checkout rejected");
        check(CapturePolicy.payResultContainer(PKG_ALIPAY, "com.alipay.mobile.nebulacore.ui.H5Activity")
                && !CapturePolicy.allowScreenshot(PKG_ALIPAY, "com.alipay.mobile.nebulacore.ui.H5Activity"),
                "Alipay H5Activity is guarded payResultContainer");

        // Real Scenario 1 (3rd-party Alipay fingerprint pay -> blue 支付成功 page with discount + ad coupon cards)
        String aliDiscountedNodes = "回首页|支付成功|¥9.99|中广电移动网络有限公司|¥10.00|支付宝随机立减|-¥0.01|付款方式|账户余额|"
                + "支金豆+100|体验金+18|一键领|0.1元购假刘海1件券|2.9元|免费领|西西美品|满3元可用|"
                + "2027年：重疾险待投保|去看看|蚂蚁保|0.1元购亚克力钥匙扣券|3.9元|免费领|0.1元购洗涤剂一瓶券|32.9元|免费领|完成";
        ParsedRecord aliDiscNode = parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspContainerActivity",
                CH_ACCESSIBILITY, aliDiscountedNodes, NOW);
        check(aliDiscNode != null && aliDiscNode.amountFen == 999
                && TYPE_EXPENSE.equals(aliDiscNode.type) && "中广电移动网络有限公司".equals(aliDiscNode.merchant),
                "Alipay 3rd-party pay-success with discount & coupon ads (node)");
        String aliDiscountedOcr = "回首页|支付成功|¥9.99|中广电移动网络有限公司 ¥10.00|支付宝随机立减 -¥0.01|付款方式 账户余额|"
                + "支金豆+100 体验金+18 一键领|0.1元购假刘海1件券 2.9元 免费领|完成";
        ParsedRecord aliDiscOcr = parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspUniRenderActivity",
                CH_OCR, aliDiscountedOcr, NOW);
        check(aliDiscOcr != null && aliDiscOcr.amountFen == 999
                && TYPE_EXPENSE.equals(aliDiscOcr.type) && "中广电移动网络有限公司".equals(aliDiscOcr.merchant),
                "Alipay 3rd-party pay-success with same-row merchant+original price & ads (OCR)");
        // Post-payment screen with soft biometric upsell text is NOT falsely killed, while active fingerprint/password sheets ARE blocked
        check(!PaySuccessGate.isCheckoutOrSensitive("支付成功¥9.99中广电移动网络有限公司已开启指纹支付"),
                "post-payment screen with soft fingerprint footer allowed");
        check(PaySuccessGate.isCheckoutOrSensitive("中广电移动网络有限公司¥10.00使用密码请验证指纹"),
                "active Alipay fingerprint sheet blocked");
        check(PaySuccessGate.isCheckoutOrSensitive("×使用密码¥9.20账号176******82花呗付款"),
                "active Alipay half-screen checkout sheet blocked");

        // Real Scenario 2 (half-screen Alipay checkout draft + 300-400ms flash "付款成功" overlay without amount)
        PaySuccessGate.CheckoutDraft halfDraft = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("×", "使用密码", "¥9.20", "账号", "176******82", "花呗", "信贷 | 由华鑫信托信用购提供服务", "付款"),
                5000L, null);
        check(halfDraft != null && halfDraft.amountFen == 920 && halfDraft.merchant.isEmpty() && halfDraft.isValid(PKG_ALIPAY, 8000L),
                "extract non-sensitive checkout draft from Alipay half-screen sheet");
        PaySuccessGate.CheckoutDraft splitDraft = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("×", "使用密码", "¥", "9", ".20", "账号", "176******82", "花呗", "付款"),
                5000L, null);
        check(splitDraft != null && splitDraft.amountFen == 920,
                "extract checkout draft when FlyBird splits ¥ / 9 / .20 across TextViews");
        PaySuccessGate.CheckoutDraft splitDraft2 = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("使用密码", "¥", "9.20", "花呗", "付款"),
                5000L, null);
        check(splitDraft2 != null && splitDraft2.amountFen == 920,
                "extract checkout draft when FlyBird splits ¥ / 9.20 across TextViews");
        PaySuccessGate.CheckoutDraft yuanDraft = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("使用密码", "9.20元", "花呗", "3期免息 每期3.06元", "付款"),
                5000L, null);
        check(yuanDraft != null && yuanDraft.amountFen == 920,
                "extract checkout draft from 9.20元 ignoring installment line");
        PaySuccessGate.CheckoutDraft splitNoSymDraft = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("使用密码", "9", ".20", "花呗", "付款"),
                5000L, null);
        check(splitNoSymDraft != null && splitNoSymDraft.amountFen == 920,
                "extract checkout draft when ¥ is icon-only and 9 / .20 are split");
        PaySuccessGate.CheckoutDraft fingerDraft = PaySuccessGate.extractCheckoutDraft(PKG_ALIPAY,
                Arrays.asList("中广电移动网络有限公司", "¥10.00", "×", "使用密码", "请验证指纹"),
                5000L, null);
        check(fingerDraft != null && fingerDraft.amountFen == 1000 && "中广电移动网络有限公司".equals(fingerDraft.merchant),
                "extract merchant+amount draft from Alipay fingerprint sheet");
        check(PaySuccessGate.isCompletionCueOnly(PKG_ALIPAY, "付款成功")
                && PaySuccessGate.isCompletionCueOnly(PKG_ALIPAY, "支付成功")
                && !PaySuccessGate.isCompletionCueOnly(PKG_ALIPAY, "请验证指纹")
                && !PaySuccessGate.isCompletionCueOnly(PKG_ALIPAY, "确认付款"),
                "completion-only flash cue gate");
        ParsedRecord draftRec = new RuleEngine().fromCheckoutDraft(halfDraft, NOW);
        check(draftRec != null && draftRec.amountFen == 920 && TYPE_EXPENSE.equals(draftRec.type) && "支付宝".equals(draftRec.sourceName),
                "confirmed checkout draft produces valid Alipay expense record");
        check(PaySuccessGate.isTransientPayOverlay("com.alipay.mobile.verifyidentity.module.fingerprint.FingerprintActivity")
                && PaySuccessGate.isTransientPayOverlay("com.alipay.android.msp.ui.views.FullScreenBgActivity"),
                "Alipay biometric/backdrop overlays recognized as transient");
        // Embedded in-process Alipay MSP cashier inside Taobao / Eleme / Xianyu / Gaode
        check(CapturePolicy.isEmbeddedAlipayHost("com.taobao.taobao")
                && CapturePolicy.isEmbeddedAlipayHost("me.ele")
                && CapturePolicy.isEmbeddedAlipayHost("com.taobao.idlefish")
                && CapturePolicy.isEmbeddedAlipayHost("com.autonavi.minimap")
                && !CapturePolicy.isEmbeddedAlipayHost(PKG_ALIPAY)
                && !CapturePolicy.isEmbeddedAlipayHost("com.android.settings"),
                "embedded Alipay MSP host whitelist");
        check(CapturePolicy.isEmbeddedAlipayMspActivity("com.alipay.android.msp.ui.views.MspContainerActivity")
                && CapturePolicy.isEmbeddedAlipayMspActivity("com.alipay.android.msp.ui.views.MspUniRenderActivity")
                && !CapturePolicy.isEmbeddedAlipayMspActivity("com.taobao.android.detail.alittdetail.TTDetailActivity")
                && !CapturePolicy.isEmbeddedAlipayMspActivity("com.taobao.tao.alipay.cashdesk.CashDeskActivity"),
                "embedded MSP activity fence blocks all Taobao shopping pages");
        check(CapturePolicy.isEmbeddedAlipayMspOverlay("com.alipay.mobile.verifyidentity.module.fingerprint.FingerprintCheckActivity")
                && CapturePolicy.isEmbeddedAlipayMspOverlay("com.alipay.android.app.pay.MiniLaucherActivity")
                && CapturePolicy.isEmbeddedAlipayMspOverlay("com.taobao.tao.alipay.cashdesk.CashDeskActivity")
                && !CapturePolicy.isEmbeddedAlipayMspOverlay("com.taobao.android.detail.alittdetail.TTDetailActivity"),
                "embedded MSP overlay fence allows Alipay SDK & CashDesk overlays only");
        check(PaySuccessGate.looksLikeActivePaySheet(PKG_ALIPAY, "付款中")
                && PaySuccessGate.looksLikeActivePaySheet(PKG_ALIPAY, "支付成功")
                && !PaySuccessGate.looksLikeActivePaySheet(PKG_ALIPAY, "请验证指纹")
                && !PaySuccessGate.looksLikeActivePaySheet(PKG_ALIPAY, "招牌奶茶五选一"),
                "looksLikeActivePaySheet detects resumed MSP sheet vs fingerprint or product page");
        check(PaySuccessGate.isPostBiometricFlashSuccess(PKG_ALIPAY, "招牌奶茶五选一支付成功小计¥9.2")
                && PaySuccessGate.isPostBiometricFlashSuccess(PKG_ALIPAY, "付款完成")
                && !PaySuccessGate.isPostBiometricFlashSuccess(PKG_ALIPAY, "支付成功输入支付密码")
                && !PaySuccessGate.isPostBiometricFlashSuccess(PKG_ALIPAY, "支付失败"),
                "post-biometric display flash tolerates background product text while blocking password/failure");

        // Option B: 5-step deterministic biometric chain (stashed draft -> fingerprint -> processing >=300ms -> dialog >=400ms -> exit)
        PaySuccessGate.BiometricChain chain = new PaySuccessGate.BiometricChain();
        chain.onBiometricPause(10_000L);
        chain.onPostBiometricProcessing(11_000L);
        chain.onPostBiometricProcessing(11_600L);
        chain.onCompletionDialogOpen(11_700L);
        check(!chain.isCompleteOnExit(halfDraft, PKG_ALIPAY, 11_900L), "too-short dialog (<400ms) does not fire");
        check(chain.isCompleteOnExit(halfDraft, PKG_ALIPAY, 12_300L), "valid 5-step biometric chain fires confirmation card");
        chain.veto();
        check(!chain.isCompleteOnExit(halfDraft, PKG_ALIPAY, 12_400L), "vetoed chain (failure/password) never fires");
        PaySuccessGate.BiometricChain cancelledChain = new PaySuccessGate.BiometricChain();
        cancelledChain.onBiometricPause(10_000L);
        check(!cancelledChain.isCompleteOnExit(halfDraft, PKG_ALIPAY, 12_000L), "cancelled fingerprint without processing/dialog never fires");
        ParsedRecord bioRec = new RuleEngine().fromCheckoutDraft(halfDraft, NOW, true);
        check(bioRec != null && bioRec.amountFen == 920 && !CapturePolicy.mayAutoCommit(bioRec)
                && bioRec.note.contains("指纹付款待确认"),
                "Option B biometric chain record always requires manual confirmation");
        ParsedRecord aliFly = parse(PKG_ALIPAY, "com.alipay.android.app.flybird.ui.window.FlyBirdWindowActivity",
                CH_OCR, "付款成功|美团外卖|¥26.50|完成", NOW);
        check(aliFly != null && aliFly.amountFen == 2650 && TYPE_EXPENSE.equals(aliFly.type),
                "Alipay FlyBirdWindowActivity pay-success");
        ParsedRecord aliXrPay = parse(PKG_ALIPAY, ALI, CH_ACCESSIBILITY, "支付成功|全家便利店|¥12.80|完成", NOW);
        check(aliXrPay != null && aliXrPay.amountFen == 1280 && TYPE_EXPENSE.equals(aliXrPay.type),
                "Alipay XRiverActivity pay-success without bill fields");
        // Checkout / password screen in MspContainerActivity must be rejected!
        check(parse(PKG_ALIPAY, "com.alipay.android.msp.ui.views.MspContainerActivity",
                CH_ACCESSIBILITY, "确认付款|星巴克咖啡|¥38.00|输入支付密码", NOW) == null,
                "Alipay MspContainerActivity checkout rejected");
        // Wallet Home in UIPageFragmentActivity must be rejected!
        check(parse(PKG_WECHAT, "com.tencent.mm.framework.app.UIPageFragmentActivity",
                CH_OCR, "钱包|零钱|¥1,234.56|零钱通|银行卡管理", NOW) == null,
                "WeChat Wallet Home rejected");

        // Expanded NotificationListener rules: counted titles, 服务通知, Alipay 动账提醒/花呗消费, while still blocking fake chat & promo noise
        RuleEngine notifEngine = new RuleEngine();
        java.util.Set<String> both = new java.util.HashSet<>(Arrays.asList(PKG_WECHAT, PKG_ALIPAY));
        ParsedRecord wxCounted = notifEngine.parseNotification(PKG_WECHAT, "微信支付 (2条)",
                "微信支付凭证\n付款金额 ¥19.90\n收款方 蜜雪冰城", NOW, both);
        check(wxCounted != null && wxCounted.amountFen == 1990 && TYPE_EXPENSE.equals(wxCounted.type),
                "WeChat counted notification title");
        ParsedRecord wxService = notifEngine.parseNotification(PKG_WECHAT, "服务通知",
                "微信支付凭证：已付款 ¥32.00，商户 肯德基", NOW, both);
        check(wxService != null && wxService.amountFen == 3200 && TYPE_EXPENSE.equals(wxService.type),
                "WeChat 服务通知 official payment");
        check(notifEngine.parseNotification(PKG_WECHAT, "服务通知",
                "您有一张满100减20优惠券待领取 ¥20.00", NOW, both) == null,
                "WeChat 服务通知 non-payment promo rejected");
        check(notifEngine.parseNotification(PKG_WECHAT, "张三",
                "支付成功 ¥18.50", NOW, both) == null,
                "WeChat fake chat notification still rejected");
        ParsedRecord aliHuabei = notifEngine.parseNotification(PKG_ALIPAY, "支付宝",
                "花呗消费 25.00元，商户 喜茶", NOW, both);
        check(aliHuabei != null && aliHuabei.amountFen == 2500 && TYPE_EXPENSE.equals(aliHuabei.type),
                "Alipay 花呗消费 notification");
        ParsedRecord aliDongzhang = notifEngine.parseNotification(PKG_ALIPAY, "动账提醒",
                "支出16.80元，余额宝支出，瑞幸咖啡", NOW, both);
        check(aliDongzhang != null && aliDongzhang.amountFen == 1680 && TYPE_EXPENSE.equals(aliDongzhang.type),
                "Alipay 动账提醒 notification");
        // Real RMX5010 OPush notifications: "交易提醒" with points promo + "退款提醒" with "点此查看账单详情！"
        ParsedRecord aliTradeOpush = notifEngine.parseNotification(PKG_ALIPAY, "交易提醒",
                "你有一笔6.01元的支出，点击领取2个支付宝积分。使用花呗支付，确认收货的订单请及时还款。", NOW, both);
        check(aliTradeOpush != null && aliTradeOpush.amountFen == 601 && TYPE_EXPENSE.equals(aliTradeOpush.type),
                "Alipay OPush 交易提醒 with points promo and Huabei reminder");
        ParsedRecord aliRefundOpush = notifEngine.parseNotification(PKG_ALIPAY, "退款提醒",
                "你收到一笔6.01元退款，点此查看账单详情！", NOW, both);
        check(aliRefundOpush != null && aliRefundOpush.amountFen == 601 && TYPE_INCOME.equals(aliRefundOpush.type)
                && "refund".equals(aliRefundOpush.eventKind()),
                "Alipay OPush 退款提醒 with 账单详情 link");
        check(notifEngine.parseNotification(PKG_ALIPAY, "支付宝",
                "花呗账单提醒：本月账单应还 1280.00元", NOW, both) == null,
                "Alipay bill reminder still rejected");

        // P1 hardening regressions: session-bound CheckoutDraft, strict post-biometric processing/veto, manual-confirm downgrade
        PaySuccessGate.CheckoutDraft s1Draft = PaySuccessGate.extractCheckoutDraft(
                PKG_ALIPAY, Arrays.asList("¥9.20", "花呗", "付款"), 10_000L, null, 7L);
        check(s1Draft != null && s1Draft.amountFen == 920 && s1Draft.sessionId == 7L,
                "CheckoutDraft records payment sessionId");
        check(s1Draft != null && s1Draft.isValidForSession(PKG_ALIPAY, 15_000L, 7L),
                "CheckoutDraft valid for matching sessionId");
        check(s1Draft != null && !s1Draft.isValidForSession(PKG_ALIPAY, 15_000L, 8L),
                "CheckoutDraft rejects mismatched sessionId (prevents cross-transaction mismatch)");
        check(s1Draft != null && !s1Draft.isValidForSession(PKG_ALIPAY, 15_000L, 0L),
                "CheckoutDraft rejects unbound sessionId 0");

        check(PaySuccessGate.isPostBiometricProcessing("正在付款¥9.20"),
                "Post-biometric processing matches 正在付款");
        check(PaySuccessGate.isPostBiometricProcessing("安全校验中请稍候"),
                "Post-biometric processing matches 安全校验中");
        check(!PaySuccessGate.isPostBiometricProcessing("¥9.20花呗付款"),
                "Idle checkout sheet is NOT post-biometric processing");
        check(!PaySuccessGate.isPostBiometricProcessing("支付中指纹不匹配"),
                "Processing text combined with veto text is rejected");
        check(PaySuccessGate.isPostBiometricVeto("指纹不匹配请重试"),
                "Fingerprint mismatch triggers post-biometric veto");
        check(PaySuccessGate.isPostBiometricVeto("已取消支付"),
                "Canceled payment triggers post-biometric veto");
        check(PaySuccessGate.isPostBiometricVeto("确认付款¥9.20"),
                "Return to 确认付款 checkout triggers post-biometric veto");
        check(PaySuccessGate.isPostBiometricVeto("限额提示"),
                "Limit exceeded triggers post-biometric veto");

        ParsedRecord verifiedPay = new ParsedRecord("id1", PKG_ALIPAY, "支付宝", TYPE_EXPENSE, 920, "CNY",
                "贡茶", "贡茶", "餐饮", "", "202701011234567890", CH_ACCESSIBILITY, "", NOW, 95,
                STATUS_PENDING, "alipay", false, "personal", NOW, true);
        check(CapturePolicy.mayAutoCommit(verifiedPay), "Verified standalone Alipay record may auto-commit");
        check(!CapturePolicy.mayAutoCommit(verifiedPay.requireManualConfirm()),
                "Embedded host record downgraded via requireManualConfirm never auto-commits");

        // S1 regressions: read-only security scan runs even when nodes=false & ocr=true; payContainer blocks editable input
        check(CapturePolicy.shouldBlockEditableInput(true, false, false, false, false),
                "S1: password node always blocks capture");
        check(CapturePolicy.shouldBlockEditableInput(false, true, false, false, true),
                "S1: focused visible editable input inside payContainer blocks capture");
        check(!CapturePolicy.shouldBlockEditableInput(false, true, true, false, false, false, true),
                "S1: unfocused remark/promo EditText on payContainer does NOT break auto-bookkeeping");
        check(!CapturePolicy.shouldBlockEditableInput(false, true, false, true, false, false, true),
                "S1: invisible EditText on payContainer does NOT break auto-bookkeeping");
        check(CapturePolicy.shouldBlockEditableInput(true, true, false, false, false, false, true),
                "S1: password node still blocks even if unfocused/invisible");
        check(CapturePolicy.matchesEmbeddedHostIdentity("100|[CERT_A]", "100|[CERT_A]"),
                "Embedded host pin matches exact version + cert");
        check(CapturePolicy.matchesEmbeddedHostIdentity("100|[CERT_A]", "105|[CERT_A]"),
                "Embedded host pin allows same-signer forward app-store update");
        check(!CapturePolicy.matchesEmbeddedHostIdentity("100|[CERT_A]", "99|[CERT_A]"),
                "Embedded host pin rejects version downgrade");
        check(!CapturePolicy.matchesEmbeddedHostIdentity("100|[CERT_A]", "105|[CERT_EVIL]"),
                "Embedded host pin rejects different/spoofed signing cert");
        check(CapturePolicy.shouldBlockEditableInput(false, true, true, false, false),
                "S1: editable input inside sharedBill blocks capture");
        check(CapturePolicy.shouldBlockEditableInput(false, true, false, true, false),
                "S1: editable input during manualBill blocks capture");
        check(!CapturePolicy.shouldBlockEditableInput(false, true, false, false, false),
                "S1: non-password editable outside pay/shared/manual does not trip inputPresent");
        check(CapturePolicy.shouldBlockScreenshotOnScan(true, true, false, false),
                "S1: inputPresent blocks screenshot on payContainer");
        check(CapturePolicy.shouldBlockScreenshotOnScan(true, false, false,
                PaySuccessGate.isCheckoutOrSensitive("请输入支付密码¥10.00")),
                "S1: password cue on payContainer blocks screenshot even when nodes=false");
        check(CapturePolicy.shouldBlockScreenshotOnScan(false, false, true, false),
                "S1: sensitive keyword blocks screenshot on non-pay window");
        check(!CapturePolicy.shouldParseNodes(false, true),
                "S1: nodes=false never enters parseNodes even though read-only scan populated lines");
        check(CapturePolicy.shouldParseNodes(true, true),
                "S1: nodes=true enters parseNodes when lines are present");

        // S5 / P1 / P2 regressions: all 4 MSP activities aligned + lightweight notification pre-screen
        check(CapturePolicy.EMBEDDED_ALIPAY_MSP_ACTIVITIES.length == 4,
                "S5: single source of truth has all 4 embedded MSP activities");
        for (String mspAct : CapturePolicy.EMBEDDED_ALIPAY_MSP_ACTIVITIES) {
            check(CapturePolicy.isEmbeddedAlipayMspActivity(mspAct), "S5: MSP activity recognized: " + mspAct);
        }
        check(!RuleEngine.mightBePaymentNotification(PKG_WECHAT, "张三", "昨晚吃饭花了50元"),
                "P2: WeChat private chat notification skipped by pre-screen before merchant rules");
        check(RuleEngine.mightBePaymentNotification(PKG_WECHAT, "微信支付", "微信支付凭证：¥18.50"),
                "P2: WeChat payment notification passes pre-screen");
        check(RuleEngine.mightBePaymentNotification(PKG_WECHAT, "服务通知", "微信支付凭证 付款成功 ¥9.90"),
                "P2: WeChat service payment notification passes pre-screen");
        check(!RuleEngine.mightBePaymentNotification(PKG_ALIPAY, "花呗", "花呗本月账单2500.00元，请按时还款"),
                "P2: Alipay bill reminder skipped by pre-screen");
        check(RuleEngine.mightBePaymentNotification(PKG_ALIPAY, "交易提醒", "你有一笔6.01元的支出"),
                "P2: Alipay transaction notification passes pre-screen");

        System.out.println("Bill detail triggers passed: "+count);
    }
}
