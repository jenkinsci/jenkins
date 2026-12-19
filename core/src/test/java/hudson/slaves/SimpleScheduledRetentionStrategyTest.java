package hudson.slaves;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class SimpleScheduledRetentionStrategyTest {

    private static final String SCHEDULE = "TZ=UTC\n5,15,25,35,45,55 * * * *";

    @Test
    void overlappingWindowsOnFirstCheck() {
        var strategy = new SimpleScheduledRetentionStrategy(SCHEDULE, 11, true);
        assertTrue(strategy.isOnlineScheduled(time("14:27:03")));
    }

    @Test
    void overlappingWindowsOnLaterCheck() {
        var strategy = new SimpleScheduledRetentionStrategy(SCHEDULE, 11, true);
        assertTrue(strategy.isOnlineScheduled(time("14:24:03")));
        assertTrue(strategy.isOnlineScheduled(time("14:27:03")));
        assertTrue(strategy.isOnlineScheduled(time("14:27:59")));
        assertTrue(strategy.isOnlineScheduled(time("15:00:00")));
    }

    @Test
    void nonOverlappingWindowsHaveAnOfflineGap() {
        var strategy = new SimpleScheduledRetentionStrategy(SCHEDULE, 5, true);
        assertFalse(strategy.isOnlineScheduled(time("14:14:59")));
        assertTrue(strategy.isOnlineScheduled(time("14:15:00")));
        assertTrue(strategy.isOnlineScheduled(time("14:19:59")));
        assertFalse(strategy.isOnlineScheduled(time("14:20:00")));
        assertFalse(strategy.isOnlineScheduled(time("14:24:59")));
        assertTrue(strategy.isOnlineScheduled(time("14:25:00")));
        assertFalse(strategy.isOnlineScheduled(time("14:24:59")));
    }

    private static long time(String time) {
        return Instant.parse("2026-12-13T" + time + "Z").toEpochMilli();
    }
}
