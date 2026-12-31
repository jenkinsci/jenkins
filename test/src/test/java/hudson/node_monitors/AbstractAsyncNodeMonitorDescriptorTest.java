package hudson.node_monitors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThan;

import hudson.model.Computer;
import hudson.remoting.Callable;
import java.io.IOException;
import java.io.Serial;
import java.io.Serializable;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import jenkins.security.MasterToSlaveCallable;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class AbstractAsyncNodeMonitorDescriptorTest {

    private static final long DELAY = TimeUnit.SECONDS.toMillis(3);

    @Test
    @Issue("JENKINS-73448")
    void slowAgentsDoNotDelayOtherResponses(JenkinsRule j) throws Exception {
        // The order in which the agents are processed is not defined, so use several of both kinds
        Set<Computer> slow = new HashSet<>();
        Set<Computer> fast = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            slow.add(j.createOnlineSlave().toComputer());
            fast.add(j.createOnlineSlave().toComputer());
        }
        AbstractAsyncNodeMonitorDescriptor<Response> descriptor = new AbstractAsyncNodeMonitorDescriptor<>(ResponseTimeMonitor.class) {
            @Override
            protected Callable<Response, IOException> createCallable(Computer c) {
                return new Respond(slow.contains(c) ? DELAY : 0);
            }
        };
        descriptor.monitor(); // load the classes on the agents

        long start = System.currentTimeMillis();
        Map<Computer, Response> responses = descriptor.monitor();

        for (Computer c : fast) {
            assertThat(responses.get(c).receivedAt - start, lessThan(DELAY));
        }
        for (Computer c : slow) {
            assertThat(responses.get(c).receivedAt - start, greaterThanOrEqualTo(DELAY));
        }
    }

    private static final class Respond extends MasterToSlaveCallable<Response, IOException> {
        @Serial
        private static final long serialVersionUID = 1L;

        private final long delay;

        private Respond(long delay) {
            this.delay = delay;
        }

        @Override
        public Response call() throws IOException {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return new Response();
        }
    }

    private static final class Response implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private transient long receivedAt;

        @Serial
        private Object readResolve() {
            receivedAt = System.currentTimeMillis();
            return this;
        }
    }
}
