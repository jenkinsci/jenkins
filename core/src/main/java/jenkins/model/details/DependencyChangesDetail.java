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
                        .withIconDescription(dep.to != null ? dep.to.getIconColor().getDescription() : null)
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
