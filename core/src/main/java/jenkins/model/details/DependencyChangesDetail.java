package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractBuild;
import hudson.model.Item;
import java.util.Comparator;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Lists the upstream projects whose builds this build used changed since the previous build,
 * as {@link AbstractBuild#getDependencyChanges(AbstractBuild)}.
 * Each links to the changes between the two builds.
 */
@Restricted(NoExternalUse.class)
public class DependencyChangesDetail extends RelatedItemsDetail {

    public DependencyChangesDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        AbstractBuild<?, ?> build = (AbstractBuild<?, ?>) getObject();
        return build.getDependencyChanges(build.getPreviousBuild()).values().stream()
                .filter(dep -> dep.project.hasPermission(Item.READ))
                .sorted(Comparator.comparing(dep -> dep.project.getFullName()))
                .map(dep -> new RelatedItem(
                                dep.project.getFullDisplayName(),
                                dep.project.getUrl() + "changes?from=" + dep.fromId + "&to=" + dep.toId,
                                dep.to != null ? "symbol-status-" + dep.to.getIconColor().getIconName() : null)
                        .withDescription(Messages.DependencyChangesDetail_Range(String.valueOf(dep.fromId), String.valueOf(dep.toId))))
                .toList();
    }

    @Override
    public @Nullable String getIconClassName() {
        return "symbol-fingerprint";
    }

    @Override
    public @Nullable String getDisplayName() {
        int size = getItems().size();
        return size == 1 ? Messages.DependencyChangesDetail_One() : Messages.DependencyChangesDetail_Many(size);
    }
}
