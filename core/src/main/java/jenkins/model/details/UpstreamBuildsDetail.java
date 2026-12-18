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

    private List<Map.Entry<AbstractProject, Integer>> numbers;

    public UpstreamBuildsDetail(@NonNull AbstractBuild<?, ?> build) {
        super(build);
    }

    /**
     * The number of the upstream build of each project the current user can see, without loading the builds.
     */
    private List<Map.Entry<AbstractProject, Integer>> numbers() {
        if (numbers == null) {
            numbers = ((AbstractBuild<?, ?>) getObject()).getUpstreamBuilds().entrySet().stream()
                    .filter(e -> e.getKey().hasPermission(Item.READ))
                    .sorted(Comparator.comparing(e -> e.getKey().getFullName()))
                    .toList();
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
        numbers().forEach(e -> {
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
        int size = numbers().size();
        return size == 1 ? Messages.UpstreamBuildsDetail_One() : Messages.UpstreamBuildsDetail_Many(size);
    }
}
