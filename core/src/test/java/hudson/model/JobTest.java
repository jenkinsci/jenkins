package hudson.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;

import hudson.EnvVars;
import hudson.FeedAdapter;
import hudson.Platform;
import hudson.scm.ChangeLogSet;
import jakarta.servlet.RequestDispatcher;
import java.util.Collection;
import java.util.GregorianCalendar;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.scm.RunWithSCM;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class JobTest {

    @Test
    void rssChangelogSupportsNonAbstractBuildRuns() throws Exception {
        Job job = mock(Job.class, Mockito.CALLS_REAL_METHODS);
        Run run = mock(Run.class, withSettings().extraInterfaces(RunWithSCM.class));
        ChangeLogSet changeLogSet = mock(ChangeLogSet.class);
        ChangeLogSet.Entry entry = mock(ChangeLogSet.Entry.class);
        User author = mock(User.class);
        StaplerRequest2 request = mock(StaplerRequest2.class);
        RequestDispatcher view = mock(RequestDispatcher.class);

        doReturn(run).when(job).getLastBuild();
        doReturn("test").when(job).getDisplayName();
        doReturn("job/test/").when(job).getUrl();
        doReturn(null).when(run).getPreviousBuild();
        doReturn("job/test/42/").when(run).getUrl();
        doReturn(new GregorianCalendar()).when(run).getTimestamp();
        doReturn(List.of(changeLogSet)).when((RunWithSCM) run).getChangeSets();
        doReturn(List.of(entry).iterator()).when(changeLogSet).iterator();
        doReturn(changeLogSet).when(entry).getParent();
        doReturn(run).when(changeLogSet).getRun();
        doReturn("change").when(entry).getMsg();
        doReturn("alice").when(author).toString();
        doReturn(author).when(entry).getAuthor();
        doReturn("atom").when(request).getParameter("flavor");
        doReturn(view).when(request).getView(ArgumentMatchers.<Object>any(), Mockito.eq("/hudson/atom.jelly"));
        StaplerResponse2 response = mock(StaplerResponse2.class);

        try (MockedStatic<Jenkins> jenkinsStatic = mockStatic(Jenkins.class)) {
            jenkinsStatic.when(Jenkins::get).thenReturn(mock(Jenkins.class));
            job.doRssChangelog(request, response);
        }

        ArgumentCaptor<FeedAdapter> adapter = ArgumentCaptor.forClass(FeedAdapter.class);
        ArgumentCaptor<Collection> entries = ArgumentCaptor.forClass(Collection.class);
        Mockito.verify(request).setAttribute(Mockito.eq("adapter"), adapter.capture());
        Mockito.verify(request).setAttribute(Mockito.eq("entries"), entries.capture());
        Object item = entries.getValue().iterator().next();
        assertEquals("#0 change (alice)", adapter.getValue().getEntryTitle(item));
        assertEquals("job/test/42/changes#detail0", adapter.getValue().getEntryUrl(item));
        assertDoesNotThrow(() -> adapter.getValue().getEntryTimestamp(item));
    }

    @Test
    void testSetDisplayName() throws Exception {
        final String displayName = "testSetDisplayName";

        StubJob j = new StubJob();
        // call setDisplayNameFromRequest
        j.setDisplayNameOrNull(displayName);

        // make sure the displayname has been set
        assertEquals(displayName, j.getDisplayName());
    }

    @Test
    void testSetDisplayNameZeroLength() throws Exception {
        StubJob j = new StubJob();
        // call setDisplayNameFromRequest
        j.setDisplayNameOrNull("");

        // make sure the getDisplayName returns the project name
        assertEquals(StubJob.DEFAULT_STUB_JOB_NAME, j.getDisplayName());
    }

    @Issue("JENKINS-14807")
    @Test
    @Disabled("Test doesn't work with static state, needs rethinking / removing")
    void use_agent_platform_path_separator_when_contribute_path() throws Throwable {
        // mock environment to simulate EnvVars of agent node with different platform than master
        Platform agentPlatform = Platform.current() == Platform.UNIX ? Platform.WINDOWS : Platform.UNIX;
        EnvVars emptyEnv;
        EnvVars agentEnv;
        try (MockedStatic<Platform> mocked = mockStatic(Platform.class)) {
            mocked.when(Platform::current).thenReturn(agentPlatform);

            // environments are prepared after mock the Platform.current() method
            emptyEnv = new EnvVars();
            agentEnv = new EnvVars(EnvVars.masterEnvVars);
        Job<?, ?> job = Mockito.mock(FreeStyleProject.class);
        Mockito.when(job.getEnvironment(ArgumentMatchers.any(Node.class), ArgumentMatchers.any(TaskListener.class))).thenCallRealMethod();
        Mockito.when(job.getCharacteristicEnvVars()).thenReturn(emptyEnv);

        Computer c = Mockito.mock(Computer.class);
        // ensure that PATH variable exists to perform the path separator join
        if (!agentEnv.containsKey("PATH")) {
            agentEnv.put("PATH", "/bin/bash");
        }
        Mockito.when(c.getEnvironment()).thenReturn(agentEnv);
        Mockito.when(c.buildEnvironment(ArgumentMatchers.any(TaskListener.class))).thenReturn(emptyEnv);

        Node node = Mockito.mock(Node.class);
        Mockito.doReturn(c).when(node).toComputer();

        EnvVars env = job.getEnvironment(node, TaskListener.NULL);
        String path = "/test";
        env.override("PATH+TEST", path);

        assertThat("The contributed PATH was not joined using the path separator defined in agent node", //
                env.get("PATH"), //
                containsString(path + (agentPlatform == Platform.WINDOWS ? ';' : ':')));
        }
    }
}
