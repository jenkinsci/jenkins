package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.Item;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Lists the builds of downstream projects that used artifacts of this build, as {@link AbstractBuild#getDownstreamBuilds()}.
 */
@Restricted(NoExternalUse.class)
public class DownstreamBuildsDetail extends RelatedItemsDetail {

    public DownstreamBuildsDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        AbstractBuild<?, ?> build = (AbstractBuild<?, ?>) getObject();
        List<RelatedItem> items = new ArrayList<>();
        build.getDownstreamBuilds().keySet().stream()
                .filter(p -> p.hasPermission(Item.READ))
                .sorted(Comparator.comparing(AbstractProject::getFullName))
                .forEach(p -> {
                    for (AbstractBuild<?, ?> b : build.getDownstreamBuilds((AbstractProject<?, ?>) p)) {
                        items.add(RelatedItem.of(b));
                    }
                });
        return items;
    }

    @Override
    public @Nullable String getIconClassName() {
        return "symbol-arrow-down-circle-outline plugin-ionicons-api";
    }

    @Override
    public @Nullable String getDisplayName() {
        int size = getItems().size();
        return size == 1 ? Messages.DownstreamBuildsDetail_One() : Messages.DownstreamBuildsDetail_Many(size);
    }
}
