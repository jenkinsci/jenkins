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


package jenkins.security.csp.impl;

import hudson.Extension;
import jenkins.security.ResourceDomainConfiguration;
import jenkins.security.csp.AvatarContributor;
import jenkins.security.csp.Contributor;
import jenkins.security.csp.CspBuilder;
import jenkins.security.csp.Directive;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Lets pages show files served from the resource root URL, such as the previews of a build's artifacts.
 * Requests for files redirect there when it is set up.
 */
@Extension
@Restricted(NoExternalUse.class)
public final class ResourceDomainContributor implements Contributor {
    @Override
    public void apply(CspBuilder cspBuilder) {
        if (!ResourceDomainConfiguration.isResourceDomainConfigured()) {
            return;
        }
        String origin = AvatarContributor.extractDomainFromUrl(ResourceDomainConfiguration.get().getUrl());
        if (origin != null) {
            cspBuilder.add(Directive.IMG_SRC, origin);
            // pages that plugins render from files
            cspBuilder.add(Directive.FRAME_SRC, origin);
        }
    }
}
