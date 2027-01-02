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

package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Job;
import hudson.model.ProminentProjectAction;
import java.util.ArrayList;
import java.util.List;
import org.jenkins.ui.icon.IconSpec;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Links to a {@link ProminentProjectAction} of a job, such as a published report.
 */
@Restricted(NoExternalUse.class)
public class ProminentActionDetail extends LinkDetail {

    private ProminentActionDetail(@NonNull Job<?, ?> job, @NonNull String iconClassName, @NonNull String displayName, @NonNull String urlName) {
        super(job, iconClassName, displayName, urlName);
    }

    /**
     * @return a detail for each prominent action of the job that has an icon, a link and a name,
     *     like the classic job page, which shows only prominent actions with an icon
     */
    public static @NonNull List<ProminentActionDetail> of(@NonNull Job<?, ?> job) {
        List<ProminentActionDetail> details = new ArrayList<>();
        for (ProminentProjectAction action : job.getActions(ProminentProjectAction.class)) {
            String icon = iconOf(action);
            String displayName = action.getDisplayName();
            String urlName = action.getUrlName();
            if (icon != null && displayName != null && urlName != null) {
                details.add(new ProminentActionDetail(job, icon, displayName, urlName));
            }
        }
        return details;
    }

    @CheckForNull
    private static String iconOf(ProminentProjectAction action) {
        if (action instanceof IconSpec spec && spec.getIconClassName() != null) {
            return spec.getIconClassName();
        }
        return action.getIconFileName();
    }
}
