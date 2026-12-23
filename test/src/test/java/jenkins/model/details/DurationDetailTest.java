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

package jenkins.model.details;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ItemGroup;
import hudson.model.Job;
import hudson.model.Result;
import hudson.model.Run;
import hudson.model.RunMap;
import hudson.model.TopLevelItem;
import hudson.model.TopLevelItemDescriptor;
import hudson.model.User;
import hudson.slaves.DumbSlave;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DurationDetailTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
    }

    @Test
    void buildOnAgentShowsAgent() throws Exception {
        DumbSlave agent = j.createOnlineSlave();
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        assertThat(durationDetail(b), containsString("on " + agent.getNodeName()));
    }

    /**
     * A run that is not an {@link hudson.model.AbstractBuild}, such as a Pipeline build, is not tied to a single node.
     */
    @Test
    void runNotTiedToNodeShowsOnlyDuration() throws Exception {
        j.createOnlineSlave();
        NodelessJob p = j.jenkins.createProject(NodelessJob.class, "nodeless");
        NodelessRun b = p.newRun();

        String detail = durationDetail(b);
        assertThat(detail, startsWith("Took "));
        assertThat(detail, not(containsString(" on ")));
        assertThat(detail, not(containsString("built-in")));
    }

    private String durationDetail(Run<?, ?> b) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login("alice")) {
            HtmlPage page = wc.getPage(b);
            return page.querySelectorAll(".jenkins-details__item").stream()
                    .map(item -> item.getTextContent().strip().replaceAll("\\s+", " "))
                    .filter(text -> text.startsWith("Took "))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No duration detail in " + page.asNormalizedText()));
        }
    }

    public static class NodelessRun extends Run<NodelessJob, NodelessRun> {
        NodelessRun(@NonNull NodelessJob job) throws IOException {
            super(job);
        }

        NodelessRun(@NonNull NodelessJob job, File buildDir) throws IOException {
            super(job, buildDir);
        }

        void complete() {
            result = Result.SUCCESS;
            onEndBuilding();
        }
    }

    public static class NodelessJob extends Job<NodelessJob, NodelessRun> implements TopLevelItem {

        private transient RunMap<NodelessRun> runs;

        @SuppressWarnings("checkstyle:redundantmodifier")
        public NodelessJob(ItemGroup<?> parent, String name) {
            super(parent, name);
        }

        NodelessRun newRun() throws IOException {
            NodelessRun run = new NodelessRun(this);
            run.complete();
            _getRuns().put(run);
            return run;
        }

        @Override
        public boolean isBuildable() {
            return false;
        }

        @Override
        protected synchronized RunMap<NodelessRun> _getRuns() {
            if (runs == null) {
                runs = new RunMap<>(this, new RunMap.Constructor<NodelessRun>() {
                    @Override
                    public NodelessRun create(File dir) throws IOException {
                        return new NodelessRun(NodelessJob.this, dir);
                    }

                    @Override
                    public Class<NodelessRun> getBuildClass() {
                        return NodelessRun.class;
                    }
                });
            }
            return runs;
        }

        @Override
        protected void removeRun(NodelessRun run) {
            _getRuns().remove(run);
        }

        @Override
        public DescriptorImpl getDescriptor() {
            return (DescriptorImpl) Jenkins.get().getDescriptorOrDie(getClass());
        }

        @TestExtension
        public static class DescriptorImpl extends TopLevelItemDescriptor {
            @Override
            public TopLevelItem newInstance(ItemGroup parent, String name) {
                return new NodelessJob(parent, name);
            }
        }
    }
}
