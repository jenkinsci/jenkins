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

package lib.layout;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import hudson.model.Action;
import hudson.model.Actionable;
import hudson.model.UnprotectedRootAction;
import hudson.model.User;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.model.menu.Group;
import jenkins.model.menu.Semantic;
import jenkins.model.menu.event.ConfirmationEvent;
import jenkins.model.menu.event.DialogEvent;
import jenkins.model.menu.event.DropdownEvent;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import jenkins.model.menu.event.SplitButtonEvent;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.DomText;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * The app bar draws its buttons on the server, so that they show with the page rather than after its scripts, which
 * only add what each button does.
 */
@WithJenkins
class AppBarServerRenderedTest {

    private static final List<String> LABELS = List.of("First", "Post", "Wipe", "Dialog", "Split", "Feeds", "Last");

    @Test
    void everyKindOfButtonIsInThePage(JenkinsRule j) throws Exception {
        String base = j.contextPath + "/app-bar-test/";
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo("app-bar-test/");
            List<DomElement> items = items(page, "#full");
            assertThat(items.stream().map(AppBarServerRenderedTest::label).toList(), contains(LABELS.toArray()));
            assertThat(items.stream().map(i -> i.getAttribute("data-app-bar-index")).toList(),
                    contains("0", "1", "2", "3", "4", "5", "6"));
            assertThat(items.stream().map(DomElement::getTagName).toList(),
                    contains("a", "button", "button", "button", "div", "button", "a"));

            DomElement first = items.get(0);
            assertThat(first.getAttribute("href"), is(base + "first"));
            assertThat(first.querySelector(".jenkins-dropdown__item__description").getTextContent(), is("The first one"));
            // Only the first button has an icon
            assertThat(items.stream().map(i -> main(i).querySelector("svg") != null).toList(),
                    contains(true, false, false, false, false, false, false));

            assertThat(items.get(1).getAttribute("type"), is("button"));
            assertThat(items.get(2).getAttribute("class"), is("jenkins-button jenkins-!-destructive-color"));

            DomElement split = items.get(4);
            assertThat(split.getAttribute("class"), is("jenkins-split-button"));
            List<DomElement> parts = children(split);
            assertThat(parts, hasSize(2));
            assertThat(parts.get(0).getAttribute("href"), is(base + "primary"));
            assertThat(parts.get(0).hasAttribute("data-app-bar-index"), is(false));
            assertThat(label(parts.get(0)), is("Split"));
            assertThat(parts.get(1).getTagName(), is("button"));
            assertThat(((DomElement) parts.get(1).querySelector("svg path")).getAttribute("d"), is("M112 184l144 144 144-144"));

            assertThat(items.get(6).getAttribute("href"), is("/elsewhere/last"));
        }
    }

    @Test
    void theScriptAddsWhatEachButtonDoesWithoutDrawingItAgain(JenkinsRule j) throws Exception {
        AppBarPage fixture = j.jenkins.getExtensionList(UnprotectedRootAction.class).get(AppBarPage.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = load(wc);
            List<DomElement> items = items(page, "#full");
            assertThat(items.stream().map(AppBarServerRenderedTest::label).toList(), contains(LABELS.toArray()));
            assertThat(page.querySelectorAll("#full .jenkins-split-button"), hasSize(1));

            // A JavaScript action, here a dialog, gets its attributes
            DomElement dialog = items.get(3);
            assertThat(dialog.getAttribute("data-type"), is("dialog-opener"));
            assertThat(dialog.getAttribute("data-dialog-url"), is(j.contextPath + "/app-bar-test/dialog"));

            // The chevron of the split button, but not its main part, opens the menu
            DomElement chevron = children(items.get(4)).get(1);
            assertThat(children(items.get(4)).get(0).hasAttribute("aria-haspopup"), is(false));
            chevron.click();
            wc.waitForBackgroundJavaScript(2_000);
            assertThat(menu(items.get(4)), contains("Rebuild"));
        }

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = load(wc);
            items(page, "#full").get(5).click();
            wc.waitForBackgroundJavaScript(2_000);
            assertThat(menu(page.querySelector("#full")), contains("All", "Failures"));
        }

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = load(wc);
            items(page, "#full").get(1).click();
            wc.waitForBackgroundJavaScript(2_000);
            assertThat(fixture.posts, is(1));
        }

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = load(wc);
            items(page, "#full").get(2).click();
            wc.waitForBackgroundJavaScript(2_000);
            DomElement dialog = page.querySelector("dialog.jenkins-dialog");
            assertThat(dialog, notNullValue());
            assertThat(dialog.getTextContent(), containsString("Wipe?"));
            assertThat(fixture.wipes, is(0));
            ((DomElement) dialog.querySelector("[data-id='ok']")).click();
            wc.waitForBackgroundJavaScript(2_000);
            // The form carries the crumb, without which the POST would be refused
            assertThat(fixture.wipes, is(1));
        }
    }

    @Test
    void theScriptDrawsTheSameButtonsAsTheServer(JenkinsRule j) throws Exception {
        for (String bar : List.of("#full", "#compact")) {
            try (JenkinsRule.WebClient wc = j.createWebClient()) {
                HtmlPage page = load(wc);
                List<String> server = items(page, bar).stream().map(AppBarServerRenderedTest::markup).toList();
                assertThat(server, hasSize(LABELS.size()));

                // Have the script draw them all
                page.executeJavaScript("""
                        (function () {
                          const bar = document.querySelector('%s');
                          bar.querySelectorAll('[data-app-bar-index]').forEach((button) => button.remove());
                          Behaviour.applySubtree(bar.querySelector("[data-type='auto-overflow']"), true);
                        })();""".formatted(bar));
                wc.waitForBackgroundJavaScript(2_000);
                List<String> script = items(page, bar).stream().map(AppBarServerRenderedTest::markup).toList();

                assertThat(bar, script, is(server));
            }
        }
    }

    @Test
    void theScriptDrawsWhatTheServerDidNotInItsPlace(JenkinsRule j) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = load(wc);
            // The bar as the server would draw it if it could draw only the first and the last button
            page.executeJavaScript("""
                    (function () {
                      const bar = document.querySelector('#full');
                      bar.querySelectorAll('[data-app-bar-index]').forEach((button) => button.remove());
                      const overflow = bar.querySelector("[data-type='auto-overflow']");
                      ['<a class="jenkins-button" data-app-bar-index="0" href="first">First</a>',
                       '<a class="jenkins-button" data-app-bar-index="6" href="/elsewhere/last">Last</a>']
                        .forEach((html) => overflow.insertAdjacentHTML('beforebegin', html));
                      Behaviour.applySubtree(overflow, true);
                    })();""");
            wc.waitForBackgroundJavaScript(2_000);
            List<DomElement> items = items(page, "#full");
            assertThat(items.stream().map(AppBarServerRenderedTest::label).toList(), contains(LABELS.toArray()));
            assertThat(page.querySelectorAll("#full .jenkins-split-button"), hasSize(1));
        }
    }

    @Test
    void compactButtonsAreIconsWithATooltip(JenkinsRule j) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo("app-bar-test/");
            List<DomElement> items = items(page, "#compact");
            assertThat(items, hasSize(LABELS.size()));
            List<DomElement> buttons = items.stream().map(AppBarServerRenderedTest::main).toList();
            assertThat(buttons.stream().map(b -> b.getAttribute("tooltip")).toList(), contains(LABELS.toArray()));
            assertThat(buttons.stream().map(b -> b.getAttribute("class")).toList(),
                    everyItem(containsString("jenkins-button--tertiary")));
            assertThat(children(items.get(4)).get(1).getAttribute("class"), containsString("jenkins-button--tertiary"));
            assertThat(buttons.stream().map(b -> b.querySelector(".jenkins-dropdown__item__label")).toList(),
                    everyItem(nullValue()));
            assertThat(buttons.stream().map(b -> b.querySelector("svg")).toList(), everyItem(notNullValue()));
        }
    }

    @Test
    void dashboardShowsNewItemWithThePage(JenkinsRule j) throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        User.getById("admin", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        String newItem = j.contextPath + "/view/all/newJob";
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo("");
            DomElement link = (DomElement) page.querySelector(".app-build-bar__controls a.jenkins-button[href='" + newItem + "']");
            assertThat(link, notNullValue());
            assertThat(link.getTextContent().trim(), is("New Item"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("");
            wc.waitForBackgroundJavaScript(2_000);
            assertThat(page.querySelectorAll(".app-build-bar__controls a.jenkins-button[href='" + newItem + "']"), hasSize(1));
        }
    }

    private static HtmlPage load(JenkinsRule.WebClient wc) throws Exception {
        HtmlPage page = wc.goTo("app-bar-test/");
        wc.waitForBackgroundJavaScript(2_000);
        return page;
    }

    /**
     * The top-level items of an app bar, without its overflow menu button.
     */
    private static List<DomElement> items(HtmlPage page, String bar) {
        return children(page.querySelector(bar)).stream()
                .filter(e -> e.getAttribute("class").contains("jenkins-button") || e.getAttribute("class").contains("jenkins-split-button"))
                .filter(e -> !"auto-overflow".equals(e.getAttribute("data-type")))
                .toList();
    }

    private static List<DomElement> children(DomNode node) {
        List<DomElement> children = new ArrayList<>();
        node.getChildNodes().forEach(child -> {
            if (child instanceof DomElement element) {
                children.add(element);
            }
        });
        return children;
    }

    /**
     * The item itself, or the main part of a split button.
     */
    private static DomElement main(DomElement item) {
        return item.getAttribute("class").equals("jenkins-split-button") ? children(item).get(0) : item;
    }

    private static String label(DomElement item) {
        return item.getTextContent().replace("The first one", "").trim();
    }

    private static List<String> menu(DomNode node) {
        return node.querySelectorAll(".jenkins-dropdown .jenkins-dropdown__item").stream()
                .map(i -> i.getTextContent().trim())
                .toList();
    }

    /**
     * The markup of an element, with attributes in order, classes and spaces normalized, and without what a tooltip
     * adds or the title of a symbol.
     */
    private static String markup(DomNode node) {
        if (node instanceof DomText text) {
            return text.getData().trim();
        }
        if (!(node instanceof DomElement element)) {
            return "";
        }
        if (element.getTagName().equals("title")) {
            // The page parser of HtmlUnit nests what follows the empty title of a symbol in it, unlike that of scripts
            StringBuilder children = new StringBuilder();
            node.getChildNodes().forEach(child -> children.append(markup(child)));
            return children.toString();
        }
        Map<String, String> attributes = new TreeMap<>();
        element.getAttributesMap().forEach((name, attribute) -> attributes.put(name, attribute.getValue()));
        attributes.remove("title");
        attributes.computeIfPresent("class", (name, value) -> Arrays.stream(value.trim().split("\\s+")).collect(Collectors.joining(" ")));
        StringBuilder markup = new StringBuilder("<").append(element.getTagName());
        attributes.forEach((name, value) -> markup.append(' ').append(name).append("=\"").append(value).append('"'));
        markup.append('>');
        node.getChildNodes().forEach(child -> markup.append(markup(child)));
        return markup.append("</").append(element.getTagName()).append('>').toString();
    }

    @TestExtension
    public static class AppBarPage extends Actionable implements UnprotectedRootAction {
        int posts;
        int wipes;

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "App bar";
        }

        @Override
        public String getUrlName() {
            return "app-bar-test";
        }

        @Override
        public String getSearchUrl() {
            return getUrlName();
        }

        @RequirePOST
        public HttpResponse doPost() {
            posts++;
            return HttpResponses.ok();
        }

        @RequirePOST
        public HttpResponse doWipe() {
            wipes++;
            return HttpResponses.redirectToDot();
        }

        @Override
        public List<Action> getAppBarActions() {
            return List.of(
                    new AppBarAction("First", "first", null, null, "The first one"),
                    new AppBarAction("Post", "post", LinkEvent.of("post", LinkEvent.LinkEventType.POST), null, null),
                    new AppBarAction("Wipe", "wipe", ConfirmationEvent.of("Wipe?", "wipe"), Semantic.DESTRUCTIVE, null),
                    new AppBarAction("Dialog", "dialog", DialogEvent.of("dialog"), null, null),
                    new AppBarAction("Split", "split",
                            SplitButtonEvent.of(LinkEvent.of("primary"), List.of(new AppBarAction("Rebuild", "rebuild", null, null, null))),
                            null, null),
                    new AppBarAction("Feeds", "feeds", DropdownEvent.of(List.of(
                            new AppBarAction("All", "rssAll", null, null, null),
                            new AppBarAction("Failures", "rssFailed", null, null, null))), null, null),
                    new AppBarAction("Last", "/elsewhere/last", null, null, null));
        }
    }

    private record AppBarAction(String displayName, String urlName, Event event, Semantic semantic, String description)
            implements Action {
        @Override
        public String getIconFileName() {
            return "symbol-add";
        }

        @Override
        public String getDisplayName() {
            return displayName;
        }

        @Override
        public String getUrlName() {
            return urlName;
        }

        @Override
        public Group getGroup() {
            return Group.IN_APP_BAR;
        }

        @Override
        public Event getEvent() {
            return event != null ? event : Action.super.getEvent();
        }

        @Override
        public Semantic getSemantic() {
            return semantic;
        }

        @Override
        public String getDescription() {
            return description;
        }
    }
}
