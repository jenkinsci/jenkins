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
import hudson.model.Item;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.model.User;
import hudson.scm.ChangeLogSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
 * <p>An implementation with an icon, from {@link #getIconClassName()}, marks the builds it matches with that icon
 * instead, at the end of the row with the label as its tooltip. Every implementation with an icon that matches
 * adds its icon, next to the label of the first implementation without one, such as a star for the builds of
 * the user's favorite jobs next to "Started by you".
 *
 * <p>An implementation can also label queued builds with {@link #getQueuedLabel(Queue.Item, User)}, and name jobs the
 * user cares about with {@link #getJobsOfInterest(User)}, so that their latest builds are listed even when other
 * builds finished since. An implementation with an icon can mark items in the dashboard's item lists, such as the
 * All tab, with {@link #getItemLabel(Item, User)}.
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
     * The implementations that have failed, which are logged as a warning the first time only, as the Recent tab
     * asks them about many builds every few seconds.
     */
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    /**
     * Decides whether a build involves a user.
     *
     * @param run a build the user can see, which may still be running
     * @param user the user viewing the dashboard
     * @return a short label explaining how the build involves the user, such as "Started by you",
     *     or {@code null} if it does not involve them
     */
    public abstract @CheckForNull String getLabel(@NonNull Run<?, ?> run, @NonNull User user);

    /**
     * Decides whether a queued build involves a user. A queued build has no {@link Run} yet, so only what the
     * queue item holds, such as its causes, can tell.
     *
     * @param item a queued build the user can see
     * @param user the user viewing the dashboard
     * @return a short label explaining how the queued build involves the user, or {@code null} if it does not
     *     involve them, as by default
     */
    public @CheckForNull String getQueuedLabel(@NonNull Queue.Item item, @NonNull User user) {
        return null;
    }

    /**
     * An icon to mark the builds this implementation matches with, rather than showing its label as text.
     * The label is the icon's tooltip.
     *
     * @return an icon, such as {@code symbol-star plugin-ionicons-api}, or {@code null} to show the label as text,
     *     as by default. Other classes after the icon, such as {@code jenkins-!-color-yellow}, apply to the icon.
     */
    public @CheckForNull String getIconClassName() {
        return null;
    }

    /**
     * Names jobs a user cares about, such as their favorites. The latest completed build of each is a candidate
     * for the recently finished builds of the Recent tab even when it is not among the most recent, and is
     * labelled by {@link #getLabel(Run, User)} like any other build, so an implementation naming jobs labels
     * their builds too.
     *
     * <p>This is called each time the Recent tab refreshes, so return names already in memory without looking
     * up the items. The Recent tab skips names of jobs outside the dashboard's folder, that don't exist or that
     * the user cannot see, and adds the builds of at most a few dozen jobs in total, so return the most important
     * first.
     *
     * @param user the user viewing the dashboard
     * @return the full names of jobs, most important first; empty by default
     */
    public @NonNull Collection<String> getJobsOfInterest(@NonNull User user) {
        return List.of();
    }

    /**
     * Labels an item listed on a dashboard tab, such as the All tab, to mark it with this implementation's icon
     * with the label as its tooltip, such as a star on the user's favorite jobs. Only implementations with an
     * icon from {@link #getIconClassName()} are asked.
     *
     * <p>This is called for each item on a page of the list, so it must be cheap, like {@link #getLabel(Run, User)}.
     *
     * @param item an item the user can see
     * @param user the user viewing the dashboard
     * @return the label to mark the item with, or {@code null} to leave it unmarked, as by default
     */
    public @CheckForNull String getItemLabel(@NonNull Item item, @NonNull User user) {
        return null;
    }

    public static @NonNull ExtensionList<RunInvolvement> all() {
        return ExtensionList.lookup(RunInvolvement.class);
    }

    /**
     * How a build involves a user.
     *
     * @param label the label of the first implementation without an icon that matches, or {@code null} if none does
     * @param markers the icons of the implementations with one that match, in extension order
     */
    @Restricted(NoExternalUse.class)
    public record Match(@CheckForNull String label, @NonNull List<Marker> markers) {
        static final Match NONE = new Match(null, List.of());

        public boolean isInvolved() {
            return label != null || !markers.isEmpty();
        }
    }

    /**
     * An icon marking a build, with the label of the implementation that matched as its tooltip.
     *
     * @param icon the icon and the plugin providing it, such as {@code symbol-star plugin-ionicons-api}
     * @param classes the other classes from {@link #getIconClassName()}, applied to the icon
     */
    @Restricted(NoExternalUse.class)
    public record Marker(@NonNull String icon, @NonNull String classes, @NonNull String label) {
        static Marker of(String iconClassName, String label) {
            List<String> icon = new ArrayList<>();
            List<String> classes = new ArrayList<>();
            for (String token : iconClassName.trim().split("\\s+")) {
                (icon.isEmpty() || token.startsWith("plugin-") ? icon : classes).add(token);
            }
            return new Marker(String.join(" ", icon), String.join(" ", classes), label);
        }
    }

    /**
     * Finds how a build involves a user, asking each implementation in turn.
     */
    @Restricted(NoExternalUse.class)
    public static @NonNull Match match(@NonNull Run<?, ?> run, @NonNull User user) {
        return match(involvement -> involvement.getLabel(run, user), () -> run.toString());
    }

    /**
     * Finds how a queued build involves a user, asking each implementation in turn.
     */
    @Restricted(NoExternalUse.class)
    public static @NonNull Match match(@NonNull Queue.Item item, @NonNull User user) {
        return match(involvement -> involvement.getQueuedLabel(item, user), () -> item.toString());
    }

    /**
     * Finds the icons marking an item for a user, asking each implementation with an icon in turn.
     */
    @Restricted(NoExternalUse.class)
    public static @NonNull List<Marker> markers(@NonNull Item item, @NonNull User user) {
        List<Marker> markers = new ArrayList<>();
        for (RunInvolvement involvement : all()) {
            try {
                String icon = involvement.getIconClassName();
                if (icon == null) {
                    continue;
                }
                String label = involvement.getItemLabel(item, user);
                if (label != null) {
                    markers.add(Marker.of(icon, label));
                }
            } catch (RuntimeException | LinkageError e) {
                failed(involvement, e, () -> "Failed to check the involvement of " + item.getFullName() + " with " + involvement);
            }
        }
        return List.copyOf(markers);
    }

    private static @NonNull Match match(Function<RunInvolvement, String> label, Supplier<String> subject) {
        String text = null;
        List<Marker> markers = new ArrayList<>();
        for (RunInvolvement involvement : all()) {
            try {
                String icon = involvement.getIconClassName();
                // Once a label is found, only implementations with an icon can add to the match
                if (icon == null && text != null) {
                    continue;
                }
                String result = label.apply(involvement);
                if (result == null) {
                    continue;
                }
                if (icon != null) {
                    markers.add(Marker.of(icon, result));
                } else {
                    text = result;
                }
            } catch (RuntimeException | LinkageError e) {
                failed(involvement, e, () -> "Failed to check the involvement of " + subject.get() + " with " + involvement);
            }
        }
        return text == null && markers.isEmpty() ? Match.NONE : new Match(text, List.copyOf(markers));
    }

    /**
     * Passes the full names of the jobs a user cares about to an action, from every implementation in turn,
     * without duplicates, until the action returns {@code false}.
     */
    @Restricted(NoExternalUse.class)
    public static void forEachJobOfInterest(@NonNull User user, @NonNull Predicate<String> action) {
        Set<String> seen = new HashSet<>();
        for (RunInvolvement involvement : all()) {
            try {
                for (String name : involvement.getJobsOfInterest(user)) {
                    if (name != null && seen.add(name) && !action.test(name)) {
                        return;
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                failed(involvement, e, () -> "Failed to list the jobs of interest to " + user + " from " + involvement);
            }
        }
    }

    private static void failed(RunInvolvement involvement, Throwable e, Supplier<String> message) {
        // A broken implementation must not break the dashboard
        Level level = FAILED.add(involvement.getClass().getName()) ? Level.WARNING : Level.FINE;
        LOGGER.log(level, e, message);
    }

    /**
     * Whether two user IDs name the same user. A cause records the name the user signed in with, which can differ
     * in case from their ID with a security realm that ignores case.
     */
    static boolean sameUser(@CheckForNull String a, @NonNull String b) {
        return a != null && User.idStrategy().equals(a, b);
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

        @Override
        public String getQueuedLabel(@NonNull Queue.Item item, @NonNull User user) {
            return startedBy(item.getCauses(), user.getId()) ? label() : null;
        }

        private static boolean startedBy(@NonNull List<Cause> causes, @NonNull String userId) {
            return causes.stream()
                    .anyMatch(cause -> cause instanceof Cause.UserIdCause userIdCause && sameUser(userIdCause.getUserId(), userId));
        }

        private static @NonNull String label() {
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
            if (!(run instanceof RunWithSCM<?, ?> withScm)) {
                return null;
            }
            String userId = user.getId();
            // The culprits of a completed build are stored with it and include the authors of its changes,
            // so they rule out most builds without reading the changes
            if (!run.isBuilding() && !withScm.shouldCalculateCulprits() && !contains(withScm.getCulpritIds(), userId)) {
                return null;
            }
            return isAuthor(withScm, userId) ? Messages.RunInvolvement_ChangeAuthor() : null;
        }

        /**
         * Whether the user wrote any of the build's changes, stopping at the first one they wrote.
         */
        private static boolean isAuthor(RunWithSCM<?, ?> run, String userId) {
            for (ChangeLogSet<? extends ChangeLogSet.Entry> changeSet : run.getChangeSets()) {
                for (ChangeLogSet.Entry entry : changeSet) {
                    if (sameUser(entry.getAuthor().getId(), userId)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static boolean contains(@CheckForNull Collection<String> ids, String userId) {
            return ids != null && ids.stream().anyMatch(id -> sameUser(id, userId));
        }
    }
}
