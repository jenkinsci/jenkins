/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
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

package hudson;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.InMemoryPluginTestSupport.Layout;
import hudson.inmemoryplugin.PluginFixture;
import hudson.model.RootAction;
import hudson.remoting.Callable;
import java.net.URL;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.jvnet.localizer.LocaleProvider;

@WithJenkins
class InMemoryPluginStrategyIntegrationTest {
    @Test
    void rendersPluginDescriptionLicensesAndTranslatedView(JenkinsRule j) throws Exception {
        var wrapper = InMemoryPluginTestSupport.install(j, Layout.PLUGIN_JAR);
        j.jenkins.getActions().add((RootAction) wrapper.classLoader.loadClass(PluginFixture.class.getName()).getDeclaredConstructor().newInstance());
        assertNotNull(wrapper.getIndexPage());
        var previousLocaleProvider = LocaleProvider.getProvider();
        // JenkinsRule bypasses WebAppMain, which installs request-based locale selection.
        LocaleProvider.setProvider(new LocaleProvider() {
            @Override public Locale get() {
                return Functions.getCurrentLocale();
            }
        });
        try (var client = j.createWebClient()) {
            var installed = client.goTo("pluginManager/installed").asXml();
            var licenses = client.goTo("pluginManager/plugin/memory-probe/thirdPartyLicenses").asXml();
            client.addRequestHeader("Accept-Language", "en");
            var english = client.goTo("memory-probe/").asNormalizedText();
            client.removeRequestHeader("Accept-Language");
            client.addRequestHeader("Accept-Language", "fr");
            var french = client.goTo("memory-probe/").asNormalizedText();
            assertAll(
                    () -> assertTrue(installed.contains("In-memory plugin description"), installed),
                    () -> assertTrue(licenses.contains("Memory fixture dependency"), licenses),
                    () -> assertTrue(english.contains("Hello memory"), english),
                    () -> assertTrue(french.contains("Bonjour memoire"), french));
        } finally {
            LocaleProvider.setProvider(previousLocaleProvider);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "message.txt, fr, 200, bonjour, text/plain",
        "message.txt, de, 200, hello, text/plain",
        "fallback.txt, fr, 200, fallback, text/plain",
        "missing.txt, fr, 404, '', text/html",
        "hello%20world.txt, fr, 200, space, text/plain"
    })
    void servesLocalizedStaticResourcesOverHttp(String asset, String language, int status, String body, String contentType, JenkinsRule j) throws Exception {
        InMemoryPluginTestSupport.install(j, Layout.PLUGIN_JAR);
        try (var client = j.createWebClient()) {
            client.getOptions().setJavaScriptEnabled(false);
            client.getOptions().setThrowExceptionOnFailingStatusCode(false);
            client.addRequestHeader("Accept-Language", language);
            var response = client.getPage(new URL(j.getURL(), "plugin/memory-probe/assets/" + asset)).getWebResponse();
            assertEquals(status, response.getStatusCode());
            assertEquals(contentType, response.getContentType());
            if (status == 200) {
                assertEquals(body, response.getContentAsString());
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Layout.class, names = {"PLUGIN_JAR", "CLASSES_JAR", "WEB_INF_CLASSES"})
    void loadsCallableResourcesAndReturnsPluginPayloadFromAgent(Layout layout, JenkinsRule j) throws Exception {
        var wrapper = InMemoryPluginTestSupport.install(j, layout);
        var type = wrapper.classLoader.loadClass(PluginFixture.Call.class.getName());
        @SuppressWarnings("unchecked")
        var callable = (Callable<Object, Exception>) type.getDeclaredConstructor().newInstance();
        var agent = j.createOnlineSlave();
        var payload = agent.getChannel().call(callable);
        assertSame(wrapper.classLoader, type.getClassLoader());
        assertSame(wrapper.classLoader, payload.getClass().getClassLoader());
        assertEquals("agent-resource", payload.getClass().getMethod("value").invoke(payload));
        assertFalse(wrapper.baseResourceURL.getProtocol().equals("file"));
    }
}
