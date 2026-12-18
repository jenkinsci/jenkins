/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.Fingerprint;
import hudson.model.Item;
import java.util.ArrayList;
import java.util.Collections;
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

    private List<Map.Entry<AbstractProject<?, ?>, List<Integer>>> numbers;

    public DownstreamBuildsDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    /**
     * The numbers of the downstream builds of each project the current user can see, newest first:
     * the numbers in the fingerprints of builds that still exist, found without loading any build.
     */
    private List<Map.Entry<AbstractProject<?, ?>, List<Integer>>> numbers() {
        if (numbers == null) {
            AbstractBuild<?, ?> build = (AbstractBuild<?, ?>) getObject();
            List<Map.Entry<AbstractProject<?, ?>, List<Integer>>> list = new ArrayList<>();
            for (Map.Entry<AbstractProject, Fingerprint.RangeSet> e : build.getDownstreamBuilds().entrySet()) {
                AbstractProject<?, ?> project = e.getKey();
                if (e.getValue().isEmpty() || !project.hasPermission(Item.READ)) {
                    continue;
                }
                List<Integer> existing = new ArrayList<>();
                List<Fingerprint.Range> ranges = new ArrayList<>(e.getValue().getRanges());
                Collections.reverse(ranges);
                for (Fingerprint.Range range : ranges) {
                    existing.addAll(project._getRuns().existingNumbers(range.getStart(), range.getEnd()));
                }
                if (!existing.isEmpty()) {
                    list.add(Map.entry(project, existing));
                }
            }
            list.sort(Comparator.comparing(e -> e.getKey().getFullName()));
            numbers = list;
        }
        return numbers;
    }

    @Override
    public boolean isEmpty() {
        return numbers().isEmpty();
    }

    @Override
    protected @NonNull List<RelatedItem> computeItems() {
        List<RelatedItem> items = new ArrayList<>();
        for (Map.Entry<AbstractProject<?, ?>, List<Integer>> e : numbers()) {
            AbstractProject<?, ?> project = e.getKey();
            List<Integer> existing = e.getValue();
            for (int number : existing.subList(0, Math.min(BUILDS_PER_PROJECT, existing.size()))) {
                AbstractBuild<?, ?> b = project.getBuildByNumber(number);
                if (b != null) {
                    items.add(RelatedItem.of(b));
                }
            }
            if (existing.size() > BUILDS_PER_PROJECT) {
                items.add(new RelatedItem(
                        Messages.DownstreamBuildsDetail_Others(existing.size() - BUILDS_PER_PROJECT, project.getFullDisplayName()),
                        project.getUrl(),
                        null));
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
        int size = numbers().stream().mapToInt(e -> e.getValue().size()).sum();
        return size == 1 ? Messages.DownstreamBuildsDetail_One() : Messages.DownstreamBuildsDetail_Many(size);
    }
}
