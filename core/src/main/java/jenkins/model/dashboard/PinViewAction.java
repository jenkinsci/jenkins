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

import hudson.Extension;
import hudson.model.Action;
import hudson.model.AllView;
import hudson.model.Item;
import hudson.model.TransientViewActionFactory;
import hudson.model.User;
import hudson.model.View;
import java.io.IOException;
import java.util.List;
import jenkins.model.menu.Group;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * Pins a view of a folder to the root {@link Dashboard} of the current user, or unpins it. The dashboard's own list of
 * views to pin leaves out views of folders, as there can be too many, until they are pinned.
 */
@Restricted(NoExternalUse.class)
public final class PinViewAction implements Action {

    private final View view;
    private final boolean pinned;

    private PinViewAction(View view, boolean pinned) {
        this.view = view;
        this.pinned = pinned;
    }

    @Override
    public String getDisplayName() {
        return pinned ? Messages.PinViewAction_Unpin() : Messages.PinViewAction_Pin();
    }

    @Override
    public String getIconFileName() {
        return pinned ? "symbol-close" : "symbol-add";
    }

    @Override
    public Group getGroup() {
        return Group.IN_MENU;
    }

    /**
     * Differs between pinning and unpinning, so that a page that is out of date cannot do the opposite.
     */
    @Override
    public String getUrlName() {
        return pinned ? "unpinFromDashboard" : "pinToDashboard";
    }

    @Override
    public Event getEvent() {
        // With the slash of doIndex, as the redirect to it would not be a POST
        return LinkEvent.of(getUrlName() + '/', LinkEvent.LinkEventType.POST);
    }

    @RequirePOST
    public HttpResponse doIndex() throws IOException {
        DashboardUserProperty.pin(view, !pinned);
        return HttpResponses.ok();
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static final class Factory extends TransientViewActionFactory {

        @Override
        public List<Action> createFor(View target) {
            // Seeing the view takes seeing its folder, as for the dashboard's tabs
            if (!Dashboard.isEnabled() || !(target.getOwner() instanceof Item folder) || target instanceof AllView
                    || User.current() == null || !folder.hasPermission(Item.READ) || !target.hasPermission(View.READ)) {
                return List.of();
            }
            return List.of(new PinViewAction(target, ViewTab.isPinnedForCurrentUser(target)));
        }
    }
}
