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

package jenkins.ai;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Functions;
import hudson.model.Action;
import hudson.model.Actionable;
import hudson.model.Descriptor;
import hudson.model.ManagementLink;
import hudson.util.FormApply;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.model.ModelObjectWithContextMenu;
import jenkins.model.TransientActionFactory;
import jenkins.model.menu.MenuActions;
import net.sf.json.JSONObject;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.DoNotUse;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.verb.POST;

/**
 * The AI page under Manage Jenkins, which shows the global configuration of every descriptor in {@link AiCategory}.
 *
 * <p>Plugins add buttons to its app bar with a {@link TransientActionFactory} of this class; see {@link AiCategory}.</p>
 *
 * @since TODO
 */
@Extension
@Restricted(Beta.class) // plugins add actions to the AI page with a TransientActionFactory of AiGlobalConfiguration
public class AiGlobalConfiguration extends ManagementLink implements ModelObjectWithContextMenu {

    static final Predicate<Descriptor> FILTER = d -> d.getCategory() instanceof AiCategory;

    private static final Logger LOGGER = Logger.getLogger(AiGlobalConfiguration.class.getName());

    @Override
    public boolean hasRequiredPermission() {
        return Jenkins.get().hasAnyPermission(Jenkins.MANAGE_AND_SYSTEM_READ);
    }

    @Override
    public String getIconFileName() {
        return "symbol-sparkles-outline";
    }

    @Override
    public String getDisplayName() {
        return Messages.AiGlobalConfiguration_DisplayName();
    }

    @Override
    public String getDescription() {
        return Messages.AiGlobalConfiguration_Description();
    }

    @Override
    public String getUrlName() {
        return "ai";
    }

    @NonNull
    @Override
    public Category getCategory() {
        return Category.CONFIGURATION;
    }

    /**
     * Actions that plugins add to the AI page with a {@link TransientActionFactory} of {@link AiGlobalConfiguration},
     * for users who can see the page.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<Action> getPluginActions() {
        List<Action> actions = new ArrayList<>();
        if (!hasRequiredPermission()) {
            return actions;
        }
        for (TransientActionFactory<?> taf : TransientActionFactory.factoriesFor(AiGlobalConfiguration.class, Action.class)) {
            actions.addAll(createFor(taf));
        }
        return actions;
    }

    /**
     * The actions of one factory, or none if it fails, so that one plugin cannot break the page for the others.
     */
    private <T> Collection<? extends Action> createFor(TransientActionFactory<T> taf) {
        try {
            Collection<? extends Action> result = taf.createFor(taf.type().cast(this));
            for (Action a : result) {
                if (!taf.actionType().isInstance(a)) {
                    LOGGER.log(Level.WARNING, "Actions from {0} for the AI page included {1} not assignable to {2}", new Object[] {taf, a, taf.actionType()});
                    return List.of();
                }
            }
            return result;
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Could not load actions from " + taf + " for the AI page", e);
            return List.of();
        }
    }

    /**
     * The actions that plugins add to the AI page, shown as buttons in its app bar.
     */
    @Restricted(NoExternalUse.class)
    public List<Action> getAppBarActions() {
        // an action without an icon is hidden, as in the app bar of other pages
        return getPluginActions().stream()
                .filter(Actionable::isAppBarAction)
                .filter(MenuActions::hasIcon)
                .sorted(Actionable.APP_BAR_ORDER)
                .toList();
    }

    /**
     * The overflow menu of the app bar.
     */
    @Override
    public ContextMenu doContextMenu(StaplerRequest2 request, StaplerResponse2 response) {
        return new ContextMenu().addAppBarActions(getAppBarActions(), request);
    }

    /**
     * The pages of actions that plugins add, at URLs relative to this page. An action checks its own permission.
     */
    @Restricted(DoNotUse.class) // stapler
    public Action getDynamic(String name) {
        Jenkins.get().checkAnyPermission(Jenkins.MANAGE_AND_SYSTEM_READ);
        for (Action action : getPluginActions()) {
            if (name.equals(action.getUrlName())) {
                return action;
            }
        }
        return null;
    }

    /**
     * @return true if at least one installed plugin contributes configuration to this page.
     */
    @Restricted(NoExternalUse.class)
    public boolean hasPlugins() {
        return !Functions.getSortedDescriptorsForGlobalConfigByDescriptor(FILTER).isEmpty();
    }

    /**
     * Descriptors on this page that the current user can write, because they hold the permission returned by
     * {@link Descriptor#getRequiredGlobalConfigPagePermission()}.
     */
    @Restricted(NoExternalUse.class)
    public Collection<Descriptor> getConfigurableDescriptors() {
        return Functions.getSortedDescriptorsForGlobalConfigByDescriptor(
                FILTER.and(d -> Jenkins.get().hasPermission(d.getRequiredGlobalConfigPagePermission())));
    }

    /**
     * Descriptors on this page that the current user can see: writable ones, plus read-only ones
     * for a user with {@link Jenkins#SYSTEM_READ}.
     */
    @Restricted(NoExternalUse.class)
    public Collection<Descriptor> getReadableDescriptors() {
        return Functions.getSortedDescriptorsForGlobalConfigByDescriptor(
                FILTER.and(d -> Jenkins.get().hasPermission(d.getRequiredGlobalConfigPagePermission())
                        || Jenkins.get().hasPermission(Jenkins.SYSTEM_READ)));
    }

    @Restricted(NoExternalUse.class)
    @POST
    public synchronized void doConfigure(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException, ServletException, Descriptor.FormException {
        Jenkins j = Jenkins.get();
        j.checkPermission(Jenkins.MANAGE);
        JSONObject json = req.getSubmittedForm();
        for (Descriptor<?> d : getConfigurableDescriptors()) {
            String name = d.getJsonSafeClassName();
            JSONObject js = json.has(name) ? json.getJSONObject(name) : new JSONObject();
            json.putAll(js);
            d.configure(req, js);
        }
        j.save();
        FormApply.success(req.getContextPath() + "/manage/" + getUrlName()).generateResponse(req, rsp, null);
    }
}
