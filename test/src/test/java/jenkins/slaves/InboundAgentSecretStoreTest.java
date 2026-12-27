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

package jenkins.slaves;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Util;
import hudson.model.Computer;
import hudson.model.Failure;
import hudson.model.Slave;
import hudson.remoting.Capability;
import hudson.remoting.Launcher;
import hudson.remoting.Which;
import hudson.slaves.DumbSlave;
import hudson.slaves.JNLPLauncher;
import hudson.slaves.SlaveComputer;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.remoting.engine.JnlpConnectionState;
import org.jenkinsci.remoting.engine.JnlpProtocol4Handler;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.InboundAgentExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@Issue("JENKINS-27192")
@WithJenkins
class InboundAgentSecretStoreTest {

    @RegisterExtension
    private final InboundAgentExtension inboundAgents = new InboundAgentExtension();

    private JenkinsRule r;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        r = rule;
    }

    @Test
    void newlyCreatedAgentsReceiveUniqueSalts() throws Exception {
        DumbSlave s1 = r.createSlave();
        DumbSlave s2 = r.createSlave();

        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        String salt1 = store.getSalt(s1.getNodeName());
        String salt2 = store.getSalt(s2.getNodeName());
        assertNotNull(salt1);
        assertNotNull(salt2);
        assertNotEquals(salt1, salt2);

        String mac1 = ((SlaveComputer) s1.toComputer()).getJnlpMac();
        assertNotEquals(JnlpAgentReceiver.SLAVE_SECRET.mac(s1.getNodeName()), mac1);
        assertEquals(mac1, JnlpAgentReceiver.DATABASE.getSecretOf(s1.getNodeName()));
    }

    @Test
    void legacyAgentWithoutSaltContinuesAuthenticating() throws Exception {
        Slave agent = inboundAgents.createAgent(r, InboundAgentExtension.Options.newBuilder().skipStart().build());
        InboundAgentSecretStore.get().remove(agent.getNodeName());
        assertNull(InboundAgentSecretStore.get().getSalt(agent.getNodeName()));

        String expectedLegacy = JnlpAgentReceiver.SLAVE_SECRET.mac(agent.getNodeName());
        assertEquals(expectedLegacy, ((SlaveComputer) agent.toComputer()).getJnlpMac());
        assertEquals(expectedLegacy, JnlpAgentReceiver.DATABASE.getSecretOf(agent.getNodeName()));

        inboundAgents.start(r, agent.getNodeName());
        try {
            await().atMost(30, TimeUnit.SECONDS).until(() -> agent.toComputer().isOnline());
        } finally {
            inboundAgents.stop(r, agent.getNodeName());
        }
    }

    @Test
    void rotateDisconnectsActiveJnlp4AgentAndIsolatesOthers() throws Exception {
        Slave agentA = inboundAgents.createAgent(r, InboundAgentExtension.Options.newBuilder().name("agent-a").build());
        Slave agentB = inboundAgents.createAgent(r, InboundAgentExtension.Options.newBuilder().name("agent-b").build());
        try {
            await().atMost(30, TimeUnit.SECONDS).until(() -> agentA.toComputer().isOnline() && agentB.toComputer().isOnline());

            String oldSecretA = ((SlaveComputer) agentA.toComputer()).getJnlpMac();
            String oldSecretB = ((SlaveComputer) agentB.toComputer()).getJnlpMac();

            try (JenkinsRule.WebClient wc = r.createWebClient()) {
                WebRequest req = new WebRequest(new URL(r.getURL(), "computer/agent-a/rotateInboundSecret"), HttpMethod.POST);
                wc.addCrumb(req);
                wc.getPage(req);
            }

            await().atMost(15, TimeUnit.SECONDS).until(() -> !agentA.toComputer().isConnected());
            assertTrue(agentB.toComputer().isConnected());

            String newSecretA = ((SlaveComputer) agentA.toComputer()).getJnlpMac();
            assertNotEquals(oldSecretA, newSecretA);
            assertEquals(newSecretA, JnlpAgentReceiver.DATABASE.getSecretOf("agent-a"));
            assertEquals(oldSecretB, ((SlaveComputer) agentB.toComputer()).getJnlpMac());

            // Reconnect Agent A with new secret via JNLP4
            inboundAgents.stop(r, "agent-a");
            inboundAgents.start(r, "agent-a");
            await().atMost(30, TimeUnit.SECONDS).until(() -> agentA.toComputer().isOnline());
        } finally {
            inboundAgents.stop(r, "agent-a");
            inboundAgents.stop(r, "agent-b");
        }
    }

    @Test
    void webSocketRejectsOldSecretAndAcceptsRotatedSecret() throws Exception {
        Slave agent = inboundAgents.createAgent(r, InboundAgentExtension.Options.newBuilder().name("ws-agent").webSocket().build());
        try {
            await().atMost(30, TimeUnit.SECONDS).until(() -> agent.toComputer().isOnline());
            String oldSecret = ((SlaveComputer) agent.toComputer()).getJnlpMac();

            try (JenkinsRule.WebClient wc = r.createWebClient()) {
                WebRequest req = new WebRequest(new URL(r.getURL(), "computer/ws-agent/rotateInboundSecret"), HttpMethod.POST);
                wc.addCrumb(req);
                wc.getPage(req);
            }
            await().atMost(15, TimeUnit.SECONDS).until(() -> agent.toComputer().isOffline());

            // Old secret must be rejected by WebSocketAgents with 403
            HttpURLConnection conn = (HttpURLConnection) new URL(r.getURL(), "wsagents/").openConnection();
            conn.setRequestProperty(JnlpConnectionState.CLIENT_NAME_KEY, "ws-agent");
            conn.setRequestProperty(JnlpConnectionState.SECRET_KEY, oldSecret);
            conn.setRequestProperty(Capability.KEY, new Capability().toASCII());
            assertEquals(403, conn.getResponseCode());
            conn.disconnect();

            // Reconnect with new rotated secret
            inboundAgents.stop(r, "ws-agent");
            inboundAgents.start(r, "ws-agent");
            await().atMost(30, TimeUnit.SECONDS).until(() -> agent.toComputer().isOnline());
        } finally {
            inboundAgents.stop(r, "ws-agent");
        }
    }

    @Test
    void rotatedSecretPersistsAcrossReloadAndReconfiguration() throws Exception {
        DumbSlave agent = r.createSlave("persist-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("persist-agent");
        String saltAfterRotate = store.getSalt("persist-agent");
        String macAfterRotate = ((SlaveComputer) agent.toComputer()).getJnlpMac();

        // UI configSubmit must preserve the salt
        try (JenkinsRule.WebClient wc = r.createWebClient()) {
            HtmlPage configPage = wc.goTo("computer/persist-agent/configure");
            HtmlForm form = configPage.getFormByName("config");
            form.getInputByName("_.numExecutors").setValue("2");
            r.submit(form);
        }
        assertEquals(saltAfterRotate, store.getSalt("persist-agent"));
        assertEquals(macAfterRotate, ((SlaveComputer) r.jenkins.getNode("persist-agent").toComputer()).getJnlpMac());

        // POST config.xml must preserve the salt
        try (JenkinsRule.WebClient wc = r.createWebClient()) {
            String xml = wc.goTo("computer/persist-agent/config.xml", "application/xml").getWebResponse().getContentAsString();
            WebRequest postXml = new WebRequest(new URL(r.getURL(), "computer/persist-agent/config.xml"), HttpMethod.POST);
            postXml.setAdditionalHeader(r.jenkins.getCrumbIssuer().getDescriptor().getCrumbRequestField(), r.jenkins.getCrumbIssuer().getCrumb());
            postXml.setAdditionalHeader("Content-Type", "application/xml");
            postXml.setRequestBody(xml);
            postXml.setEncodingType(null);
            wc.getPage(postXml);
        }
        assertEquals(saltAfterRotate, store.getSalt("persist-agent"));

        // Nodes.setNodes (JCasC-style replacement) must preserve the salt
        DumbSlave replacement = new DumbSlave("persist-agent", agent.getRemoteFS(), new JNLPLauncher());
        r.jenkins.getNodesObject().setNodes(List.of(replacement));
        assertEquals(saltAfterRotate, store.getSalt("persist-agent"));
        assertEquals(macAfterRotate, ((SlaveComputer) r.jenkins.getNode("persist-agent").toComputer()).getJnlpMac());

        // Jenkins reload and store reload must load the persisted salt from disk
        r.jenkins.reload();
        InboundAgentSecretStore.get().reload();
        assertEquals(saltAfterRotate, InboundAgentSecretStore.get().getSalt("persist-agent"));
        assertEquals(macAfterRotate, ((SlaveComputer) r.jenkins.getNode("persist-agent").toComputer()).getJnlpMac());
    }

    @Test
    void deletingAndRecreatingAgentDoesNotResurrectPreviousCredential() throws Exception {
        DumbSlave first = r.createSlave("reusable-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        String firstSalt = store.getSalt("reusable-agent");
        String firstMac = ((SlaveComputer) first.toComputer()).getJnlpMac();
        assertNotNull(firstSalt);

        r.jenkins.removeNode(first);
        assertNull(store.getSalt("reusable-agent"));

        DumbSlave recreated = r.createSlave("reusable-agent", null, null);
        String secondSalt = store.getSalt("reusable-agent");
        String secondMac = ((SlaveComputer) recreated.toComputer()).getJnlpMac();
        assertNotNull(secondSalt);
        assertNotEquals(firstSalt, secondSalt);
        assertNotEquals(firstMac, secondMac);
    }

    @Test
    void rotateEndpointRequiresConfigurePermissionPostAndCsrf() throws Exception {
        r.createSlave("sec-agent", null, null);
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        MockAuthorizationStrategy auth = new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Computer.CONNECT).everywhere().to("connector")
                .grant(Jenkins.ADMINISTER).everywhere().to("admin");
        r.jenkins.setAuthorizationStrategy(auth);

        // User with CONNECT but not CONFIGURE gets 403
        try (JenkinsRule.WebClient wc = r.createWebClient().login("connector")) {
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            int status = wc.getPage(new WebRequest(new URL(r.getURL(), "computer/sec-agent/rotateInboundSecret"), HttpMethod.POST))
                    .getWebResponse().getStatusCode();
            assertEquals(403, status);
        }

        // GET request is rejected
        try (JenkinsRule.WebClient wc = r.createWebClient().login("admin")) {
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            int status = wc.getPage(new WebRequest(new URL(r.getURL(), "computer/sec-agent/rotateInboundSecret"), HttpMethod.GET))
                    .getWebResponse().getStatusCode();
            assertEquals(405, status);
        }

        // POST without CSRF crumb is rejected
        HttpURLConnection conn = (HttpURLConnection) new URL(r.getURL(), "computer/sec-agent/rotateInboundSecret").openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.getOutputStream().write(new byte[0]);
        assertEquals(403, conn.getResponseCode());
        conn.disconnect();
    }

    @Test
    void concurrentRotationAndLookupRemainConsistent() throws Exception {
        DumbSlave agent = r.createSlave("concurrent-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        int threads = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            Future<?>[] futures = new Future<?>[threads];
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures[i] = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    for (int j = 0; j < 5; j++) {
                        if (idx % 2 == 0) {
                            store.rotate("concurrent-agent");
                        } else {
                            assertFalse(store.getSecret("concurrent-agent").isEmpty());
                        }
                    }
                    return null;
                });
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(
                ((SlaveComputer) agent.toComputer()).getJnlpMac(),
                JnlpAgentReceiver.DATABASE.getSecretOf("concurrent-agent"));
    }

    @Test
    void missingStoreFilePreservesLegacyFallbackAfterReload() throws Exception {
        DumbSlave agent = r.createSlave("missing-store-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.remove("missing-store-agent");
        Path secretsFile = r.jenkins.getRootDir().toPath().resolve("secrets/inbound-agent-secrets.xml");
        Files.deleteIfExists(secretsFile);

        store.reload();
        assertNull(store.getSalt("missing-store-agent"));
        assertEquals(
                JnlpAgentReceiver.SLAVE_SECRET.mac("missing-store-agent"),
                ((SlaveComputer) agent.toComputer()).getJnlpMac());
    }

    @Test
    void malformedStoreFailsClosedAndDoesNotOverwriteDamagedFile() throws Exception {
        DumbSlave agent = r.createSlave("corrupt-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("corrupt-agent");
        String rotatedMac = ((SlaveComputer) agent.toComputer()).getJnlpMac();
        assertNotEquals(JnlpAgentReceiver.SLAVE_SECRET.mac("corrupt-agent"), rotatedMac);

        Path secretsFile = r.jenkins.getRootDir().toPath().resolve("secrets/inbound-agent-secrets.xml");
        assertTrue(Files.isRegularFile(secretsFile));
        String corruptXml = "<inbound-agent-secrets><broken";
        Files.writeString(secretsFile, corruptXml, StandardCharsets.UTF_8);

        store.reload();

        assertThrows(IllegalStateException.class, () -> store.getSalt("corrupt-agent"));
        assertThrows(IllegalStateException.class, () -> store.getSecret("corrupt-agent"));
        assertThrows(IllegalStateException.class, () -> JnlpAgentReceiver.DATABASE.getSecretOf("corrupt-agent"));
        assertThrows(IllegalStateException.class, () -> ((SlaveComputer) agent.toComputer()).getJnlpMac());

        assertThrows(IOException.class, () -> store.rotate("corrupt-agent"));
        assertThrows(IOException.class, () -> store.remove("corrupt-agent"));
        assertThrows(IOException.class, () -> store.rename("corrupt-agent", "corrupt-agent-2"));
        assertEquals(corruptXml, Files.readString(secretsFile, StandardCharsets.UTF_8));
    }

    @Test
    void unreadableStoreFailsClosedAndDoesNotOverwriteExistingPath() throws Exception {
        DumbSlave agent = r.createSlave("unreadable-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("unreadable-agent");

        Path secretsFile = r.jenkins.getRootDir().toPath().resolve("secrets/inbound-agent-secrets.xml");
        Files.deleteIfExists(secretsFile);
        Files.createDirectory(secretsFile);

        store.reload();

        assertThrows(IllegalStateException.class, () -> store.getSalt("unreadable-agent"));
        assertThrows(IllegalStateException.class, () -> store.getSecret("unreadable-agent"));
        assertThrows(IllegalStateException.class, () -> ((SlaveComputer) agent.toComputer()).getJnlpMac());
        assertThrows(IOException.class, () -> store.rotate("unreadable-agent"));
        assertTrue(Files.isDirectory(secretsFile));
    }

    @Test
    void inaccessibleSecretsDirectoryFailsClosedWhenPosixSupported() throws Exception {
        Path secretsDir = r.jenkins.getRootDir().toPath().resolve("secrets");
        Files.createDirectories(secretsDir);
        PosixFileAttributeView posixView = Files.getFileAttributeView(secretsDir, PosixFileAttributeView.class);
        Assumptions.assumeTrue(posixView != null, "POSIX permissions are not supported on this filesystem");

        DumbSlave agent = r.createSlave("inaccessible-dir-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("inaccessible-dir-agent");
        String expectedSalt = store.getSalt("inaccessible-dir-agent");
        Path secretsFile = secretsDir.resolve("inbound-agent-secrets.xml");
        assertTrue(Files.isRegularFile(secretsFile));

        Set<PosixFilePermission> originalPermissions = Files.getPosixFilePermissions(secretsDir);
        try {
            Files.setPosixFilePermissions(secretsDir, Set.of());
            Assumptions.assumeFalse(Files.isReadable(secretsFile), "Current process bypasses POSIX directory permissions");

            store.reload();

            assertThrows(IllegalStateException.class, () -> store.getSalt("inaccessible-dir-agent"));
            assertThrows(IllegalStateException.class, () -> store.getSecret("inaccessible-dir-agent"));
            assertThrows(IllegalStateException.class, () -> ((SlaveComputer) agent.toComputer()).getJnlpMac());
            assertThrows(IOException.class, () -> store.rotate("inaccessible-dir-agent"));
        } finally {
            Files.setPosixFilePermissions(secretsDir, originalPermissions);
        }

        store.reload();
        assertEquals(expectedSalt, store.getSalt("inaccessible-dir-agent"));
    }

    @Test
    void nonDirectorySecretsParentFailsClosed() throws Exception {
        DumbSlave agent = r.createSlave("non-dir-parent-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("non-dir-parent-agent");
        String expectedSalt = store.getSalt("non-dir-parent-agent");

        Path secretsDir = r.jenkins.getRootDir().toPath().resolve("secrets");
        Path backupDir = r.jenkins.getRootDir().toPath().resolve("secrets-backup");
        Files.move(secretsDir, backupDir);
        try {
            Files.writeString(secretsDir, "not a directory", StandardCharsets.UTF_8);

            store.reload();

            assertThrows(IllegalStateException.class, () -> store.getSalt("non-dir-parent-agent"));
            assertThrows(IllegalStateException.class, () -> store.getSecret("non-dir-parent-agent"));
            assertThrows(IllegalStateException.class, () -> JnlpAgentReceiver.DATABASE.getSecretOf("non-dir-parent-agent"));
            assertThrows(IllegalStateException.class, () -> ((SlaveComputer) agent.toComputer()).getJnlpMac());
            assertThrows(IOException.class, () -> store.rotate("non-dir-parent-agent"));
            assertTrue(Files.isRegularFile(secretsDir));
        } finally {
            Files.deleteIfExists(secretsDir);
            Files.move(backupDir, secretsDir);
        }

        store.reload();
        assertEquals(expectedSalt, store.getSalt("non-dir-parent-agent"));
    }

    @Test
    void inaccessibleStoreFileFailsClosedWhenAclSupported() throws Exception {
        DumbSlave agent = r.createSlave("acl-denied-agent", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        store.rotate("acl-denied-agent");
        String expectedSalt = store.getSalt("acl-denied-agent");
        Path secretsFile = r.jenkins.getRootDir().toPath().resolve("secrets/inbound-agent-secrets.xml");
        assertTrue(Files.isRegularFile(secretsFile));

        AclFileAttributeView aclView = Files.getFileAttributeView(secretsFile, AclFileAttributeView.class);
        Assumptions.assumeTrue(aclView != null, "ACL permissions are not supported on this filesystem");

        List<AclEntry> originalAcl = new ArrayList<>(aclView.getAcl());
        try {
            UserPrincipal owner = Files.getOwner(secretsFile);
            AclEntry denyRead = AclEntry.newBuilder()
                    .setType(AclEntryType.DENY)
                    .setPrincipal(owner)
                    .setPermissions(
                            AclEntryPermission.READ_DATA,
                            AclEntryPermission.READ_ATTRIBUTES,
                            AclEntryPermission.READ_NAMED_ATTRS)
                    .build();
            List<AclEntry> restrictedAcl = new ArrayList<>(originalAcl.size() + 1);
            restrictedAcl.add(denyRead);
            restrictedAcl.addAll(originalAcl);
            aclView.setAcl(restrictedAcl);

            boolean readable = true;
            try (var ignored = Files.newInputStream(secretsFile)) {
                readable = true;
            } catch (IOException e) {
                readable = false;
            }
            Assumptions.assumeFalse(readable, "Current process bypasses ACL file read restrictions");

            store.reload();

            assertThrows(IllegalStateException.class, () -> store.getSalt("acl-denied-agent"));
            assertThrows(IllegalStateException.class, () -> store.getSecret("acl-denied-agent"));
            assertThrows(IllegalStateException.class, () -> JnlpAgentReceiver.DATABASE.getSecretOf("acl-denied-agent"));
            assertThrows(IllegalStateException.class, () -> ((SlaveComputer) agent.toComputer()).getJnlpMac());
            assertThrows(IOException.class, () -> store.rotate("acl-denied-agent"));
        } finally {
            aclView.setAcl(originalAcl);
        }

        store.reload();
        assertEquals(expectedSalt, store.getSalt("acl-denied-agent"));
    }

    @Test
    void jnlp4RejectsOldSecretAndAcceptsRotatedSecret() throws Exception {
        Slave agent = inboundAgents.createAgent(r, InboundAgentExtension.Options.newBuilder().name("jnlp4-reject-agent").build());
        Process oldSecretProc = null;
        try (LogRecorder logs = new LogRecorder().record(JnlpProtocol4Handler.class, Level.WARNING).capture(100)) {
            await().atMost(30, TimeUnit.SECONDS).until(() -> agent.toComputer().isOnline());
            String oldSecret = ((SlaveComputer) agent.toComputer()).getJnlpMac();

            try (JenkinsRule.WebClient wc = r.createWebClient()) {
                WebRequest req = new WebRequest(new URL(r.getURL(), "computer/jnlp4-reject-agent/rotateInboundSecret"), HttpMethod.POST);
                wc.addCrumb(req);
                wc.getPage(req);
            }
            await().atMost(15, TimeUnit.SECONDS).until(() -> !agent.toComputer().isConnected());
            inboundAgents.stop(r, "jnlp4-reject-agent");

            String newSecret = ((SlaveComputer) agent.toComputer()).getJnlpMac();
            assertNotEquals(oldSecret, newSecret);

            Path javaBin = Path.of(System.getProperty("java.home"), "bin", "java");
            Path agentJar = Which.jarFile(Launcher.class).toPath();
            ProcessBuilder pb = new ProcessBuilder(
                    javaBin.toString(),
                    "-jar", agentJar.toString(),
                    "-url", r.getURL().toString(),
                    "-name", "jnlp4-reject-agent",
                    "-secret", oldSecret,
                    "-noReconnect");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            oldSecretProc = pb.start();
            await().atMost(20, TimeUnit.SECONDS).until(() -> logs.getMessages().stream()
                    .anyMatch(m -> m.contains("jnlp4-reject-agent") && m.contains("incorrect secret")));
            assertTrue(agent.toComputer().isOffline());
            assertFalse(agent.toComputer().isConnected());
            oldSecretProc.destroyForcibly();
            oldSecretProc.waitFor(5, TimeUnit.SECONDS);

            inboundAgents.start(r, "jnlp4-reject-agent");
            await().atMost(30, TimeUnit.SECONDS).until(() -> agent.toComputer().isOnline());
        } finally {
            if (oldSecretProc != null && oldSecretProc.isAlive()) {
                oldSecretProc.destroyForcibly();
            }
            inboundAgents.stop(r, "jnlp4-reject-agent");
        }
    }

    @Test
    void renamingAgentMigratesSaltAndPersistsAcrossReload() throws Exception {
        DumbSlave original = r.createSlave("rename-old", null, null);
        r.createSlave("rename-existing", null, null);
        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        String salt = store.getSalt("rename-old");
        String existingSalt = store.getSalt("rename-existing");
        assertNotNull(salt);
        assertNotNull(existingSalt);

        // Attempted rename to an existing node name must fail without overwriting its salt
        DumbSlave colliding = new DumbSlave("rename-existing", original.getRemoteFS(), new JNLPLauncher());
        assertThrows(Failure.class, () -> r.jenkins.getNodesObject().replaceNode(original, colliding));
        assertEquals(existingSalt, store.getSalt("rename-existing"));
        assertEquals(salt, store.getSalt("rename-old"));

        DumbSlave renamed = new DumbSlave("rename-new", original.getRemoteFS(), new JNLPLauncher());
        assertTrue(r.jenkins.getNodesObject().replaceNode(original, renamed));

        assertNull(store.getSalt("rename-old"));
        assertEquals(salt, store.getSalt("rename-new"));
        String expectedMac = JnlpAgentReceiver.SLAVE_SECRET.mac("rename-new:" + salt);
        assertEquals(expectedMac, ((SlaveComputer) r.jenkins.getNode("rename-new").toComputer()).getJnlpMac());
        assertEquals(expectedMac, JnlpAgentReceiver.DATABASE.getSecretOf("rename-new"));

        store.reload();
        assertNull(store.getSalt("rename-old"));
        assertEquals(salt, store.getSalt("rename-new"));
        assertEquals(expectedMac, ((SlaveComputer) r.jenkins.getNode("rename-new").toComputer()).getJnlpMac());
    }

    @Test
    void encryptedJnlpFileUsesRotatedSecret() throws Exception {
        DumbSlave agent = new DumbSlave("enc-jnlp-agent", r.createTmpDir().getPath(), new JNLPLauncher());
        r.jenkins.addNode(agent);
        String oldSecret = ((SlaveComputer) agent.toComputer()).getJnlpMac();

        InboundAgentSecretStore.get().rotate("enc-jnlp-agent");
        String newSecret = ((SlaveComputer) agent.toComputer()).getJnlpMac();
        assertNotEquals(oldSecret, newSecret);

        byte[] payload;
        try (JenkinsRule.WebClient wc = r.createWebClient();
                var in = wc.goTo("computer/enc-jnlp-agent/jenkins-agent.jnlp?encrypt=true", "application/octet-stream")
                        .getWebResponse().getContentAsStream()) {
            payload = in.readAllBytes();
        }
        assertTrue(payload.length > 16);
        byte[] iv = Arrays.copyOfRange(payload, 0, 16);
        byte[] ciphertext = Arrays.copyOfRange(payload, 16, payload.length);

        Cipher newCipher = Cipher.getInstance("AES/CFB8/NoPadding");
        newCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Util.fromHexString(newSecret), 0, 16, "AES"), new IvParameterSpec(iv));
        String decryptedWithNew = new String(newCipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        assertTrue(decryptedWithNew.contains("<jnlp"));
        assertTrue(decryptedWithNew.contains(newSecret));
        assertFalse(decryptedWithNew.contains(oldSecret));

        Cipher oldCipher = Cipher.getInstance("AES/CFB8/NoPadding");
        oldCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Util.fromHexString(oldSecret), 0, 16, "AES"), new IvParameterSpec(iv));
        String decryptedWithOld = new String(oldCipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        assertFalse(decryptedWithOld.contains("<jnlp") && decryptedWithOld.contains(newSecret));
    }
}
