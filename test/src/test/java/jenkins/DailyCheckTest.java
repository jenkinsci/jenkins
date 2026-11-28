package jenkins;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;

import hudson.ExtensionList;
import hudson.model.UpdateSite;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DailyCheckTest {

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
}
