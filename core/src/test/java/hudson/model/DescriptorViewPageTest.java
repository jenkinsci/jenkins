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

package hudson.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DescriptorViewPageTest {

    @Test
    void foundAndMissingViewsAreLookedUpOnce() {
        Views views = new Views();
        Class<?> child = views.load(Child.class);
        views.add(child, "config.jelly");
        ViewDescriptor descriptor = new ViewDescriptor(child);

        assertThat(descriptor.getConfigPage(), equalTo(page(child, "config.jelly")));
        assertThat(descriptor.getGlobalConfigPage(), nullValue());

        int lookups = views.lookups.get();
        assertThat(descriptor.getConfigPage(), equalTo(page(child, "config.jelly")));
        assertThat(descriptor.getGlobalConfigPage(), nullValue());
        assertThat(views.lookups.get(), equalTo(lookups));
    }

    @Test
    void viewsOfAClassComeBeforeThoseOfItsSuperclass() {
        Views views = new Views();
        Class<?> child = views.load(Child.class);
        Class<?> parent = child.getSuperclass();
        views.add(parent, "config.jelly");
        views.add(parent, "global.jelly");
        views.add(child, "global.jelly");
        ViewDescriptor descriptor = new ViewDescriptor(child);

        for (int i = 0; i < 2; i++) {
            assertThat(descriptor.getConfigPage(), equalTo(page(parent, "config.jelly")));
            assertThat(descriptor.getGlobalConfigPage(), equalTo(page(child, "global.jelly")));
        }
    }

    @Test
    void missingViewsGetTheDefaultOfEachCall() {
        Views views = new Views();
        ViewDescriptor descriptor = new ViewDescriptor(views.load(Child.class));

        for (int i = 0; i < 2; i++) {
            assertThat(descriptor.getConfigPage(), equalTo("config.jelly"));
            assertThat(descriptor.viewPage("config.jelly"), equalTo("config.jelly"));
            assertThat(descriptor.viewPage("other.jelly"), equalTo("other.jelly"));
        }
    }

    @Test
    void viewsOfDifferentNamesAreCachedApart() {
        Views views = new Views();
        Class<?> child = views.load(Child.class);
        views.add(child, "config.jelly/config.groovy");
        ViewDescriptor descriptor = new ViewDescriptor(child);

        descriptor.extensions = List.of(".jelly", ".groovy");
        assertThat(descriptor.getConfigPage(), equalTo("config.jelly"));
        descriptor.extensions = List.of(".jelly/config.groovy");
        assertThat(descriptor.getConfigPage(), equalTo(page(child, "config.jelly/config.groovy")));
    }

    @Test
    void viewsAreLookedUpAgainOnceTheCachesAreCleared() {
        Views views = new Views();
        Class<?> child = views.load(Child.class);
        ViewDescriptor descriptor = new ViewDescriptor(child);

        assertThat(descriptor.getGlobalConfigPage(), nullValue());
        views.add(child, "global.jelly");
        assertThat(descriptor.getGlobalConfigPage(), nullValue());

        Descriptor.clearResourceCaches();
        assertThat(descriptor.getGlobalConfigPage(), equalTo(page(child, "global.jelly")));
    }

    private static String page(Class<?> clazz, String name) {
        return '/' + clazz.getName().replace('.', '/').replace('$', '/') + '/' + name;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final class ViewDescriptor extends Descriptor {
        List<String> extensions = List.of(".jelly");

        ViewDescriptor(Class<?> clazz) {
            super((Class) clazz);
        }

        @Override
        protected List<String> getPossibleViewNames(String baseName) {
            return extensions.stream().map(extension -> baseName + extension).toList();
        }

        String viewPage(String pageName) {
            return getViewPage(clazz, pageName);
        }
    }

    private static class Parent {}

    private static final class Child extends Parent {}

    /**
     * Loads its own copies of {@link Child} and {@link Parent}, so that each test caches lookups for classes of its own,
     * and counts the lookups of resources, of which it has the views added.
     */
    private static final class Views extends ClassLoader {
        private final Set<String> resources = ConcurrentHashMap.newKeySet();
        final AtomicInteger lookups = new AtomicInteger();

        Views() {
            super(DescriptorViewPageTest.class.getClassLoader());
        }

        Class<?> load(Class<?> clazz) {
            try {
                return loadClass(clazz.getName());
            } catch (ClassNotFoundException e) {
                throw new AssertionError(e);
            }
        }

        void add(Class<?> clazz, String name) {
            resources.add(page(clazz, name).substring(1));
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(Child.class.getName()) && !name.equals(Parent.class.getName())) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }

        @Override
        public URL getResource(String name) {
            lookups.incrementAndGet();
            if (!resources.contains(name)) {
                return null;
            }
            try {
                return URI.create("https://jenkins/" + name).toURL();
            } catch (MalformedURLException e) {
                throw new AssertionError(e);
            }
        }
    }
}
