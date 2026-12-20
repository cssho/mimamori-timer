package jp.local.timeguard;

import static org.junit.Assert.*;
import java.util.Set;
import org.junit.Test;

public class UsageTrackerTest {
    private final UsageTracker t = new UsageTracker(1000, Set.of("phone"));

    @Test public void countsForegroundTime() {
        t.onEvent(2000, UsageTracker.Kind.RESUMED, "line", "A");
        t.onEvent(5000, UsageTracker.Kind.PAUSED, "line", "A");
        assertEquals(3000, t.usedAt(9000));
        assertNull(t.foreground());
    }

    @Test public void ignoresExemptApps() {
        t.onEvent(2000, UsageTracker.Kind.RESUMED, "phone", "A");
        assertEquals(0, t.usedAt(9000));
        assertEquals("phone", t.foreground());
    }

    @Test public void clipsUsageBeforeMidnight() {
        t.onEvent(100, UsageTracker.Kind.RESUMED, "line", "A");
        assertEquals(500, t.usedAt(1500));
    }

    @Test public void overlappingActivitiesAreNotDoubleCounted() {
        t.onEvent(2000, UsageTracker.Kind.RESUMED, "line", "A");
        t.onEvent(3000, UsageTracker.Kind.RESUMED, "line", "B");
        t.onEvent(3100, UsageTracker.Kind.PAUSED, "line", "A");
        assertEquals("line", t.foreground());
        assertEquals(2000, t.usedAt(4000));
    }

    @Test public void rebootKeepsUsedTimeButStopsCounting() {
        t.onEvent(2000, UsageTracker.Kind.RESUMED, "line", "A");
        t.onEvent(4000, UsageTracker.Kind.CLEAR, "android", null);
        assertEquals(2000, t.usedAt(8000));
        t.onEvent(8000, UsageTracker.Kind.RESUMED, "line", "A");
        assertEquals(3000, t.usedAt(9000));
    }
}
