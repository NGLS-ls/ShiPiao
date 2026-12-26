import app.shipiao.autobk.*;
import java.util.*;
import java.nio.file.*;
import java.io.File;

/** Fixtures transcribed from the mock payment activities installed on the emulator. */
public class MockPayments {
    public static void main(String[] args)throws Exception {
        Set<String> apps=Set.of(ParsedRecord.PKG_ALIPAY,ParsedRecord.PKG_WECHAT);
        RuleEngine engine=new RuleEngine((RuleEngine.CategoryMemory)k->null);
        long now=System.currentTimeMillis();
        ParsedRecord wx=engine.parse(new CaptureEvent(ParsedRecord.PKG_WECHAT,"WalletPayUI",List.of(
            "mock-wechat","支付成功","瑞幸咖啡","¥18.50","交易单号：4200009911223344","完成"),ParsedRecord.CH_ACCESSIBILITY,now),apps);
        ParsedRecord ali=engine.parse(new CaptureEvent(ParsedRecord.PKG_ALIPAY,"PaySuccessActivity",List.of(
            "mock-alipay","支付成功","付款给 麦当劳","¥37.10","订单号：2026122422001499999","完成"),ParsedRecord.CH_ACCESSIBILITY,now),apps);
        assert wx!=null && wx.amountFen==1850 && wx.merchant.equals("瑞幸咖啡");
        assert ali!=null && ali.amountFen==3710 && ali.merchant.contains("麦当劳");
        File f=Files.createTempDirectory("shipiao-tests").resolve("book.json").toFile();
        LedgerCodec.writeUtf8Atomic(f,"{\"version\":3,\"methods\":[],\"txns\":[],\"rates\":{\"CNY\":1,\"USD\":7.42}}");
        assert LedgerCodec.appendRecordToFile(f,wx,true).success;
        assert LedgerCodec.appendRecordToFile(f,ali,true).success;
        assert LedgerCodec.appendRecordToFile(f,wx,true).duplicate;
        Map<String,Object> data=MiniJson.parseObject(LedgerCodec.readUtf8(f));
        List<?> accounts=(List<?>)data.get("methods");
        assert accounts.size()==2 && ((List<?>)data.get("txns")).size()==2;
        assert ((Number)((Map<?,?>)accounts.get(0)).get("balance")).doubleValue()==-18.50;
        assert ((Number)((Map<?,?>)accounts.get(1)).get("balance")).doubleValue()==-37.10;
        LedgerCodec.writeUtf8Atomic(f,"{\"version\":3,\"methods\":[{\"id\":\"usd\",\"currency\":\"USD\",\"balance\":10}],\"txns\":[],\"rates\":{\"CNY\":1,\"USD\":7.42}}");
        assert LedgerCodec.appendRecordToFile(f,ali.withAccountId("usd"),true).success;
        accounts=(List<?>)MiniJson.parseObject(LedgerCodec.readUtf8(f)).get("methods");
        assert ((Number)((Map<?,?>)accounts.get(0)).get("balance")).doubleValue()==5;
        System.out.println("Mock WeChat and Alipay payments, deduplication, balance and FX passed.");
    }
}
