/*
 * The MIT License
 *
 * Copyright (c) 2024, Bob Du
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
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.model.Descriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.lang.Klass;
import org.kohsuke.stapler.lang.KlassNavigator;

class GetLocaleStaticHelpUrlTest {

    @Test
    void getStaticHelpUrlAcceptEnResDefault() {
        // Accept-Language: en
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.ENGLISH
        );

        Klass klass = mockKlass(
                "help-id.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id.html");
    }

    @Test
    void getStaticHelpUrlAcceptDeResDeNoCountry() {
        // Accept-Language: de-DE,de;q=0.9,en;q=0.8
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.GERMANY,
                Locale.GERMAN,
                Locale.ENGLISH
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_de.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_de.html");
    }

    @Test
    void getStaticHelpUrlAcceptDeResDeCountry() {
        // Accept-Language: de-DE,de;q=0.9,en;q=0.8
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.GERMANY,
                Locale.GERMAN,
                Locale.ENGLISH
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_de_DE.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_de_DE.html");
    }

    @Test
    void getStaticHelpUrlAcceptDeResBoth() {
        // Accept-Language: de-DE,de;q=0.9,en;q=0.8
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.GERMANY,
                Locale.GERMAN,
                Locale.ENGLISH
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_de.html",
                "help-id_de_DE.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_de_DE.html");
    }

    @Test
    void getStaticHelpUrlAcceptZhResDefault() {
        // Accept-Language: zh,zh-CN;q=0.9,en-US;q=0.8,en;q=0.7,zh-TW;q=0.6
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.CHINESE,
                Locale.SIMPLIFIED_CHINESE,
                Locale.ENGLISH,
                Locale.US,
                Locale.TRADITIONAL_CHINESE
        );

        Klass klass = mockKlass(
                "help-id.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id.html");
    }

    @Test
    void getStaticHelpUrlAcceptZhResZhCountry() {
        // Accept-Language: zh,zh-CN;q=0.9,en-US;q=0.8,en;q=0.7,zh-TW;q=0.6
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.CHINESE,
                Locale.SIMPLIFIED_CHINESE,
                Locale.ENGLISH,
                Locale.US,
                Locale.TRADITIONAL_CHINESE
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_zh_CN.html"
        );

        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_zh_CN.html");
    }

    @Test
    void getStaticHelpUrlAcceptZhResBoth() {
        // Accept-Language: zh,zh-CN;q=0.9,en-US;q=0.8,en;q=0.7,zh-TW;q=0.6
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.CHINESE,
                Locale.SIMPLIFIED_CHINESE,
                Locale.ENGLISH,
                Locale.US,
                Locale.TRADITIONAL_CHINESE
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_zh.html",
                "help-id_zh_CN.html"
        );
        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_zh.html");
    }

    @Test
    void getStaticHelpUrlAcceptZhResMore() {
        // Accept-Language: zh,zh-CN;q=0.9,en-US;q=0.8,en;q=0.7,zh-TW;q=0.6
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.CHINESE,
                Locale.SIMPLIFIED_CHINESE,
                Locale.ENGLISH,
                Locale.US,
                Locale.TRADITIONAL_CHINESE
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_zh_CN.html",
                "help-id_zh_TW.html",
                "help-id_de_DE.html"
        );
        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id_zh_CN.html");
    }

    @Issue("JENKINS-73246")
    @Test
    void getStaticHelpUrlAcceptEnFirst() {
        // Accept-Language: en-US,en;q=0.9,de;q=0.8
        StaplerRequest2 req = mockStaplerRequest2(
                Locale.US,
                Locale.ENGLISH,
                Locale.GERMAN
        );

        Klass klass = mockKlass(
                "help-id.html",
                "help-id_de.html"
        );
        URL id = Descriptor.getStaticHelpUrl(req, klass, "-id");
        assertThatLocaleResourceIs(id, "help-id.html");
    }

    @Test
    void helpFilesOfAClassAreLookedUpOncePerLocales() {
        HelpFiles files = new HelpFiles("help-id_de.html");
        Klass<?> klass = files.klass();

        URL german = Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-id");
        assertThatLocaleResourceIs(german, "help-id_de.html");
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.FRENCH), klass, "-id"), nullValue());

        int lookups = files.lookups.get();
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-id"), equalTo(german));
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.FRENCH), klass, "-id"), nullValue());
        assertThat(files.lookups.get(), equalTo(lookups));
    }

    @Test
    void helpFilesOfAClassAreCachedUpToALimit() {
        HelpFiles files = new HelpFiles();
        Klass<?> klass = files.klass();

        int suffixes = 300;
        for (int i = 0; i < suffixes; i++) {
            Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-field" + i);
        }

        int cached = 0;
        for (int i = 0; i < suffixes; i++) {
            int before = files.lookups.get();
            Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-field" + i);
            if (files.lookups.get() == before) {
                cached++;
            }
        }
        assertThat(cached, equalTo(256));
    }

    @Test
    void helpFilesWithLongKeysAreNotCached() {
        HelpFiles files = new HelpFiles();
        Klass<?> klass = files.klass();
        String suffix = "-" + "x".repeat(2000);

        Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, suffix);
        int lookups = files.lookups.get();
        Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, suffix);
        assertThat(files.lookups.get(), greaterThan(lookups));
    }

    @Test
    void helpFilesOfLocalesThatOnlyDifferInTheirVariantAreCachedApart() {
        Locale abc = Locale.forLanguageTag("und-x-lvariant-abc");
        Locale de = Locale.forLanguageTag("und-x-lvariant-de");
        Klass<?> klass = new HelpFiles("help-id___" + abc.getVariant() + ".html").klass();

        assertThatLocaleResourceIs(Descriptor.getStaticHelpUrl(mockStaplerRequest2(abc), klass, "-id"), "help-id___" + abc.getVariant() + ".html");
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(de), klass, "-id"), nullValue());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void helpFilesOfOtherNavigatorsAreNotCached() {
        KlassNavigator<Object> withHelp = mock(KlassNavigator.class);
        when(withHelp.toJavaClass(any())).thenReturn(Described.class);
        when(withHelp.getResource(any(), anyString())).thenAnswer(invocation -> getUrl("https://jenkins/" + invocation.getArgument(1)));
        KlassNavigator<Object> withoutHelp = mock(KlassNavigator.class);
        when(withoutHelp.toJavaClass(any())).thenReturn(Described.class);

        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), new Klass<>("with", withHelp), "-id"), notNullValue());
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), new Klass<>("without", withoutHelp), "-id"), nullValue());
    }

    @Test
    void helpFilesAreLookedUpAgainOnceTheCachesAreCleared() {
        HelpFiles files = new HelpFiles();
        Klass<?> klass = files.klass();

        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-id"), nullValue());
        files.add("help-id_de.html");
        assertThat(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-id"), nullValue());

        Descriptor.clearResourceCaches();
        assertThatLocaleResourceIs(Descriptor.getStaticHelpUrl(mockStaplerRequest2(Locale.GERMAN), klass, "-id"), "help-id_de.html");
    }

    private static final class Described {}

    /**
     * Loads its own copy of {@link Described}, so that each test caches lookups for a class of its own,
     * and counts the lookups of resources, of which it has the given help files.
     */
    private final class HelpFiles extends ClassLoader {
        private final Set<String> files = ConcurrentHashMap.newKeySet();
        final AtomicInteger lookups = new AtomicInteger();

        HelpFiles(String... files) {
            super(GetLocaleStaticHelpUrlTest.class.getClassLoader());
            this.files.addAll(Arrays.asList(files));
        }

        void add(String file) {
            files.add(file);
        }

        Klass<?> klass() {
            String name = Described.class.getName();
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return Klass.java(defineClass(name, bytes, 0, bytes.length));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public URL getResource(String name) {
            lookups.incrementAndGet();
            String file = name.substring(name.lastIndexOf('/') + 1);
            return files.contains(file) ? getUrl("https://jenkins/" + file) : null;
        }
    }

    private StaplerRequest2 mockStaplerRequest2(Locale... localeArr) {
        StaplerRequest2 req = mock(StaplerRequest2.class);
        Enumeration<Locale> locales = Collections.enumeration(Arrays.asList(localeArr));
        when(req.getLocales()).thenReturn(locales);
        return req;
    }

    private Klass mockKlass(String... resources) {
        Klass klass = mock(Klass.class);
        for (String resource : resources) {
            when(klass.getResource(resource)).thenReturn(getUrl("https://jenkins/" + resource));
        }
        return klass;
    }

    private URL getUrl(final String realUrl) {
        try {
            return new URL(realUrl);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private void assertThatLocaleResourceIs(URL url, String resource) {
        assertThat(url.toString(), equalTo("https://jenkins/" + resource));
    }
}
