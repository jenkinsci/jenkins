package hudson.search;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Action;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.List;
import jenkins.model.ModelObjectWithContextMenu;
import jenkins.model.ModelObjectWithContextMenu.ContextMenu;
import jenkins.model.ModelObjectWithContextMenu.MenuItem;
import jenkins.model.menu.MenuActions;
import jenkins.model.menu.action.BaseUrlAction;
import jenkins.model.menu.event.DropdownEvent;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import jenkins.model.menu.event.SplitButtonEvent;
import jenkins.search.SearchGroup;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.export.Flavor;
import org.kohsuke.stapler.export.ModelBuilder;

record ActionSearchItem(Action action, String name, @CheckForNull String link) implements SearchItem {

    private static final int MAX_ACTIONS = 5;
    private static final ModelBuilder MODEL_BUILDER = new ModelBuilder();

    @NonNull
    static List<ActionSearchItem> of(SearchableModelObject scope, String token) {
        if (!(scope instanceof ModelObjectWithContextMenu modelObject)) {
            return List.of();
        }

        List<Action> actions = ContextMenu.getAppBarActions(modelObject);
        if (actions == null) {
            return List.of();
        }

        SearchMatcher matcher = SearchMatcher.of(token);
        return actions.stream()
                .filter(action -> !(getPrimaryEvent(action) instanceof DropdownEvent) && MenuActions.isShownInMenu(action))
                .filter(action -> matcher.matches(action.getDisplayName()))
                .limit(MAX_ACTIONS)
                .map(action -> new ActionSearchItem(action, Util.fixNull(action.getDisplayName()).trim(), getLink(action)))
                .toList();
    }

    @CheckForNull
    String getMenuItemJson() {
        List<MenuItem> items = new ContextMenu().add(action).items;
        if (items.isEmpty()) {
            return null;
        }

        MenuItem menuItem = items.getFirst();
        StringWriter writer = new StringWriter();
        try {
            MODEL_BUILDER.get(MenuItem.class).writeTo(menuItem, Flavor.JSON.createDataWriter(menuItem, writer));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return writer.toString();
    }

    boolean isAbsoluteLink() {
        return link != null && (link.startsWith("http://") || link.startsWith("https://"));
    }

    @Override
    public String getSearchName() {
        return name;
    }

    @Override
    public String getSearchUrl() {
        return link == null ? "" : link;
    }

    @Override
    public String getSearchIcon() {
        return MenuActions.getIcon(action);
    }

    @Override
    public SearchGroup getSearchGroup() {
        return SearchGroup.get(SearchGroup.ActionSearchGroup.class);
    }

    @Override
    public SearchIndex getSearchIndex() {
        return SearchIndex.EMPTY;
    }

    private static Event getPrimaryEvent(Action action) {
        Event event = action.getEvent();
        if (event instanceof SplitButtonEvent splitButtonEvent) {
            return splitButtonEvent.getEvent();
        }
        return event;
    }

    @CheckForNull
    private static String getLink(Action action) {
        if (!(getPrimaryEvent(action) instanceof LinkEvent linkEvent) || linkEvent.getType() != LinkEvent.LinkEventType.GET) {
            return null;
        }

        String url = Util.fixEmptyAndTrim(linkEvent.getUrl());
        if (url == null || url.startsWith("http://") || url.startsWith("https://") || !(action instanceof BaseUrlAction baseUrlAction)) {
            return url;
        }

        StaplerRequest2 req = Stapler.getCurrentRequest2();
        String contextPath = req == null ? "" : req.getContextPath();
        String absolute = url.startsWith("/") ? url : Util.ensureEndsWith(baseUrlAction.getBaseUrl(), "/") + url;
        return absolute.startsWith(contextPath + "/") ? absolute.substring(contextPath.length()) : absolute;
    }
}
