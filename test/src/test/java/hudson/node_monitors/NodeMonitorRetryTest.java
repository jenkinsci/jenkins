package hudson.node_monitors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Computer;
import hudson.remoting.Callable;
import hudson.slaves.DumbSlave;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.security.MasterToSlaveCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class NodeMonitorRetryTest {

    private long originalDelay;

    @BeforeEach
    void setUp() {
        originalDelay = AbstractNodeMonitorDescriptor.RETRY_BASE_DELAY;
        AbstractNodeMonitorDescriptor.RETRY_BASE_DELAY = 50;
        TestMonitor.DescriptorImpl.checks.clear();
        TestMonitor.DescriptorImpl.failuresLeft.clear();
    }

    @AfterEach
    void tearDown() {
        AbstractNodeMonitorDescriptor.RETRY_BASE_DELAY = originalDelay;
    }

    @Test
    void failedObservationIsRetriedWithoutCheckingSuccessfulOnesAgain(JenkinsRule j) throws Exception {
        DumbSlave ok = j.createOnlineSlave();
        DumbSlave flaky = j.createOnlineSlave();
        TestMonitor.DescriptorImpl d = j.jenkins.getDescriptorByType(TestMonitor.DescriptorImpl.class);
        // fails for the initial check and the first retry, succeeds for the second retry
        TestMonitor.DescriptorImpl.failuresLeft.put(flaky.getNodeName(), new AtomicInteger(2));
        d.triggerUpdate().join();
        Computer flakyComputer = flaky.toComputer();
        long end = System.currentTimeMillis() + 30_000;
        while (d.get(flakyComputer) == null && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        assertThat(d.get(flakyComputer), is("ok"));
        assertThat(d.get(ok.toComputer()), is("ok"));
        assertThat(TestMonitor.DescriptorImpl.checks.get(flaky.getNodeName()).get(), is(3));
        assertThat(TestMonitor.DescriptorImpl.checks.get(ok.getNodeName()).get(), is(1));
    }

    @Test
    void retriesAreBounded(JenkinsRule j) throws Exception {
        DumbSlave agent = j.createOnlineSlave();
        TestMonitor.DescriptorImpl d = j.jenkins.getDescriptorByType(TestMonitor.DescriptorImpl.class);
        TestMonitor.DescriptorImpl.failuresLeft.put(agent.getNodeName(), new AtomicInteger(Integer.MAX_VALUE));
        d.triggerUpdate().join();
        AtomicInteger checks = TestMonitor.DescriptorImpl.checks.get(agent.getNodeName());
        long end = System.currentTimeMillis() + 30_000;
        while (checks.get() < 1 + AbstractNodeMonitorDescriptor.MAX_RETRIES && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        // give a wrongly unbounded retry the chance to show up
        Thread.sleep(2000);
        assertThat(checks.get(), is(1 + AbstractNodeMonitorDescriptor.MAX_RETRIES));
        assertThat(d.get(agent.toComputer()), nullValue());
    }

    public static class TestMonitor extends NodeMonitor {
        @TestExtension
        public static class DescriptorImpl extends AbstractAsyncNodeMonitorDescriptor<String> {
            static final Map<String, AtomicInteger> checks = new ConcurrentHashMap<>();
            static final Map<String, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();

            @Override
            protected Callable<String, IOException> createCallable(Computer c) {
                checks.computeIfAbsent(c.getName(), k -> new AtomicInteger()).incrementAndGet();
                AtomicInteger left = failuresLeft.get(c.getName());
                if (left != null && left.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
                    return new Fail();
                }
                return new Ok();
            }

            @Override
            public boolean isPeriodic() {
                return false;
            }

            @NonNull
            @Override
            public String getDisplayName() {
                return "Test";
            }
        }

        private static class Ok extends MasterToSlaveCallable<String, IOException> {
            @Override
            public String call() {
                return "ok";
            }
        }

        private static class Fail extends MasterToSlaveCallable<String, IOException> {
            @Override
            public String call() throws IOException {
                throw new IOException("fail");
            }
        }
    }
}
