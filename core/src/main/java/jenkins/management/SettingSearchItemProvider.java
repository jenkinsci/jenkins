package jenkins.management;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import java.util.Collection;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.search.SearchGroup;
import jenkins.search.SearchItemProvider;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Makes individual settings of the system configuration page searchable,
 * so that e.g. "proxy" leads to the proxy section instead of only matching the names of Manage Jenkins links.
 * The anchors refer to the ids of the corresponding {@code f:section}s.
 */
@Extension
@Restricted(NoExternalUse.class)
public class SettingSearchItemProvider implements SearchItemProvider {

    @NonNull
    @Override
    public Collection<? extends SettingSearchItem> getSearchItems() {
        return getSettings("manage/");
    }

    /**
     * Settings of the system configuration page the current user may see.
     *
     * @param urlPrefix what to put in front of the page's URL, i.e. {@code manage/} unless searching from within Manage Jenkins
     */
    public static List<SettingSearchItem> getSettings(String urlPrefix) {
        if (!Jenkins.get().hasAnyPermission(Jenkins.MANAGE_AND_SYSTEM_READ)) {
            return List.of();
        }
        SearchGroup group = SearchGroup.get(SearchGroup.SettingSearchGroup.class);
        String page = urlPrefix + "configure#";
        return List.of(
                new SettingSearchItem(Messages.SettingSearchItemProvider_Proxy(), page + "proxy", group),
                new SettingSearchItem(Messages.SettingSearchItemProvider_UsageStatistics(), page + "usage-statistics", group),
                new SettingSearchItem(Messages.SettingSearchItemProvider_JenkinsUrl(), page + "jenkins-location", group),
                new SettingSearchItem(Messages.SettingSearchItemProvider_SystemMessage(), page + "general", group),
                new SettingSearchItem(Messages.SettingSearchItemProvider_HomeDirectory(), page + "general", group));
    }
}
