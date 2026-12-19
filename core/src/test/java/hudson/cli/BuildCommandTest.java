/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package hudson.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Queue;
import hudson.model.Result;
import hudson.model.User;
import hudson.model.queue.QueueTaskFuture;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import jenkins.model.Jenkins;
import jenkins.model.ParameterizedJobMixIn;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.security.authentication.TestingAuthenticationToken;

class BuildCommandTest {

    private BuildCommand command;
    private FreeStyleProject job;
    private Queue.Item queueItem;
    private QueueTaskFuture<FreeStyleBuild> future;
    private FreeStyleBuild run;
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        job = mock(FreeStyleProject.class);
        queueItem = mock(Queue.Item.class);
        future = mock(QueueTaskFuture.class);
        run = mock(FreeStyleBuild.class);

        when(job.isBuildable()).thenReturn(true);
        when(queueItem.getFuture()).thenReturn((QueueTaskFuture) future);
        when(future.waitForStart()).thenReturn(run);
        when(run.getFullDisplayName()).thenReturn("test-job #1");

        command = new BuildCommand();
        command.job = job;
        command.sync = true;
        command.stdout = new PrintStream(stdout, false, UTF_8);
    }

    private int runSyncCommand() throws Exception {
        try (MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class);
                MockedStatic<User> mockedUser = mockStatic(User.class);
                MockedStatic<ParameterizedJobMixIn> mockedMixIn = mockStatic(ParameterizedJobMixIn.class)) {
            mockedJenkins.when(Jenkins::getAuthentication2)
                    .thenReturn(new TestingAuthenticationToken("alice", "pw"));
            mockedUser.when(User::current).thenReturn(null);
            mockedMixIn.when(() -> ParameterizedJobMixIn.scheduleBuild2(eq(job), eq(0), any(), isNull()))
                    .thenReturn(queueItem);

            return command.run();
        }
    }

    @Test
    void syncReturnsFailureWhenBuildResultIsNull() throws Exception {
        when(run.getResult()).thenReturn(null);

        int exitCode = runSyncCommand();

        assertEquals(Result.FAILURE.ordinal, exitCode);
        assertTrue(stdout.toString(UTF_8).contains("Completed test-job #1 : null"));
        verify(run, times(1)).getResult();
    }

    @Test
    void syncReadsBuildResultOnceWhenCompleted() throws Exception {
        when(run.getResult()).thenReturn(Result.UNSTABLE);

        int exitCode = runSyncCommand();

        assertEquals(Result.UNSTABLE.ordinal, exitCode);
        assertTrue(stdout.toString(UTF_8).contains("Completed test-job #1 : UNSTABLE"));
        verify(run, times(1)).getResult();
    }
}
