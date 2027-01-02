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

package jenkins.model.job;

import hudson.Extension;
import hudson.model.AbstractItem;
import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Job;
import java.io.IOException;
import java.util.Collection;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.NewDashboardPageUserExperimentalFlag;
import jenkins.model.menu.Group;
import org.apache.commons.jelly.JellyException;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.stapler.MetaClass;
import org.kohsuke.stapler.WebApp;
import org.kohsuke.stapler.jelly.JellyClassTearOff;
import org.kohsuke.stapler.jelly.groovy.GroovyClassTearOff;

/**
 * App bar action that links to the configuration page of a {@link Job}, or of another item, such as a folder, whose
 * page is the experimental dashboard rather than a side panel with its own configuration link.
 *
 * <p>The display name is adjusted depending on whether the user has {@link Item#CONFIGURE}
 * or only {@link Item#EXTENDED_READ}.
 *
 * @since 2.560
 */
@Restricted(Beta.class)
public final class ConfigureJobAction implements Action {

    private static final Logger LOGGER = Logger.getLogger(ConfigureJobAction.class.getName());

    private final AbstractItem target;

    ConfigureJobAction(AbstractItem target) {
        this.target = target;
    }

    @Override
    public String getDisplayName() {
        return target.hasPermission(Item.CONFIGURE)
                ? Messages.ConfigureJobAction_Title()
                : Messages.ConfigureJobAction_ViewConfiguration();
    }

    @Override
    public String getIconFileName() {
        return "symbol-settings";
    }

    @Override
    public Group getGroup() {
        return Group.IN_APP_BAR;
    }

    @Override
    public String getUrlName() {
        return "configure";
    }

    @Extension(ordinal = 90)
    @Restricted(Beta.class)
    public static final class Factory extends TransientActionFactory<AbstractItem> {

        /**
         * Whether items of a class have a {@code configure} view, looked up once per class rather than for every
         * item, as this runs for each row of the dashboard's lists. Jobs always have one.
         */
        private static final ClassValue<Boolean> HAS_CONFIGURE_PAGE = new ClassValue<>() {
            @Override
            protected Boolean computeValue(Class<?> type) {
                MetaClass meta = WebApp.get(Jenkins.get().getServletContext()).getMetaClass(type);
                try {
                    return meta.loadTearOff(JellyClassTearOff.class).findScript("configure") != null
                            || meta.loadTearOff(GroovyClassTearOff.class).findScript("configure") != null;
                } catch (JellyException | IOException e) {
                    LOGGER.log(Level.WARNING, "Failed to look up the configuration page of " + type.getName(), e);
                    return false;
                }
            }
        };

        @Override
        public Class<AbstractItem> type() {
            return AbstractItem.class;
        }

        @Override
        public Collection<? extends Action> createFor(AbstractItem target) {
            // Other items show their configuration link in a side panel of their own without the new dashboard.
            // This condition can be removed when the flag has been removed.
            if (!(target instanceof Job) && !new NewDashboardPageUserExperimentalFlag().getFlagValue()) {
                return Set.of();
            }

            if (!target.hasPermission(Item.CONFIGURE) && !target.hasPermission(Item.EXTENDED_READ)) {
                return Set.of();
            }

            if (!(target instanceof Job) && !HAS_CONFIGURE_PAGE.get(target.getClass())) {
                return Set.of();
            }

            return Set.of(new ConfigureJobAction(target));
        }
    }
}
