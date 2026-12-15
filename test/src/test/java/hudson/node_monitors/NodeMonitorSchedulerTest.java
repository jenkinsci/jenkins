package hudson.node_monitors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.model.ComputerSet;
import java.util.concurrent.TimeUnit;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class NodeMonitorSchedulerTest {

    @Test
    void staticMonitorsAreNotPeriodic(JenkinsRule j) {
        ArchitectureMonitor monitor = new ArchitectureMonitor();
        assertThat(monitor.getDescriptor().isPeriodic(), is(false));
        assertThat(monitor.getIntervalMillis(), lessThan(0L));
        // The interval is ignored for monitors that are not periodic.
        monitor.setIntervalMinutes(5);
        assertThat(monitor.getIntervalMillis(), lessThan(0L));
    }

    @Test
    void periodicMonitorsUseDefaultUnlessConfigured(JenkinsRule j) {
        DiskSpaceMonitor monitor = new DiskSpaceMonitor();
        assertThat(monitor.getDescriptor().isPeriodic(), is(true));
        assertThat(monitor.getIntervalMinutes(), nullValue());
        assertThat(monitor.getIntervalMillis(), is(monitor.getDescriptor().getDefaultInterval()));
        assertThat(monitor.getIntervalMillis(), greaterThan(0L));

        monitor.setIntervalMinutes(5);
        assertThat(monitor.getIntervalMillis(), is(TimeUnit.MINUTES.toMillis(5)));

        monitor.setIntervalMinutes(null);
        assertThat(monitor.getIntervalMillis(), is(monitor.getDescriptor().getDefaultInterval()));
    }

    @Test
    void periodicMonitorsCannotBeConnectOnly(JenkinsRule j) {
        DiskSpaceMonitor monitor = new DiskSpaceMonitor();
        assertThrows(IllegalArgumentException.class, () -> monitor.setIntervalMinutes(0));
        assertThrows(IllegalArgumentException.class, () -> monitor.setIntervalMinutes(-1));
    }

    @Test
    void intervalIsSavedFromConfigurePage(JenkinsRule j) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = wc.goTo("computer/configure");
            HtmlForm form = page.getFormByName("config");
            // Only periodic monitors offer an interval.
            assertThat(form.getInputsByName("_.intervalMinutes").isEmpty(), is(false));
            form.getInputsByName("_.intervalMinutes").get(0).setValue("5");
            j.submit(form);
        }
        int configured = 0;
        for (NodeMonitor monitor : ComputerSet.getMonitors()) {
            if (monitor.getDescriptor().isPeriodic() && monitor.getIntervalMinutes() != null) {
                configured++;
                assertThat(monitor.getIntervalMinutes(), is(5));
            }
        }
        assertThat(configured, greaterThan(0));

        // Clearing the field goes back to the default.
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlForm form = wc.goTo("computer/configure").getFormByName("config");
            form.getInputsByName("_.intervalMinutes").forEach(i -> i.setValue(""));
            j.submit(form);
        }
        for (NodeMonitor monitor : ComputerSet.getMonitors()) {
            assertThat(monitor.getIntervalMinutes(), nullValue());
        }
    }
}
