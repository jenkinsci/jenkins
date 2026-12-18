package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractProject;
import hudson.model.Actionable;
import hudson.model.Item;
import java.util.List;

/**
 * Displays downstream projects of a project (if any)
 */
public class DownstreamProjectsDetail extends RelatedItemsDetail {

    public DownstreamProjectsDetail(Actionable object) {
        super(object);
    }

    @Override
    public @Nullable String getIconClassName() {
        if (isEmpty()) {
            return null;
        }

        return "symbol-arrow-down-circle-outline plugin-ionicons-api";
    }

    @Override
    public @Nullable String getDisplayName() {
        int projectSize = getProjects().size();

        if (projectSize == 1) {
            return "1 downstream project";
        }

        return projectSize + " downstream projects";
    }

    public List<AbstractProject> getProjects() {
        if (!(getObject() instanceof AbstractProject)) {
            return List.of();
        }

        List<AbstractProject> projects = ((AbstractProject) getObject()).getDownstreamProjects();
        return projects.stream().filter(e -> e.hasPermission(Item.READ)).toList();
    }

    /**
     * The entries show the status of the last build of each project, so they are computed only for the dialog.
     */
    @Override
    public boolean isEmpty() {
        return getProjects().isEmpty();
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        return getProjects().stream().map(RelatedItem::of).toList();
    }
}
