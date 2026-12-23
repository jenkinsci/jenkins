package hudson.triggers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SlowTriggerAdminMonitorTest {

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void reportIgnoresNonPositiveLimits(int limit) {
        int originalLimit = SlowTriggerAdminMonitor.MAX_ENTRIES;
        try {
            SlowTriggerAdminMonitor.MAX_ENTRIES = limit;
            SlowTriggerAdminMonitor monitor = new SlowTriggerAdminMonitor();

            monitor.report(TriggerDescriptor.class, "example-job", 1000L);

            assertTrue(monitor.getErrors().isEmpty());
        } finally {
            SlowTriggerAdminMonitor.MAX_ENTRIES = originalLimit;
        }
    }

    @Test
    void reportRecordsEntryWhenLimitIsPositive() {
        int originalLimit = SlowTriggerAdminMonitor.MAX_ENTRIES;
        try {
            SlowTriggerAdminMonitor.MAX_ENTRIES = 1;
            SlowTriggerAdminMonitor monitor = new SlowTriggerAdminMonitor();

            monitor.report(TriggerDescriptor.class, "example-job", 1000L);

            var entries = monitor.getErrors();
            assertEquals(1, entries.size());
            assertEquals("example-job", entries.get(TriggerDescriptor.class.getName()).getFullJobName());
        } finally {
            SlowTriggerAdminMonitor.MAX_ENTRIES = originalLimit;
        }
    }
}