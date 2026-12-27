package app.shipiao.autobk;

/** Times are relative to the first packet event. Never add an OCR run to a fixed sleep. */
public final class PacketTiming {
    private PacketTiming() {}

    public static long first(long age, boolean wholeDisplay, long event, long entry) {
        // Cross-app launches can animate the launcher behind the detail for several frames.
        boolean inApp = entry > 0 && event >= entry && event - entry <= 10_000;
        long target = !wholeDisplay ? 160 : inApp ? 185 : 350;
        return Math.max(0, target - age);
    }

    /** Negative means stop. Keep a late check for pages drawn without a content event. */
    public static long next(int captures, long age, long sinceRequest, boolean conservative, boolean packetText) {
        long target;
        switch (captures) {
            case 1: target = 550; break;
            case 2: target = 1450; break;
            case 3: if (!packetText) return -1; target = 5500; break;
            default: return -1;
        }
        long spacing = conservative ? 1050 : 380;
        return Math.max(0, Math.max(target - age, spacing - sinceRequest));
    }
}
