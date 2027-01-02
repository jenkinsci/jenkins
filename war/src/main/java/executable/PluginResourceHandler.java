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

package executable;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Launcher-owned routing for in-memory plugin URLs, without retaining controller classloaders.
 *
 * @since TODO
 */
public final class PluginResourceHandler {
    private static final ReferenceQueue<URLStreamHandler> QUEUE = new ReferenceQueue<>();
    private static final Map<String, Registration> HANDLERS = new ConcurrentHashMap<>();
    private static boolean installed;

    private PluginResourceHandler() {}

    /**
     * Registers a controller's handler for URLs beginning with {@code jenkins-plugin:/namespace/}.
     * The controller must keep its handler alive while it is serving resources.
     *
     * @since TODO
     */
    public static synchronized void register(String namespace, URLStreamHandler handler) {
        if (namespace.isEmpty() || namespace.indexOf('/') >= 0) {
            throw new IllegalArgumentException("Invalid controller namespace: " + namespace);
        }
        if (!installed) {
            URL.setURLStreamHandlerFactory(protocol -> "jenkins-plugin".equals(protocol) ? new Dispatcher() : null);
            installed = true;
        }
        removeExpiredRegistrations();
        HANDLERS.put(namespace, new Registration(namespace, handler));
    }

    private static void removeExpiredRegistrations() {
        Registration registration;
        while ((registration = (Registration) QUEUE.poll()) != null) {
            HANDLERS.remove(registration.namespace, registration);
        }
    }

    private static final class Registration extends WeakReference<URLStreamHandler> {
        private final String namespace;

        Registration(String namespace, URLStreamHandler handler) {
            super(handler, QUEUE);
            this.namespace = namespace;
        }
    }

    private static final class Dispatcher extends URLStreamHandler {
        @Override
        protected InetAddress getHostAddress(URL url) {
            return null;
        }

        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            if (url.getHost() != null && !url.getHost().isEmpty()) {
                throw new FileNotFoundException(url.toExternalForm());
            }
            removeExpiredRegistrations();
            var separator = url.getPath().indexOf('/', 1);
            var registration = separator > 0 ? HANDLERS.get(url.getPath().substring(1, separator)) : null;
            var handler = registration == null ? null : registration.get();
            if (handler == null) {
                throw new FileNotFoundException(url.toExternalForm());
            }
            // Keep the delegate local to this request so cached URLs cannot retain an undeployed controller.
            return new URL(null, url.toExternalForm(), handler).openConnection();
        }
    }
}
