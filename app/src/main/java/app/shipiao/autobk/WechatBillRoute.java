package app.shipiao.autobk;

/** Keep only the current wallet step and lifecycle cursor. Never retain usage events or package names. */
final class WechatBillRoute {
    static final String SERVICES = "com.tencent.mm.plugin.mall.ui.MallIndexUIv2";
    static final String WALLET = "com.tencent.mm.framework.app.UIPageFragmentActivity";
    static final String WEB = "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI";
    static final long LIMIT_MS = 60_000;
    private int step;
    private long entered, lastResume;
    private boolean resumed, currentWeb, inWechat;
    private long cursor;
    private int occurrence;

    // Android may emit pause and resume in the same millisecond. Replay the boundary inclusively.
    long cursor() { return cursor; }
    boolean advance(long time, int index) {
        if (time < cursor || time == cursor && index <= occurrence) return false;
        cursor = time;
        occurrence = index;
        return true;
    }

    static boolean entry(String cls) {
        return SERVICES.equals(cls) || WALLET.equals(cls);
    }

    static long shotTarget(int captures) {
        switch (captures) {
            case 0: return 430;
            case 1: return 820;
            case 2: return 1220;
            case 3: return 1800;
            default: return 2900;
        }
    }

    void resume(boolean wechat, String cls, long time) {
        if (time < lastResume || !wechat) { reset(); return; }
        if (SERVICES.equals(cls)) { step = 1; entered = time; }
        else if (step == 1 && WALLET.equals(cls)) step = 2;
        else if (step >= 2 && WEB.equals(cls) && !resumed && time > lastResume) step++;
        else reset();
        inWechat = true;
        currentWeb = WEB.equals(cls);
        lastResume = time;
        resumed = true;
    }

    void pause() { resumed = false; }
    boolean paused() { return !resumed; }
    void reset() { step = 0; resumed = currentWeb = inWechat = false; entered = lastResume = 0; }
    boolean inWechat(long now) { return inWechat && now >= lastResume; }
    boolean inWallet(long now, boolean continuous) {
        return step != 0 && now >= lastResume && (continuous || now - entered <= LIMIT_MS);
    }

    long webVisit(long now) {
        return inWechat(now) && resumed && currentWeb ? lastResume : 0;
    }

    // A nested WebView is only a candidate. Back navigation can also resume the list.
    long candidate(long now, boolean continuous) {
        return inWallet(now, continuous) && step >= 4 ? webVisit(now) : 0;
    }
}
