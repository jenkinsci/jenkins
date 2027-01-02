package hudson.node_monitors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.model.Computer;
import hudson.model.ComputerSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests the loop of {@link NodeMonitorScheduler} that decides which monitors are started.
 * The descriptors only record that they were triggered, no monitoring is done.
 */
@WithJenkins
class NodeMonitorSchedulerRunTest {

    private static final long MINUTE = TimeUnit.MINUTES.toMillis(1);

    private List<NodeMonitor> originalMonitors;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        // only needed to start Jenkins, the monitors are static
        // the monitors are static, replace them so only our stubs are run and restore them afterwards
        originalMonitors = new ArrayList<>(ComputerSet.getMonitors().toList());
        ComputerSet.getMonitors().replaceBy(List.of());
        for (StubDescriptor d : stubs()) {
            d.reset();
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        ComputerSet.getMonitors().replaceBy(originalMonitors);
    }

    private static List<StubDescriptor> stubs() {
        return List.of(
                ExtensionList.lookupSingleton(Due.DescriptorImpl.class),
                ExtensionList.lookupSingleton(Recent.DescriptorImpl.class),
                ExtensionList.lookupSingleton(OnConnect.DescriptorImpl.class),
                ExtensionList.lookupSingleton(Failing.DescriptorImpl.class));
    }

    private static void install(NodeMonitor... monitors) throws Exception {
        ComputerSet.getMonitors().replaceBy(List.of(monitors));
    }

    private static void tick() {
        new NodeMonitorScheduler().doAperiodicRun();
    }

    @Test
    void onlyMonitorsThatAreDueAreStarted() throws Exception {
        Due.DescriptorImpl due = ExtensionList.lookupSingleton(Due.DescriptorImpl.class);
        Recent.DescriptorImpl recent = ExtensionList.lookupSingleton(Recent.DescriptorImpl.class);
        // the default interval is an hour
        due.timestamp = System.currentTimeMillis() - 61 * MINUTE;
        recent.timestamp = System.currentTimeMillis() - 10 * MINUTE;
        install(new Due(), new Recent());

        tick();

        assertThat(due.triggered.get(), is(1));
        assertThat(recent.triggered.get(), is(0));
    }

    @Test
    void monitorThatNeverRanIsStarted() throws Exception {
        Due.DescriptorImpl due = ExtensionList.lookupSingleton(Due.DescriptorImpl.class);
        due.timestamp = 0;
        install(new Due());

        tick();

        assertThat(due.triggered.get(), is(1));
    }

    @Test
    void monitorsThatOnlyRunOnConnectAreSkipped() throws Exception {
        OnConnect.DescriptorImpl onConnect = ExtensionList.lookupSingleton(OnConnect.DescriptorImpl.class);
        // would be overdue for any interval
        onConnect.timestamp = 0;
        OnConnect monitor = new OnConnect();
        monitor.setIntervalMinutes(1);
        install(monitor);

        tick();

        assertThat(onConnect.triggered.get(), is(0));
    }

    @Test
    void changedIntervalIsAppliedOnNextTick() throws Exception {
        Recent.DescriptorImpl recent = ExtensionList.lookupSingleton(Recent.DescriptorImpl.class);
        recent.timestamp = System.currentTimeMillis() - 10 * MINUTE;
        Recent monitor = new Recent();
        install(monitor);

        tick();
        assertThat("10 minutes is less than the default of an hour", recent.triggered.get(), is(0));

        monitor.setIntervalMinutes(5);
        tick();
        assertThat("shortened interval is due without any rescheduling", recent.triggered.get(), is(1));

        monitor.setIntervalMinutes(30);
        tick();
        assertThat("lengthened interval is not due anymore", recent.triggered.get(), is(1));

        monitor.setIntervalMinutes(null);
        recent.timestamp = System.currentTimeMillis() - 61 * MINUTE;
        tick();
        assertThat("back to the default of an hour", recent.triggered.get(), is(2));
    }

    @Test
    void otherMonitorsAreStartedAfterOneFails() throws Exception {
        Failing.DescriptorImpl failing = ExtensionList.lookupSingleton(Failing.DescriptorImpl.class);
        Due.DescriptorImpl due = ExtensionList.lookupSingleton(Due.DescriptorImpl.class);
        failing.timestamp = 0;
        due.timestamp = 0;
        // the failing one comes first
        install(new Failing(), new Due());

        tick();

        assertThat(failing.triggered.get(), is(1));
        assertThat(due.triggered.get(), is(1));

        // and it is tried again on the next tick
        tick();
        assertThat(failing.triggered.get(), is(2));
        assertThat(due.triggered.get(), is(2));
    }

    /**
     * Records how often it was started instead of monitoring.
     */
    abstract static class StubDescriptor extends AbstractNodeMonitorDescriptor<String> {
        final AtomicInteger triggered = new AtomicInteger();
        volatile long timestamp;

        StubDescriptor() {
            // the monitor class is the class enclosing the concrete descriptor
            super(TimeUnit.MINUTES.toMillis(60));
        }

        void reset() {
            triggered.set(0);
            timestamp = 0;
        }

        @Override
        protected String monitor(Computer c) {
            return "stub";
        }

        @Override
        Thread triggerUpdate() {
            triggered.incrementAndGet();
            return new Thread();
        }

        @Override
        public long getTimestamp() {
            return timestamp;
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return getClass().getEnclosingClass().getSimpleName();
        }
    }

    public static class Due extends NodeMonitor {
        @TestExtension
        public static class DescriptorImpl extends StubDescriptor {
        }
    }

    public static class Recent extends NodeMonitor {
        @TestExtension
        public static class DescriptorImpl extends StubDescriptor {
        }
    }

    public static class OnConnect extends NodeMonitor {
        @TestExtension
        public static class DescriptorImpl extends StubDescriptor {
            @Override
            public boolean isPeriodic() {
                return false;
            }
        }
    }

    public static class Failing extends NodeMonitor {
        @TestExtension
        public static class DescriptorImpl extends StubDescriptor {
            @Override
            Thread triggerUpdate() {
                super.triggerUpdate();
                throw new IllegalStateException("simulated failure");
            }
        }
    }
}
