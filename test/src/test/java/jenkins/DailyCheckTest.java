package jenkins;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.ExtensionList;
import hudson.model.UpdateSite;
import hudson.util.FormValidation;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DailyCheckTest {

    @TempDir
    private File tmp;

    @Test
    @Issue("JENKINS-42896")
    void reportsUpdateCheckErrorsInTheTaskLog(JenkinsRule j) throws Exception {
        boolean neverUpdate = UpdateSite.neverUpdate;
        try {
            // JenkinsRule turns the update checks off
            UpdateSite.neverUpdate = false;
            j.jenkins.getUpdateCenter().getSites().clear();
            j.jenkins.getUpdateCenter().getSites().add(new UpdateSite("MissingUpdateSite", j.getURL() + "missing/update-center.json"));

            ByteArrayOutputStream log = new ByteArrayOutputStream();
            StreamTaskListener listener = new StreamTaskListener(log, StandardCharsets.UTF_8);
            ExtensionList.lookupSingleton(DailyCheck.class).execute(listener);
            listener.getLogger().flush();

            assertThat(log.toString(StandardCharsets.UTF_8), allOf(
                    containsString(hudson.Messages.PluginManager_CheckUpdateServerError("")),
                    containsString("MissingUpdateSite")));
        } finally {
            UpdateSite.neverUpdate = neverUpdate;
        }
    }

    @Test
    @Issue("JENKINS-42896")
    void reportsAnInterruptedUpdateCheckInTheTaskLog(JenkinsRule j) throws Exception {
        boolean neverUpdate = UpdateSite.neverUpdate;
        File logFile = new File(tmp, "daily-check.log");
        boolean interrupted;
        try {
            UpdateSite.neverUpdate = false;
            j.jenkins.getUpdateCenter().getSites().clear();
            j.jenkins.getUpdateCenter().getSites().add(new InterruptingUpdateSite("InterruptingUpdateSite", j.getURL() + "missing/update-center.json"));

            // Like the task log of AsyncPeriodicWork, this writes through a file channel, which fails while the thread is interrupted
            StreamTaskListener listener = new StreamTaskListener(logFile);
            try {
                ExtensionList.lookupSingleton(DailyCheck.class).execute(listener);
            } finally {
                interrupted = Thread.interrupted();
                listener.close();
            }
        } finally {
            UpdateSite.neverUpdate = neverUpdate;
        }

        assertTrue(interrupted, "the interrupt flag is kept for the caller");
        assertThat(Files.readString(logFile.toPath(), StandardCharsets.UTF_8), allOf(
                containsString("interrupting site failed"),
                containsString(hudson.Messages.PluginManager_CheckUpdateServerInterrupted())));
    }

    /**
     * An update site that interrupts the current thread and fails while it is checked.
     */
    private static final class InterruptingUpdateSite extends UpdateSite {
        InterruptingUpdateSite(String id, String url) {
            super(id, url);
        }

        @Override
        public FormValidation updateDirectlyNow() {
            Thread.currentThread().interrupt();
            return FormValidation.error("interrupting site failed");
        }
    }
}
