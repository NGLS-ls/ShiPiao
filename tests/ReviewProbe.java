import app.shipiao.autobk.*;
import app.shipiao.RelayHubUpdateCore;
import java.util.*;
import java.nio.file.*;
import java.time.*;
import java.io.File;
import static app.shipiao.autobk.ParsedRecord.*;

public class ReviewProbe {
  static final String W=PKG_WECHAT,A=PKG_ALIPAY,N=CH_ACCESSIBILITY,O=CH_OCR;
  static final Set<String> BOTH=Set.of(W,A);
  static final RuleEngine e=new RuleEngine();
  static final long T=Instant.parse("2026-12-26T04:00:00Z").toEpochMilli();
  static ParsedRecord p(String pkg,String cls,String ch,long t,String...lines){
    return e.parse(new CaptureEvent(pkg,cls,List.of(lines),ch,t),BOTH);
  }
  static ParsedRecord n(String pkg,String title,String body){
    return e.parseNotification(pkg,title,body,T,BOTH);
  }
  static String show(ParsedRecord r){return r==null?"none":r.type+"/"+r.currency+"/"+r.amountFen;}
  static int count;
  static void row(String id,String label,String expect,Object result){
    String got=result instanceof ParsedRecord ? show((ParsedRecord)result):result==null?"none":result.toString();
    if(!expect.equals(got)) throw new AssertionError(id+" "+label+" expected "+expect+" got "+got);
    count++;
  }
  static Object decision(DedupCache d,ParsedRecord r,boolean showing){
    return d.evaluateAndRecord(r,10000L,true,showing);
  }
  static File ledger(String name,String txns)throws Exception{
    File f=Files.createTempDirectory("shipiao-probe-").resolve(name+".json").toFile();
    LedgerCodec.writeUtf8Atomic(f,"{\"version\":3,\"methods\":[],\"txns\":"+txns+",\"rates\":{\"CNY\":1}}");
    return f;
  }
  static List<?> list(File f,String k)throws Exception{return (List<?>)MiniJson.parseObject(LedgerCodec.readUtf8(f)).get(k);}
  static String update(String field) {
    String doc="{\"status\":\"update_available\",\"latest_version\":\"1.0.3\","+field+"}";
    return String.valueOf(RelayHubUpdateCore.evaluateCheckResponse(200,doc,"1.0.2").get("status"));
  }
  static BillImageParser scan(String... lines){
    return BillImageParser.parse(List.of(lines),e,T);
  }
  static void screenshots() throws Exception {
    String month="2026年12月 支出¥23.26 收入¥20.17", day="12月26日 ";
    BillImageParser bills=scan("账单","筛选交易 查找交易 收支统计",month,
      "微信红包发给朋友 -1.40","12月27日 04:44","微信红包-发给朋友 -0.08","12月27日04:20",
      "微信红包发给朋友 -0.06","12月27日04:12","微信红包-来自朋友 +0.06","12月27日 04:12",
      "微信红包-发给朋友 -0.05",day+"23:19","微信红包-发给朋友 -0.01",day+"22:55",
      "微信红包-发给朋友 -0.50",day+"09:32","微信红包发给朋友 -1.00",day+"09:30","微信红包-发给朋友 -0.01");
    row("IMG01","only complete rows","8",bills.rows.size());
    row("IMG02","incomplete item","1",bills.skipped);
    row("IMG03","income at same minute","income/CNY/6",bills.rows.get(3));
    row("IMG04","debit at same minute","expense/CNY/6",bills.rows.get(2));
    row("IMG05","expense sum","310",bills.rows.stream().filter(r->r.type.equals(TYPE_EXPENSE)).mapToLong(r->r.amountFen).sum());
    row("IMG06","date from section","2026-12-26T09:30:00.000",LedgerCodec.formatIso(bills.rows.get(7).timestampMs));
    File f=ledger("imagebatch","[]");
    for(ParsedRecord r:bills.rows){
      if(CapturePolicy.mayAutoCommit(r) || !LedgerCodec.appendRecordToFile(f,r,true).success)throw new AssertionError("image write");
    }
    row("IMG07","batch ledger","8",list(f,"txns").size());
    row("IMG08","balance","-3.04",((Map<?,?>)list(f,"methods").get(0)).get("balance"));
    ParsedRecord replay=scan(month,"微信红包发给朋友 -1.00",day+"09:30").rows.get(0);
    row("IMG09","reimport same minute","true",LedgerCodec.hasSimilar(f,replay,10000));
    ParsedRecord separate=scan(month,"微信红包发给朋友 -1.00",day+"09:31").rows.get(0);
    row("IMG10","two distinct same-value gifts","false",LedgerCodec.hasSimilar(f,separate,10000));
    ParsedRecord receipt=scan("微信红包发给朋友","-1.00","当前状态 支付成功","红包详情 查看",
        "支付时间 2026年12月26日09:30:43","支付方式 零钱","交易单号 1234567890123 456789012345678901","23456","商户单号 1234567890000").rows.get(0);
    row("IMG11","wrapped trade ID","123456789012345678901234567890123456",receipt.tradeNo);
    row("IMG12","receipt time","2026-12-26T09:30:43.000",LedgerCodec.formatIso(receipt.timestampMs));
    row("IMG13","list-detail overlap","true",LedgerCodec.hasSimilar(f,receipt,10000));
    row("IMG14","summary excluded","0",scan("账单",month,"合计 -23.26",day+"12:00").rows.size());
    row("IMG15","not a valid time","0",scan("账单",month,"门店 -2.99",day+"09:301").rows.size());
    row("IMG16","bad date","0",scan("账单","2026年2月","门店 -9.99","2月30日 13:00").rows.size());
    row("IMG17","conflicting sign","0",scan("账单",month,"微信红包-来自小明 -0.01",day+"12:00").rows.size());
    row("IMG18","failed status","0",scan("账单",month,"商家 交易失败 -50.00",day+"12:00").rows.size());
    BillImageParser shops=scan("支付宝账单","星巴克 -28.00","12-25 16:05","工资 +1,234.56","12-25 12:08");
    row("IMG19","ordinary merchants","2",shops.rows.size());
    row("IMG20","account source",A,shops.rows.get(0).sourcePkg);
    row("IMG21","merchant category","drink",shops.rows.get(0).category);
    row("IMG22","salary","income/CNY/123456",shops.rows.get(1));
    row("IMG23","payment detail","expense/CNY/1850",scan("微信支付","支付成功","¥18.50","商户名称：咖啡店").rows.get(0));
    row("IMG24","alipay detail","expense/CNY/1850",scan("支付宝","付款成功","¥18.50","商家名称：咖啡店").rows.get(0));
    row("IMG25","direct packet","income/CNY/5",scan("朋友的红包","0.05.","已存入零钱,可用于发红包").rows.get(0));
    row("IMG26","no live list expansion","none",p(W,"WalletBillListUI",O,T,"账单",month,"门店 -1.00",day+"09:30"));
    row("IMG27","unknown source","local.image",scan("账单","商店 -3.50","2026-12-25 12:00").rows.get(0).sourcePkg);
    row("IMG28","no footer without amount","0",scan("账单","账户余额 ¥525.00",day+"15:21").rows.size());
    row("IMG29","inconsistent fallback","false",bills.canReplaceWith(shops));
    row("IMG30","ignore partial row","0",scan("账单","微信红包-来自小明 +2.00").rows.size());
  }
  public static void main(String[] args)throws Exception {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
    screenshots();
    String pay="支付成功", money="¥18.50",ex="expense/CNY/1850",wx="WalletPayUI",ap="PaySuccessActivity";

    row("S01","outside whitelist","none",n("example.other","微信支付",pay+money));
    row("S02","disabled WeChat","none",e.parseNotification(W,"微信支付",pay+money,T,Set.of(A)));
    row("S03","WeChat ordinary notification","none",n(W,"小明",pay+money));
    row("S04","WeChat pay notification",ex,n(W,"微信支付",pay+money));
    row("S05","Alipay notification",ex,n(A,"支付宝","付款成功18.50元"));
    row("S06","WeChat chat nodes","none",p(W,"ChattingUI",N,T,"群聊",pay,money));
    row("S07","Alipay checkout","none",p(A,"CashierActivity",N,T,"付款方式","立即支付",money));
    row("S08","Alipay upcoming reminder","none",n(A,"还款提醒","明天付款给商家18.50元"));
    row("S09","WeChat failed payment","none",p(W,wx,N,T,"支付失败",money));
    row("S10","WeChat pending transfer","none",p(W,"RemittanceUI",N,T,"转账已发起","待对方确认收款",money));
    row("S11","Alipay processing","none",p(A,ap,N,T,"支付中",money));
    row("S12","WeChat cancelled + historic success","none",p(W,wx,N,T,"当前状态 已取消","上次支付成功",money));
    row("S13","Alipay receipt","income/CNY/1850",n(A,"支付宝","收款成功18.50元"));
    row("S14","WeChat receipt","income/CNY/1850",n(W,"微信收款助手","收款成功18.50元"));
    row("M01","WeChat node ungrouped","expense/CNY/123456",p(W,wx,N,T,pay,"¥1234.56"));
    row("M02","Alipay OCR ungrouped","expense/CNY/123456",p(A,ap,O,T,pay,"¥1234.56"));
    row("M03","WeChat notification ungrouped","expense/CNY/123456",n(W,"微信支付","支付成功¥1234.56"));
    row("M04","WeChat grouped","expense/CNY/123456",p(W,wx,N,T,pay,"¥1,234.56"));
    row("M05","Alipay original and net",ex,p(A,ap,N,T,pay,"原价¥28.50 实付¥18.50"));
    row("M06","Alipay OCR USD cannot imply CNY","none",p(A,ap,O,T,pay,"$18.50"));
    row("M07","WeChat positive signed bill","income/CNY/1850",p(W,"BillUI",N,T,"账单详情","+¥18.50"));
    row("M08","Alipay partial refund","income/CNY/500",p(A,"BillActivity",N,T,"账单详情","支付金额¥100.00","退款成功¥5.00"));
    row("M09","WeChat OCR decimal comma",ex,p(W,wx,O,T,pay,"¥18,50"));
    row("M10","Alipay OCR lookalikes",ex,p(A,ap,O,T,pay,"¥I8.5O"));
    row("M11","WeChat item contains 5G",ex,n(W,"微信支付","5G流量包支付成功18.50元"));
    row("M12","WeChat pending transfer in chat","none",p(W,"ChattingUI",N,T,"向你转账","待收款",money));
    ParsedRecord timed=p(A,ap,N,T,pay,money,"创建时间 2026-12-24 09:00:00","付款时间 2026-12-26 12:00:00");
    row("T01","paid vs created","0",(timed.timestampMs-T)/1000);
    ParsedRecord old=p(W,wx,N,T,pay,money,"支付时间 2026-12-25 09:00:00");
    ParsedRecord echo=e.parseNotification(W,"微信支付",pay+money,T+500,BOTH);
    DedupCache d=new DedupCache(); decision(d,old,false); d.markSettled(old);
    row("T02","no ID two channels 500ms apart, old paid time","POSSIBLE_DUPLICATE",decision(d,echo,false));
    String id="交易单号 42000000123456",id2="交易单号 42000000123457";
    ParsedRecord one=p(W,wx,N,T,pay,money,id), two=p(W,wx,N,T+400,pay,money,id2);
    d=new DedupCache(); decision(d,one,false);
    row("D01","same trade ID","SKIP_TRADE_NO",decision(d,one,false));
    row("D02","distinct IDs 400ms apart with UI visible","ACCEPT",decision(d,two,true));
    d=new DedupCache(); decision(d,one,false);
    row("D03","distinct IDs 400ms apart before settling","ACCEPT",decision(d,two,false));
    File f=ledger("replay","[]");
    LedgerCodec.appendRecordToFile(f,one,true);
    row("D04","exact ID replay on disk","true",LedgerCodec.appendRecordToFile(f,one,true).duplicate);
    ParsedRecord ali=p(A,ap,N,T,pay,"¥39.00","订单号 42000000123456");
    row("D05","different provider same number","false",LedgerCodec.appendRecordToFile(f,ali,true).duplicate);
    File memo=ledger("memo","[]");
    ParsedRecord unrelated=p(A,ap,N,T,pay,"¥11.00");
    LedgerCodec.appendRecordToFile(memo,unrelated.withEdits("expense",1100,"daily","sample","ref-4200000012345699",STATUS_PENDING),true);
    row("D06","substring in unrelated memo","false",LedgerCodec.appendRecordToFile(memo,one,true).duplicate);
    File restart=ledger("restart","[]");
    for(int i=0;i<2;i++){
      ParsedRecord r=p(W,wx,N,T+i*1000,pay,money);
      if(decision(new DedupCache(),r,false)==DedupCache.Decision.ACCEPT)
        LedgerCodec.appendRecordToFile(restart,r,true);
    }
    row("D07","no ID same receipt after cache reset, rows","1",list(restart,"txns").size());
    row("D08","same replay, CNY balance","-18.5",((Map<?,?>)list(restart,"methods").get(0)).get("balance"));
    File bal=ledger("balance","[]");
    LedgerCodec.appendRecordToFile(bal,p(W,wx,N,T,pay,"¥1234.56"),true);
    row("B01","ungrouped CNY balance","-1234.56",((Map<?,?>)list(bal,"methods").get(0)).get("balance"));
    for(int width=1;width<=8;width++){
      String digits="12345678".substring(0,width);
      row("W0"+width,"CNY integer digits "+width,"expense/CNY/"+digits+"56",p(W,wx,N,T,pay,"¥"+digits+".56"));
    }
    ParsedRecord recent=p(W,wx,N,T,pay,money,"支付时间 2026-12-26 11:59:30");
    d=new DedupCache();decision(d,recent,false);d.markSettled(recent);
    row("T03","same capture sequence, 30s old receipt","POSSIBLE_DUPLICATE",decision(d,echo,false));
    File tf=ledger("transfer","[]");
    ParsedRecord transfer=p(A,ap,N,T,"花呗还款成功",money);
    LedgerCodec.appendRecordToFile(tf,transfer,true);
    row("B02","transfer with no destination, adjusted flag","false",((Map<?,?>)list(tf,"txns").get(0)).get("adjusted"));
    row("B03","merchant memory from another source must not select wx account","",new RuleEngine((RuleEngine.MerchantMemory)key->new RuleEngine.MerchantRule("daily","wx","")).parse(new CaptureEvent(A,ap,List.of(pay,"商户名称：桃子店",money),N,T),BOTH).accountId);
    String fields="\"filename\":\"Other.exe\",\"download_url\":\""+RelayHubUpdateCore.BASE_URL+"/dl/Other.exe\"";
    String win="{\"platform\":\"windows\",\"install_mode\":\"portable\","+fields+"}";
    row("U01","windows matched_asset","error",update("\"matched_asset\":"+win));
    row("U02","windows assets list","error",update("\"assets\":["+win+"]"));
    row("U03","windows assets and top-level fallback","error",update("\"assets\":["+win+"],"+fields));
    row("U04","windows legacy asset","error",update("\"asset\":"+win));
    // S4 regressions: strict SemVer regex, canonical child path, anti-downgrade versionCode
    row("U05","valid semver plain","true",RelayHubUpdateCore.isValidSemVer("1.2.3"));
    row("U06","valid semver v-prefix prerelease","true",RelayHubUpdateCore.isValidSemVer("v1.2.3-rc.1"));
    row("U07","reject path traversal version","false",RelayHubUpdateCore.isValidSemVer("1.2.3/../../evil"));
    row("U08","reject short version","false",RelayHubUpdateCore.isValidSemVer("1.2"));
    String badVerDoc="{\"status\":\"update_available\",\"latest_version\":\"1.0.9/../../evil\","
        +"\"asset\":{\"filename\":\"ShiPiao.apk\",\"download_url\":\""+RelayHubUpdateCore.BASE_URL+"/dl/ShiPiao.apk\"}}";
    row("U09","evaluateCheckResponse rejects invalid latest_version","error",
        String.valueOf(RelayHubUpdateCore.evaluateCheckResponse(200,badVerDoc,"1.0.2").get("status")));
    File tmpUpdatesDir=Files.createTempDirectory("shipiao-upd-s4-").toFile();
    row("U10","canonical child inside updatesDir","true",
        RelayHubUpdateCore.isCanonicalChild(tmpUpdatesDir,new File(tmpUpdatesDir,"ShiPiao-1.2.0.apk")));
    row("U11","canonical child rejects parent traversal","false",
        RelayHubUpdateCore.isCanonicalChild(tmpUpdatesDir,new File(tmpUpdatesDir,"../escape.apk")));
    row("U12","anti-downgrade allows higher versionCode","true",RelayHubUpdateCore.isUpgradeVersionCode(13,12));
    row("U13","anti-downgrade rejects equal versionCode","false",RelayHubUpdateCore.isUpgradeVersionCode(12,12));
    row("U14","anti-downgrade rejects lower versionCode","false",RelayHubUpdateCore.isUpgradeVersionCode(11,12));

    String detail="com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewDetailUI";
    for(String ch:List.of(N,O)){
      row("P01","own income vs group total","income/CNY/123",
        p(W,detail,ch,T,"小王的红包","1.23 元","已存入零钱，可直接使用","已领取3/3个，共88.00元","李四","60.00元"));
      row("P02","other people claimed all","none",p(W,detail,ch,T,"群红包","已抢完","3个红包共88.00元","20.00元"));
      row("P03","outgoing pending","expense/CNY/888",p(W,detail,ch,T,"发出的红包","1个红包共8.88元","等待对方领取"));
      row("P04","outgoing claimed","expense/CNY/8800",p(W,detail,ch,T,"你发的红包","已领取2/3个，共65.00/88.00元","领取记录","50.00元"));
      row("P05","claimed but no own amount","none",p(W,detail,ch,T,"微信红包","已存入零钱","3个红包共88.00元","领取记录","33.00元"));
      row("P06","not received yet","none",p(W,detail,ch,T,"收到的红包","¥18.50","待领取"));
      row("P07","compose","none",p(W,"LuckyMoneyNewPrepareUI",ch,T,"发出的红包","红包金额10.00元","塞钱进红包"));
      row("P08","ambiguous","none",p(W,detail,ch,T,"微信红包","已存入零钱","2.20元","3.30元"));
      row("P09","chat copy","none",p(W,"ChattingUI",ch,T,"发出的红包","1个红包共8.88元","等待对方领取"));
      row("P19","waiting with refund notice","expense/CNY/100",p(W,detail,ch,T,"小李的红包","恭喜发财，大吉大利",
          "红包金额1.00元，等待对方领取","未领取的红包，将于24小时后发起退款"));
      row("P20","still loading","none",p(W,detail,ch,T,"小李的红包","恭喜发财，大吉大利",
          "未领取的红包，将于24小时后发起退款"));
      row("P21","actually refunded","none",p(W,detail,ch,T,"红包金额1.00元，等待对方领取","已退回"));
      row("P22","toast must not trigger","none",p(W,detail,ch,T,"已记账: ¥1.00 （社交）","红包金额1.00元，等待对方领取"));
      row("P10","expired","none",p(W,detail,ch,T,"发出的红包","1个红包共8.88元","已过期"));
    }
    String[] bill={"微信红包-发给测试用户","-0.05","当前状态","支付成功","红包详情","支付时间",
        "2026-12-25 12:30:00","支付方式","零钱","交易单号","42000000112233445566","商户单号","9999000011112222"};
    String selected="SelectedPacketImage";
    ParsedRecord image=p(W,selected,CH_IMAGE,T,bill);
    row("B01","selected payment receipt","expense/CNY/5",image);
    row("B02","never auto-post selected receipt","false",CapturePolicy.mayAutoCommit(image));
    row("B03","bill keeps transaction ID","42000000112233445566",image.tradeNo);
    row("B04","bill keeps transaction time","true",image.timestampMs < T);
    row("B05","native bill","expense/CNY/5",p(W,"WalletBillDetailUI",O,T,bill));
    row("B06","webview remains excluded","none",p(W,"MMWebViewUI",O,T,bill));
    row("B07","manual detail","expense/CNY/5",p(W,selected,CH_IMAGE,T,"小明的红包","红包金额0.05元,等待对方领取"));
    row("B08","manual receipt with group amounts","income/CNY/5",p(W,selected,CH_IMAGE,T,"微信红包","0.05元","已存入零钱","3个红包共88.00元"));
    row("B09","receipt keys","true",image.isPacket() && "social".equals(image.category));
    String[] alt=bill.clone();
    alt[1]="+0.05";
    row("B10","outgoing ambiguous sign","none",p(W,selected,CH_IMAGE,T,alt));
    alt[1]="-0.05"; alt[3]="已退款";
    row("B11","refunded bill","none",p(W,selected,CH_IMAGE,T,alt));
    alt[3]="支付成功"; alt[4]="红包封面";
    row("B12","missing receipt field","none",p(W,selected,CH_IMAGE,T,alt));
    alt[4]="红包详情"; alt[0]="微信红包-来自好友";
    row("B13","source conflicts with sign","none",p(W,selected,CH_IMAGE,T,alt));
    row("B14","no live WebView screenshots","false",CapturePolicy.allowScreenshot(W,"MMWebViewUI"));
    alt=bill.clone(); alt[7]="支付万式";
    row("B15","grey label OCR","expense/CNY/5",p(W,selected,CH_IMAGE,T,alt));
    row("B16","typo only for OCR","none",p(W,"WalletBillDetailUI",N,T,alt));
    for (String channel : List.of(O,CH_IMAGE)) {
      String scene = channel.equals(O) ? detail : selected;
      String receipt = "已存入零钱,可用于发红紅包〉";
      ParsedRecord received = p(W,scene,channel,T,"朋友的红包","0.05.",receipt,"回复表情到聊天");
      row("R01","gold amount with OCR dot","income/CNY/5",received);
      row("R02","income category","redpacket",received.category);
      row("R03","extra digit not a unit","none",p(W,scene,channel,T,"0.05.2",receipt));
      row("R04","two personal amounts","none",p(W,scene,channel,T,"0.05.","0.06元",receipt));
      row("R05","no receipt","none",p(W,scene,channel,T,"朋友的红包","0.05.","可用于发红包"));
      row("R06","ignore group total","income/CNY/5",p(W,scene,channel,T,"0.05.",receipt,"3个红包共20.00元","10.00元"));
      row("R07","receipt label OCR","income/CNY/5",p(W,scene,channel,T,"0.05.","已存入零线，可用于发红包〉"));
      String header="小明的红包", total="1个红包共0.05元", person="小方 0.05元", time="04:10";
      ParsedRecord claimed=p(W,scene,channel,T,header,"恭喜发财",total,person,time);
      row("R08","claimed direct packet","expense/CNY/5",claimed);
      row("R09","always require review","false",CapturePolicy.mayAutoCommit(claimed.withAccountId("wx")));
      row("R10","no time","none",p(W,scene,channel,T,header,total,person));
      row("R11","missing header","none",p(W,scene,channel,T,total,person,time));
      row("R12","participant mismatch","none",p(W,scene,channel,T,header,total,"小方 0.06元",time));
      row("R13","not a direct packet","none",p(W,scene,channel,T,header,"2个红包共0.05元",person,time));
      row("R14","group","none",p(W,scene,channel,T,header,"群红包",total,person,time));
      row("R15","my own amount is income","income/CNY/5",p(W,scene,channel,T,header,"0.05.",receipt,total,person,time));
      row("R16","missing amount above receipt","none",p(W,scene,channel,T,header,receipt,total,person,time));
      row("R17","partial refund blocked","none",p(W,scene,channel,T,header,total,person,time,"已退款"));
      row("R18","total alone","none",p(W,scene,channel,T,header,total));
      row("R19","multiple rows","none",p(W,scene,channel,T,header,total,person,time,person,time));
    }
    row("R20","no correction for nodes","none",p(W,detail,N,T,"0.05.","已存入零钱"));
    row("R21","no correction in chat","none",p(W,"ChattingUI",O,T,"微信红包","0.05.","已存入零钱"));
    alt=bill.clone(); alt[0]="微信红包发给测试";
    row("R22","OCR lost title separator","expense/CNY/5",p(W,selected,CH_IMAGE,T,alt));
    row("R23","native bill OCR","expense/CNY/5",p(W,"WalletBillDetailUI",O,T,alt));
    row("R24","strict node header","none",p(W,"WalletBillDetailUI",N,T,alt));
    alt[1]="0.05";
    row("R25","no sign","none",p(W,selected,CH_IMAGE,T,alt));
    alt[0]="微信红包-来自朋友"; alt[1]="+0.05"; alt[3]="已存入零钱"; alt[5]="领取时间";
    row("R26","credit bill","income/CNY/5",p(W,selected,CH_IMAGE,T,alt));
    alt[1]="-0.05";
    row("R27","credit bill sign conflict","none",p(W,selected,CH_IMAGE,T,alt));
    row("R28","mixed traditional label","expense/CNY/8",p(W,detail,O,T,"|红包金額0.08元,等待对方领取"));
    row("R29","retry native bill detail","true",CapturePolicy.wechatBillDetail(W,"WalletBillDetailUI"));
    row("R30","never retry generic webview","false",CapturePolicy.wechatBillDetail(W,"MMWebViewUI"));
    row("R31","never retry payment list","false",CapturePolicy.wechatBillDetail(W,"WalletBillListUI"));
    row("R32","reject conflicting headers","none",p(W,selected,CH_IMAGE,T,"微信红包-来自朋友","微信红包发给好友","-0.05","当前状态","支付成功","红包详情","支付时间","支付方式","交易单号"));
    row("R33","grey label on scaled capture","expense/CNY/8",p(W,detail,O,T,"|红包金颜0.08元,等待对方领取"));
    row("R34","label correction requires full status","none",p(W,detail,O,T,"|红包金颜0.08元","等待对方领取"));
    alt=bill.clone(); alt[4]="红包详信 查看";
    row("R35","low contrast bill label","expense/CNY/5",p(W,selected,CH_IMAGE,T,alt));
    row("R36","no bill label correction for nodes","none",p(W,"WalletBillDetailUI",N,T,alt));
    row("R37","isolated OCR comma and grey glyphs","expense/CNY/3749",p(W,detail,O,T,"红包全颜37,49元,等传对方领取"));
    row("R38","gold unit as comma","income/CNY/304",p(W,detail,O,T,"3.04,","已存入零钱"));
    row("R39","missing decimal cannot scale by 100","none",p(W,detail,O,T,"红包金额304元,等待对方领取"));
    row("R40","partial cent must not round","none",p(W,detail,O,T,"3.0元","已存入零钱"));
    row("R41","no grey glyph correction in nodes","none",p(W,detail,N,T,"红包全颜37,49元,等传对方领取"));
    row("R42","claimed with incomplete unit","expense/CNY/401",p(W,detail,O,T,"朋友的红包","1个红包4.01元","小陈 4.01テ","12:38"));
    row("R43","two amounts must still agree","none",p(W,detail,O,T,"朋友的红包","1个红包4.01元","小陈 4.00元元","12:38"));
    row("R44","no evidence for claimant","none",p(W,detail,O,T,"朋友的红包","1个红包4.01元","小陈 4.01元元"));
    row("R45","no group fallback","none",p(W,detail,O,T,"朋友的红包","2个红包4.01元","小陈 4.01元元","12:38"));
    row("R46","returned money","none",p(W,detail,O,T,"红包全颜37,49元,等传对方领取","已退回"));
    row("R47","gold glyph needs strong receipt","none",p(W,detail,O,T,"168.67A","已存入零钱"));
    row("R48","gold glyph with full receipt","income/CNY/16867",p(W,detail,O,T,"168.67A","已存入零钱,可用于发红包"));
    row("R49","untrusted receipt fragment","none",p(W,detail,O,T,"93.71.","已存入雯钱"));
    row("R50","full deposit phrase","income/CNY/9371",p(W,detail,O,T,"93.71.","已存入雯钱,可用于发红包"));
    row("R51","do not repair mismatched digits","none",p(W,detail,O,T,"朋友的红包","1个红包共140元","小陈 1.40元","09:38"));
    row("T01","first capture accounts for node work","40",PacketTiming.first(120,false,1000,0));
    row("T02","late root ready","0",PacketTiming.first(400,true,1000,0));
    row("T10","full screen animation margin","230",PacketTiming.first(120,true,1000,0));
    row("T11","within app after preview","65",PacketTiming.first(120,true,1000,750));
    row("T12","stale hint","230",PacketTiming.first(120,true,12000,750));
    row("T03","second target not sleep after OCR","90",PacketTiming.next(1,460,300,false,false));
    row("T04","longer platform throttle","750",PacketTiming.next(1,460,300,true,false));
    row("T05","retry immediately if past target","0",PacketTiming.next(1,840,680,false,false));
    row("T06","delayed first frame","320",PacketTiming.next(1,850,60,false,false));
    row("T07","silent late redraw","3800",PacketTiming.next(3,1700,250,false,true));
    row("T08","no packet cue","-1",PacketTiming.next(3,1700,250,false,false));
    row("T09","bounded work","-1",PacketTiming.next(4,6000,500,false,true));
    row("P38","same window child pane","true",CapturePolicy.paneUpdate("android.widget.FrameLayout"));
    row("P39","generic view pane","true",CapturePolicy.paneUpdate("android.view.View"));
    row("P40","pane alone cannot authorize","false",CapturePolicy.allowedScene(W,"android.widget.FrameLayout"));
    row("P41","popup must invalidate","false",CapturePolicy.paneUpdate("android.widget.PopupWindow"));
    row("P42","chat must invalidate","false",CapturePolicy.paneUpdate("com.tencent.mm.ui.chatting.ChattingUI"));
    String greyLine="|红包全额0.01 元,等待对方领取";
    row("P28","one cent OCR detail","expense/CNY/1",p(W,detail,O,T,greyLine,"未领取的红包,将于24小时后发起退款"));
    row("P29","two OCR label errors","expense/CNY/1",p(W,detail,O,T,"红包全额0.01元，等侍对方领取"));
    row("P30","do not infer amount on native nodes","none",p(W,detail,N,T,greyLine));
    row("P31","outside red packet detail","none",p(W,"WalletPayUI",O,T,"微信红包",greyLine));
    row("P32","ambiguous direction","none",p(W,detail,O,T,"已存入零钱",greyLine));
    row("P33","no guessing digits","none",p(W,detail,O,T,"红包全额0.0I元,等待对方领取"));
    row("P34","conflicting totals","none",p(W,detail,O,T,greyLine,"红包金额0.50元,等待对方领取"));
    row("P35","refund","none",p(W,detail,O,T,greyLine,"已退回"));
    row("P36","missing direction","none",p(W,detail,O,T,"红包全额0.01元","等待对方领取"));
    row("P37","chat copy","none",p(W,"ChattingUI",O,T,greyLine));
    row("P27","balance toast","none",p(W,detail,O,T,"已记账 ¥1.00 · 已同步余额","红包金额1.00元，等待对方领取"));
    row("P23","outgoing OCR grey line","expense/CNY/100",p(W,detail,O,T,"小李的红包",
        "|红包金额1.00元,等侍对方领取","未领取的红包,将于24小时后发起退款"));
    row("P24","typo only in OCR","none",p(W,detail,N,T,"红包金额1.00元,等侍对方领取"));
    row("P25","typo not standalone","none",p(W,detail,O,T,"红包金额1.00元","等侍对方领取"));
    row("P26","typo not on chat","none",p(W,"ChattingUI",O,T,"红包金额1.00元,等侍对方领取"));
    row("P17","OCR misread in detail","income/CNY/1850",p(W,detail,O,T,"微信红包","18.50元","已存入零线","3个红包共88.00元"));
    row("P18","misread outside detail","none",p(W,"ChattingUI",O,T,"微信红包","18.50元","已存入零线"));
    row("G01","detail gate","true",CapturePolicy.allowScreenshot(W,detail));
    row("G02","negative gate","false",CapturePolicy.allowScreenshot(A,"LauncherActivity"));
    row("G03","unknown gate","false",CapturePolicy.allowScreenshot(W,"WebViewUI"));
    row("G04","pwd gate","false",CapturePolicy.allowScreenshot(W,"WalletPwdUI"));
    row("G05","wrong provider","false",CapturePolicy.allowScreenshot(A,detail));
    File packet=ledger("packets","[]");
    ParsedRecord gift=p(W,detail,N,T,"已存入零钱","1.23元");
    row("P11","gift candidate confirmed","true",LedgerCodec.appendRecordToFile(packet,gift,true).adjusted);
    ParsedRecord again=p(W,detail,O,T+20000,"已存入零钱","1.23元");
    row("P12","reopening after cooldown needs confirmation","true",LedgerCodec.hasSimilar(packet,again,10000));
    row("P13","replay cannot credit twice","false",LedgerCodec.appendRecordToFile(packet,again,true).success);
    row("P14","confirmed independent gift","true",LedgerCodec.appendRecordToFile(packet,again.withPossibleDuplicate(true),true,true,10000).success);
    row("P15","balance","2.46",((Map<?,?>)list(packet,"methods").get(0)).get("balance"));
    row("P16","OCR confirmation only","false",CapturePolicy.mayAutoCommit(again));
    row("X01","bad cents","none",p(W,wx,N,T,pay,"¥1234.567"));
    row("X02","bad grouping","none",p(W,wx,N,T,pay,"¥12,34.56"));
    row("X03","different same-number amount","false",LedgerCodec.appendRecordToFile(f,p(W,wx,N,T,pay,"¥99.00",id),true).success);
    row("X04","category from ledger","书店",LedgerCodec.categoryOptions(Map.of("cats",Map.of("expense",List.of("cat_books"),
       "custom",Map.of("cat_books",List.of("书店","tag","#ffffff")))), "expense").get("cat_books"));
    ParsedRecord live=p(W,wx,N,T,pay,"商户名称：咖啡店",money,"支付时间 2026-12-26 12:00:00",id).withAccountId("wx");
    row("X05","fresh payment confirmed account","true",CapturePolicy.mayAutoCommit(live));
    row("X06","stale draft never auto-committed","false",CapturePolicy.mayAutoCommit(ParsedRecord.fromMap(live.toMap())));
    row("X07","invalid paid time","false",CapturePolicy.mayAutoCommit(p(W,wx,N,T,pay,"商户名称：咖啡店",money,"支付时间 2026-13-05 12:00:00",id).withAccountId("wx")));
    row("X08","conflicting unlabelled values","none",p(W,wx,N,T,pay,money,"¥25.60"));
    row("X09","trade before merchant","42000000123456",p(W,wx,N,T,pay,money,"商户单号 1234567890123",id).tradeNo);
    RuleEngine bound = new RuleEngine((RuleEngine.MerchantMemory) key ->
          new RuleEngine.MerchantRule("redpacket","wx",""));
    for(String ch: List.of(N,O)) {
      ParsedRecord received=bound.parse(new CaptureEvent(W,detail,List.of("已存入零钱","1.23元",id,
              "领取时间 2026-12-26 11:59:30"),ch,T),BOTH);
      row("P19","bound recent receipt "+ch,String.valueOf(ch.equals(N)),CapturePolicy.mayAutoCommit(received));
      ParsedRecord sent=bound.parse(new CaptureEvent(W,detail,List.of("发出的红包","1个红包共8.88元",
              "等待对方领取",id2,"发出时间 2026-12-26 11:59:30"),ch,T),BOTH);
      row("P20","bound recent outgoing "+ch,String.valueOf(ch.equals(N)),CapturePolicy.mayAutoCommit(sent));
      row("P21","suspected duplicate "+ch,"false",CapturePolicy.mayAutoCommit(sent.withPossibleDuplicate(true)));
    }
    System.out.println("Review and red packet regression cases passed: "+count);
  }
}
