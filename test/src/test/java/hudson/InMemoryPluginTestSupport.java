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

import static java.nio.charset.StandardCharsets.UTF_8;

import hudson.inmemoryplugin.PluginFixture;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.jvnet.hudson.test.JenkinsRule;

public final class InMemoryPluginTestSupport {
    private InMemoryPluginTestSupport() {}

    public enum Layout { PLUGIN_JAR, CLASSES_JAR, WEB_INF_CLASSES, LIBRARY_JAR }

    public static PluginWrapper install(JenkinsRule j, Layout layout) throws Exception {
        var manifest = manifest(true);
        manifest.getMainAttributes().putValue("Mask-Classes", "hudson.inmemoryplugin.");
        var contents = new LinkedHashMap<String, byte[]>();
        var resources = new LinkedHashMap<String, byte[]>();
        for (var type : new Class<?>[] {PluginFixture.class, PluginFixture.Payload.class, PluginFixture.Call.class}) {
            var name = type.getName().replace('.', '/') + ".class";
            try (var stream = type.getClassLoader().getResourceAsStream(name)) {
                resources.put(name, stream.readAllBytes());
            }
        }
        resources.put("index.jelly", """
                <?jelly escape-by-default='true'?>
                <j:jelly xmlns:j="jelly:core"><p>In-memory plugin description</p></j:jelly>
                """.getBytes(UTF_8));
        resources.put("hudson/inmemoryplugin/PluginFixture/index.jelly", """
                <?jelly escape-by-default='true'?>
                <j:jelly xmlns:j="jelly:core" xmlns:l="/lib/layout">
                  <l:layout title="Memory probe"><l:main><p>${%Greeting}</p></l:main></l:layout>
                </j:jelly>
                """.getBytes(UTF_8));
        resources.put("hudson/inmemoryplugin/PluginFixture/index.properties", "Greeting=Hello memory\n".getBytes(UTF_8));
        resources.put("hudson/inmemoryplugin/PluginFixture/index_fr.properties", "Greeting=Bonjour memoire\n".getBytes(UTF_8));
        resources.put("hudson/inmemoryplugin/probe.txt", "agent-resource".getBytes(UTF_8));
        if (layout == Layout.WEB_INF_CLASSES) {
            resources.forEach((name, bytes) -> contents.put("WEB-INF/classes/" + name, bytes));
        } else {
            var fileName = layout == Layout.CLASSES_JAR ? "classes.jar" : "fixture.jar";
            contents.put("WEB-INF/lib/" + fileName, jar(manifest(layout == Layout.PLUGIN_JAR), resources));
        }
        contents.put("WEB-INF/licenses.xml", """
                <?jelly escape-by-default='true'?>
                <j:jelly xmlns:j="jelly:core" xmlns:l="licenses">
                  <l:dependencies><l:dependency name="Memory fixture dependency" groupId="test" artifactId="fixture" version="1.0" url="https://example.org/">
                    <l:license name="MIT" url="https://opensource.org/license/mit/"/>
                  </l:dependency></l:dependencies>
                </j:jelly>
                """.getBytes(UTF_8));
        contents.put("assets/message.txt", "hello".getBytes(UTF_8));
        contents.put("assets/message_fr.txt", "bonjour".getBytes(UTF_8));
        contents.put("assets/fallback.txt", "fallback".getBytes(UTF_8));
        contents.put("assets/hello world.txt", "space".getBytes(UTF_8));
        var archive = j.jenkins.getRootDir().toPath().resolve("plugins/memory-probe.jpi");
        Files.createDirectories(archive.getParent());
        Files.write(archive, jar(manifest, contents));
        var manager = j.jenkins.pluginManager;
        var strategy = new InMemoryPluginStrategy(manager);
        var wrapper = strategy.createPluginWrapper(archive.toFile());
        manager.plugins.add(wrapper);
        manager.activePlugins.add(wrapper);
        ((PluginManager.UberClassLoader) manager.uberClassLoader).clearCacheMisses();
        strategy.load(wrapper);
        return wrapper;
    }

    private static Manifest manifest(boolean plugin) {
        var manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (plugin) {
            attributes.putValue("Short-Name", "memory-probe");
            attributes.putValue("Plugin-Version", "1.0");
            attributes.putValue("Jenkins-Version", "2.500");
            attributes.putValue("Long-Name", "Memory probe");
        }
        return manifest;
    }

    private static byte[] jar(Manifest manifest, Map<String, byte[]> entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes, manifest)) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
