package jenkins.agents;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.slaves.Cloud;
import java.util.Collection;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.NewAgentPageUserExperimentalFlag;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

/**
 * The tab of a cloud's own page, the first of its tabs on the experimental agent page.
 */
@Restricted(Beta.class)
public class CloudOverviewTab extends Tab {

    public CloudOverviewTab(Cloud cloud) {
        super(cloud);
    }

    @Override
    public String getDisplayName() {
        return Messages.CloudOverviewTab_DisplayName();
    }

    @Override
    public String getIconFileName() {
        return "symbol-overview";
    }

    @Override
    public String getUrlName() {
        return null;
    }

    @Extension(ordinal = Integer.MAX_VALUE)
    @Restricted(Beta.class)
    public static final class Factory extends TransientActionFactory<Cloud> {

        @Override
        public Class<Cloud> type() {
            return Cloud.class;
        }

        @NonNull
        @Override
        public Collection<? extends Tab> createFor(@NonNull Cloud cloud) {
            // This condition can be removed when the flag has been removed
            if (!new NewAgentPageUserExperimentalFlag().getFlagValue()) {
                return Set.of();
            }
            if (!Jenkins.get().hasPermission(Jenkins.SYSTEM_READ)) {
                return Set.of();
            }
            return Set.of(new CloudOverviewTab(cloud));
        }
    }
}
