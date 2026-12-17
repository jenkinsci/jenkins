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
