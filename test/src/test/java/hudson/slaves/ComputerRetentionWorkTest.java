package hudson.slaves;

import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.ExtensionList;
import hudson.model.Computer;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ComputerRetentionWorkTest {

    @Test
    void failingStrategyDoesNotSkipOtherAgents(JenkinsRule j) throws Exception {
        AtomicBoolean firstChecked = new AtomicBoolean();
        AtomicBoolean secondChecked = new AtomicBoolean();
        // Both throw, so the outcome does not depend on the iteration order of the computers.
        addAgent(j, "first", firstChecked);
        addAgent(j, "second", secondChecked);
        firstChecked.set(false);
        secondChecked.set(false);

        ExtensionList.lookupSingleton(ComputerRetentionWork.class).doAperiodicRun();

        assertTrue(firstChecked.get(), "first agent was checked");
        assertTrue(secondChecked.get(), "second agent was checked");
    }

    private static void addAgent(JenkinsRule j, String name, AtomicBoolean checked) throws Exception {
        DumbSlave agent = new DumbSlave(name, "/tmp/" + name, j.createComputerLauncher(null));
        agent.setRetentionStrategy(new ThrowingStrategy(checked));
        j.jenkins.addNode(agent);
    }

    private static class ThrowingStrategy extends RetentionStrategy<Computer> {

        private final transient AtomicBoolean checked;

        ThrowingStrategy(AtomicBoolean checked) {
            this.checked = checked;
        }

        @Override
        public long check(Computer c) {
            if (checked != null) {
                checked.set(true);
            }
            throw new IllegalStateException("simulated failure");
        }

        @Override
        public void start(Computer c) {
            // do not check on start
        }
    }
}
