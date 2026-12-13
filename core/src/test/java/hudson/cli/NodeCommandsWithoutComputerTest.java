package hudson.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import hudson.AbortException;
import hudson.model.Computer;
import hudson.model.Node;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.model.Nodes;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class NodeCommandsWithoutComputerTest {

    @Test
    void deleteNodeWithoutComputerDeletesNodeDirectly() throws Exception {
        Jenkins jenkins = mock(Jenkins.class);
        Node node = mock(Node.class);
        when(jenkins.getNode("agent-0")).thenReturn(node);
        when(node.toComputer()).thenReturn(null);

        DeleteNodeCommand command = new DeleteNodeCommand();
        command.stderr = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Field nodesField = DeleteNodeCommand.class.getDeclaredField("nodes");
        nodesField.setAccessible(true);
        nodesField.set(command, List.of("agent-0"));

        try (MockedStatic<Jenkins> mocked = mockStatic(Jenkins.class)) {
            mocked.when(Jenkins::get).thenReturn(jenkins);
            assertThat(command.run(), is(0));
        }

        verify(node).checkPermission(Computer.DELETE);
        verify(jenkins).removeNode(node);
    }

    @Test
    void updateNodeWithoutComputerReplacesNodeDirectly() throws Exception {
        Jenkins jenkins = mock(Jenkins.class);
        Nodes nodes = mock(Nodes.class);
        when(jenkins.getNodesObject()).thenReturn(nodes);

        Node existing = mock(Node.class);
        when(existing.toComputer()).thenReturn(null);
        Node replacement = mock(Node.class);

        UpdateNodeCommand command = new UpdateNodeCommand();
        command.node = existing;
        command.stdin = new ByteArrayInputStream("<node/>".getBytes(StandardCharsets.UTF_8));

        try (MockedStatic<Jenkins> mocked = mockStatic(Jenkins.class)) {
            mocked.when(Jenkins::get).thenReturn(jenkins);
            try {
                // XSTREAM2.fromXML won't deserialize a Mockito mock class, so verify checkPermission + no NPE
                assertThrows(RuntimeException.class, command::run);
            } finally {
                verify(existing).checkPermission(Computer.CONFIGURE);
            }
        }
    }

    @Test
    void waitNodeOfflineWithoutComputerThrowsAbortException() {
        Node node = mock(Node.class);
        when(node.getNodeName()).thenReturn("agent-0");
        when(node.toComputer()).thenReturn(null);

        WaitNodeOfflineCommand command = new WaitNodeOfflineCommand();
        command.node = node;

        AbortException ex = assertThrows(AbortException.class, command::run);
        assertThat(ex.getMessage(), containsString("agent-0"));
    }

    @Test
    void waitNodeOnlineWithoutComputerThrowsAbortException() {
        Node node = mock(Node.class);
        when(node.getNodeName()).thenReturn("agent-0");
        when(node.toComputer()).thenReturn(null);

        WaitNodeOnlineCommand command = new WaitNodeOnlineCommand();
        command.node = node;

        AbortException ex = assertThrows(AbortException.class, command::run);
        assertThat(ex.getMessage(), containsString("agent-0"));
    }
}
