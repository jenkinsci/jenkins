/*
 * The MIT License
 *
 * Copyright (c) 2026, Jan Faracik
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

package jenkins.model.menu.action;

import hudson.Extension;
import hudson.model.AbstractItem;
import hudson.model.Action;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TransientViewActionFactory;
import hudson.model.View;
import hudson.slaves.Cloud;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.NewBuildPageUserExperimentalFlag;
import jenkins.model.experimentalflags.NewDashboardPageUserExperimentalFlag;
import jenkins.model.experimentalflags.NewJobPageUserExperimentalFlag;
import jenkins.model.menu.Group;
import jenkins.model.menu.Semantic;
import jenkins.model.menu.event.ConfirmationEvent;
import jenkins.model.menu.event.Event;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

/**
 * A reusable app bar action that deletes an item after user confirmation.
 *
 * @since 2.560
 */
@Restricted(Beta.class)
public final class DeleteAction implements Action {

    private final Supplier<String> pronoun;

    private final Supplier<String> displayName;

    /**
     * Create a delete action.
     *
     * @param pronoun   the pronoun of the item being deleted, used in the button label
     *                  (e.g. {@code "Job"} → <i>Delete Job</i>).
     * @param displayName the display name of the item being deleted, used in the
     *                    confirmation dialog title.
     */
    public DeleteAction(String pronoun, String displayName) {
        this(() -> pronoun, () -> displayName);
    }

    /**
     * Looks up the pronoun and display name only when the action is shown, as some items, such as multibranch
     * projects, look up their actions to work out their display name.
     */
    private DeleteAction(Supplier<String> pronoun, Supplier<String> displayName) {
        this.pronoun = pronoun;
        this.displayName = displayName;
    }

    @Override
    public String getDisplayName() {
        return Messages.DeleteAction_Delete(pronoun.get());
    }

    @Override
    public String getIconFileName() {
        return "symbol-trash";
    }

    @Override
    public Group getGroup() {
        return Group.LAST_IN_MENU;
    }

    @Override
    public String getUrlName() {
        return null;
    }

    @Override
    public Event getEvent() {
        return ConfirmationEvent.of(Messages.DeleteAction_DeleteDialog_Title(displayName.get()), "doDelete");
    }

    @Override
    public Semantic getSemantic() {
        return Semantic.DESTRUCTIVE;
    }

    /**
     * Factory that contributes a {@link DeleteAction} to every item the current user has {@link Item#DELETE}
     * permission on: to a {@link Job} when the new job page experimental flag is enabled, and to any other item,
     * such as a folder, when the new dashboard page experimental flag is enabled, as such items then show the
     * dashboard rather than a side panel with their own delete link.
     */
    @Extension(ordinal = 80)
    @Restricted(Beta.class)
    public static final class ItemFactory extends TransientActionFactory<AbstractItem> {

        @Override
        public Class<AbstractItem> type() {
            return AbstractItem.class;
        }

        @Override
        public Collection<? extends Action> createFor(AbstractItem target) {
            // This condition can be removed when the flags have been removed
            boolean enabled = target instanceof Job
                    ? new NewJobPageUserExperimentalFlag().getFlagValue()
                    : new NewDashboardPageUserExperimentalFlag().getFlagValue();
            if (!enabled || !target.hasPermission(Item.DELETE)) {
                return Set.of();
            }

            // Looked up only when shown: multibranch projects look up their actions to work out their display name
            return Set.of(new DeleteAction(target::getPronoun, target::getDisplayName));
        }
    }

    /**
     * Factory that contributes a {@link DeleteAction} to every {@link Run} the current
     * user has {@link Run#DELETE} permission on when the new run page experimental flag
     * is enabled.
     */
    @Extension(ordinal = 80)
    @Restricted(Beta.class)
    public static final class RunFactory extends TransientActionFactory<Run> {

        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @Override
        public Collection<? extends Action> createFor(Run target) {
            Boolean newBuildPageEnabled = new NewBuildPageUserExperimentalFlag().getFlagValue();

            // This condition can be removed when the flag has been removed
            if (!newBuildPageEnabled) {
                return Set.of();
            }

            if (!target.hasPermission(Run.DELETE) || target.isKeepLog()) {
                return Set.of();
            }

            return Set.of(new DeleteAction("Build", target.getDisplayName()));
        }
    }

    /**
     * Factory that contributes a {@link DeleteAction} to every {@link View} that its owner allows
     * deleting and the current user has {@link View#DELETE} permission on when the new dashboard
     * page experimental flag is enabled.
     */
    @Extension
    @Restricted(Beta.class)
    public static final class ViewFactory extends TransientViewActionFactory {

        @Override
        public List<Action> createFor(View target) {
            // This condition can be removed when the flag has been removed
            if (!new NewDashboardPageUserExperimentalFlag().getFlagValue()) {
                return List.of();
            }

            if (!target.getOwner().canDelete(target) || !target.hasPermission(View.DELETE)) {
                return List.of();
            }

            return List.of(new DeleteAction(Messages.DeleteAction_View(), target.getDisplayName()));
        }
    }

    /**
     * Factory that contributes a {@link DeleteAction} to every {@link Computer} the current
     * user has {@link Computer#DELETE} permission.
     */
    @Extension(ordinal = 80)
    @Restricted(Beta.class)
    public static final class AgentFactory extends TransientActionFactory<Computer> {

        @Override
        public Class<Computer> type() {
            return Computer.class;
        }

        @Override
        public Collection<? extends Action> createFor(Computer target) {
            if (!target.hasPermission(Computer.DELETE)) {
                return Set.of();
            }

            return Set.of(new DeleteAction("Agent", target.getDisplayName()));
        }
    }

    @Extension(ordinal = 80)
    @Restricted(Beta.class)
    public static final class CloudFactory extends TransientActionFactory<Cloud> {

        @Override
        public Class<Cloud> type() {
            return Cloud.class;
        }

        @Override
        public Collection<? extends Action> createFor(Cloud target) {
            if (target.hasOwnSidePanel() || !Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return Set.of();
            }

            return Set.of(new DeleteAction("Cloud", target.getDisplayName()));
        }
    }
}
