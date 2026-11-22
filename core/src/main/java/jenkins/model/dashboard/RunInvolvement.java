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
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import hudson.model.Cause;
import hudson.model.Run;
import hudson.model.User;
import hudson.scm.ChangeLogSet;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.scm.RunWithSCM;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Decides whether a build involves a user, such as one they started or one that builds their changes.
 * The Recent tab of the {@link Dashboard} lists the builds that involve the current user first, labelled
 * with the reason.
 *
 * <p>When several implementations match a build, the label comes from the first in extension order,
 * so the one with the highest {@link Extension#ordinal()}. The built-in implementations have positive
 * ordinals, so they take precedence over plugins that keep the default.
 *
 * <p>The Recent tab asks every implementation about a few hundred builds each time it refreshes, every few
 * seconds, so implementations must be cheap: use what the build and its job already hold in memory, and
 * avoid loading other builds, reading files, or contacting remote services.
 *
 * @since TODO
 */
@Restricted(Beta.class)
public abstract class RunInvolvement implements ExtensionPoint {

    private static final Logger LOGGER = Logger.getLogger(RunInvolvement.class.getName());

    /**
     * Decides whether a build involves a user.
     *
     * @param run a build the user can see, which may still be running
     * @param user the user viewing the dashboard
     * @return a short label explaining how the build involves the user, such as "Started by you",
     *     or {@code null} if it does not involve them
     */
    public abstract @CheckForNull String getLabel(@NonNull Run<?, ?> run, @NonNull User user);

    public static @NonNull ExtensionList<RunInvolvement> all() {
        return ExtensionList.lookup(RunInvolvement.class);
    }

    /**
     * Finds how a build involves a user, asking each implementation in turn.
     *
     * @return the label of the first implementation that matches, or {@code null} if none does
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull String labelFor(@NonNull Run<?, ?> run, @NonNull User user) {
        for (RunInvolvement involvement : all()) {
            try {
                String label = involvement.getLabel(run, user);
                if (label != null) {
                    return label;
                }
            } catch (RuntimeException | LinkageError e) {
                // A broken implementation must not break the dashboard
                LOGGER.log(Level.FINE, e, () -> "Failed to check the involvement of " + run + " with " + involvement);
            }
        }
        return null;
    }

    /**
     * The user started the build.
     */
    @Extension(ordinal = 200)
    @Restricted(NoExternalUse.class)
    public static final class StartedByUser extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return startedBy(run.getCauses(), user.getId()) ? label() : null;
        }

        static boolean startedBy(@NonNull List<Cause> causes, @NonNull String userId) {
            return causes.stream()
                    .anyMatch(cause -> cause instanceof Cause.UserIdCause userIdCause && userId.equals(userIdCause.getUserId()));
        }

        static @NonNull String label() {
            return Messages.RunInvolvement_StartedByUser();
        }
    }

    /**
     * The build includes changes by the user. Only the build's own changes count, unlike culprits, which
     * include changes from earlier failed builds.
     */
    @Extension(ordinal = 100)
    @Restricted(NoExternalUse.class)
    public static final class ChangeAuthor extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            if (run instanceof RunWithSCM<?, ?> withScm) {
                String userId = user.getId();
                for (ChangeLogSet<? extends ChangeLogSet.Entry> changeSet : withScm.getChangeSets()) {
                    for (ChangeLogSet.Entry entry : changeSet) {
                        if (userId.equals(entry.getAuthor().getId())) {
                            return Messages.RunInvolvement_ChangeAuthor();
                        }
                    }
                }
            }
            return null;
        }
    }
}
