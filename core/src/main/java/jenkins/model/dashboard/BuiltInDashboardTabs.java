/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import java.util.Collection;
import java.util.Map;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Contributes the built-in {@link Dashboard} tabs, {@link RecentTab}, {@link AllTab} and on the root dashboard a
 * {@link ViewTab} for each view the current user pinned, in the {@linkplain DashboardUserProperty#getTabOrder() order}
 * they chose, which other dashboards follow for Recent and All. The highest ordinal puts them before tabs from
 * plugins, so that the dashboard opens on one of them.
 */
@Extension(ordinal = Integer.MAX_VALUE)
@Restricted(NoExternalUse.class)
public final class BuiltInDashboardTabs extends TransientActionFactory<Dashboard> {
    @Override
    public Class<Dashboard> type() {
        return Dashboard.class;
    }

    @NonNull
    @Override
    public Collection<? extends Tab> createFor(@NonNull Dashboard target) {
        Map<String, ViewTab.Choice> views = target.getViewChoices();
        // Views are only pinned to the root dashboard, so others have none
        return DashboardUserProperty.inTabOrder(DashboardUserProperty.forCurrentUser(), key -> switch (key) {
            case DashboardUserProperty.RECENT_KEY -> new RecentTab(target);
            case DashboardUserProperty.ALL_KEY -> new AllTab(target);
            default -> {
                ViewTab.Choice view = views.get(key);
                yield view == null ? null : ViewTab.of(target, view.view());
            }
        });
    }
}
