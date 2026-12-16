/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionPoint;
import hudson.model.AbstractDescribableImpl;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.springframework.security.core.Authentication;

/**
 * Who a view is pinned for by default on the experimental {@link Dashboard}, such as everyone. Plugins can
 * add their own, for example for the members of a group or the users with a role.
 *
 * <p>This only decides who starts out with the view as a tab: they can unpin it, and it does not let anyone see a
 * view, or items, that they have no permission for.
 *
 * <p>Register a {@link ViewAudienceDescriptor} for each implementation.
 *
 * @since TODO
 */
@Restricted(Beta.class)
public abstract class ViewAudience extends AbstractDescribableImpl<ViewAudience> implements ExtensionPoint {

    /**
     * Whether the view is pinned by default for a user. Called for each such view whenever the dashboard is shown, so
     * it must be fast, without asking a remote server.
     *
     * @param authentication the user, who can be anonymous
     */
    public abstract boolean includes(@NonNull Authentication authentication);

    @Override
    public ViewAudienceDescriptor getDescriptor() {
        return (ViewAudienceDescriptor) super.getDescriptor();
    }
}
