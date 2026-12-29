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

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.model.Descriptor;
import hudson.model.View;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

/**
 * {@link Descriptor} for {@link ViewAudience}.
 *
 * @since TODO
 */
@Restricted(Beta.class)
public abstract class ViewAudienceDescriptor extends Descriptor<ViewAudience> {

    /**
     * Checks that the current user can choose who a view is pinned for, for web methods of a descriptor, such as a
     * search for users. Configuring the view is enough for a view that can be pinned by default. Otherwise, such as for
     * a user's own views, which anyone can configure, or when there is no view, it takes administering Jenkins.
     *
     * @param view the view the request is for, if any, such as from {@link org.kohsuke.stapler.AncestorInPath}
     * @throws org.springframework.security.access.AccessDeniedException if they cannot
     */
    protected static void checkCanChoose(@CheckForNull View view) {
        if (view != null && PinnedByDefaultViewProperty.isApplicable(view)) {
            view.checkPermission(View.CONFIGURE);
        } else {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        }
    }
}
