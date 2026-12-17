package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.Item;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Lists the builds of upstream projects whose artifacts this build used, as {@link AbstractBuild#getUpstreamBuilds()}.
 */
@Restricted(NoExternalUse.class)
public class UpstreamBuildsDetail extends RelatedItemsDetail {

    public UpstreamBuildsDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        Map<AbstractProject, Integer> upstream = ((AbstractBuild<?, ?>) getObject()).getUpstreamBuilds();
        List<RelatedItem> items = new ArrayList<>();
        upstream.entrySet().stream()
                .filter(e -> e.getKey().hasPermission(Item.READ))
                .sorted(Comparator.comparing(e -> e.getKey().getFullName()))
                .forEach(e -> {
                    AbstractBuild<?, ?> b = e.getKey().getBuildByNumber(e.getValue());
                    items.add(b != null ? RelatedItem.of(b) : RelatedItem.of(e.getKey()).withDescription("#" + e.getValue()));
                });
        return items;
    }

    @Override
    public @Nullable String getIconClassName() {
        return "symbol-arrow-up-circle-outline plugin-ionicons-api";
    }

    @Override
    public @Nullable String getDisplayName() {
        int size = getItems().size();
        return size == 1 ? Messages.UpstreamBuildsDetail_One() : Messages.UpstreamBuildsDetail_Many(size);
    }
}
