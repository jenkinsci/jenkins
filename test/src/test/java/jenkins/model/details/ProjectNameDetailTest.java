package jenkins.model.details;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import hudson.model.FreeStyleProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ProjectNameDetailTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void hiddenWithoutDisplayName() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");

        assertNull(new ProjectNameDetail(p).getDisplayName());
    }

    @Test
    void shownWithDisplayName() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.setDisplayName("My project");

        assertEquals("Project name: p", new ProjectNameDetail(p).getDisplayName());
    }

    @Test
    void hiddenInFolderWithoutDisplayNames() throws Exception {
        MockFolder folder = j.createFolder("folder");
        FreeStyleProject p = folder.createProject(FreeStyleProject.class, "p");

        assertNull(new ProjectNameDetail(p).getDisplayName());
    }

    @Test
    void shownInFolderWithDisplayName() throws Exception {
        MockFolder folder = j.createFolder("folder");
        folder.setDisplayName("My folder");
        FreeStyleProject p = folder.createProject(FreeStyleProject.class, "p");

        assertEquals("Full project name: folder/p", new ProjectNameDetail(p).getDisplayName());
    }
}
