package jenkins.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.ExtensionList;
import hudson.model.InvisibleAction;
import hudson.model.UnprotectedRootAction;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import jenkins.security.UpdateSiteWarningsMonitor;
import net.sf.json.JSON;
import net.sf.json.JSONArray;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;

@WithJenkins
class ProgressiveRenderingTest {

    @Test
    void computationHasRequestAttributes(JenkinsRule j) throws Exception {
        ProgressiveAction action = ExtensionList.lookupSingleton(ProgressiveAction.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.goTo("progressive");
            assertEquals(0, wc.waitForBackgroundJavaScript(5_000));
        }
        assertThat(action.results, is(List.of("value", "[name]", "null", "[]", "same warnings")));
    }

    @TestExtension
    public static class ProgressiveAction extends InvisibleAction implements UnprotectedRootAction {
        final List<String> results = new CopyOnWriteArrayList<>();

        @Override
        public String getUrlName() {
            return "progressive";
        }

        public ProgressiveRendering getHandler() {
            return new ProgressiveRendering() {
                @Override
                protected void compute() {
                    StaplerRequest2 req = Stapler.getCurrentRequest2();
                    req.setAttribute("name", "value");
                    results.add(String.valueOf(req.getAttribute("name")));
                    results.add(Collections.list(req.getAttributeNames()).toString());
                    req.removeAttribute("name");
                    results.add(String.valueOf(req.getAttribute("name")));
                    results.add(Collections.list(req.getAttributeNames()).toString());
                    UpdateSiteWarningsMonitor monitor = ExtensionList.lookupSingleton(UpdateSiteWarningsMonitor.class);
                    Map<?, ?> warnings = monitor.getActivePluginWarningsByPlugin();
                    assertThat(monitor.getActivePluginWarningsByPlugin(), sameInstance(warnings));
                    results.add("same warnings");
                }

                @Override
                protected JSON data() {
                    return new JSONArray();
                }
            };
        }
    }
}
