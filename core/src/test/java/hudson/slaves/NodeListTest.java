package hudson.slaves;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.model.Node;
import java.util.List;
import org.junit.jupiter.api.Test;

class NodeListTest {

    private static Node mockNode(String name) {
        Node node = mock(Node.class);
        when(node.getNodeName()).thenReturn(name);
        return node;
    }

    @Test
    void equalsAndHashCodeFollowListContract() {
        Node a = mockNode("agent-a");
        Node b = mockNode("agent-b");

        NodeList list1 = new NodeList(a, b);
        NodeList list2 = new NodeList(a, b);
        NodeList differentOrder = new NodeList(b, a);
        List<Node> plainList = List.of(a, b);

        assertThat(list1, is(equalTo(list2)));
        assertThat(list1.hashCode(), is(equalTo(list2.hashCode())));
        assertThat(list1, is(equalTo(plainList)));
        assertThat(plainList, is(equalTo(list1)));
        assertThat(list1, is(not(equalTo(differentOrder))));
    }

    @Test
    void getNodeReturnsMatchingNodeOrNull() {
        Node a = mockNode("agent-a");
        NodeList list = new NodeList(a);

        assertThat(list.getNode("agent-a"), is(equalTo(a)));
        assertThat(list.getNode("missing"), is(nullValue()));
    }

    @Test
    void duplicateNodeNamesThrowIllegalArgumentException() {
        Node a1 = mockNode("dup");
        Node a2 = mockNode("dup");

        assertThrows(IllegalArgumentException.class, () -> new NodeList(a1, a2));
    }
}
