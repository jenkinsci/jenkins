/*
 * The MIT License
 *
 * Copyright (c) 2026 Abhimoy Mukherjee
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package hudson.triggers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SlowTriggerAdminMonitorTest {

    private int originalLimit;
    private final SlowTriggerAdminMonitor monitor = new SlowTriggerAdminMonitor();

    @BeforeEach
    void rememberLimit() {
        originalLimit = SlowTriggerAdminMonitor.MAX_ENTRIES;
    }

    @AfterEach
    void restoreLimit() {
        SlowTriggerAdminMonitor.MAX_ENTRIES = originalLimit;
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void reportIgnoresNonPositiveLimits(int limit) {
        SlowTriggerAdminMonitor.MAX_ENTRIES = limit;

        monitor.report(TriggerDescriptor.class, "example-job", 1000L);

        assertTrue(monitor.getErrors().isEmpty());
    }

    @Test
    void reportRecordsSlowTrigger() {
        SlowTriggerAdminMonitor.MAX_ENTRIES = 2;

        monitor.report(TriggerDescriptor.class, "example-job", 1000L);

        var entries = monitor.getErrors();
        assertEquals(1, entries.size());
        var entry = entries.get(TriggerDescriptor.class.getName());
        assertNotNull(entry);
        assertEquals(TriggerDescriptor.class, entry.getTrigger());
        assertEquals("example-job", entry.getFullJobName());
        assertEquals(1000L, entry.getDuration());
    }

    @Test
    void secondReportForSameTriggerUpdatesExistingEntry() {
        SlowTriggerAdminMonitor.MAX_ENTRIES = 2;

        monitor.report(TriggerDescriptor.class, "first-job", 1000L);
        monitor.report(TriggerDescriptor.class, "second-job", 2000L);

        var entries = monitor.getErrors();
        assertEquals(1, entries.size());
        var entry = entries.get(TriggerDescriptor.class.getName());
        assertNotNull(entry);
        assertEquals("second-job", entry.getFullJobName());
        assertEquals(2000L, entry.getDuration());
    }

    @Test
    void concurrentReportsRespectEntryLimit() throws Exception {
        SlowTriggerAdminMonitor.MAX_ENTRIES = 1;
        var executor = Executors.newSingleThreadExecutor();
        try {
            for (int round = 0; round < 100; round++) {
                monitor.clear();
                var start = new CyclicBarrier(2);

                var worker = executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    monitor.report(TimerTrigger.DescriptorImpl.class, "timer-job", 1000L);
                    return null;
                });

                start.await(10, TimeUnit.SECONDS);
                monitor.report(SCMTrigger.DescriptorImpl.class, "scm-job", 2000L);
                worker.get(10, TimeUnit.SECONDS);

                assertEquals(1, monitor.getErrors().size(), "Entry limit exceeded in round " + round);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
