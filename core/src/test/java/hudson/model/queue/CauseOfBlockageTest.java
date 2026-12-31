package hudson.model.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import hudson.model.Computer;
import hudson.model.Messages;
import hudson.model.Node;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;

class CauseOfBlockageTest {

    @Issue("JENKINS-36720")
    @Test
    void becauseNodeIsOfflineUsesSingleToComputerLookup() {
        verifyShortDescription(
                CauseOfBlockage.BecauseNodeIsOffline::new,
                Messages::Queue_NodeOffline);
    }

    @Issue("JENKINS-36720")
    @Test
    void becauseNodeIsBusyUsesSingleToComputerLookup() {
        verifyShortDescription(
                CauseOfBlockage.BecauseNodeIsBusy::new,
                Messages::Queue_WaitingForNextAvailableExecutorOn);
    }

    private void verifyShortDescription(
            Function<Node, CauseOfBlockage> factory,
            Function<String, String> expectedMessage) {
        Node node = mock(Node.class);
        when(node.getDisplayName()).thenReturn("node-display");
        Computer computer = mock(Computer.class);
        when(computer.getDisplayName()).thenReturn("computer-display");

        CauseOfBlockage cause = factory.apply(node);

        // When Computer exists, use its display name without calling toComputer() twice.
        doReturn(computer, (Computer) null).when(node).toComputer();
        assertEquals(expectedMessage.apply("computer-display"), cause.getShortDescription());
        verify(node, times(1)).toComputer();

        // When Computer is absent, fall back to the Node's display name.
        doReturn(null).when(node).toComputer();
        assertEquals(expectedMessage.apply("node-display"), cause.getShortDescription());
    }
}
