package app.shipiao.autobk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Normalized capture input from AccessibilityService, NotificationListenerService, or OCR.
 */
public final class CaptureEvent {
    public final String packageName;
    public final String className;
    public final List<String> texts;
    public final String channel;
    public final long timestampMs;

    public CaptureEvent(String packageName, String className, List<String> texts, String channel, long timestampMs) {
        this.packageName = packageName == null ? "" : packageName;
        this.className = className == null ? "" : className;
        List<String> copy = new ArrayList<String>();
        if (texts != null) {
            for (String s : texts) {
                if (s != null) {
                    String trimmed = s.trim();
                    if (!trimmed.isEmpty()) {
                        copy.add(trimmed);
                    }
                }
            }
        }
        this.texts = Collections.unmodifiableList(copy);
        this.channel = channel == null ? ParsedRecord.CH_ACCESSIBILITY : channel;
        this.timestampMs = timestampMs;
    }
}

