package jenkins.agents;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Action;
import hudson.slaves.Cloud;
import java.util.Collection;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.NewAgentPageUserExperimentalFlag;
import jenkins.model.menu.Group;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

/**
 * The button in the app bar of a cloud's page, on the experimental agent page, that configures the cloud.
 */
@Restricted(Beta.class)
public class ConfigureCloudAction implements Action {

    @Override
    public String getIconFileName() {
        return "symbol-settings";
    }

    @Override
    public String getDisplayName() {
        if (Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
            return Messages.ConfigureCloudAction_Configure();
        }
        return Messages.ConfigureCloudAction_ViewConfiguration();
    }

    @Override
    public Group getGroup() {
        return Group.IN_APP_BAR;
    }

    @Override
    public String getUrlName() {
        return "configure";
    }

    @Extension
    @Restricted(Beta.class)
    public static final class Factory extends TransientActionFactory<Cloud> {

        @Override
        public Class<Cloud> type() {
            return Cloud.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull Cloud cloud) {
            // This condition can be removed when the flag has been removed
            if (!new NewAgentPageUserExperimentalFlag().getFlagValue()) {
                return Set.of();
            }
            if (!Jenkins.get().hasPermission(Jenkins.SYSTEM_READ)) {
                return Set.of();
            }
            return Set.of(new ConfigureCloudAction());
        }
    }
}
