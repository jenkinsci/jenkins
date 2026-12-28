/*
 * The MIT License
 *
 * Copyright (c) 2015, CloudBees, Inc.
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

package hudson.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URL;
import java.util.Arrays;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.xml.sax.SAXException;

/**
 * @author <a href="mailto:tom.fennelly@gmail.com">tom.fennelly@gmail.com</a>
 */
@WithJenkins
class UpdateCenterPluginInstallTest {

    private JenkinsRule jenkinsRule;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        jenkinsRule = rule;
        jenkinsRule.jenkins.getUpdateCenter().getSite(UpdateCenter.ID_DEFAULT).updateDirectlyNow(false);
        InetSocketAddress address = new InetSocketAddress("updates.jenkins-ci.org", 80);
        assertFalse(address.isUnresolved(), "Unable to resolve updates.jenkins-ci.org");
    }

    @Test
    void test_installUnknownPlugin() throws IOException, SAXException {
        JenkinsRule.JSONWebResponse response = jenkinsRule.postJSON("pluginManager/installPlugins", buildInstallPayload("unknown_plugin_xyz"));
        JSONObject json = response.getJSONObject();

        assertEquals("error", json.get("status"));
        assertEquals("No such plugin: unknown_plugin_xyz", json.get("message"));
        assertEquals("error", json.get("status"));
        assertEquals("No such plugin: unknown_plugin_xyz", json.get("message"));
    }

    @Test
    void test_installKnownPlugins() throws IOException, SAXException {
        JenkinsRule.JSONWebResponse installResponse = jenkinsRule.postJSON("pluginManager/installPlugins", buildInstallPayload("changelog-history", "git"));
        JSONObject json = installResponse.getJSONObject();

        assertEquals("ok", json.get("status"));
        JSONObject data = json.getJSONObject("data");
        assertTrue(data.has("correlationId"));

        String correlationId = data.getString("correlationId");
        JSONObject installStatus = jenkinsRule.getJSON("updateCenter/installStatus?correlationId=" + correlationId).getJSONObject();
        assertEquals("ok", json.get("status"));
        JSONObject status = installStatus.getJSONObject("data");
        JSONArray states = status.getJSONArray("jobs");
        assertEquals(2, states.size(), states.toString());

        JSONObject pluginInstallState = states.getJSONObject(0);
        assertEquals("changelog-history", pluginInstallState.get("name"));
        pluginInstallState = states.getJSONObject(1);
        assertEquals("git", pluginInstallState.get("name"));
    }

    @Test
    void installStatusTellsWhichDownloadIsMissing() throws Exception {
        URL missing = new URI(jenkinsRule.getURL() + "missing.hpi").toURL();
        assertEquals("Failed to download from " + missing + ". " + Messages.UpdateCenter_DownloadNotFound(), failToInstallFrom(missing));
    }

    @Test
    void installStatusTellsWhyDownloadFailed() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        assertThat(failToInstallFrom(new URI("http://localhost:" + port + "/structs.hpi").toURL()),
                allOf(startsWith("Failed to download from http://localhost:" + port), containsString("ConnectException")));
    }

    private String failToInstallFrom(URL url) throws Exception {
        UpdateCenter updateCenter = jenkinsRule.jenkins.getUpdateCenter();
        UpdateSite site = updateCenter.getSite(UpdateCenter.ID_DEFAULT);
        updateCenter.addJob(updateCenter.new InstallationJob(site.getPlugin("structs"), site, Jenkins.ANONYMOUS2, true) {
            @Override
            protected URL getURL() {
                return url;
            }
        }).get();

        JSONObject job = jenkinsRule.getJSON("updateCenter/installStatus").getJSONObject()
                .getJSONObject("data").getJSONArray("jobs").getJSONObject(0);
        assertEquals("Failure", job.get("installStatus"));
        return job.getString("errorMessage");
    }

    private JSONObject buildInstallPayload(String... plugins) {
        JSONObject payload = new JSONObject();
        payload.put("dynamicLoad", true);
        payload.put("plugins", JSONArray.fromObject(Arrays.asList(plugins)));
        return payload;
    }
}
