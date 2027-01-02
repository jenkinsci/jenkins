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

package jenkins.security.apitoken;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import hudson.model.User;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import jenkins.model.Jenkins;
import jenkins.security.ApiTokenProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

class ScopedApiTokenRestartTest {

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    @Test
    void scopeSurvivesRestart() throws Throwable {
        AtomicReference<String> readOnly = new AtomicReference<>();
        AtomicReference<String> unscoped = new AtomicReference<>();
        sessions.then(j -> {
            j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
            j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin"));
            j.createFreeStyleProject("p");
            ApiTokenProperty property = User.getById("admin", true).getProperty(ApiTokenProperty.class);
            readOnly.set(property.generateNewToken("read", null, ApiTokenScope.READ_ONLY.getPermissionIds()).plainValue);
            unscoped.set(property.generateNewToken("full", null).plainValue);
        });
        sessions.then(j -> {
            List<ApiTokenStore.HashedToken> tokens = List.copyOf(User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenStore().getTokenListSortedByName());
            assertEquals(List.copyOf(ApiTokenScope.READ_ONLY.getPermissionIds()), tokens.get(1).getScope());
            assertNull(tokens.get(0).getScope());

            assertEquals(200, build(j, readOnly.get(), HttpMethod.GET, "job/p/api/json"));
            assertEquals(403, build(j, readOnly.get(), HttpMethod.POST, "job/p/build"));
            assertEquals(201, build(j, unscoped.get(), HttpMethod.POST, "job/p/build"));
        });
    }

    @Test
    void scopedTokenWithItsScopeRemovedFromDiskDoesNotMatch() throws Throwable {
        // a Jenkins version without scoped tokens drops the unknown scope field; the token must then stop working
        AtomicReference<String> readOnly = new AtomicReference<>();
        sessions.then(j -> {
            j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
            User admin = User.getById("admin", true);
            readOnly.set(admin.getProperty(ApiTokenProperty.class).generateNewToken("read", null, ApiTokenScope.READ_ONLY.getPermissionIds()).plainValue);
            admin.save();
        });
        sessions.then(j -> {
            Path userConfig;
            try (var files = Files.walk(j.jenkins.getRootDir().toPath().resolve("users"))) {
                userConfig = files.filter(p -> p.getFileName().toString().equals("config.xml") && p.getParent().getFileName().toString().startsWith("admin"))
                        .findFirst().orElseThrow();
            }
            Files.writeString(userConfig, Files.readString(userConfig).replaceAll("(?s)<scope[^>]*>.*?</scope>", ""));
        });
        sessions.then(j -> {
            ApiTokenProperty property = User.getById("admin", false).getProperty(ApiTokenProperty.class);
            assertNull(property.getTokenStore().getTokenListSortedByName().iterator().next().getScope());
            assertNull(property.getTokenStore().findMatchingToken(readOnly.get()));
        });
    }

    private static int build(JenkinsRule j, String token, HttpMethod method, String path) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().withBasicCredentials("admin", token);
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        return wc.getPage(new WebRequest(new URI(j.getURL() + path).toURL(), method)).getWebResponse().getStatusCode();
    }
}
