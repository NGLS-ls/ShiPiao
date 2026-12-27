package app.shipiao.autobk;

import java.util.List;

public final class PacketPointTest {
    public static void main(String[] args) {
        String raw = "1个红包共140元", clear = "1个红包共1.40元";
        List<String> base = List.of("朋友的红包", raw, "小陈 1.40元", "12:30");
        List<String> repaired = RuleEngine.restorePacketPoint(base, raw, List.of(clear));
        assert repaired.equals(List.of("朋友的红包", clear, "小陈 1.40元", "12:30"));
        assert base.get(1).equals(raw);
        assert RuleEngine.restorePacketPoint(base, raw, List.of(raw)) == base;
        assert RuleEngine.restorePacketPoint(base, raw, List.of("1个红包共14.00元")) == base;
        assert RuleEngine.restorePacketPoint(base, raw, List.of(clear, "2.00元")) == base;
        assert RuleEngine.restorePacketPoint(base, raw, List.of("2个红包共1.40元")) == base;
        List<String> changed = List.of("朋友的红包", "1个红包共141元", "小陈 1.40元", "12:30");
        assert RuleEngine.restorePacketPoint(changed, changed.get(1), List.of(clear)) == changed;
        List<String> conflict = List.of(raw, "小陈 1.41元", "12:30");
        assert RuleEngine.restorePacketPoint(conflict, raw, List.of(clear)) == conflict;
        List<String> trailing = List.of(raw, "小陈 1.40元", "12:30", "已退回");
        assert RuleEngine.restorePacketPoint(trailing, raw, List.of(clear)) == trailing;
        String shortRead = "红包金额4.97元,等待对方领取";
        String full = "红包金额74.97元,等待对方领取";
        String other = "红包金额24.97元,等待对方领取";
        List<String> waiting = List.of("朋友的红包", shortRead, "已退回");
        assert RuleEngine.verifyWaiting(waiting, shortRead, List.of(full, shortRead, full, full))
                .equals(List.of("朋友的红包", full, "已退回"));
        assert RuleEngine.verifyWaiting(waiting, shortRead, List.of(shortRead, full, full, shortRead)).isEmpty();
        assert RuleEngine.verifyWaiting(waiting, shortRead, List.of(other, full, full)).isEmpty();
        assert RuleEngine.verifyWaiting(waiting, shortRead, List.of()).isEmpty();
        assert RuleEngine.verifyWaiting(waiting, shortRead, List.of(shortRead, shortRead)).equals(waiting);
        assert RuleEngine.verifyWaiting(List.of(full), full, List.of(other, other, other)).isEmpty();
        assert RuleEngine.verifyWaiting(List.of(full), full, List.of(shortRead, shortRead, shortRead)).isEmpty();
        assert RuleEngine.verifyWaiting(List.of(full, full), full, List.of(full, full, full)).isEmpty();
        System.out.println("Packet decimal reread and conflict checks passed.");
    }
}
