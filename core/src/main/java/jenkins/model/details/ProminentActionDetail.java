package jenkins.model.details;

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
     * @return a detail for each prominent action of the job that has a link and a name
     */
    public static @NonNull List<ProminentActionDetail> of(@NonNull Job<?, ?> job) {
        List<ProminentActionDetail> details = new ArrayList<>();
        for (ProminentProjectAction action : job.getActions(ProminentProjectAction.class)) {
            String displayName = action.getDisplayName();
            String urlName = action.getUrlName();
            if (displayName != null && urlName != null) {
                details.add(new ProminentActionDetail(job, iconOf(action), displayName, urlName));
            }
        }
        return details;
    }

    private static String iconOf(ProminentProjectAction action) {
        if (action instanceof IconSpec spec && spec.getIconClassName() != null) {
            return spec.getIconClassName();
        }
        String iconFileName = action.getIconFileName();
        return iconFileName != null ? iconFileName : "symbol-document-text";
    }
}
