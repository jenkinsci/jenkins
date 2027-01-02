package jenkins.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.FreeStyleProject;
import hudson.model.User;
import hudson.security.ACL;
import java.util.Collection;
import java.util.List;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DefaultJobTabTest {
    @Test
    void preferenceFollowsTheUserAndOnlyAppliesToVisibleTabs(JenkinsRule j) throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        var first = j.createFreeStyleProject();
        var second = j.createFreeStyleProject();
        var factory = j.jenkins.getExtensionList(ReportFactory.class).get(0);
        assertFalse(first.isValidDefaultTabName("reports//timing"));
        assertFalse(first.isValidDefaultTabName("../configure"));
        assertFalse(first.isValidDefaultTabName("/reports"));

        try (var ignored = ACL.as2(User.getById("alice", true).impersonate2())) {
            assertEquals("", first.getDefaultJobTab());
            first.doSetDefaultJobTab("reports/timing");
            assertEquals("reports/timing", second.getDefaultJobTab());
            factory.visible = false;
            assertEquals("", second.getDefaultJobTab());
            factory.visible = true;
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

    @TestExtension
    public static final class ReportFactory extends TransientActionFactory<FreeStyleProject> {
        private boolean visible = true;

        @Override
        public Class<FreeStyleProject> type() {
            return FreeStyleProject.class;
        }

        @Override
        public @NonNull Collection<? extends Tab> createFor(@NonNull FreeStyleProject project) {
            return List.of(new ReportTab(project, visible));
        }
    }

    private static final class ReportTab extends Tab {
        private final boolean visible;

        ReportTab(FreeStyleProject project, boolean visible) {
            super(project);
            this.visible = visible;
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
