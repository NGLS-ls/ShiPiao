package app.shipiao.autobk;

/** Stateless replay of a short, local lifecycle trace. No event or application history is retained. */
final class WechatBillRoute {
    static final String SERVICES = "com.tencent.mm.plugin.mall.ui.MallIndexUIv2";
    static final String WALLET = "com.tencent.mm.framework.app.UIPageFragmentActivity";
    static final String WEB = "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI";
    static final long LIMIT_MS = 60_000;
    private int step;
    private long entered, lastResume;
    private boolean resumed;

    static boolean entry(String cls) {
        return SERVICES.equals(cls) || WALLET.equals(cls);
    }

    void resume(boolean wechat, String cls, long time) {
        if (time < lastResume || !wechat) { reset(); return; }
        if (SERVICES.equals(cls)) { step = 1; entered = time; }
        else if (step == 1 && WALLET.equals(cls)) step = 2;
        else if (step >= 2 && WEB.equals(cls) && !resumed && time > lastResume) step++;
        else { reset(); return; }
        lastResume = time;
        resumed = true;
    }

    void pause() { resumed = false; }
    void reset() { step = 0; resumed = false; entered = lastResume = 0; }
    boolean inWallet(long now) { return step != 0 && now >= lastResume && now - entered <= LIMIT_MS; }

    // A nested WebView is only a candidate. Back navigation can also resume the list.
    long candidate(long now) {
        return inWallet(now) && resumed && step >= 4 ? lastResume : 0;
    }
}
