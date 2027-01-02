/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.xml.HasXPath.hasXPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.Util;
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.model.UserPropertyDescriptor;
import hudson.util.DaemonThreadFactory;
import java.io.File;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import jenkins.security.ApiTokenProperty;
import net.sf.json.JSONObject;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSpan;
import org.htmlunit.util.NameValuePair;
import org.htmlunit.xml.XmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ApiTokenStatsTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void usesAfterTheFinalWriteAreWrittenAsTheyHappen() throws Exception {
        User u = User.getById("foo", true);
        u.save();
        ApiTokenStats tokenStats = u.getProperty(ApiTokenProperty.class).getTokenStats();
        File statsFile = new File(u.getUserFolder(), "apiTokenStats.xml");

        tokenStats.updateUsageForId("token");
        assertFalse(statsFile.exists(), "uses are not written straight away");

        // as when Jenkins stops
        ApiTokenStats.savePendingUsesOfAll();
        assertEquals(1, ApiTokenStats.internalLoad(u.getUserFolder()).findTokenStatsById("token").getUseCounter());

        tokenStats.updateUsageForId("token");
        assertEquals(2, ApiTokenStats.internalLoad(u.getUserFolder()).findTokenStatsById("token").getUseCounter());
    }

    @Test
    void deletingAUserStopsItsStatisticsWriting() throws Exception {
        User u = User.getById("foo", true);
        u.save();
        File userFolder = u.getUserFolder();
        u.getProperty(ApiTokenProperty.class).getTokenStats().updateUsageForId("token");

        ApiTokenStats tokenStats = u.getProperty(ApiTokenProperty.class).getTokenStats();
        u.delete();
        // as from a request that authenticated before the user was deleted
        tokenStats.updateUsageForId("token");
        ApiTokenStats.savePendingUsesOfAll();
        assertFalse(userFolder.exists());
    }

    @Test
    void roundtrip() throws Exception {
        j.jenkins.setCrumbIssuer(null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User u = User.getById("foo", true);

        ApiTokenProperty t = u.getProperty(ApiTokenProperty.class);
        assertNotNull(t.getTokenStore());
        assertNotNull(t.getTokenStats());

        // test the authentication via Token
        WebClient wc = j.createWebClient()
                .withBasicCredentials(u.getId())
                .withThrowExceptionOnFailingStatusCode(false);

        final String TOKEN_NAME = "New Token Name";

        WebRequest request = new WebRequest(new URI(j.getURL() + "user/" + u.getId() + "/descriptorByName/" + ApiTokenProperty.class.getName() + "/generateNewToken").toURL(), HttpMethod.POST);
        request.setRequestParameters(List.of(new NameValuePair("newTokenName", TOKEN_NAME)));

        Page page = wc.getPage(request);
        assertEquals(200, page.getWebResponse().getStatusCode());
        String responseContent = page.getWebResponse().getContentAsString();
        JSONObject jsonObject = JSONObject.fromObject(responseContent);
        JSONObject jsonData = jsonObject.getJSONObject("data");
        String tokenName = jsonData.getString("tokenName");
        String tokenValue = jsonData.getString("tokenValue");
        String tokenUuid = jsonData.getString("tokenUuid");

        assertEquals(TOKEN_NAME, tokenName);

        WebClient restWc = j.createWebClient().withBasicCredentials(u.getId(), tokenValue);
        checkUserIsConnected(restWc, u.getId());

        HtmlPage config = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, config.getWebResponse().getStatusCode());
        assertThat(config.getWebResponse().getContentAsString(), containsString(tokenUuid));
        assertThat(config.getWebResponse().getContentAsString(), containsString(tokenName));

        final int NUM_CALL_WITH_TOKEN = 5;
        // one is already done with checkUserIsConnected
        for (int i = 1; i < NUM_CALL_WITH_TOKEN; i++) {
            restWc.goToXml("whoAmI/api/xml");
        }

        HtmlPage configWithStats = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, configWithStats.getWebResponse().getStatusCode());
        HtmlSpan useCounterSpan = configWithStats.getDocumentElement().getOneHtmlElementByAttribute("span", "class", "token-use-counter");
        assertThat(useCounterSpan.getTextContent(), containsString("" + NUM_CALL_WITH_TOKEN));

        revokeToken(wc, u.getId(), tokenUuid);

        // token is no more valid
        checkUserIsNotConnected(restWc);

        HtmlPage configWithoutToken = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, configWithoutToken.getWebResponse().getStatusCode());
        assertThat(configWithoutToken.getWebResponse().getContentAsString(), not(containsString(tokenUuid)));
        assertThat(configWithoutToken.getWebResponse().getContentAsString(), not(containsString(tokenName)));
    }

    @Test
    void nonCanonicalUserLoadAndScanAllHandover() throws Exception {
        User canonical = User.getById("foo", true);
        canonical.save();
        ApiTokenStats cs = canonical.getProperty(ApiTokenProperty.class).getTokenStats();
        cs.updateUsageForId("token");
        cs.save();
        cs.updateUsageForId("token");
        User nonCanonical = mock(User.class);
        when(nonCanonical.getId()).thenReturn("foo");
        when(nonCanonical.getUserFolder()).thenReturn(canonical.getUserFolder());
        ApiTokenStats ncs = ApiTokenStats.load(nonCanonical);
        ncs.updateUsageForId("other");
        ncs.save();
        // Raw XML read before canonical save so non-canonical write is directly observable.
        assertEquals(1, diskUses(canonical, "token"));
        assertEquals(0, diskUses(canonical, "other"));
        cs.updateUsageForId("token");
        cs.save();
        assertEquals(3, diskUses(canonical, "token"));
        assertEquals(0, diskUses(canonical, "other"));

        // scanAll() on cached persisted & failed-flush pending user preserves and hands over stats
        User pUser = User.getById("scan-cached-persisted", true);
        pUser.save();
        ApiTokenProperty p1 = pUser.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue t1 = p1.generateNewToken("p");
        assertTrue(p1.matchesPassword(t1.plainValue) && p1.matchesPassword(t1.plainValue));
        p1.getTokenStats().save();
        User.AllUsers.scanAll();
        ApiTokenProperty sp1 = User.getById("scan-cached-persisted", false).getProperty(ApiTokenProperty.class);
        assertEquals(2, sp1.getTokenStats().findTokenStatsById(t1.tokenUuid).getUseCounter());
        assertTrue(sp1.matchesPassword(t1.plainValue));
        sp1.getTokenStats().save();
        p1.getTokenStats().updateUsageForId(t1.tokenUuid);
        p1.getTokenStats().save();
        assertEquals(3, diskUses(pUser, t1.tokenUuid));

        User fUser = User.getById("scan-cached-pending", true);
        fUser.save();
        Path blocker = blockStats(fUser);
        try {
            ApiTokenProperty p2 = fUser.getProperty(ApiTokenProperty.class);
            TokenUuidAndPlainValue t2 = p2.generateNewToken("pending");
            assertTrue(p2.matchesPassword(t2.plainValue));
            p2.getTokenStats().save();
            User.AllUsers.scanAll();
            Util.deleteRecursive(blocker.toFile());
            ApiTokenProperty sp2 = User.getById("scan-cached-pending", false).getProperty(ApiTokenProperty.class);
            assertTrue(sp2.matchesPassword(t2.plainValue));
            sp2.getTokenStats().save();
            assertEquals(2, diskUses(fUser, t2.tokenUuid));
        } finally {
            Util.deleteRecursive(blocker.toFile());
        }
    }

    @Test
    void concurrentReloadDeleteAndRetryRacesPreserveAndRetireStats() throws Exception {
        String xId = "loser-retry-flush", dId = "delete-during-load";
        int prevDelay = ApiTokenStats.SAVE_DELAY_SECONDS;
        ApiTokenStats.SAVE_DELAY_SECONDS = 1;
        ExecutorService exec = Executors.newFixedThreadPool(2, new DaemonThreadFactory());
        CountDownLatch pReload = new CountDownLatch(1), gReload = new CountDownLatch(1), pLoser = new CountDownLatch(1), gLoser = new CountDownLatch(1);
        try {
            User u2 = User.getById(xId, true);
            u2.save();
            Path s2 = blockStats(u2);
            ApiTokenProperty p2 = u2.getProperty(ApiTokenProperty.class);
            TokenUuidAndPlainValue ta = p2.generateNewToken("ta");
            AtomicInteger xc = new AtomicInteger();
            try (var ignored = withPauseHook(xId, u -> {
                int c = xc.getAndIncrement();
                if (c == 0) {
                    pauseAt(pReload, gReload);
                } else if (c == 1) {
                    pauseAt(pLoser, gLoser);
                }
            })) {
                assertTrue(p2.matchesPassword(ta.plainValue));
                p2.getTokenStats().save();
                Future<Void> fr = exec.submit(() -> {
                    User.reload();
                    return null;
                });
                assertTrue(pReload.await(10, TimeUnit.SECONDS));
                Future<User> fl = exec.submit(() -> User.getById(xId, true));
                assertTrue(pLoser.await(10, TimeUnit.SECONDS));
                User winner = User.getById(xId, true);
                Util.deleteRecursive(s2.toFile());
                ApiTokenProperty wp = winner.getProperty(ApiTokenProperty.class);
                TokenUuidAndPlainValue tb = wp.generateNewToken("tb");
                winner.save();
                assertTrue(wp.matchesPassword(tb.plainValue));
                wp.getTokenStats().save();
                gLoser.countDown();
                assertSame(winner, fl.get(10, TimeUnit.SECONDS));
                gReload.countDown();
                fr.get(10, TimeUnit.SECONDS);
                Thread.sleep(1500);
                assertEquals(1, diskUses(u2, ta.tokenUuid));
                assertEquals(1, diskUses(u2, tb.tokenUuid));
                ApiTokenProperty postReload = User.getById(xId, false).getProperty(ApiTokenProperty.class);
                assertTrue(postReload.matchesPassword(ta.plainValue));
                postReload.getTokenStats().save();
                assertEquals(2, diskUses(u2, ta.tokenUuid));
            } finally {
                Util.deleteRecursive(s2.toFile());
            }

            User u3 = User.getById(dId, true);
            u3.save();
            Path s3 = blockStats(u3);
            ApiTokenProperty p3 = u3.getProperty(ApiTokenProperty.class);
            TokenUuidAndPlainValue t3 = p3.generateNewToken("td");
            ApiTokenStats prev3 = p3.getTokenStats();
            CountDownLatch lPaused = new CountDownLatch(1), lGo = new CountDownLatch(1);
            AtomicInteger dc = new AtomicInteger();
            try (var ignored = withPauseHook(dId, u -> {
                if (dc.getAndIncrement() == 0) {
                    pauseAt(lPaused, lGo);
                }
            })) {
                assertTrue(p3.matchesPassword(t3.plainValue));
                prev3.save();
                assertTrue(prev3.hasPendingSaves());
                Future<Void> fd = exec.submit(() -> {
                    u3.load();
                    return null;
                });
                assertTrue(lPaused.await(10, TimeUnit.SECONDS));
                u3.delete();
                assertFalse(prev3.hasPendingSaves());
                User recreated = User.getById(dId, true);
                recreated.save();
                lGo.countDown();
                fd.get(10, TimeUnit.SECONDS);
                prev3.updateUsageForId(t3.tokenUuid);
                prev3.save();
                recreated.getProperty(ApiTokenProperty.class).getTokenStats().save();
                assertEquals(0, diskUses(recreated, t3.tokenUuid));
            } finally {
                lGo.countDown();
                Util.deleteRecursive(s3.toFile());
            }
        } finally {
            gLoser.countDown();
            gReload.countDown();
            ApiTokenStats.SAVE_DELAY_SECONDS = prevDelay;
            exec.shutdownNow();
            try {
                exec.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Path blockStats(User u) throws Exception {
        Path p = ApiTokenStats.getConfigFile(u.getUserFolder()).getFile().toPath();
        Files.createDirectories(p.resolve("blocker"));
        return p;
    }

    private static int diskUses(User u, String uuid) throws Exception {
        return ((ApiTokenStats) ApiTokenStats.getConfigFile(u.getUserFolder()).read()).findTokenStatsById(uuid).getUseCounter();
    }

    private static AutoCloseable withPauseHook(String targetId, Consumer<User> hook) {
        UserPropertyDescriptor d = new UserPropertyDescriptor(PauseOnSetUserProperty.class) {
            @Override
            public UserProperty newInstance(User u) {
                return targetId.equals(u.getId()) ? new PauseOnSetUserProperty() : null;
            }
        };
        PauseOnSetUserProperty.hook = u -> {
            if (targetId.equals(u.getId())) {
                hook.accept(u);
            }
        };
        UserProperty.all().size();
        UserProperty.all().add(d);
        return () -> {
            PauseOnSetUserProperty.hook = null;
            UserProperty.all().remove(d);
        };
    }

    private static void pauseAt(CountDownLatch p, CountDownLatch r) {
        p.countDown();
        try {
            assertTrue(r.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static final class PauseOnSetUserProperty extends UserProperty {
        private static volatile Consumer<User> hook;

        @Override
        protected void setUser(User u) {
            super.setUser(u);
            var h = hook;
            if (h != null) {
                h.accept(u);
            }
        }
    }

    private void checkUserIsConnected(WebClient wc, String username) throws Exception {
        XmlPage xmlPage = wc.goToXml("whoAmI/api/xml");
        assertThat(xmlPage, hasXPath("//name", is(username)));
        assertThat(xmlPage, hasXPath("//anonymous", is("false")));
        assertThat(xmlPage, hasXPath("//authenticated", is("true")));
        assertThat(xmlPage, hasXPath("//authority", is("authenticated")));
    }

    private void checkUserIsNotConnected(WebClient wc) {
        FailingHttpStatusCodeException e = assertThrows(FailingHttpStatusCodeException.class, () -> wc.goToXml("whoAmI/api/xml"));
        assertEquals(401, e.getStatusCode());
    }

    private void revokeToken(WebClient wc, String login, String tokenUuid) throws Exception {
        WebRequest request = new WebRequest(
                new URL(j.getURL(), "user/" + login + "/descriptorByName/" + ApiTokenProperty.class.getName() + "/revoke/?tokenUuid=" + tokenUuid),
                HttpMethod.POST
        );
        Page p = wc.getPage(request);
        assertEquals(200, p.getWebResponse().getStatusCode());
    }
}
