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

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.Util;
import hudson.XmlFile;
import hudson.model.Node;
import hudson.model.Slave;
import hudson.util.XStream2;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.model.NodeListener;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Persistent per-agent salt store for inbound agent connection secrets.
 *
 * <p>Stored independently of node {@code config.xml} so UI reconfiguration, {@code POST config.xml},
 * and Configuration as Code ({@code Nodes.setNodes}) do not overwrite or reset agent credentials.
 * Agents without an entry in this store fall back to the legacy deterministic secret for backward
 * compatibility.
 */
@Extension
@Restricted(NoExternalUse.class)
public class InboundAgentSecretStore {

    private static final Logger LOGGER = Logger.getLogger(InboundAgentSecretStore.class.getName());

    private static final XStream2 XSTREAM = new XStream2();

    static {
        XSTREAM.alias("inbound-agent-secrets", InboundAgentSecretStore.class);
    }

    private final transient Object lock = new Object();
    private final transient SecureRandom secureRandom = new SecureRandom();

    private Map<String, String> salts = new TreeMap<>();
    private transient Throwable loadFailure;

    public InboundAgentSecretStore() {
        load();
    }

    public static @NonNull InboundAgentSecretStore get() {
        return ExtensionList.lookupSingleton(InboundAgentSecretStore.class);
    }

    private XmlFile getConfigFile() {
        return new XmlFile(XSTREAM, new File(Jenkins.get().getRootDir(), "secrets/inbound-agent-secrets.xml"));
    }

    final void reload() {
        load();
    }

    private void load() {
        synchronized (lock) {
            XmlFile file = getConfigFile();
            Path path = file.getFile().toPath();
            Path parent = path.getParent();
            salts = new TreeMap<>();
            loadFailure = null;
            if (parent != null && !Files.notExists(parent) && !Files.isDirectory(parent)) {
                loadFailure = new IOException("Expected directory for secret store parent: " + parent);
                LOGGER.log(Level.SEVERE, "Failed to load " + file + "; inbound agent secret lookups and updates will fail closed", loadFailure);
                return;
            }
            if (!Files.notExists(path) || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    file.unmarshal(this);
                } catch (IOException | RuntimeException e) {
                    salts = new TreeMap<>();
                    loadFailure = e;
                    LOGGER.log(Level.SEVERE, "Failed to load " + file + "; inbound agent secret lookups and updates will fail closed", e);
                }
            }
            if (salts == null) {
                salts = new TreeMap<>();
            }
        }
    }

    private void ensureLoadedLocked() throws IOException {
        if (loadFailure != null) {
            throw new IOException("Inbound agent secret store failed to load; refusing to modify persisted secrets", loadFailure);
        }
    }

    private void saveLocked() throws IOException {
        ensureLoadedLocked();
        XmlFile file = getConfigFile();
        File parent = file.getFile().getParentFile();
        if (parent != null) {
            Files.createDirectories(parent.toPath());
        }
        file.write(this);
    }

    /**
     * Returns the inbound agent connection secret for {@code clientName}.
     * Falls back to the legacy deterministic HMAC when no per-agent salt is stored.
     */
    public @NonNull String getSecret(@NonNull String clientName) {
        String salt = getSalt(clientName);
        if (salt != null) {
            return JnlpAgentReceiver.SLAVE_SECRET.mac(clientName + ":" + salt);
        }
        return JnlpAgentReceiver.SLAVE_SECRET.mac(clientName);
    }

    @CheckForNull
    public String getSalt(@NonNull String clientName) {
        synchronized (lock) {
            if (loadFailure != null) {
                throw new IllegalStateException("Inbound agent secret store failed to load; refusing legacy secret fallback", loadFailure);
            }
            return salts.get(clientName);
        }
    }

    /**
     * Generates and persists a fresh random salt for {@code clientName}.
     */
    public void rotate(@NonNull String clientName) throws IOException {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String newSalt = Util.toHexString(bytes);
        synchronized (lock) {
            ensureLoadedLocked();
            String previous = salts.put(clientName, newSalt);
            try {
                saveLocked();
            } catch (IOException e) {
                if (previous == null) {
                    salts.remove(clientName);
                } else {
                    salts.put(clientName, previous);
                }
                throw e;
            }
        }
    }

    /**
     * Removes any stored salt for {@code clientName}.
     */
    public void remove(@NonNull String clientName) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            if (!salts.containsKey(clientName)) {
                return;
            }
            String previous = salts.remove(clientName);
            try {
                saveLocked();
            } catch (IOException e) {
                salts.put(clientName, previous);
                throw e;
            }
        }
    }

    /**
     * Migrates a stored salt when an agent is renamed.
     */
    void rename(@NonNull String oldName, @NonNull String newName) throws IOException {
        if (oldName.equals(newName)) {
            return;
        }
        synchronized (lock) {
            ensureLoadedLocked();
            if (!salts.containsKey(oldName)) {
                return;
            }
            String oldSalt = salts.remove(oldName);
            String previousNew = salts.put(newName, oldSalt);
            try {
                saveLocked();
            } catch (IOException e) {
                salts.put(oldName, oldSalt);
                if (previousNew == null) {
                    salts.remove(newName);
                } else {
                    salts.put(newName, previousNew);
                }
                throw e;
            }
        }
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static final class NodeLifecycleListener extends NodeListener {
        @Override
        protected void onCreated(@NonNull Node node) {
            if (node instanceof Slave) {
                try {
                    InboundAgentSecretStore.get().rotate(node.getNodeName());
                } catch (IOException e) {
                    LOGGER.log(Level.WARNING, "Failed to initialize inbound agent secret for " + node.getNodeName(), e);
                }
            }
        }

        @Override
        protected void onUpdated(@NonNull Node oldOne, @NonNull Node newOne) {
            if (!oldOne.getNodeName().equals(newOne.getNodeName())) {
                try {
                    InboundAgentSecretStore.get().rename(oldOne.getNodeName(), newOne.getNodeName());
                } catch (IOException e) {
                    LOGGER.log(Level.WARNING, "Failed to rename inbound agent secret from " + oldOne.getNodeName() + " to " + newOne.getNodeName(), e);
                }
            }
        }

        @Override
        protected void onDeleted(@NonNull Node node) {
            try {
                InboundAgentSecretStore.get().remove(node.getNodeName());
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Failed to remove inbound agent secret for " + node.getNodeName(), e);
            }
        }
    }
}
