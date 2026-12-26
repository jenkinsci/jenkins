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

package hudson;

import static jenkins.plugins.DetachedPluginsUtil.DetachedPlugin;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.util.VersionNumber;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import jenkins.plugins.DetachedPluginsUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * @author <a href="mailto:tom.fennelly@gmail.com">tom.fennelly@gmail.com</a>
 */
class ClassicPluginStrategyTest {

    @Test
    void test_getDetachedPlugins() {
        List<DetachedPlugin> list = DetachedPluginsUtil.getDetachedPlugins(new VersionNumber("1.296"));

        assertTrue(list.size() >= 14); // There were 14 at the time of writing this test
        assertNotNull(findPlugin("maven-plugin", list));
        assertNotNull(findPlugin("subversion", list));

        // Narrow the list to since "1.310" (the subversion detach version).
        list = DetachedPluginsUtil.getDetachedPlugins(new VersionNumber("1.310"));
        // Maven should no longer be in the list, but subversion should.
        assertNull(findPlugin("maven-plugin", list));
        assertNotNull(findPlugin("subversion", list));

        // Narrow the list to since "1.311" (after the subversion detach version).
        list = DetachedPluginsUtil.getDetachedPlugins(new VersionNumber("1.311"));
        // Neither Maven or subversion should be in the list.
        assertNull(findPlugin("maven-plugin", list));
        assertNull(findPlugin("subversion", list));
    }

    @Test
    void archivesToExpandAheadHaveAnExpansionDirectoryOfTheirOwn(@TempDir File plugins, @TempDir File workDir) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File betaJpi = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        File betaHpi = Files.createFile(plugins.toPath().resolve("beta.hpi")).toFile();
        File gamma = Files.createFile(plugins.toPath().resolve("gamma.hpi")).toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, betaJpi, betaHpi, gamma)),
                containsInAnyOrder(alpha, gamma));
    }

    @Test
    void archivesAreNotExpandedAheadOverASymbolicLinkToAnotherArchive(@TempDir File plugins, @TempDir File workDir) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        File linkInsideAlpha;
        try {
            linkInsideAlpha = Files.createSymbolicLink(Files.createDirectory(workDir.toPath().resolve("alpha")).resolve("gamma.jpi"),
                    Files.createFile(plugins.toPath().resolve("gamma.jpi"))).toFile();
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "needs symbolic links");
            return;
        }

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(linkInsideAlpha, alpha, beta)),
                containsInAnyOrder(linkInsideAlpha, beta));
    }

    @Test
    void archivesExpandedAlreadyAreNotExpandedAhead(@TempDir File plugins, @TempDir File workDir) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        File gamma = Files.createFile(plugins.toPath().resolve("gamma.jpi")).toFile();
        File betaTimestamp = Files.createFile(Files.createDirectory(workDir.toPath().resolve("beta")).resolve(".timestamp2")).toFile();
        assertTrue(betaTimestamp.setLastModified(beta.lastModified()));
        File gammaTimestamp = Files.createFile(Files.createDirectory(workDir.toPath().resolve("gamma")).resolve(".timestamp2")).toFile();
        assertTrue(gammaTimestamp.setLastModified(gamma.lastModified() - 10_000));

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta, gamma)), containsInAnyOrder(alpha, gamma));
    }

    @Test
    void noArchiveIsExpandedAheadWithLinkedPluginsOrPluginDirectories(@TempDir File plugins) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File linked = Files.createFile(plugins.toPath().resolve("beta.jpl")).toFile();
        File directory = Files.createDirectory(plugins.toPath().resolve("gamma")).toFile();

        ClassicPluginStrategy strategy = new ClassicPluginStrategy(mock(PluginManager.class));

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha)), containsInAnyOrder(alpha));
        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, linked)), empty());
        assertThat(strategy.getArchivesToExpandAhead(List.of(directory, alpha)), empty());
    }

    @Test
    void noArchiveIsExpandedAheadWithAnInvalidPath(@TempDir File plugins) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File invalid = new File(plugins, "beta\0.jpi");

        ClassicPluginStrategy strategy = new ClassicPluginStrategy(mock(PluginManager.class));

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, invalid)), empty());
    }

    @Test
    void archivesAreNotExpandedAheadIntoADirectoryInUse(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File gamma = Files.createFile(plugins.toPath().resolve("gamma.jpi")).toFile();
        File alias;
        try {
            alias = Files.createSymbolicLink(root.toPath().resolve("alias"), plugins.toPath()).toFile();
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "needs symbolic links");
            return;
        }
        File gammaThroughAlias = new File(alias, "gamma.hpi");
        Files.createFile(plugins.toPath().resolve("gamma.hpi"));
        File delta = Files.createFile(plugins.toPath().resolve("delta.jpi")).toFile();
        File deltaOtherCase = Files.createFile(plugins.toPath().resolve("Delta.hpi")).toFile();
        File epsilon = Files.createFile(plugins.toPath().resolve("epsilon.jpi")).toFile();
        File insideEpsilon = Files.createFile(Files.createDirectory(plugins.toPath().resolve("epsilon")).resolve("zeta.jpi")).toFile();
        File eta = Files.createFile(plugins.toPath().resolve("eta.jpi")).toFile();
        File linkInsideEta = Files.createSymbolicLink(Files.createDirectory(plugins.toPath().resolve("eta")).resolve("theta.jpi"),
                Files.createFile(root.toPath().resolve("theta.jpi"))).toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(
                        List.of(insideEpsilon, linkInsideEta, alpha, gamma, gammaThroughAlias, delta, deltaOtherCase, epsilon, eta)),
                containsInAnyOrder(alpha));
    }

    @Test
    void archivesAreNotExpandedAheadOverALinkReachedThroughALinkedDirectory(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        File workDir = Files.createDirectory(root.toPath().resolve("work")).toFile();
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File betaThroughAlias;
        try {
            Files.createSymbolicLink(Files.createDirectory(workDir.toPath().resolve("alpha")).resolve("beta.jpi"),
                    Files.createFile(Files.createDirectory(root.toPath().resolve("outside")).resolve("beta.jpi")));
            File alias = Files.createSymbolicLink(root.toPath().resolve("alias"), workDir.toPath()).toFile();
            betaThroughAlias = new File(alias, "alpha/beta.jpi");
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "needs symbolic links");
            return;
        }

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, betaThroughAlias)), containsInAnyOrder(betaThroughAlias));
    }

    @Test
    void noArchiveIsExpandedAheadWithAPathGoingUpwards(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        File workDir = Files.createDirectory(root.toPath().resolve("work")).toFile();
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        Path insideAlpha = Files.createDirectories(workDir.toPath().resolve("alpha/inside"));
        Files.createFile(workDir.toPath().resolve("alpha/beta.jpi"));
        File betaAboveAlias;
        try {
            File alias = Files.createSymbolicLink(root.toPath().resolve("alias"), insideAlpha).toFile();
            betaAboveAlias = new File(alias, "../beta.jpi");
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "needs symbolic links");
            return;
        }

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(betaAboveAlias, alpha)), empty());
    }

    @Test
    void archivesThatAreRelativeLinksToArchivesElsewhereAreExpandedAhead(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        Path shared = Files.createDirectory(root.toPath().resolve("shared"));
        Files.createFile(shared.resolve("alpha.jpi"));
        File alpha = link(plugins.toPath().resolve("alpha.jpi"), Path.of("..", "shared", "alpha.jpi"));
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();

        ClassicPluginStrategy strategy = new ClassicPluginStrategy(mock(PluginManager.class));

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), containsInAnyOrder(alpha, beta));
    }

    @Test
    void noArchiveIsExpandedAheadWithAChainOfLinks(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        File workDir = Files.createDirectory(root.toPath().resolve("work")).toFile();
        Path outside = Files.createFile(Files.createDirectory(root.toPath().resolve("outside")).resolve("alpha.jpi"));
        Path relay = link(Files.createDirectory(workDir.toPath().resolve("beta")).resolve("relay.jpi"), outside).toPath();
        File alpha = link(plugins.toPath().resolve("alpha.jpi"), relay);
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), empty());
    }

    @Test
    void archivesAreNotExpandedAheadOverADirectoryALinkPassesThrough(@TempDir File root) throws IOException {
        File plugins = Files.createDirectory(root.toPath().resolve("plugins")).toFile();
        File workDir = Files.createDirectory(root.toPath().resolve("work")).toFile();
        Path shared = Files.createDirectory(root.toPath().resolve("shared"));
        Files.createFile(shared.resolve("alpha.jpi"));
        link(Files.createDirectory(workDir.toPath().resolve("beta")).resolve("relay"), shared);
        File alpha = link(plugins.toPath().resolve("alpha.jpi"), workDir.toPath().resolve("beta/relay/alpha.jpi"));
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), containsInAnyOrder(alpha));
    }

    @Test
    void noArchiveIsExpandedAheadIntoADirectoryLinkedToAnotherCase(@TempDir File plugins) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        Path otherCase = Files.createDirectory(plugins.toPath().resolve("ALPHA"));
        // a file system ignoring case has no room for the link
        link(plugins.toPath().resolve("alpha"), otherCase.getFileName());

        ClassicPluginStrategy strategy = new ClassicPluginStrategy(mock(PluginManager.class));

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), empty());
    }

    @Test
    void noArchiveIsExpandedAheadThroughADanglingLink(@TempDir File root) throws IOException {
        File workDir = Files.createDirectory(root.toPath().resolve("work")).toFile();
        File link = link(root.toPath().resolve("link"), workDir.toPath().resolve("beta"));
        File alpha = new File(link, "alpha.jpi");
        File beta = Files.createFile(Files.createDirectory(root.toPath().resolve("plugins")).resolve("beta.jpi")).toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), empty());
    }

    @Test
    void noArchiveIsExpandedAheadWithALinkedDisabledMarker(@TempDir File plugins, @TempDir File workDir) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        link(plugins.toPath().resolve("alpha.jpi.disabled"),
                Files.createFile(Files.createDirectory(workDir.toPath().resolve("beta")).resolve("marker")));

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), empty());
    }

    @Test
    void noArchiveIsExpandedAheadIntoALinkedDirectory(@TempDir File plugins, @TempDir File elsewhere) throws IOException {
        File alpha = Files.createFile(plugins.toPath().resolve("alpha.jpi")).toFile();
        File beta = Files.createFile(plugins.toPath().resolve("beta.jpi")).toFile();
        link(plugins.toPath().resolve("alpha"), elsewhere.toPath());

        ClassicPluginStrategy strategy = new ClassicPluginStrategy(mock(PluginManager.class));

        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, beta)), empty());
    }

    private static File link(Path link, Path target) {
        try {
            return Files.createSymbolicLink(link, target).toFile();
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "needs symbolic links");
            throw new AssertionError(e);
        }
    }

    @Test
    void archivesExpandedAheadAreNotExpandedAgain(@TempDir File plugins, @TempDir File workDir) throws IOException {
        File alpha = plugins.toPath().resolve("alpha.jpi").toFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(alpha.toPath()))) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\r\nShort-Name: alpha\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        }
        File corrupt = Files.writeString(plugins.toPath().resolve("beta.jpi"), "not an archive").toFile();

        PluginManager pluginManager = mock(PluginManager.class);
        when(pluginManager.getWorkDir()).thenReturn(workDir);
        ClassicPluginStrategy strategy = new ClassicPluginStrategy(pluginManager);
        strategy.expandAhead(alpha);
        strategy.expandAhead(corrupt);

        assertTrue(new File(workDir, "alpha/META-INF/MANIFEST.MF").isFile());
        assertThat(strategy.getArchivesToExpandAhead(List.of(alpha, corrupt)), containsInAnyOrder(corrupt));
    }

    private DetachedPlugin findPlugin(String shortName, List<DetachedPlugin> list) {
        for (DetachedPlugin detachedPlugin : list) {
            if (detachedPlugin.getShortName().equals(shortName)) {
                return detachedPlugin;
            }
        }

        return null;
    }
}
