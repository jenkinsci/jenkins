/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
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

package hudson.search;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Action;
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

record ActionSearchItem(Action action, String name, @CheckForNull String link) implements SearchItem {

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
                .filter(action -> matcher.matches(action.getDisplayName()))
                .filter(MenuActions::isShownInMenu)
                .filter(ActionSearchItem::isRunnable)
                .map(action -> new ActionSearchItem(action, Util.fixNull(action.getDisplayName()).trim(), getLink(action)))
                .toList();
    }

    /**
     * The menu item the command palette runs the action with. Its icon is left out, since the search result
     * already carries it.
     */
    @CheckForNull
    MenuItem getMenuItem() {
        List<MenuItem> items = new ContextMenu().add(action).items;
        return items.isEmpty() ? null : items.getFirst().withIcon(null).withIconXml(null);
    }

    boolean isRelativeLink() {
        return link != null && !isAbsolute(link);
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

    private static boolean isAbsolute(String url) {
        return url.startsWith("http://") || url.startsWith("https://");
    }

    private static boolean isRunnable(Action action) {
        Event event = getPrimaryEvent(action);
        if (event instanceof LinkEvent linkEvent) {
            return linkEvent.getUrl() != null;
        }
        return !(event instanceof DropdownEvent);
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
        if (url == null || isAbsolute(url) || !(action instanceof BaseUrlAction baseUrlAction)) {
            return url;
        }

        StaplerRequest2 req = Stapler.getCurrentRequest2();
        String contextPath = req == null ? "" : req.getContextPath();
        String absolute = url.startsWith("/") ? url : Util.ensureEndsWith(baseUrlAction.getBaseUrl(), "/") + url;
        return absolute.startsWith(contextPath + "/") ? absolute.substring(contextPath.length()) : absolute;
    }
}
