package jenkins.management;

import hudson.search.SearchIndex;
import hudson.search.SearchItem;
import jenkins.search.SearchGroup;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A single setting, found on one of the Manage Jenkins pages, as a search result.
 */
@Restricted(NoExternalUse.class)
public record SettingSearchItem(String name, String url, SearchGroup group) implements SearchItem {

    @Override
    public String getSearchName() {
        return name;
    }

    @Override
    public String getSearchUrl() {
        return url;
    }

    @Override
    public String getSearchIcon() {
        return "symbol-settings";
    }

    @Override
    public SearchGroup getSearchGroup() {
        return group;
    }

    @Override
    public SearchIndex getSearchIndex() {
        return SearchIndex.EMPTY;
    }
}
