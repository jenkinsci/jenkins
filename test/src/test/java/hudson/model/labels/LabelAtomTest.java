package hudson.model.labels;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import hudson.model.Label;
import hudson.model.Node;
import hudson.model.User;
import hudson.slaves.Cloud;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class LabelAtomTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void selfLabel() throws Exception {
        j.createSlave("node", "label", null);
        Label self = new LabelAtom("node");
        assertThat(self.isSelfLabel(), is(true));
        Label label = new LabelAtom("label");
        assertThat(label.isSelfLabel(), is(false));
        Label selfJenkins = j.jenkins.getLabel("node");
        assertThat(selfJenkins.isSelfLabel(), is(true));
    }

    @Test
    void getNodes() throws Exception {
        Node n1 = j.createSlave("n1", "label", null);
        Node n2 = j.createSlave("n2", "label label2", null);
        Node n3 = j.createSlave("n3", "label2", null);
        Label l = j.jenkins.getLabel("label");
        Label l2 = j.jenkins.getLabel("label2");
        Label l3 = j.jenkins.getLabel("label3");
        assertThat(l.getNodes().size(), is(2));
        assertThat(l.getNodes(), containsInAnyOrder(n1, n2));
        assertThat(l2.getNodes().size(), is(2));
        assertThat(l2.getNodes(), containsInAnyOrder(n3, n2));
        assertThat(l3.getNodes(), is(empty()));
    }

    @Test
    void getClouds() {
        Cloud test = new TestCloud("test", "label");
        j.jenkins.clouds.add(test);
        Label l = new LabelAtom("label");
        Label l2 = new LabelAtom("label2");
        assertThat(l.getClouds().size(), is(1));
        assertThat(l.getClouds(), containsInAnyOrder(test));
        assertThat(l2.getClouds(), is(empty()));
    }

    @Test
    void isEmpty() throws Exception {
        Label l = new LabelAtom("label");
        assertThat(l.isEmpty(), is(true));
        l = new LabelAtom("label");
        j.createSlave("node", "label", null);
        assertThat(l.isEmpty(), is(false));
        Label l2 = new LabelAtom("label2");
        Cloud test = new TestCloud("test", "label2");
        j.jenkins.clouds.add(test);
        assertThat(l2.isEmpty(), is(false));
    }

    @Test
    @Issue("JENKINS-68155")
    void changeNodeLabel() throws Exception {
        var slave = j.createSlave("node", "label linux", null);
        var label = Label.get("label");
        assertNotNull(label);
        assertThat(label.getNodes(), contains(slave));
        var osLabel = Label.get("linux");
        assertNotNull(osLabel);
        assertThat(osLabel.getNodes(), contains(slave));
        slave.setLabelString("label2 linux");
        j.jenkins.updateNode(slave);
        label = Label.get("label");
        assertNotNull(label);
        assertThat(label.getNodes(), empty());
        var label2 = Label.get("label2");
        assertNotNull(label2);
        assertThat(label2.getNodes(), contains(slave));
        osLabel = Label.get("linux");
        assertNotNull(osLabel);
        assertThat(osLabel.getNodes(), contains(slave));
    }

    @Test
    @Issue("JENKINS-68155")
    void removeNodeLabel() throws Exception {
        var slave = j.createSlave("node", "label", null);
        var label = Label.get("label");
        assertNotNull(label);
        assertThat(label.getNodes(), contains(slave));
        slave.setLabelString(null);
        j.jenkins.updateNode(slave);
        label = Label.get("label");
        assertNotNull(label);
        assertThat(label.getNodes(), empty());
    }

    @Test
    @Issue("#27452")
    void urlOfAtomNamedLikeAnExpressionOpensTheAtom() throws Exception {
        j.createSlave("node", "\"a&&b\"", null);
        LabelAtom atom = j.jenkins.getLabelAtom("a&&b");

        assertThat(atom.getUrl(), is("label/%22a&&b%22/"));
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false)) {
            wc.goTo(atom.getUrl() + "configure"); // only atoms can be configured
        }
    }

    @Test
    @Issue("#27452")
    void urlIsNotQuotedUnlessNeeded() {
        assertThat(new LabelAtom("linux").getUrl(), is("label/linux/"));
        assertThat(new LabelAtom("my agent").getUrl(), is("label/my%20agent/"));
        assertThat(new LabelAtom("box(1)").getUrl(), is("label/box(1)/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "linux", "my agent", "box(1)", "a-b", "R&D", "Bob's", "Hello!",
        "a&&b", "a||b", "a->b", "a<->b", "!a", "(a)", " a", "\"linux\"", "'linux'", "\"a b\"&&c"
    })
    @Issue("#27452")
    void urlAndExpressionAreReadAsTheSameAtom(String name) {
        LabelAtom atom = j.jenkins.getLabelAtom(name);

        String text = URI.create(atom.getUrl()).getPath().replaceFirst("^label/", "").replaceFirst("/$", "");
        assertThat(j.jenkins.getLabel(text), sameInstance(atom));
        assertThat(j.jenkins.getLabel(atom.getExpression()), sameInstance(atom));
    }

    @Test
    @Issue("#27452")
    void urlDoesNotCreateOtherLabels() {
        LabelAtom atom = j.jenkins.getLabelAtom("\"a b\"&&c");

        atom.getUrl();

        // The labels of an agent are read as a single atom if there is one with that name
        assertThat(Label.parse("a b"), containsInAnyOrder(new LabelAtom("a"), new LabelAtom("b")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Issue("#27452")
    void agentPageLinksToTheLabelsOfTheAgent(boolean newAgentPage) throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(
                Map.of("new-agent-page.flag", String.valueOf(newAgentPage))));
        Node node = j.createSlave("node", "linux \"a&&b\"", null);

        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login("alice")) {
            HtmlPage page = wc.goTo(node.toComputer().getUrl());
            assertThat(page.querySelectorAll(".app-agent-overview__labels").isEmpty(), is(!newAgentPage));
            List<String> links = page.getAnchors().stream()
                    .map(HtmlAnchor::getHrefAttribute)
                    .filter(href -> href.contains("/label/"))
                    .toList();
            assertThat(links, containsInAnyOrder(
                    j.contextPath + "/label/linux/", j.contextPath + "/label/%22a&&b%22/"));
        }
    }

    private static class TestCloud extends Cloud {

        private final List<Label> labels;

        TestCloud(String name, String labelString) {
            super(name);
            labels = new ArrayList<>();
            for (String l : labelString.split(" ")) {
                labels.add(new LabelAtom(l));
            }
        }

        @Override
        public boolean canProvision(CloudState s) {
            Label stateLabel = s.getLabel();
            for (Label l : labels) {
                if (stateLabel.equals(l)) {
                    return true;
                }
            }
            return false;
        }
    }
}
