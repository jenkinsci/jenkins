package jenkins.model.label;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Action;
import hudson.model.labels.LabelAtom;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.menu.Group;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;

import java.util.Collection;
import java.util.Set;

@Restricted(Beta.class)
public class ConfigureLabelAction implements Action {
    private final LabelAtom label;

    ConfigureLabelAction(LabelAtom label) {
        this.label = label;
    }

    @Override
    public String getIconFileName() {
        return "symbol-settings";
    }

    @Override
    public String getDisplayName() {
        if (Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
            return Messages.ConfigureLabelAction_Title();
        }
        return Messages.ConfigureLabelAction_ViewConfiguration();
    }

    @Override
    public Group getGroup() {
        return Group.FIRST_IN_APP_BAR;
    }

    @Override
    public String getUrlName() {
        return "configure";
    }

    @Extension
    @Restricted(Beta.class)
    public static final class Factory extends TransientActionFactory<LabelAtom> {

        @Override
        public Class<LabelAtom> type() {
            return LabelAtom.class;
        }

        @Override
        @NonNull
        public Collection<? extends Action> createFor(@NonNull LabelAtom target) {
            if (Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return Set.of(new ConfigureLabelAction(target));
            }
            return Set.of();
        }
    }
}
