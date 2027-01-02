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

package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.util.FormValidation;
import hudson.util.FormValidation.Kind;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.hamcrest.Description;
import org.hamcrest.TypeSafeDiagnosingMatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;
import org.xml.sax.SAXException;

/**
 * Tests of {@link PluginManager}.
 */
class PluginManagerTest {

    @TempDir
    private Path tmp;

    @Test
    @Issue("JENKINS-42896")
    void checkUpdatesServerTextTurnsHtmlIntoPlainText() {
        // FormValidation.error(String) escapes its message, and the text comes back unchanged
        String text = "It's <b> & \"quoted\"\nnext  line";
        assertEquals(text, PluginManager.checkUpdatesServerText(FormValidation.error(text)));
        // The details link and the hidden stack trace of a failure created from an exception are left out
        assertEquals("metadata is stale", PluginManager.checkUpdatesServerText(FormValidation.warning(new IOException("boom"), "metadata is stale")));
        // A result without a message is read from its HTML
        assertEquals("a & b", PluginManager.checkUpdatesServerText(FormValidation.respond(Kind.WARNING, "<i>a</i> &amp; b")));
        // Numeric entities are decoded, and anything else is left as it is,
        // including characters that may not appear in a page, such as NUL and a lone surrogate
        assertEquals("AB &bogus; &#1114112; &#0; &#xD800;",
                PluginManager.checkUpdatesServerText(FormValidation.errorWithMarkup("&#65;&#x42; &bogus; &#1114112; &#0; &#xD800;")));
        // Only tags are removed, so a '<' that starts no tag is kept with the text after it
        assertEquals("1 < 2 and 3 > 2", PluginManager.checkUpdatesServerText(FormValidation.errorWithMarkup("1 < 2 and 3 > 2")));
        // Characters that may not appear in a page are left out, such as control characters from a response body
        assertEquals("abc", PluginManager.checkUpdatesServerText(FormValidation.error("a\u0000b\u001bc")));
        // The items of an aggregated result do not run together
        assertEquals("A\nB", PluginManager.checkUpdatesServerText(FormValidation.aggregate(List.of(FormValidation.warning("A"), FormValidation.warning("B")))));
    }

    @Test
    void parseRequestedPlugins() throws Exception {
        Path output = Files.createFile(
                tmp.resolve("output.txt")
        );
        assertEquals("{other=2.0, stuff=1.2}", new LocalPluginManager(output.getParent().toFile())
                .parseRequestedPlugins(new ByteArrayInputStream("<root><stuff plugin='stuff@1.0'><more plugin='other@2.0'><things plugin='stuff@1.2'/></more></stuff></root>".getBytes(StandardCharsets.UTF_8))).toString());
    }

    @Issue("SECURITY-167")
    @Test
    void parseInvalidRequestedPlugins() throws Exception {
        String evilXML = """
                <?xml version='1.0' encoding='UTF-8'?>
                <!DOCTYPE project[<!ENTITY foo SYSTEM "file:///">]>
                <root>
                  <stuff plugin='stuff@1.0'>
                &foo;\
                    <more plugin='other@2.0'>
                      <things plugin='stuff@1.2'/>
                    </more>
                  </stuff>
                </root>
                """;

        PluginManager pluginManager = new LocalPluginManager(Util.createTempDir());
        final IOException ex = assertThrows(IOException.class,
                () -> pluginManager.parseRequestedPlugins(new ByteArrayInputStream(evilXML.getBytes(StandardCharsets.UTF_8))),
                "XML contains an external entity, but no exception was thrown.");
        assertThat(ex.getCause(), instanceOf(SAXException.class));
        assertThat(ex.getCause().getMessage(), containsString("DOCTYPE"));
        assertThat(ex.getCause().getMessage(), containsString("http://apache.org/xml/features/disallow-doctype-decl"));
    }

    @Test
    void shouldProperlyParseManifestFromJar() throws IOException {
        File jar = createHpiWithManifest();
        final Manifest manifest = PluginManager.parsePluginManifest(jar.toURI().toURL());

        assertThat("manifest should have been read from the sample", manifest, notNullValue());
        assertAttribute(manifest, "Created-By", "Apache Maven");
        assertAttribute(manifest, "Short-Name", "matrix-auth");

        // Multi-line entries
        assertAttribute(manifest, "Specification-Title", "Offers matrix-based security authorization strategies (global and per-project).");
        assertAttribute(manifest, "Url", "http://wiki.jenkins-ci.org/display/JENKINS/Matrix+Authorization+Strategy+Plugin");

        // Empty field
        assertAttribute(manifest, "Plugin-Developers", null);
    }

    @Test
    void shouldProperlyRetrieveModificationDate() throws IOException {
        File jar = createHpiWithManifest();
        URL url = toManifestUrl(jar);
        assertThat("Manifest last modified date should be equal to the file date",
                PluginManager.getModificationDate(url),
                equalTo(jar.lastModified()));
    }


    @Test
    @Issue("JENKINS-70420")
    void updateSiteURLCheckValidation() throws Exception {
        LocalPluginManager pm = new LocalPluginManager(tmp.toFile());

        assertThat("ftp urls are not acceptable", pm.checkUpdateSiteURL("ftp://foo/bar"),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("invalid URL"))));
        assertThat("file urls to non files are not acceptable", pm.checkUpdateSiteURL(tmp.toUri().toURL().toString()),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("Unable to connect to the URL"))));

        assertThat("invalid URLs do not cause a stack tracek", pm.checkUpdateSiteURL("sufslef3,r3;r99 3 l4i34"),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("invalid URL"))));

        assertThat("empty url message", pm.checkUpdateSiteURL(""),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("cannot be empty"))));
        assertThat("null url message", pm.checkUpdateSiteURL(""),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("cannot be empty"))));

        // create a tempoary local file
        Path p = tmp.resolve("some.json");
        Files.writeString(tmp.resolve("some.json"), "{}");
        assertThat("file urls pointing to existing files work", pm.checkUpdateSiteURL(p.toUri().toURL().toString()),
                FormValidationMatcher.validationWithMessage(Kind.OK));

        assertThat("http urls with non existing servers", pm.checkUpdateSiteURL("https://bogus.example.com"),
                allOf(FormValidationMatcher.validationWithMessage(Kind.ERROR), hasProperty("message", containsString("Unable to connect to the URL"))));

        // starting a http server here is likely to be overkill and given this is the predominant use case is not so likely to regress.
        assertThat("main UC validates correctly", pm.checkUpdateSiteURL("https://updates.jenkins.io/update-center.json"),
                FormValidationMatcher.validationWithMessage(Kind.OK));

    }

    private static void assertAttribute(Manifest manifest, String attributeName, String value) {
        Attributes attributes = manifest.getMainAttributes();
        assertThat("Main attributes must not be empty", attributes, notNullValue());
        assertThat("Attribute '" + attributeName + "' does not match the sample",
                attributes.getValue(attributeName),
                equalTo(value));

    }

    private static final String SAMPLE_MANIFEST_FILE = """
            Manifest-Version: 1.0
            Archiver-Version: Plexus Archiver
            Created-By: Apache Maven
            Built-By: jglick
            Build-Jdk: 1.8.0_92
            Extension-Name: matrix-auth
            Specification-Title:\s
             Offers matrix-based security\s
             authorization strate
             gies (global and per-project).
            Implementation-Title: matrix-auth
            Implementation-Version: 1.4
            Group-Id: org.jenkins-ci.plugins
            Short-Name: matrix-auth
            Long-Name: Matrix Authorization Strategy Plugin
            Url: http://wiki.jenkins-ci.org/display/JENKINS/Matrix+Authorization+S
             trategy+Plugin
            Plugin-Version: 1.4
            Hudson-Version: 1.609.1
            Jenkins-Version: 1.609.1
            Plugin-Dependencies: icon-shim:2.0.3,cloudbees-folder:5.2.2;resolution
             :=optional
            Plugin-Developers:\s""";

    private File createHpiWithManifest() throws IOException {
        Path metaInf = tmp.resolve("META-INF");
        Files.createDirectory(metaInf);
        Files.writeString(metaInf.resolve("MANIFEST.MF"), SAMPLE_MANIFEST_FILE, StandardCharsets.UTF_8);

        final File f = new File(tmp.toFile(), "my.hpi");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(f.toPath()))) {
            ZipEntry e = new ZipEntry("META-INF/MANIFEST.MF");
            out.putNextEntry(e);
            byte[] data = SAMPLE_MANIFEST_FILE.getBytes(StandardCharsets.UTF_8);
            out.write(data, 0, data.length);
            out.closeEntry();
        }
        return f;
    }


    private URL toManifestUrl(File jarFile) throws MalformedURLException {
        final String manifestPath = "META-INF/MANIFEST.MF";
        return new URL("jar:" + jarFile.toURI().toURL() + "!/" + manifestPath);
    }

    private static class FormValidationMatcher extends TypeSafeDiagnosingMatcher<FormValidation> {

        private final Kind kind;

        private FormValidationMatcher(Kind kind) {
            this.kind = kind;
        }

        @Override
        public void describeTo(Description description) {
            description.appendText("FormValidation of type ").appendValue(kind);
        }

        @Override
        protected boolean matchesSafely(FormValidation item, Description mismatchDescription) {
            mismatchDescription.appendText("FormValidation of type ").appendValue(item.kind);
            return item.kind == kind;
        }

        static FormValidationMatcher validationWithMessage(Kind kind) {
            return new FormValidationMatcher(kind);
        }

    }
}
