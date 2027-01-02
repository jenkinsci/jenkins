/*
 * The MIT License
 *
 * Copyright 2012 Jesse Glick.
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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.PluginWrapper;
import hudson.model.UpdateSite.Data;
import hudson.util.FormValidation;
import hudson.util.PersistedList;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import jenkins.model.Jenkins;
import jenkins.security.UpdateSiteWarningsConfiguration;
import jenkins.security.UpdateSiteWarningsMonitor;
import jenkins.util.JSONSignatureValidator;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.apache.commons.io.FilenameUtils;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
public class UpdateSiteTest {
    private final String RELATIVE_BASE = "/_relative/";
    private Server server;
    private URL baseUrl;

    private JenkinsRule j;

    private static String getResource(String resourceName) throws IOException {
        try {
            URL url = UpdateSiteTest.class.getResource(resourceName);
            if (url == null) {
                url = extract(resourceName);
            }
            return url != null ? Files.readString(Paths.get(url.toURI()), StandardCharsets.UTF_8) : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    public static URL extract(String resourceName) throws IOException {
        URL url = UpdateSiteTest.class.getResource(resourceName + ".zip");
        if (url == null) {
            return null;
        }
        try (InputStream is = url.openStream(); ZipInputStream zis = new ZipInputStream(is)) {
            ZipEntry zipEntry = zis.getNextEntry();
            assertEquals(resourceName, zipEntry.getName());
            Path result = Files.createTempFile(FilenameUtils.getBaseName(resourceName), FilenameUtils.getExtension(resourceName));
            result.toFile().deleteOnExit();
            Files.copy(zis, result, StandardCopyOption.REPLACE_EXISTING);
            assertNull(zis.getNextEntry());
            return result.toUri().toURL();
        }
    }

    /**
     * Startup a web server to access resources via HTTP.
     */
    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        server = new Server();
        ServerConnector connector = new ServerConnector(server);
        server.addConnector(connector);
        server.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws IOException {
                String target = request.getHttpURI().getPath();
                if (target.startsWith(RELATIVE_BASE)) {
                    target = target.substring(RELATIVE_BASE.length());
                }
                String responseBody = getResource(target);
                if (responseBody != null) {
                    response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                    response.setStatus(HttpStatus.OK_200);
                    Content.Sink.write(response, true, responseBody, callback);
                    return true;
                }
                return false;
            }
        });
        server.start();
        baseUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();
    }

    @AfterEach
    void shutdownWebserver() throws Exception {
        server.stop();
    }

    @Test
    void relativeURLs() throws Exception {
        URL url = new URL(baseUrl, "/plugins/htmlpublisher-update-center.json");
        UpdateSite site = new UpdateSite(UpdateCenter.ID_DEFAULT, url.toString());
        overrideUpdateSite(site);
        assertEquals(FormValidation.ok(), site.updateDirectly(false).get());
        Data data = site.getData();
        assertNotNull(data);
        assertEquals(new URL(url, "jenkins.war").toString(), data.core.url);
        assertEquals(new HashSet<>(Arrays.asList("htmlpublisher", "dummy")), data.plugins.keySet());
        assertEquals(new URL(url, "htmlpublisher.jpi").toString(), data.plugins.get("htmlpublisher").url);
        assertEquals("http://nowhere.net/dummy.hpi", data.plugins.get("dummy").url);

        UpdateSite.Plugin htmlPublisherPlugin = data.plugins.get("htmlpublisher");
        assertEquals("HTML Publisher", htmlPublisherPlugin.getDisplayName(), "Wrong name of plugin found");
    }

    @Test
    void wikiUrlFromSingleSite() throws Exception {
        UpdateSite site = getUpdateSite("/plugins/htmlpublisher-update-center.json");
        overrideUpdateSite(site);
        PluginWrapper wrapper = buildPluginWrapper("dummy", "https://wiki.jenkins.io/display/JENKINS/dummy");
        assertEquals("https://plugins.jenkins.io/dummy", wrapper.getUrl());
    }

    @Test
    void wikiUrlFromMoreSites() throws Exception {
        UpdateSite site = getUpdateSite("/plugins/htmlpublisher-update-center.json");
        UpdateSite alternativeSite = getUpdateSite("/plugins/alternative-update-center.json", "alternative");
        overrideUpdateSite(site, alternativeSite);
        // sites use different Wiki URL for dummy -> use URL from manifest
        PluginWrapper wrapper = buildPluginWrapper("dummy", "https://wiki.jenkins.io/display/JENKINS/dummy");
        assertEquals("https://wiki.jenkins.io/display/JENKINS/dummy", wrapper.getUrl());
        // sites use the same Wiki URL for HTML Publisher -> use it
        wrapper = buildPluginWrapper("htmlpublisher", "https://plugins.jenkins.io/htmlpublisher");
        assertEquals("https://plugins.jenkins.io/htmlpublisher", wrapper.getUrl());
        // only one site has it
        wrapper = buildPluginWrapper("foo", "https://wiki.jenkins.io/display/JENKINS/foo");
        assertEquals("https://plugins.jenkins.io/foo", wrapper.getUrl());
    }

    @Test
    void updateDirectlyWithJson() throws Exception {
        UpdateSite us = new UpdateSite("default", new URL(baseUrl, "update-center.json").toExternalForm());
        assertNull(us.getPlugin("AdaptivePlugin"));
        assertEquals(FormValidation.ok(), us.updateDirectly(/* TODO the certificate is now expired, and downloading a fresh copy did not seem to help */false).get());
        assertNotNull(us.getPlugin("AdaptivePlugin"));
    }

    @Test
    void lackOfDataDoesNotFailWarningsCode() {
        assertNull(j.jenkins.getUpdateCenter().getSite("default").getData(), "plugin data is not present");

        // nothing breaking?
        j.jenkins.getExtensionList(UpdateSiteWarningsMonitor.class).getFirst().getActivePluginWarningsByPlugin();
        j.jenkins.getExtensionList(UpdateSiteWarningsMonitor.class).getFirst().getActiveCoreWarnings();
        j.jenkins.getExtensionList(UpdateSiteWarningsConfiguration.class).getFirst().getAllWarnings();
    }

    @Test
    void incompleteWarningsJson() throws Exception {
        UpdateSite site = getUpdateSite("/plugins/warnings-update-center-malformed.json");
        overrideUpdateSite(site);
        assertEquals(7, site.getData().getWarnings().size(), "number of warnings");
        assertNotEquals(Collections.emptyMap(), site.getData().plugins, "plugin data is present");
    }

    @Issue("JENKINS-73760")
    @Test
    void isLegacyDefault() {
        assertFalse(new UpdateSite(null, "url").isLegacyDefault(), "isLegacyDefault should be false with null id");
        assertFalse(
                new UpdateSite("dummy", "http://updates.jenkins-ci.org/").isLegacyDefault(),
                "isLegacyDefault should be false when id is not default and url is http://updates.jenkins-ci.org/");
        assertTrue(
                new UpdateSite(UpdateCenter.PREDEFINED_UPDATE_SITE_ID, "http://updates.jenkins-ci.org/").isLegacyDefault(),
                "isLegacyDefault should be true when id is default and url is http://updates.jenkins-ci.org/");
        assertFalse(new UpdateSite(null, null).isLegacyDefault(), "isLegacyDefault should be false with null url");
    }

    @Test
    void getAvailables() throws Exception {
        UpdateSite site = getUpdateSite("/plugins/available-update-center.json");
        List<UpdateSite.Plugin> available = site.getAvailables();
        assertEquals("ALowTitle", available.get(0).getDisplayName());
        assertEquals("TheHighTitle", available.get(1).getDisplayName());
    }

    @Test
    void deprecations() throws Exception {
        UpdateSite site = getUpdateSite("/plugins/deprecations-update-center.json");

        // present in plugins section of update-center.json, not deprecated
        UpdateSite.Plugin credentials = site.getPlugin("credentials");
        assertNotNull(credentials);
        assertFalse(credentials.isDeprecated());
        assertNull(credentials.getDeprecation());
        assertNull(site.getData().getDeprecations().get("credentials"));

        // present in plugins section of update-center.json, deprecated via label and top-level list
        UpdateSite.Plugin iconShim = site.getPlugin("icon-shim");
        assertNotNull(iconShim);
        assertTrue(iconShim.isDeprecated());
        assertEquals("https://www.jenkins.io/deprecations/icon-shim/", iconShim.getDeprecation().url);
        assertEquals("https://www.jenkins.io/deprecations/icon-shim/", site.getData().getDeprecations().get("icon-shim").url);

        // present in plugins section of update-center.json, deprecated via label only
        UpdateSite.Plugin tokenMacro = site.getPlugin("token-macro");
        assertNotNull(tokenMacro);
        assertTrue(tokenMacro.isDeprecated());
        assertEquals("https://wiki.jenkins-ci.org/display/JENKINS/Token+Macro+Plugin", tokenMacro.getDeprecation().url);
        assertEquals("https://wiki.jenkins-ci.org/display/JENKINS/Token+Macro+Plugin", site.getData().getDeprecations().get("token-macro").url);

        // not in plugins section of update-center.json, deprecated via top-level list
        UpdateSite.Plugin variant = site.getPlugin("variant");
        assertNull(variant);
        assertEquals("https://www.jenkins.io/deprecations/variant/", site.getData().getDeprecations().get("variant").url);
    }

    @Test
    void deprecationsFromCustomSiteIdWithoutDefaultSite() throws Exception {
        UpdateSite mirror = getUpdateSite("/plugins/deprecations-update-center.json", "custom-mirror");
        overrideUpdateSite(mirror);

        UpdateSite.Plugin iconShim = mirror.getPlugin("icon-shim");
        assertNotNull(iconShim);
        assertTrue(iconShim.isDeprecated());
        assertEquals("https://www.jenkins.io/deprecations/icon-shim/", iconShim.getDeprecation().url);

        UpdateSite.Plugin tokenMacro = mirror.getPlugin("token-macro");
        assertNotNull(tokenMacro);
        assertTrue(tokenMacro.isDeprecated());
        assertEquals("https://wiki.jenkins-ci.org/display/JENKINS/Token+Macro+Plugin", tokenMacro.getDeprecation().url);

        UpdateSite.Plugin credentials = mirror.getPlugin("credentials");
        assertNotNull(credentials);
        assertFalse(credentials.isDeprecated());
        assertNull(credentials.getDeprecation());

        JenkinsRule.JSONWebResponse response = j.getJSON("pluginManager/pluginsSearch?query=icon-shim&limit=5");
        JSONObject json = response.getJSONObject();
        assertTrue(json.has("data"));
        JSONArray plugins = json.getJSONArray("data");
        assertEquals(1, plugins.size());
        assertEquals("icon-shim", plugins.getJSONObject(0).getString("name"));
        assertTrue(plugins.getJSONObject(0).has("deprecated"));
    }

    @Test
    void deprecationsUseEnclosingSiteWhenDefaultHasDifferentData() throws Exception {
        UpdateSite defaultSite = getUpdateSite("/plugins/available-update-center.json", UpdateCenter.ID_DEFAULT);
        UpdateSite mirror = getUpdateSite("/plugins/deprecations-update-center.json", "custom-mirror");
        overrideUpdateSite(defaultSite, mirror);

        UpdateSite.Plugin iconShim = mirror.getPlugin("icon-shim");
        assertNotNull(iconShim);
        assertTrue(iconShim.isDeprecated());
        assertEquals("https://www.jenkins.io/deprecations/icon-shim/", iconShim.getDeprecation().url);

        assertTrue(Files.deleteIfExists(j.jenkins.getRootDir().toPath().resolve("updates").resolve(mirror.getId() + ".json")));
        mirror.doInvalidateData();
        assertFalse(iconShim.isDeprecated());
        assertNull(iconShim.getDeprecation());
    }

    private UpdateSite getUpdateSite(String path) throws Exception {
        return getUpdateSite(path, UpdateCenter.ID_DEFAULT);
    }

    private UpdateSite getUpdateSite(String path, String id) throws Exception {
        URL url = new URL(baseUrl, path);
        UpdateSite site = new UpdateSite(id, url.toString());
        assertEquals(FormValidation.ok(), site.updateDirectly(false).get());
        return site;
    }

    private void overrideUpdateSite(UpdateSite... overrideSites) {
        PersistedList<UpdateSite> sites = j.jenkins.getUpdateCenter().getSites();
        sites.clear();
        sites.addAll(Arrays.asList(overrideSites));
    }

    private PluginWrapper buildPluginWrapper(String name, String wikiUrl) {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(new Attributes.Name("Short-Name"), name);
        attributes.put(new Attributes.Name("Plugin-Version"), "1.0.0");
        attributes.put(new Attributes.Name("Url"), wikiUrl);
        return new PluginWrapper(
                Jenkins.get().getPluginManager(),
                new File("/tmp/" + name + ".jpi"),
                manifest,
                null,
                null,
                new File("/tmp/" + name + ".jpi.disabled"),
                null,
                new ArrayList<>()
        );
    }

    @Test
    void signatureVerificationFailureIncludesUpdateSiteUrl() throws Exception {
        // Create an UpdateSite with an invalid/malformed signature that will trigger an error
        URL url = new URL(baseUrl, "/plugins/invalid-signature-update-center.json");
        UpdateSite site = new UpdateSite(UpdateCenter.ID_DEFAULT, url.toString());
        overrideUpdateSite(site);

        FormValidation validation = site.updateDirectlyNow(true);

        assertEquals(FormValidation.Kind.ERROR, validation.kind);

        String message = validation.getMessage();
        assertNotNull(message);
        assertTrue(
                message.contains(url.toString()),
                "Signature verification error should include update site URL"
        );
        assertThat(message, containsString("Empty input"));
        // The message is HTML, escaped once: an entity escaped again would start with &amp;
        assertThat(message, not(containsString("&amp;#")));
    }

    @Test
    void signatureVerificationFailureIncludesUpdateSiteUrlWithoutPath() throws Exception {
        // Create an UpdateSite with an invalid/malformed signature that will trigger an error that involves Path
        URL url = new URL(baseUrl, "/plugins/invalid-signature-update-center-core-cm.json");
        UpdateSite site = new UpdateSite(UpdateCenter.ID_DEFAULT, url.toString());
        overrideUpdateSite(site);

        FormValidation validation = site.updateDirectlyNow(true);

        assertEquals(FormValidation.Kind.ERROR, validation.kind);

        String message = validation.getMessage();
        assertNotNull(message);
        assertTrue(
                message.contains(url.toString()),
                "Signature verification error should include update site URL"
        );
        assertThat(message, containsString("Path does not chain with any of the trust anchors"));
        // The message is HTML, escaped once: an entity escaped again would start with &amp;
        assertThat(message, not(containsString("&amp;#")));
    }

    @Test
    void signatureVerificationFailureWithoutUrl() throws Exception {
        // A site without a URL still gets an error, not a NullPointerException
        JSONObject json;
        try (InputStream in = new URL(baseUrl, "/plugins/invalid-signature-update-center.json").openStream()) {
            json = JSONObject.fromObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        UpdateSite site = new UpdateSite(UpdateCenter.ID_DEFAULT, null);

        FormValidation validation = site.verifySignatureInternal(json);

        assertEquals(FormValidation.Kind.ERROR, validation.kind);
        assertThat(validation.getMessage(), containsString("(URL: null)"));
    }

    @Test
    void signatureVerificationFailureAddsUrlWhenPathPatternDoesNotMatch() throws Exception {
        // " Path" comes before "update site", so the site identifier cannot be replaced and the URL is added at the end
        UpdateSite site = new FixedResultUpdateSite("https://example.org/update-center.json",
                "Trust Path is broken for update site 'default'");

        FormValidation validation = site.verifySignatureInternal(new JSONObject());

        assertEquals(FormValidation.Kind.ERROR, validation.kind);
        assertThat(validation.getMessage(), containsString("Trust Path is broken for update site"));
        assertThat(validation.getMessage(), containsString("(URL: https://example.org/update-center.json)"));
    }

    @Test
    void signatureVerificationFailureKeepsHiddenDetailsHidden() throws Exception {
        // " Path" appears only in the hidden stack trace, so the site identifier is kept, the details stay hidden, and the URL is added at the end
        UpdateSite site = new FixedResultUpdateSite("https://example.org/update-center.json",
                FormValidation.error(new Exception("Path does not chain"), "Signature failed in update site 'x'"));

        String message = site.verifySignatureInternal(new JSONObject()).getMessage();

        // The URL follows the visible message, before the hidden details, which are kept as they are
        assertThat(message, containsString("Signature failed in update site &#039;x&#039; (URL: https://example.org/update-center.json) </div><div><a href='#' class='showDetails'>"));
        assertThat(message, containsString("<pre style='display:none'>"));
    }

    @Test
    void signatureVerificationFailureLeavesHiddenDetailsUnchanged() throws Exception {
        // "update site ... Path" appears only in the hidden stack trace, so it is not rewritten there, and the URL is added to the visible text
        UpdateSite site = new FixedResultUpdateSite("https://example.org/update-center.json",
                FormValidation.error(new IOException("Signature verification failed in update site 'default': Path does not chain"), "Could not verify update site data"));

        String message = site.verifySignatureInternal(new JSONObject()).getMessage();

        assertThat(message, containsString("Could not verify update site data (URL: https://example.org/update-center.json) </div>"));
        assertThat(message, containsString("update site &#039;default&#039;: Path does not chain"));
    }

    @Test
    void signatureVerificationFailureAddsMissingUrlEvenIfTheMessageSaysNull() throws Exception {
        UpdateSite site = new FixedResultUpdateSite(null, FormValidation.error("Signature verification failed: null"));

        assertThat(site.verifySignatureInternal(new JSONObject()).getMessage(), containsString("(URL: null)"));
    }

    private static final class FixedResultUpdateSite extends UpdateSite {
        private final FormValidation result;

        FixedResultUpdateSite(String url, String error) {
            this(url, FormValidation.error(error));
        }

        FixedResultUpdateSite(String url, FormValidation result) {
            super(UpdateCenter.ID_DEFAULT, url);
            this.result = result;
        }

        @Override
        protected JSONSignatureValidator getJsonSignatureValidator(String name) {
            return new JSONSignatureValidator("test") {
                @Override
                public FormValidation verifySignature(JSONObject o) {
                    return result;
                }
            };
        }
    }

    @Test
    void signatureVerificationFailureNamesTheFetchedUrl() throws Exception {
        // The data is fetched from getUrl(), which a subclass may override, so the error names that URL
        URL url = new URL(baseUrl, "/plugins/invalid-signature-update-center.json");
        UpdateSite site = new MirrorUpdateSite("https://configured.invalid/update-center.json", url.toString());
        overrideUpdateSite(site);

        FormValidation validation = site.updateDirectlyNow(true);

        assertEquals(FormValidation.Kind.ERROR, validation.kind);
        assertThat(validation.getMessage(), containsString(url.toString()));
        assertThat(validation.getMessage(), not(containsString("configured.invalid")));
    }

    private static final class MirrorUpdateSite extends UpdateSite {
        private final String mirrorUrl;

        MirrorUpdateSite(String url, String mirrorUrl) {
            super(UpdateCenter.ID_DEFAULT, url);
            this.mirrorUrl = mirrorUrl;
        }

        @Override
        public String getUrl() {
            return mirrorUrl;
        }
    }

    @Test
    void signatureVerificationFailureKeepsDollarSignsInUpdateSiteUrl() throws Exception {
        // A '$' in the URL must not be read as a group reference when the URL replaces the site identifier
        URL url = new URL(baseUrl, "/plugins/invalid-signature-update-center-core-cm.json?mirror=$1");
        UpdateSite site = new UpdateSite(UpdateCenter.ID_DEFAULT, url.toString());
        overrideUpdateSite(site);

        FormValidation validation = site.updateDirectlyNow(true);

        assertEquals(FormValidation.Kind.ERROR, validation.kind);
        assertThat(validation.getMessage(), containsString(url.toString()));
    }

    @Test
    void disableAllUpdatesBlocksAllRefreshPathsAndPreservesCachedData() throws Exception {
        // Prevent tool installer metadata fetches to ensure test is fully local
        boolean originalDownloadServiceNeverUpdate = DownloadService.neverUpdate;
        DownloadService.neverUpdate = true;

        try {
            // Track HTTP requests to verify none are made when property is enabled
            final java.util.concurrent.atomic.AtomicInteger requestCount = new java.util.concurrent.atomic.AtomicInteger(0);

            // Create a test server that counts requests
            Server testServer = new Server();
            ServerConnector connector = new ServerConnector(testServer);
            testServer.addConnector(connector);
            testServer.setHandler(new Handler.Abstract() {
                @Override
                public boolean handle(Request request, Response response, Callback callback) throws IOException {
                    requestCount.incrementAndGet();
                    String target = request.getHttpURI().getPath();
                    if (target.startsWith(RELATIVE_BASE)) {
                        target = target.substring(RELATIVE_BASE.length());
                    }
                    String responseBody = getResource(target);
                    if (responseBody != null) {
                        response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                        response.setStatus(HttpStatus.OK_200);
                        Content.Sink.write(response, true, responseBody, callback);
                        return true;
                    }
                    return false;
                }
            });
            testServer.start();
            URL testUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();

            try {
            // Create two sites with cached data to test that updates are blocked once data exists
            URL site1Url = new URL(testUrl, "update-center.json");
            URL site2Url = new URL(testUrl, "update-center.json");

            UpdateSite site1 = new UpdateSite("test-site-1", site1Url.toString());
            UpdateSite site2 = new UpdateSite("test-site-2", site2Url.toString());

            // Seed the cache for BOTH sites before enabling disableAllUpdates
            // This tests the main scenario: data exists, property enabled, no updates should happen
            requestCount.set(0);
            overrideUpdateSite(site1, site2);
            assertEquals(FormValidation.ok(), site1.updateDirectly(false).get());
            assertEquals(FormValidation.ok(), site2.updateDirectly(false).get());
            assertNotNull(site1.getPlugin("AdaptivePlugin"), "Site 1 should have plugin data");
            assertNotNull(site2.getPlugin("AdaptivePlugin"), "Site 2 should have plugin data");
            int initialRequests = requestCount.get();
            assertTrue(initialRequests > 0, "Should have made HTTP requests to seed the cache");

            // Store the original property value to restore later
            boolean originalValue = UpdateSite.disableAllUpdates;

            try {
                // Enable disableAllUpdates
                UpdateSite.disableAllUpdates = true;

                // Reset request counter
                requestCount.set(0);

                // Test 1: Scheduled updates via isDue() should return false
                assertFalse(site1.isDue(), "isDue() should return false when disableAllUpdates is enabled");
                assertFalse(site2.isDue(), "isDue() should return false for second site too");

                // Test 2: updateDirectly() should return null (no update scheduled) since files exist
                assertNull(site1.updateDirectly(false),
                    "updateDirectly() should return null when data exists and disableAllUpdates is enabled");
                assertNull(site2.updateDirectly(false),
                    "updateDirectly() should return null for second site too");

                // Test 3: updateDirectlyNow() should return a warning
                FormValidation validation = site1.updateDirectlyNow(false);
                assertEquals(FormValidation.Kind.WARNING, validation.kind,
                    "updateDirectlyNow() should return WARNING when disableAllUpdates is enabled");
                String warningMessage = validation.getMessage();
                assertNotNull(warningMessage, "Warning message should not be null");
                assertThat("Warning message should mention the property name",
                    warningMessage, containsString("hudson.model.UpdateCenter.disableAllUpdates"));
                assertThat("Warning message should explain updates are disabled",
                    warningMessage, containsString("disabled"));
                assertThat("Warning message should explain how to re-enable updates",
                    warningMessage, containsString("Remove property"));

                // Test 4: updateAllSites() should complete without errors but make no HTTP requests
                // Make caches stale so they would normally be due for refresh
                Field dataTimestampField = UpdateSite.class.getDeclaredField("dataTimestamp");
                dataTimestampField.setAccessible(true);
                Field lastAttemptField = UpdateSite.class.getDeclaredField("lastAttempt");
                lastAttemptField.setAccessible(true);
                long staleCacheTime = System.currentTimeMillis() - (2 * TimeUnit.DAYS.toMillis(1));
                dataTimestampField.setLong(site1, staleCacheTime);
                lastAttemptField.setLong(site1, staleCacheTime);
                dataTimestampField.setLong(site2, staleCacheTime);
                lastAttemptField.setLong(site2, staleCacheTime);

                // Temporarily disable neverUpdate so updateAllSites() would normally refresh stale caches
                boolean originalNeverUpdate = UpdateSite.neverUpdate;
                try {
                    UpdateSite.neverUpdate = false;

                    List<FormValidation> results = j.jenkins.getUpdateCenter().updateAllSites();
                    // Both sites should return null from updateDirectly(), so results list should be empty
                    assertTrue(results.isEmpty(),
                        "updateAllSites() should return empty list when disableAllUpdates is enabled");
                } finally {
                    UpdateSite.neverUpdate = originalNeverUpdate;
                }

                // Test 5: Verify NO HTTP requests were made
                assertEquals(0, requestCount.get(),
                    "No HTTP requests should be made when disableAllUpdates is enabled");

                // Test 6: Cached data should still be accessible for both sites
                assertNotNull(site1.getPlugin("AdaptivePlugin"),
                    "Cached plugin data should remain accessible when disableAllUpdates is enabled");
                UpdateSite.Data data1 = site1.getData();
                assertNotNull(data1, "Cached update-site data should remain accessible");

                assertNotNull(site2.getPlugin("AdaptivePlugin"),
                    "Second site's cached data should also remain accessible");
                UpdateSite.Data data2 = site2.getData();
                assertNotNull(data2, "Second site's update-site data should remain accessible");

            } finally {
                // Restore the original property value
                UpdateSite.disableAllUpdates = originalValue;
            }

            } finally {
                testServer.stop();
            }
        } finally {
            DownloadService.neverUpdate = originalDownloadServiceNeverUpdate;
        }
    }

    @Test
    void disableAllUpdatesBlocksExpiredCacheRefresh() throws Exception {
        // Track HTTP requests
        final java.util.concurrent.atomic.AtomicInteger requestCount = new java.util.concurrent.atomic.AtomicInteger(0);

        Server testServer = new Server();
        ServerConnector connector = new ServerConnector(testServer);
        testServer.addConnector(connector);
        testServer.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws IOException {
                requestCount.incrementAndGet();
                String target = request.getHttpURI().getPath();
                if (target.startsWith(RELATIVE_BASE)) {
                    target = target.substring(RELATIVE_BASE.length());
                }
                String responseBody = getResource(target);
                if (responseBody != null) {
                    response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                    response.setStatus(HttpStatus.OK_200);
                    Content.Sink.write(response, true, responseBody, callback);
                    return true;
                }
                return false;
            }
        });
        testServer.start();
        URL testUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();

        try {
            URL siteUrl = new URL(testUrl, "update-center.json");
            UpdateSite site = new UpdateSite("test-expired-cache", siteUrl.toString());

            // Seed the cache first
            overrideUpdateSite(site);
            assertEquals(FormValidation.ok(), site.updateDirectly(false).get());
            assertNotNull(site.getPlugin("AdaptivePlugin"), "Site should have plugin data");

            // Make the cache appear stale by backdating its timestamp via reflection
            Field dataTimestampField = UpdateSite.class.getDeclaredField("dataTimestamp");
            dataTimestampField.setAccessible(true);
            long staleCacheTime = System.currentTimeMillis() - (2 * TimeUnit.DAYS.toMillis(1));
            dataTimestampField.setLong(site, staleCacheTime);

            // Also backdate lastAttempt so retry window doesn't prevent the refresh
            Field lastAttemptField = UpdateSite.class.getDeclaredField("lastAttempt");
            lastAttemptField.setAccessible(true);
            lastAttemptField.setLong(site, staleCacheTime);

            boolean originalDisableValue = UpdateSite.disableAllUpdates;
            boolean originalNeverValue = UpdateSite.neverUpdate;

            try {
                // Test 1: Verify isDue() respects the stale cache when flags are off
                UpdateSite.disableAllUpdates = false;
                UpdateSite.neverUpdate = false;

                assertTrue(site.isDue(), "isDue() should return true for stale cache when both flags are off");

                // Reset state - isDue() modifies lastAttempt
                dataTimestampField.setLong(site, staleCacheTime);
                lastAttemptField.setLong(site, staleCacheTime);

                // Test 2: With disableAllUpdates ON, stale cache should NOT trigger scheduled refresh
                UpdateSite.disableAllUpdates = true;
                UpdateSite.neverUpdate = false;
                requestCount.set(0);

                assertFalse(site.isDue(), "isDue() should return false when disableAllUpdates is enabled, even for stale cache");
                assertNull(site.updateDirectly(false), "updateDirectly() should return null when disableAllUpdates is enabled");
                assertEquals(0, requestCount.get(), "No HTTP requests should be made for stale cache when disableAllUpdates is enabled");

            } finally {
                UpdateSite.disableAllUpdates = originalDisableValue;
                UpdateSite.neverUpdate = originalNeverValue;
            }

        } finally {
            testServer.stop();
        }
    }

    @Test
    void disableAllUpdatesDuringInFlightRefreshPreventsWrite() throws Exception {
        // Test that enabling disableAllUpdates flag DURING an in-flight refresh
        // prevents the refresh from writing to cache (race condition mitigation)

        final java.util.concurrent.CountDownLatch serverStartedLatch = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch flagEnabledLatch = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicInteger requestCount = new java.util.concurrent.atomic.AtomicInteger(0);

        // Create a test server that delays response to simulate slow network
        Server testServer = new Server();
        ServerConnector connector = new ServerConnector(testServer);
        testServer.addConnector(connector);
        testServer.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws IOException {
                requestCount.incrementAndGet();
                String target = request.getHttpURI().getPath();
                if (target.startsWith(RELATIVE_BASE)) {
                    target = target.substring(RELATIVE_BASE.length());
                }
                String responseBody = getResource(target);
                if (responseBody != null) {
                    // Signal that server received request (download started)
                    serverStartedLatch.countDown();

                    // Wait for test to enable the flag
                    try {
                        flagEnabledLatch.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }

                    // Now send response (simulating download completing after flag is enabled)
                    response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                    response.setStatus(HttpStatus.OK_200);
                    Content.Sink.write(response, true, responseBody, callback);
                    return true;
                }
                return false;
            }
        });
        testServer.start();
        URL testUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();

        try {
            URL siteUrl = new URL(testUrl, "update-center.json");
            UpdateSite site = new UpdateSite("test-race-site", siteUrl.toString());
            overrideUpdateSite(site);

            // Delete cache to force fresh download
            File cacheFile = new File(j.jenkins.getRootDir(), "updates/" + site.getId() + ".json");
            if (cacheFile.exists()) {
                cacheFile.delete();
            }

            boolean originalValue = UpdateSite.disableAllUpdates;
            try {
                // Start with flag disabled
                UpdateSite.disableAllUpdates = false;

                // Start async update (will block in server handler)
                Future<FormValidation> updateFuture = site.updateDirectly(false);
                assertNotNull(updateFuture, "Update should start when flag is disabled");

                // Wait for download to start
                assertTrue(serverStartedLatch.await(5, TimeUnit.SECONDS),
                    "Server should receive request");

                // Now enable the flag DURING the in-flight download
                UpdateSite.disableAllUpdates = true;

                // Let the server complete the response
                flagEnabledLatch.countDown();

                // Wait for update to complete
                FormValidation result = updateFuture.get(5, TimeUnit.SECONDS);

                // Verify: Should return WARNING (not OK) because flag was checked in updateData()
                assertEquals(FormValidation.Kind.WARNING, result.kind,
                    "Should return WARNING when flag is enabled during in-flight refresh");
                assertThat(result.getMessage(), containsString("disableAllUpdates"));

                // Verify: Cache should NOT have been written
                assertFalse(cacheFile.exists() || cacheFile.length() > 0,
                    "Cache file should not be written when flag is enabled during refresh");

                // Verify: Request was made (proving race condition scenario occurred)
                assertEquals(1, requestCount.get(),
                    "One HTTP request should have been made");

            } finally {
                UpdateSite.disableAllUpdates = originalValue;
            }

        } finally {
            testServer.stop();
        }
    }

    @Test
    void disableAllUpdatesBlocksMissingCacheInitialFetch() throws Exception {
        // Track HTTP requests
        final java.util.concurrent.atomic.AtomicInteger requestCount = new java.util.concurrent.atomic.AtomicInteger(0);

        Server testServer = new Server();
        ServerConnector connector = new ServerConnector(testServer);
        testServer.addConnector(connector);
        testServer.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws IOException {
                requestCount.incrementAndGet();
                String target = request.getHttpURI().getPath();
                if (target.startsWith(RELATIVE_BASE)) {
                    target = target.substring(RELATIVE_BASE.length());
                }
                String responseBody = getResource(target);
                if (responseBody != null) {
                    response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                    response.setStatus(HttpStatus.OK_200);
                    Content.Sink.write(response, true, responseBody, callback);
                    return true;
                }
                return false;
            }
        });
        testServer.start();
        URL testUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();

        try {
            URL siteUrl = new URL(testUrl, "update-center.json");
            UpdateSite site = new UpdateSite("test-missing-cache", siteUrl.toString());
            overrideUpdateSite(site);

            // Ensure cache does NOT exist
            File cacheFile = new File(j.jenkins.getRootDir(), "updates/" + site.getId() + ".json");
            assertFalse(cacheFile.exists(), "Cache file should not exist for this test");

            boolean originalDisableValue = UpdateSite.disableAllUpdates;
            boolean originalNeverValue = UpdateSite.neverUpdate;

            try {
                // Test 1: With disableAllUpdates OFF, missing cache should trigger fetch
                UpdateSite.disableAllUpdates = false;
                UpdateSite.neverUpdate = false;
                requestCount.set(0);

                // Schedule a single fetch and await it to avoid race conditions
                java.util.concurrent.Future<FormValidation> fetchFuture = site.updateDirectly(false);
                assertNotNull(fetchFuture, "updateDirectly() should schedule fetch for missing cache");
                assertEquals(FormValidation.ok(), fetchFuture.get(), "Fetch should complete successfully");
                assertTrue(requestCount.get() > 0, "Should have made HTTP request when cache is missing and flag is off");

                // Test 2: With disableAllUpdates ON, missing cache should still be blocked
                // Clear cached data and reset counter
                cacheFile.delete();
                requestCount.set(0);

                // Create a NEW UpdateSite instance to test true fresh install (no in-memory state)
                UpdateSite freshSite = new UpdateSite("test-missing-cache-fresh", siteUrl.toString());
                overrideUpdateSite(freshSite);
                File freshCacheFile = new File(j.jenkins.getRootDir(), "updates/" + freshSite.getId() + ".json");
                assertFalse(freshCacheFile.exists(), "Fresh site cache file should not exist");

                UpdateSite.disableAllUpdates = true;
                UpdateSite.neverUpdate = false;

                assertNull(freshSite.updateDirectly(false), "updateDirectly() should return null when disableAllUpdates is enabled, even for missing cache");
                FormValidation validation = freshSite.updateDirectlyNow(false);
                assertEquals(FormValidation.Kind.WARNING, validation.kind,
                    "updateDirectlyNow() should return WARNING when disableAllUpdates is enabled, even for missing cache");
                assertEquals(0, requestCount.get(), "No HTTP requests should be made for missing cache when disableAllUpdates is enabled");

            } finally {
                UpdateSite.disableAllUpdates = originalDisableValue;
                UpdateSite.neverUpdate = originalNeverValue;
            }

        } finally {
            testServer.stop();
        }
    }

    @Test
    @Issue("JENKINS-27963")
    void malformedCacheDoesNotBlockReadinessWithDisableAllUpdates() throws Exception {
        // Test that a malformed cache file retained by disableAllUpdates doesn't cause
        // infinite readiness loops and doesn't affect other valid sites

        Server testServer = new Server();
        ServerConnector connector = new ServerConnector(testServer);
        testServer.addConnector(connector);
        testServer.setHandler(new Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) throws IOException {
                String target = request.getHttpURI().getPath();
                if (target.startsWith(RELATIVE_BASE)) {
                    target = target.substring(RELATIVE_BASE.length());
                }
                String responseBody = getResource(target);
                if (responseBody != null) {
                    response.getHeaders().add(HttpHeader.CONTENT_TYPE, "text/plain; charset=utf-8");
                    response.setStatus(HttpStatus.OK_200);
                    Content.Sink.write(response, true, responseBody, callback);
                    return true;
                }
                return false;
            }
        });
        testServer.start();
        URL testUrl = new URI("http", null, "localhost", connector.getLocalPort(), RELATIVE_BASE, null, null).toURL();

        try {
            // Create two sites: one with valid cache, one with malformed cache
            URL validUrl = new URL(testUrl, "update-center.json");
            UpdateSite validSite = new UpdateSite("test-valid", validUrl.toString());

            URL malformedUrl = new URL(testUrl, "update-center.json");
            UpdateSite malformedSite = new UpdateSite("test-malformed", malformedUrl.toString());

            overrideUpdateSite(validSite, malformedSite);

            // Seed valid cache first
            assertEquals(FormValidation.ok(), validSite.updateDirectly(false).get());
            assertNotNull(validSite.getData(), "Valid site should have data");

            // Create malformed cache for second site
            File malformedCacheFile = new File(j.jenkins.getRootDir(), "updates/" + malformedSite.getId() + ".json");
            malformedCacheFile.getParentFile().mkdirs();
            Files.writeString(malformedCacheFile.toPath(), "{ malformed json content without proper structure");
            long malformedFileTime = malformedCacheFile.lastModified();

            boolean originalDisableValue = UpdateSite.disableAllUpdates;

            try {
                // Test 1: With disableAllUpdates OFF, malformed cache is deleted and readiness works
                UpdateSite.disableAllUpdates = false;

                assertNull(malformedSite.getJSONObject(), "Malformed cache should return null");
                assertFalse(malformedCacheFile.exists(), "Malformed cache should be deleted when updates enabled");

                // Recreate malformed cache for next test
                Files.writeString(malformedCacheFile.toPath(), "{ malformed json content without proper structure");
                assertTrue(malformedCacheFile.setLastModified(malformedFileTime), "Should be able to set file time");

                // Test 2: With disableAllUpdates ON, malformed cache is retained
                UpdateSite.disableAllUpdates = true;

                // Test 3: Readiness should settle after the first failed parse
                assertTrue(malformedSite.hasUnparsedData(), "Should have unparsed data before the first parse");
                assertNull(malformedSite.getData(), "getData should return null for malformed cache");
                assertTrue(malformedCacheFile.exists(), "Malformed cache should be retained when updates disabled");

                // Second call should return false (file hasn't changed, so don't reparse)
                assertFalse(malformedSite.hasUnparsedData(),
                    "Should not have unparsed data on second check - prevents infinite readiness loop");

                // Test 4: Valid site should still work (not affected by malformed site)
                assertNotNull(validSite.getData(), "Valid site should still have data");
                assertFalse(validSite.hasUnparsedData(), "Valid site should not have unparsed data");

                // Test 5: UpdateCenter readiness should work
                assertTrue(j.jenkins.getUpdateCenter().isSiteDataReady(),
                    "UpdateCenter should report ready despite one malformed cache");

                // Test 6: If the malformed file is updated/repaired, it should be reparsed
                Files.copy(new File(j.jenkins.getRootDir(), "updates/" + validSite.getId() + ".json").toPath(),
                    malformedCacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                assertTrue(malformedCacheFile.setLastModified(malformedFileTime + TimeUnit.SECONDS.toMillis(2)),
                    "Should be able to advance cache file time");
                long newFileTime = malformedCacheFile.lastModified();
                assertNotEquals(malformedFileTime, newFileTime, "File time should change after rewrite");

                // Now hasUnparsedData should return true again (new file to parse)
                assertTrue(malformedSite.hasUnparsedData(),
                    "Should have unparsed data after file is updated");
                // And getData should succeed this time
                assertNotNull(malformedSite.getData(),
                    "getData should succeed after file is repaired");

            } finally {
                UpdateSite.disableAllUpdates = originalDisableValue;
            }

        } finally {
            testServer.stop();
        }
    }


}
