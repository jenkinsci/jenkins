package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.Fingerprint;
import hudson.model.Item;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Lists the builds of downstream projects that used artifacts of this build, as {@link AbstractBuild#getDownstreamBuilds()}.
 */
@Restricted(NoExternalUse.class)
public class DownstreamBuildsDetail extends RelatedItemsDetail {

    /**
     * The most builds of one downstream project to list; the dialog links to the project for the others.
     */
    static final int BUILDS_PER_PROJECT = 20;

    private List<Map.Entry<AbstractProject<?, ?>, Fingerprint.RangeSet>> ranges;

    public DownstreamBuildsDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    /**
     * The numbers of the downstream builds of each project the current user can see, from the fingerprints,
     * without loading any build.
     */
    private List<Map.Entry<AbstractProject<?, ?>, Fingerprint.RangeSet>> ranges() {
        if (ranges == null) {
            AbstractBuild<?, ?> build = (AbstractBuild<?, ?>) getObject();
            List<Map.Entry<AbstractProject<?, ?>, Fingerprint.RangeSet>> list = new ArrayList<>();
            for (Map.Entry<AbstractProject, Fingerprint.RangeSet> e : build.getDownstreamBuilds().entrySet()) {
                if (!e.getValue().isEmpty() && e.getKey().hasPermission(Item.READ)) {
                    list.add(Map.entry((AbstractProject<?, ?>) e.getKey(), e.getValue()));
                }
            }
            list.sort(Comparator.comparing(e -> e.getKey().getFullName()));
            ranges = list;
        }
        return ranges;
    }

    /**
     * @return how many downstream builds there are, counted from their numbers, like the classic build page,
     *     so deleted builds are included
     */
    private int count() {
        return ranges().stream().mapToInt(e -> size(e.getValue())).sum();
    }

    private static int size(Fingerprint.RangeSet numbers) {
        return numbers.getRanges().stream().mapToInt(r -> r.getEnd() - r.getStart()).sum();
    }

    @Override
    public boolean isEmpty() {
        return ranges().isEmpty();
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        List<RelatedItem> items = new ArrayList<>();
        for (Map.Entry<AbstractProject<?, ?>, Fingerprint.RangeSet> e : ranges()) {
            AbstractProject<?, ?> project = e.getKey();
            int listed = 0;
            int seen = 0;
            for (int number : e.getValue().listNumbersReverse()) {
                if (listed == BUILDS_PER_PROJECT) {
                    break;
                }
                seen++;
                AbstractBuild<?, ?> b = project.getBuildByNumber(number);
                if (b != null) {
                    items.add(RelatedItem.of(b));
                    listed++;
                }
            }
            int others = size(e.getValue()) - seen;
            if (others > 0) {
                items.add(new RelatedItem(
                        Messages.DownstreamBuildsDetail_Others(others, project.getFullDisplayName()), project.getUrl(), null));
            }
        }
        return items;
    }

    @Override
    public @Nullable String getIconClassName() {
        return "symbol-arrow-down-circle-outline plugin-ionicons-api";
    }

    @Override
    public @Nullable String getDisplayName() {
        int size = count();
        return size == 1 ? Messages.DownstreamBuildsDetail_One() : Messages.DownstreamBuildsDetail_Many(size);
    }
}
