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
import hudson.model.AllView;
import hudson.model.Descriptor;
import hudson.model.DescriptorVisibilityFilter;
import hudson.model.Item;
import hudson.model.View;
import hudson.model.ViewProperty;
import hudson.model.ViewPropertyDescriptor;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.security.ExtendedReadRedaction;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.StaplerRequest2;
import org.springframework.security.core.Authentication;

/**
 * Pins a view of Jenkins, or of a folder, to the root {@link Dashboard} of everyone in a {@link ViewAudience} who can
 * see it, until they unpin it.
 */
@Restricted(NoExternalUse.class)
public final class PinnedByDefaultViewProperty extends ViewProperty {

    private final ViewAudience audience;

    @DataBoundConstructor
    public PinnedByDefaultViewProperty(ViewAudience audience) {
        this.audience = audience;
    }

    /**
     * Who the view is pinned for, or {@code null} if that came from a plugin that is not installed.
     */
    public @CheckForNull ViewAudience getAudience() {
        return audience;
    }

    /**
     * Whether a view is pinned by default for a user.
     */
    static boolean isPinnedFor(@NonNull View view, @NonNull Authentication authentication) {
        PinnedByDefaultViewProperty property = view.getProperties().get(PinnedByDefaultViewProperty.class);
        return property != null && property.audience != null && property.audience.includes(authentication);
    }

    /**
     * Whether a view can be pinned by default: views of Jenkins and of folders, or of other items with views, which
     * anyone who can see them can pin, not those of users, nor "All" views.
     */
    static boolean isApplicable(@NonNull View view) {
        return (view.getOwner() == Jenkins.get() || view.getOwner() instanceof Item) && !(view instanceof AllView);
    }

    /**
     * Keeps the property when someone who does not see the dashboard configures the view, as their form leaves it out,
     * and when who it is pinned for came from a plugin that is not installed, as the form cannot show that choice.
     */
    @Override
    public ViewProperty reconfigure(StaplerRequest2 req, JSONObject form) throws Descriptor.FormException {
        if (form == null && !Dashboard.isEnabled() || form != null && audience == null && form.optBoolean(KEEP_AUDIENCE)) {
            return this;
        }
        return super.reconfigure(req, form);
    }

    /**
     * The form field that keeps who the view is pinned for when that came from a plugin that is not installed, as in
     * {@code config.jelly}.
     */
    private static final String KEEP_AUDIENCE = "keepAudience";

    @Extension
    @Symbol("pinnedByDefault")
    public static final class DescriptorImpl extends ViewPropertyDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.PinnedByDefaultViewProperty_DisplayName();
        }

        @Override
        public boolean isEnabledFor(View view) {
            return isApplicable(view);
        }
    }

    /**
     * Leaves out who a view is pinned for from its {@code config.xml} for those who cannot configure it, as it can name
     * users, groups and roles.
     */
    @Extension
    public static final class AudienceRedaction implements ExtendedReadRedaction {

        private static final Pattern PROPERTY = Pattern.compile(
                "(<" + Pattern.quote(PinnedByDefaultViewProperty.class.getName()) + "\\b[^>]*>).*?(</"
                        + Pattern.quote(PinnedByDefaultViewProperty.class.getName()) + ">)",
                Pattern.DOTALL);

        @Override
        public String apply(String configDotXml) {
            return PROPERTY.matcher(configDotXml).replaceAll("$1$2");
        }
    }

    /**
     * Shows the property to users who see the dashboard.
     */
    @Extension
    public static final class VisibilityFilter extends DescriptorVisibilityFilter {

        @Override
        public boolean filter(@CheckForNull Object context, @NonNull Descriptor descriptor) {
            return !(descriptor instanceof DescriptorImpl) || Dashboard.isEnabled();
        }
    }
}
