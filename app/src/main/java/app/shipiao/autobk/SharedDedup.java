package app.shipiao.autobk;

/**
 * Shared cross-channel deduplication cache (Accessibility + Notification + OCR).
 */
public final class SharedDedup {
    public static final DedupCache INSTANCE = new DedupCache();

    private SharedDedup() {}
}

