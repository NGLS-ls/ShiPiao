package app.shipiao.autobk;

/** Keep only the current wallet step and lifecycle cursor. Never retain usage events or package names. */
final class WechatBillRoute {
    static final String SERVICES = "com.tencent.mm.plugin.mall.ui.MallIndexUIv2";
    static final String WALLET = "com.tencent.mm.framework.app.UIPageFragmentActivity";
    static final String BALANCE = "com.tencent.mm.plugin.wallet.balance.ui.WalletBalanceManagerUI";
    static final String LQT = "com.tencent.mm.plugin.wallet.balance.ui.lqt.WalletLqtDetailUI";
    static final String WEB = "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI";
    static final long LIMIT_MS = 60_000;
    static final long BOOTSTRAP_LOOKBACK_MS = 5 * 60_000L;
    static final long RETURN_MS = 10 * 60_000L;
    static final long TILE_PAUSE_GRACE_MS = 5_000L;
    private final boolean allowReturn;
    private long awaySince, restored, pausedAt;
    private int step;
    private long entered, lastResume;
    private boolean resumed, currentWeb, inWechat;
    private long cursor;
    private int occurrence;

    WechatBillRoute() { this(false); }
    WechatBillRoute(boolean allowReturn) { this.allowReturn = allowReturn; }

    // Android may emit pause and resume in the same millisecond. Replay the boundary inclusively.
    long cursor() { return cursor; }
    boolean advance(long time, int index) {
        if (time < cursor || time == cursor && index <= occurrence) return false;
        cursor = time;
        occurrence = index;
        return true;
    }

    static boolean walletNode(String cls) {
        return WALLET.equals(cls) || BALANCE.equals(cls) || LQT.equals(cls);
    }

    static boolean entry(String cls) {
        return SERVICES.equals(cls) || walletNode(cls);
    }

    // An empty WebView during the first probe doesn't need a second animation frame.
    // Preserve a late probe for devices that still show a skeleton after two seconds.
    static long shotTarget(int captures, boolean restored, boolean blankStart) {
        switch (captures) {
            case 0: return restored ? 120 : 280;
            case 1: return blankStart ? 1020 : 680;
            case 2: return blankStart ? 1420 : 1080;
            case 3: return blankStart ? 1820 : 1480;
            default: return 2900;
        }
    }

    void resume(boolean wechat, String cls, long time) {
        if (time < lastResume) { reset(); return; }
        if (!wechat) { suspend(time); return; }
        boolean returning = suspended(time) && WEB.equals(cls);
        if (awaySince != 0 && !returning) reset();
        if (SERVICES.equals(cls)) { step = 1; entered = time; }
        else if (returning) {
            // Reopening the list must not promote it to a nested bill.
            restored = time;
        }
        else if (step >= 1 && walletNode(cls)) {
            step = 2;
            if (entered == 0) entered = time;
        }
        else if (step >= 2 && WEB.equals(cls) && time > lastResume
                && (!resumed || (currentWeb && time - lastResume >= 250))) step++;
        else reset();
        awaySince = 0;
        pausedAt = 0;
        inWechat = true;
        currentWeb = WEB.equals(cls);
        lastResume = time;
        resumed = true;
    }

    void pause() { pause(lastResume); }
    void pause(long time) {
        resumed = false;
        if (time >= lastResume) pausedAt = time;
    }
    boolean paused() { return !resumed; }

    /** When layout confirms the current WebView is the bill list, keep step at 3 so
     *  switching away and returning to the list won't trigger a false restored-detail shot. */
    void markOnList() {
        if (step >= 4 && currentWeb) step = 3;
    }

    /** Restore directly when unlocking onto an unchanged WebView without a fresh ACTIVITY_RESUMED. */
    boolean resumeFromUnlock(long time) {
        if (!suspended(time) || !currentWeb || time < lastResume) return false;
        awaySince = 0;
        pausedAt = 0;
        restored = time;
        inWechat = true;
        resumed = true;
        lastResume = time;
        return true;
    }

    void reset() {
        step = 0;
        resumed = currentWeb = inWechat = false;
        entered = lastResume = awaySince = restored = pausedAt = 0;
    }
    void suspend(long time) {
        if (!allowReturn || step < 3 || time < lastResume) { reset(); return; }
        if (awaySince == 0) awaySince = time;
        resumed = inWechat = false;
    }
    boolean suspended(long now) {
        return awaySince > 0 && now >= awaySince && now - awaySince < RETURN_MS;
    }
    boolean restoredVisit(long time) { return time > 0 && time == restored; }
    boolean reachedList() { return step >= 3; }
    long returnCheckDelay(long now) {
        if (!suspended(now)) return 0;
        long age = now - awaySince;
        return Math.min(RETURN_MS - age, age < 10_000 ? 320 : age < 60_000 ? 1200 : 3000);
    }
    long idleDelay(long now) {
        if (step < 3) return 350;
        long idle = now - lastResume;
        return idle < 15_000 ? 220 : idle < 60_000 ? 500 : 900;
    }
    boolean inWechat(long now) { return inWechat && now >= lastResume; }
    boolean inWallet(long now, boolean continuous) {
        return step != 0 && awaySince == 0 && now >= lastResume && (continuous || now - entered <= LIMIT_MS);
    }

    long webVisit(long now) {
        return inWechat(now) && resumed && currentWeb ? lastResume : 0;
    }

    /** Pulling down Quick Settings can emit ACTIVITY_PAUSED on some OEMs without leaving WeChat. */
    long webVisitForTile(long now) {
        long active = webVisit(now);
        if (active != 0) return active;
        if (inWechat(now) && currentWeb && !resumed && pausedAt >= lastResume
                && now >= pausedAt && now - pausedAt <= TILE_PAUSE_GRACE_MS) {
            return lastResume;
        }
        return 0;
    }

    // A nested WebView is only a candidate. Back navigation can also resume the list.
    long candidate(long now, boolean continuous) {
        return inWallet(now, continuous) && step >= 4 ? webVisit(now) : 0;
    }

    static final int TARGET_INVALID = -2;
    static final int TARGET_DISPLAY = -1;

    /** Pure decision gate for window-list eligibility across OEMs:
     *  - Android 12 vivo (appWindows == 0): WeChat hides from getWindows() -> TARGET_DISPLAY.
     *  - Android 14-16 ColorOS/Realme/MIUI (appWindows == 1): active full-screen com.tencent.mm window -> windowId.
     *  - Split-screen / PiP / keyboard / focused system shade / other app -> TARGET_INVALID. */
    static int selectCaptureTarget(int appWindows, int appWindowId, boolean hasDisallowedWindow,
                                   boolean activeFullWeChat, boolean serviceBlocked) {
        if (hasDisallowedWindow) return TARGET_INVALID;
        if (appWindows == 0) return TARGET_DISPLAY;
        if (appWindows == 1 && appWindowId >= 0 && activeFullWeChat && !serviceBlocked) {
            return appWindowId;
        }
        return TARGET_INVALID;
    }

    /** Ignore tiny, unfocused edge handles (Android floating Accessibility button, Samsung Edge Panel,
     *  ColorOS Smart Sidebar, MIUI toolbox) while rejecting focused or screen-covering overlays. */
    static boolean isIgnorableEdgeOverlay(boolean focused, boolean active,
                                          int overlayW, int overlayH, int displayW, int displayH) {
        if (focused || active || overlayW <= 0 || overlayH <= 0 || displayW <= 0 || displayH <= 0) return false;
        long overlayArea = (long) overlayW * overlayH;
        long displayArea = (long) displayW * displayH;
        return overlayArea * 25L <= displayArea; // <= 4% of screen area
    }
}
