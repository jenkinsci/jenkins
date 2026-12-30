package jenkins.job;

import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.model.FreeStyleProject;
import hudson.model.User;
import hudson.security.ACL;
import jenkins.model.Tab;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DefaultJobTabTest {
    @Test
    void preferenceFollowsTheUserAndOnlyAppliesToVisibleTabs(JenkinsRule j) throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        var first = j.createFreeStyleProject();
        var second = j.createFreeStyleProject();
        first.addAction(new ReportTab(first));
        var report = new ReportTab(second);
        second.addAction(report);

        try (var ignored = ACL.as2(User.getById("alice", true).impersonate2())) {
            assertEquals("", first.getDefaultJobTab());
            first.doSetDefaultJobTab("reports/timing");
            assertEquals("reports/timing", second.getDefaultJobTab());
            report.visible = false;
            assertEquals("", second.getDefaultJobTab());
            report.visible = true;
            assertEquals("reports/timing", second.getDefaultJobTab());
            first.doSetDefaultJobTab("missing");
            first.doSetDefaultJobTab("../configure");
            assertEquals("reports/timing", first.getDefaultJobTab());
        }
        try (var ignored = ACL.as2(User.getById("bob", true).impersonate2())) {
            assertEquals("", first.getDefaultJobTab());
        }
        try (var ignored = ACL.as2(User.getById("alice", true).impersonate2())) {
            first.doSetDefaultJobTab("");
            assertEquals("", second.getDefaultJobTab());
        }
    }

    private static final class ReportTab extends Tab {
        private boolean visible = true;

        ReportTab(FreeStyleProject project) {
            super(project);
        }

        @Override
        public String getIconFileName() {
            return visible ? "symbol-clock" : null;
        }

        @Override
        public String getDisplayName() {
            return "Timing";
        }

        @Override
        public String getUrlName() {
            return "reports/timing";
        }
    }
}
