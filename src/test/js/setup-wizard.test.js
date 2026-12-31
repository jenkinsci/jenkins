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

import translationsSource from "../../../core/src/main/resources/jenkins/install/pluginSetupWizard.properties?raw";
import templatesSource from "../../../core/src/main/resources/jenkins/install/pluginSetupWizard.jelly?raw";
import panelSource from "../../../core/src/main/resources/jenkins/install/SetupWizard/panel.jelly?raw";
import panelFooterSource from "../../../core/src/main/resources/jenkins/install/SetupWizard/panelFooter.jelly?raw";
import renderJelly from "./jelly";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const TEXTS = Object.fromEntries(
  translationsSource
    .replace(/\\\r?\n/g, "")
    .split(/\r?\n/)
    .filter((line) => /^\w+=/.test(line))
    .map((line) => [
      line.slice(0, line.indexOf("=")),
      line.slice(line.indexOf("=") + 1),
    ]),
);

const TEMPLATES = renderJelly(templatesSource, {
  tags: { panel: panelSource, panelFooter: panelFooterSource },
  texts: TEXTS,
});

const CATEGORIES = [
  {
    category: "Build Features",
    plugins: [
      { name: "ant", suggested: true },
      { name: "timestamper", suggested: true },
    ],
  },
  { category: "Source Code Management", plugins: [{ name: "git" }] },
];

const PLUGINS = [
  {
    name: "ant",
    title: "Ant",
    excerpt: "Adds <b>Apache Ant</b> support",
    website: "https://plugins.jenkins.io/ant",
    dependencies: { structs: "1.0" },
  },
  {
    name: "timestamper",
    title: "Timestamper",
    excerpt: "Adds timestamps",
    neededDependencies: [],
  },
  {
    name: "git",
    title: "Git <SCM>",
    excerpt: "Integrates Git",
    dependencies: {},
    neededDependencies: [{ name: "structs" }],
  },
  {
    name: "structs",
    title: "Structs",
    excerpt: "Library",
    website: "https://plugins.jenkins.io/structs",
  },
];

const ok = (data) => ({ status: "ok", data });
const fail = (status, body = "") => ({ httpStatus: status, body });

let routes;
let requests;
let goTo;
let latency;

/** Starts the wizard against a fake server, on which `overrides` replace the default responses. */
async function start(overrides = {}) {
  routes = {
    "/updateCenter/connectionStatus": ok({ updatesite: "OK", internet: "OK" }),
    "/setupWizard/platformPluginList": ok(CATEGORIES),
    "/updateCenter/installStatus": ok({ state: "NEW", jobs: [] }),
    "/updateCenter/incompleteInstallStatus": ok({}),
    "/pluginManager/plugins": ok(PLUGINS),
    "/pluginManager/installPlugins": ok({ correlationId: "1" }),
    "/pluginManager/installPluginsDone": ok({}),
    "/setupWizard/restartStatus": ok({
      restartRequired: false,
      restartSupported: true,
    }),
    "/setupWizard/completeInstall": ok({}),
    "/updateCenter/safeRestart": ok({}),
    ...overrides,
  };
  vi.resetModules();
  const jenkins = (await import("@/util/jenkins")).default;
  goTo = vi.spyOn(jenkins, "goTo").mockImplementation(() => {});
  await import("@/pluginSetupWizard");
}

const $ = (selector) => document.querySelector(selector);
const $$ = (selector) => Array.from(document.querySelectorAll(selector));
const names = (selector) => $$(selector).map((e) => e.id.replace("row-", ""));
const posted = (path) => requests.filter((r) => r.path === path);
const installed = () =>
  posted("/pluginManager/installPlugins").map((r) => JSON.parse(r.body));

/** Gets the texts of the innermost elements, which are on lines of their own. */
const lines = (element) =>
  Array.from(element.querySelectorAll("*"))
    .filter((e) => e.children.length === 0 && e.textContent)
    .map((e) => e.textContent);

async function shown(selector) {
  return vi.waitFor(
    () => {
      const element = $(selector);
      expect(element, selector).not.toBeNull();
      return element;
    },
    { timeout: 3000, interval: 10 },
  );
}

async function click(selector) {
  (await shown(selector)).click();
}

async function customize(overrides) {
  await start(overrides);
  await click(".install-custom");
  await shown(".plugin-list .plugin");
}

function search(text) {
  const box = $("input[name=searchbox]");
  box.value = text;
  box.dispatchEvent(new KeyboardEvent("keyup", { bubbles: true }));
}

/** Gives a wizard frame a loaded page with a form, as the server would. */
async function loadFrame(selector, fields) {
  const frame = await shown(selector);
  const page = frame.contentDocument;
  page.open();
  page.write(
    `<html><body><form>${fields}<input type="hidden" name="json" value="{}"></form></body></html>`,
  );
  page.close();
  frame.contentWindow.buildFormTree = () => true;
  frame.contentWindow.crumb = { fieldName: "Jenkins-Crumb", value: "frame" };
  frame.dispatchEvent(new Event("load"));
  return frame;
}

/** Presses Enter in a field, and returns whether the browser would go on to submit the form. */
function pressEnter(frame, selector) {
  return frame.contentDocument.querySelector(selector).dispatchEvent(
    new KeyboardEvent("keydown", {
      key: "Enter",
      bubbles: true,
      cancelable: true,
    }),
  );
}

const ROOT_URL_FIELD = `<div class="jenkins-form-item">
  <input name="rootUrl" value="nonsense"><div class="error-panel"></div>
</div>`;

describe("setup wizard", () => {
  beforeEach(() => {
    requests = [];
    latency = 20;
    document.head.dataset.rooturl = "/jenkins";
    document.body.dataset.version = "2.600";
    document.body.innerHTML =
      "<div class='plugin-setup-wizard-container'></div>" + TEMPLATES;
    window.defaultUpdateSiteId = "default";
    window.setupWizardExtensions = [];
    window.crumb = {
      fieldName: "Jenkins-Crumb",
      value: "page",
      init: vi.fn(),
    };
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url, options) => {
        const path = url.replace("/jenkins", "").replace(/\?.*/, "");
        requests.push({ path, url, body: options.body });
        await new Promise((resolve) => setTimeout(resolve, latency));
        let response = routes[path];
        if (typeof response === "function") {
          response = response();
        }
        if (response === undefined) {
          throw new Error("Unexpected request to " + url);
        }
        const httpStatus = response.httpStatus || 200;
        return {
          ok: httpStatus < 400,
          status: httpStatus,
          statusText: "HTTP " + httpStatus,
          text: async () => response.body ?? JSON.stringify(response),
        };
      }),
    );
  });

  afterEach(() => {
    // stops the wizard from polling into the next test
    routes = {};
    document.body.innerHTML = "";
    vi.unstubAllGlobals();
  });

  describe("starting", () => {
    it("offers suggested and custom plugins", async () => {
      await start();

      await shown(".install-recommended");
      expect($(".install-custom")).not.toBeNull();
      expect($(".jenkins-version").textContent).toContain("2.600");
    });

    it("waits for the connection check to finish", async () => {
      const states = ["CHECKING", "OK"];
      await start({
        "/updateCenter/connectionStatus": () =>
          ok({ updatesite: states.shift(), internet: "SKIPPED" }),
      });

      await shown(".install-recommended");
      expect(states).toEqual([]);
    });

    it("shows an error when Jenkins can't be reached", async () => {
      await start({ "/pluginManager/plugins": fail(500) });
      await click(".install-custom");

      await shown("#error-message");
      expect($("#error-message").textContent).toContain(
        "An error occurred during installation: HTTP 500",
      );
      await click(".start-over");
      expect(goTo).toHaveBeenCalledWith("/");
    });

    it("shows an error when the list of plugins can't be loaded", async () => {
      await start({ "/setupWizard/platformPluginList": fail(500) });

      await shown("#error-message");
    });

    it("shows an error when the update site has no metadata", async () => {
      await start({
        "/pluginManager/plugins": ok([]),
        "/pluginManager/checkUpdatesServer": { body: "<div/>" },
      });
      await click(".install-custom");

      await shown("#error-message");
      expect(posted("/pluginManager/checkUpdatesServer")).toHaveLength(1);
    });

    it("continues once the metadata has been downloaded", async () => {
      await start({
        "/pluginManager/plugins": ok([]),
        "/pluginManager/checkUpdatesServer": () => {
          routes["/pluginManager/plugins"] = ok(PLUGINS);
          return { body: "<div/>" };
        },
      });
      await click(".install-custom");
      await shown(".plugin-list");
    });

    it("installs the plugins once when clicking twice", async () => {
      await start({
        "/pluginManager/plugins": ok([]),
        "/pluginManager/checkUpdatesServer": () => {
          routes["/pluginManager/plugins"] = ok(PLUGINS);
          return { body: "<div/>" };
        },
      });
      const button = await shown(".install-recommended");
      button.click();
      button.click();

      await shown(".lds-ellipsis");
      await shown("#installing-title");
      await vi.waitFor(() => expect(installed()).toHaveLength(1));
      expect(posted("/pluginManager/checkUpdatesServer")).toHaveLength(1);
    });

    it("goes to the login page when the session has ended", async () => {
      await start({ "/updateCenter/connectionStatus": fail(403) });

      await vi.waitFor(() => expect(goTo).toHaveBeenCalledWith("/login"));
    });
  });

  describe("offline", () => {
    const offline = {
      "/updateCenter/connectionStatus": ok({
        updatesite: "ERROR",
        internet: "ERROR",
      }),
    };

    it("can skip installing plugins", async () => {
      await start(offline);
      await click(".skip-plugin-installs");

      await vi.waitFor(() =>
        expect(installed()).toEqual([
          expect.objectContaining({ dynamicLoad: true, plugins: [] }),
        ]),
      );
    });

    it("shows no count when there is nothing to install", async () => {
      await start(offline);
      await shown(".skip-plugin-installs");
      routes["/updateCenter/installStatus"] = ok({
        state: "INITIAL_PLUGINS_INSTALLING",
        jobs: [],
      });
      await click(".skip-plugin-installs");

      await shown(".progress-bar[aria-valuenow='100']");
      expect($(".app-setup-wizard__progress-count").textContent).toBe("");
    });

    it("can configure a proxy", async () => {
      await start({
        ...offline,
        "/pluginManager/proxyConfigure": { body: "<html></html>" },
      });
      await click(".show-proxy-config");
      expect((await shown(".save-proxy-config")).disabled).toBe(true);

      await loadFrame("iframe", "<input name='name' value='proxy.example'>");
      expect($(".save-proxy-config").disabled).toBe(false);
      await click(".save-proxy-config");

      await vi.waitFor(() => expect(goTo).toHaveBeenCalledWith("/"));
      expect(posted("/pluginManager/proxyConfigure")[0].body).toContain(
        "name=proxy.example",
      );
    });

    it("shows an error when the proxy can't be saved", async () => {
      await start({
        ...offline,
        "/pluginManager/proxyConfigure": () => {
          throw new Error("Connection refused");
        },
      });
      await click(".show-proxy-config");
      const frame = await loadFrame("iframe", "<input name='name'>");
      expect(frame.contentDocument.activeElement.name).toBe("name");
      await click(".save-proxy-config");
      expect($(".save-proxy-config").disabled).toBe(true);

      await shown("#error-message [data-reason=connection]");
    });
  });

  describe("installing", () => {
    const status = (state, statuses) =>
      ok({
        state,
        jobs: Object.entries(statuses).map(([name, installStatus]) => ({
          name,
          title: PLUGINS.find((p) => p.name === name).title,
          installStatus,
          correlationId: name === "structs" ? undefined : "1",
        })),
      });

    it("shows progress and then the first user form", async () => {
      await start();
      await shown(".install-recommended");
      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { structs: "Success", ant: "Installing", timestamper: "Pending" },
      );
      await click(".install-recommended");

      await shown("#installing-ant.installing");
      expect(installed()[0].plugins).toEqual(["ant", "timestamper"]);
      expect($("#installing-timestamper.pending")).not.toBeNull();
      expect($(".progress-bar").style.width).toMatch(/^33\.3/);
      expect($(".app-setup-wizard__progress-count").textContent).toBe("1 / 3");

      routes["/updateCenter/installStatus"] = status("CREATE_ADMIN_USER", {
        structs: "Success",
        ant: "Success",
        timestamper: "SuccessButRequiresRestart",
      });
      await shown("#setup-first-user");
    });

    it("shows the dependencies of the plugin that needs them", async () => {
      const row = () => lines($("#installing-ant"));
      await start();
      await shown(".install-recommended");
      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { structs: "Installing", ant: "Pending", timestamper: "Pending" },
      );
      await click(".install-recommended");

      await shown("#installing-ant.installing");
      expect(row()).toEqual(["Ant", "Structs"]);
      expect($("#installing-timestamper.pending")).not.toBeNull();

      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { structs: "Success", ant: "Success", timestamper: "Installing" },
      );
      await shown("#installing-ant.success");
      expect(row()).toEqual(["Ant"]);
      expect($("#installing-timestamper.installing")).not.toBeNull();
    });

    it("keeps showing the plugins as installed until Jenkins moves on", async () => {
      await start();
      await shown(".install-recommended");
      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { ant: "Success", timestamper: "Success" },
      );
      await click(".install-recommended");
      await shown("#installing-ant.success");

      const states = new Set();
      const observer = new MutationObserver(() =>
        states.add($("#installing-ant")?.className),
      );
      observer.observe(document.body, {
        childList: true,
        subtree: true,
        attributes: true,
      });
      await new Promise((resolve) => setTimeout(resolve, 700));
      observer.disconnect();
      expect($("#installing-ant.success")).not.toBeNull();
      expect(Array.from(states).join()).not.toContain("pending");
      expect($(".app-setup-wizard__progress-count").textContent).toBe("2 / 2");
    });

    it("shows a selected plugin that another one needs as installed", async () => {
      await start({
        "/updateCenter/installStatus": ok({
          state: "INITIAL_PLUGINS_INSTALLING",
          jobs: [
            { name: "timestamper", installStatus: "Success" },
            { name: "ant", installStatus: "Installing", correlationId: "1" },
            {
              name: "timestamper",
              installStatus: "Pending",
              correlationId: "1",
            },
          ],
        }),
      });

      await shown("#installing-timestamper.success");
      expect($("#installing-ant.installing")).not.toBeNull();
      expect($(".app-setup-wizard__progress-count").textContent).toBe("1 / 2");
    });

    it("shows progress when Jenkins responds instantly", async () => {
      latency = 0;
      await start();
      await shown(".install-recommended");
      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { ant: "Installing" },
      );
      await click(".install-recommended");

      await shown("#installing-ant.installing");
    });

    it("retries nothing that has succeeded since", async () => {
      await start({
        "/updateCenter/installStatus": status("INITIAL_PLUGINS_INSTALLING", {
          ant: "Installing",
          git: "Installing",
        }),
      });
      await shown("#installing-git.installing");
      const jobs = (statuses) => status("INITIAL_PLUGINS_INSTALLING", statuses);
      routes["/updateCenter/installStatus"] = jobs({
        ant: "Failure",
        git: "Installing",
      });
      await shown("#installing-ant.fail");
      routes["/updateCenter/installStatus"] = jobs({
        ant: "Success",
        git: "Failure",
      });
      await click(".app-setup-wizard__footer .retry-failed-plugins");

      await vi.waitFor(() => expect(installed()).toHaveLength(1));
      expect(installed()[0].plugins).toEqual(["git"]);
    });

    it("picks up an installation that is already running", async () => {
      await start({
        "/updateCenter/installStatus": status("INITIAL_PLUGINS_INSTALLING", {
          structs: "Success",
          git: "Installing",
        }),
      });

      await shown("#installing-git.installing");
      expect($("#installing-structs")).toBeNull();
      expect(installed()).toEqual([]);
    });

    it("shows the failures once the other plugins are installed after a reload", async () => {
      await start({
        "/updateCenter/installStatus": status("INITIAL_PLUGINS_INSTALLING", {
          ant: "Failure",
          git: "Installing",
        }),
      });
      await shown("#installing-git.installing");
      expect($("#installing-ant.fail")).not.toBeNull();

      routes["/updateCenter/installStatus"] = status(
        "INITIAL_PLUGINS_INSTALLING",
        { ant: "Failure", git: "Success" },
      );
      await shown("[data-name=ant].fail");
    });

    describe("with failures", () => {
      beforeEach(async () => {
        await start();
        await shown(".install-recommended");
        routes["/updateCenter/installStatus"] = status(
          "INITIAL_PLUGINS_INSTALLING",
          { ant: "Success", timestamper: "Failure" },
        );
        await click(".install-recommended");
        await shown(".app-setup-wizard__footer .retry-failed-plugins");
      });

      it("retries only the plugins that failed", async () => {
        expect($("[data-name=timestamper].fail")).not.toBeNull();
        routes["/updateCenter/installStatus"] = ok({
          state: "INITIAL_PLUGINS_INSTALLING",
          jobs: [
            { name: "ant", title: "Ant", installStatus: "Success" },
            { name: "timestamper", installStatus: "Failure" },
            { name: "timestamper", installStatus: "Installing" },
          ],
        });
        await click(".app-setup-wizard__footer .retry-failed-plugins");

        await shown("#installing-timestamper.installing");
        expect(installed()).toHaveLength(2);
        expect(installed()[1].plugins).toEqual(["timestamper"]);
        expect($("#installing-ant.success")).not.toBeNull();
        expect($(".app-setup-wizard__progress-count").textContent).toBe(
          "1 / 2",
        );
      });

      it("can continue without them", async () => {
        routes["/updateCenter/installStatus"] = status("CREATE_ADMIN_USER", {});
        await click(".app-setup-wizard__footer .continue-with-failed-plugins");

        await shown("#setup-first-user");
        expect(posted("/pluginManager/installPluginsDone")).toHaveLength(1);
      });
    });

    it("shows why a dependency failed and what needed it", async () => {
      await start();
      await shown(".install-recommended");
      routes["/updateCenter/installStatus"] = ok({
        state: "INITIAL_PLUGINS_INSTALLING",
        jobs: [
          {
            name: "structs",
            title: "Structs",
            installStatus: "Failure",
            errorMessage: "Failed to download <structs>",
          },
          {
            name: "ant",
            title: "Ant",
            installStatus: "Failure",
            errorMessage: "Failed to deploy",
          },
          { name: "timestamper", installStatus: "Success" },
        ],
      });
      await click(".install-recommended");

      await shown(".retry-failed-plugins");
      expect($$(".selected-plugin.fail").map(lines)).toEqual([
        ["Structs", "Failed to download <structs>", "Needed by: Ant"],
      ]);
    });

    it("resumes an installation that a restart interrupted", async () => {
      await start({
        "/updateCenter/incompleteInstallStatus": ok({
          ant: "Success",
          git: "Installing",
          unknown: "Pending",
        }),
      });

      await shown("[data-name=git].pending");
      expect($("[data-name=ant].success")).not.toBeNull();
      await click(".resume-installation");

      await vi.waitFor(() => expect(installed()).toHaveLength(1));
      expect(installed()[0].plugins).toEqual(["git"]);
    });
  });

  it("tells apart plugin categories with similar names", async () => {
    await customize({
      "/setupWizard/platformPluginList": ok([
        { category: "C++", plugins: [{ name: "ant" }] },
        { category: "C#", plugins: [{ name: "git" }, { name: "structs" }] },
      ]),
    });

    expect($$(".plugin-list h2").map((e) => e.textContent)).toEqual([
      "C++ (0/1)",
      "C# (0/2)",
    ]);
    const links = $$(".select-category").map((e) => e.getAttribute("href"));
    expect(new Set(links).size).toBe(2);
  });

  describe("choosing plugins", () => {
    beforeEach(() => customize());

    const matches = () => names(".plugin.match");
    const count = () => $("#plugin-selected-info").textContent.trim();

    it("lists the plugins by category", () => {
      expect($$(".select-category").map((e) => e.textContent.trim())).toEqual([
        "Build Features",
        "Source Code Management",
      ]);
      expect(names(".plugin")).toEqual(["ant", "timestamper", "git"]);
      expect(names(".plugin.selected")).toEqual(["ant", "timestamper"]);
      expect($("#plugin-category-0").textContent).toBe("Build Features (2/2)");
      expect(count()).toContain("(2/3)");
    });

    it("escapes plugin names but keeps the markup of excerpts", () => {
      expect($("#row-git .title").textContent).toContain("Git <SCM>");
      expect($("#row-ant .description b").textContent).toBe("Apache Ant");
    });

    it("installs the plugins that are ticked", async () => {
      $("#chk-git").click();
      expect(names(".plugin.selected")).toEqual(["ant", "timestamper", "git"]);
      expect($("#plugin-category-1").textContent).toContain("(1/1)");
      $("#chk-ant").click();
      expect(count()).toContain("(2/3)");

      await click(".install-selected");
      await vi.waitFor(() => expect(installed()).toHaveLength(1));
      expect(installed()[0].plugins).toEqual(["timestamper", "git"]);
    });

    it("selects all, none or the suggested plugins", () => {
      $(".plugin-select-all").click();
      expect(count()).toContain("(3/3)");
      $(".plugin-select-none").click();
      expect(count()).toContain("(0/3)");
      $(".plugin-select-recommended").click();
      expect(names(".plugin.selected")).toEqual(["ant", "timestamper"]);
    });

    it("searches titles and descriptions", () => {
      search("ADDS");
      expect($(".plugin-list").classList).toContain("searching");
      expect(matches()).toEqual(["ant", "timestamper"]);
      expect($$("h2.match").map((e) => e.id)).toEqual(["plugin-category-0"]);

      search("apache");
      expect(matches()).toEqual(["ant"]);

      search("");
      expect($(".plugin-list").classList).not.toContain("searching");
    });

    it("keeps the search after ticking a plugin", () => {
      search("git");
      $("#chk-git").click();
      expect(matches()).toEqual(["git"]);
      expect($("#row-git").classList).toContain("selected");
    });

    it("shows only the selected plugins on request", () => {
      $(".plugin-show-selected").click();
      expect(matches()).toEqual(["ant", "timestamper"]);
      $(".plugin-show-selected").click();
      expect($(".plugin-list").classList).not.toContain("searching");
    });

    it("shows the dependencies of a plugin without ticking it", () => {
      expect($("#row-timestamper .toggle-dependency-list")).toBeNull();
      const toggle = $("#row-git .toggle-dependency-list");
      expect(toggle.textContent.trim()).toBe("1");
      expect($("#row-git .dep").textContent.trim()).toBe("Structs");

      toggle.click();
      expect($("#row-git").classList).toContain("show-dependencies");
      expect($("#chk-git").checked).toBe(false);

      // stays open when the row is updated
      $("#chk-git").click();
      expect($("#row-git").classList).toContain("show-dependencies");
      $("#row-git .toggle-dependency-list").click();
      expect($("#row-git").classList).not.toContain("show-dependencies");
    });

    it("selects the same plugins with All after unticking one", () => {
      $(".plugin-select-all").click();
      $("#chk-ant").click();
      $(".plugin-select-all").click();
      expect(count()).toContain("(3/3)");
    });

    it("moves between plugins with the arrow keys", () => {
      const press = (key) =>
        document.activeElement.dispatchEvent(
          new KeyboardEvent("keydown", { key, bubbles: true }),
        );
      search("ADDS");
      $("#chk-ant").focus();
      press("ArrowDown");
      expect(document.activeElement.id).toBe("chk-timestamper");
      press("ArrowDown");
      expect(document.activeElement.id).toBe("chk-timestamper");
      press("ArrowUp");
      expect(document.activeElement.id).toBe("chk-ant");
    });

    describe("category highlighting", () => {
      const highlighted = () =>
        $$(".task-link--active").map((e) => e.textContent.trim());

      function scrollTo(top) {
        $(".plugin-list").scrollTop = top;
        $(".plugin-list").dispatchEvent(new Event("scroll"));
      }

      beforeEach(() => {
        const layout = (element, values) =>
          Object.entries(values).forEach(([name, value]) =>
            Object.defineProperty(element, name, { value }),
          );
        layout($(".plugin-list"), { scrollHeight: 1000, clientHeight: 300 });
        layout($("#plugin-category-0"), { offsetTop: 50 });
        layout($("#plugin-category-1"), { offsetTop: 500 });
      });

      it("follows the scroll position", () => {
        scrollTo(100);
        expect(highlighted()).toEqual(["Build Features"]);
        scrollTo(495);
        expect(highlighted()).toEqual(["Source Code Management"]);
        scrollTo(0);
        expect(highlighted()).toEqual([]);
      });

      it("shows the category that was clicked", () => {
        search("git");
        $("a[href='#plugin-category-1']").click();
        expect($("input[name=searchbox]").value).toBe("");
        expect($(".plugin-list").scrollTop).toBe(500);

        // a category that the list passes on the way
        scrollTo(100);
        expect(highlighted()).toEqual(["Source Code Management"]);

        $(".plugin-list").dispatchEvent(new Event("scrollend"));
        scrollTo(100);
        expect(highlighted()).toEqual(["Build Features"]);
      });
    });

    it("goes back to the welcome panel", async () => {
      $(".install-home").click();
      await shown(".install-recommended");
    });
  });

  describe("first user", () => {
    const installStatus = { state: "CREATE_ADMIN_USER", jobs: [] };
    const fields = "<input name='username' value='alice'>";

    beforeEach(async () => {
      await start({ "/updateCenter/installStatus": ok({ ...installStatus }) });
    });

    it("saves the user and moves to the next step", async () => {
      routes["/setupWizard/createAdminUser"] = ok({
        crumbRequestField: "Jenkins-Crumb",
        crumb: "new",
      });
      expect((await shown(".save-first-user")).disabled).toBe(true);
      await loadFrame("#setup-first-user", fields);
      routes["/updateCenter/installStatus"] = ok({
        state: "CONFIGURE_INSTANCE",
        jobs: [],
      });
      await click(".save-first-user");

      await shown("#setup-configure-instance");
      const [request] = posted("/setupWizard/createAdminUser");
      expect(request.body).toContain("username=alice");
      expect(request.body).toContain("json=%7B%7D");
      expect(window.crumb.init).toHaveBeenCalledWith("Jenkins-Crumb", "new");
    });

    it("focuses the first field, unless another one has the focus", async () => {
      const autofocus = "<input name='username' autofocus><input name='other'>";
      const frame = await loadFrame("#setup-first-user", autofocus);
      const focused = () => frame.contentDocument.activeElement.name;
      expect(focused()).toBe("username");

      frame.contentDocument.querySelector("[name=other]").focus();
      frame.dispatchEvent(new Event("load"));
      expect(focused()).toBe("other");
    });

    it("saves the user when pressing Enter, also after the server rejected it", async () => {
      routes["/setupWizard/createAdminUser"] = fail(
        422,
        `<html><body><div id="main-panel"><form>${fields}<input type="hidden" name="json" value="{}"></form></div></body></html>`,
      );
      const frame = await loadFrame("#setup-first-user", fields);
      const saved = () => posted("/setupWizard/createAdminUser");

      expect(pressEnter(frame, "[name=username]")).toBe(false);
      expect($(".save-first-user").disabled).toBe(true);
      pressEnter(frame, "[name=username]");
      await vi.waitFor(() =>
        expect($(".save-first-user").disabled).toBe(false),
      );
      expect(saved()).toHaveLength(1);

      frame.contentWindow.buildFormTree = () => true;
      frame.contentWindow.crumb = { fieldName: "Jenkins-Crumb", value: "f" };
      pressEnter(frame, "[name=username]");
      await vi.waitFor(() =>
        expect($(".save-first-user").disabled).toBe(false),
      );
      expect(saved()).toHaveLength(2);
    });

    it("shows the form again when the server rejects it", async () => {
      routes["/setupWizard/createAdminUser"] = fail(
        422,
        "<html><body class='x'><header>Header</header><div id='page-body'><div id='main-panel'><p>Costs $1 $& more</p></div></div></body></html>",
      );
      const frame = await loadFrame("#setup-first-user", fields);
      await click(".save-first-user");

      await vi.waitFor(() =>
        expect(frame.contentDocument.body.textContent).toContain(
          "Costs $1 $& more",
        ),
      );
      expect(frame.contentDocument.body.textContent).not.toContain("Header");
      expect($(".save-first-user").disabled).toBe(false);
    });

    it("shows an error when Jenkins can't be reached", async () => {
      routes["/setupWizard/createAdminUser"] = () => {
        throw new Error("Connection refused");
      };
      await loadFrame("#setup-first-user", fields);
      await click(".save-first-user");

      await shown("#error-message [data-reason=connection]");
    });

    it("can be skipped, and asks for the URL if there is none", async () => {
      routes["/api/json"] = { url: null };
      await loadFrame("#setup-first-user", fields);
      await click(".skip-first-user");

      await shown("#setup-configure-instance");
    });

    it("can be skipped, and finishes if there is a URL", async () => {
      routes["/api/json"] = { url: "https://jenkins.example/" };
      await loadFrame("#setup-first-user", fields);
      await click(".skip-first-user");

      await shown(".install-done");
      expect($(".app-setup-wizard__body").textContent).toContain(
        "You have skipped the setup of an admin user",
      );
    });
  });

  describe("instance configuration", () => {
    beforeEach(async () => {
      await start({
        "/updateCenter/installStatus": ok({
          state: "CONFIGURE_INSTANCE",
          jobs: [],
        }),
      });
    });

    it("saves the URL and moves to the next step", async () => {
      routes["/setupWizard/configureInstance"] = ok({});
      await loadFrame("#setup-configure-instance", ROOT_URL_FIELD);
      routes["/updateCenter/installStatus"] = ok({
        state: "RUNNING",
        jobs: [],
      });
      await click(".save-configure-instance");

      await shown(".install-done");
    });

    it("shows errors next to the fields", async () => {
      routes["/setupWizard/configureInstance"] = {
        status: "error",
        data: { rootUrl: "Not a URL" },
      };
      const frame = await loadFrame(
        "#setup-configure-instance",
        ROOT_URL_FIELD,
      );
      await click(".save-configure-instance");

      await vi.waitFor(() =>
        expect(
          frame.contentDocument.querySelector(".error-panel").textContent,
        ).toBe("Not a URL"),
      );
      expect(
        frame.contentDocument.querySelector("[aria-invalid=true]").name,
      ).toBe("rootUrl");
      expect($(".save-configure-instance").disabled).toBe(false);
    });

    it("can be skipped", async () => {
      await loadFrame("#setup-configure-instance", ROOT_URL_FIELD);
      await click(".skip-configure-instance");

      await shown(".install-done");
      expect($(".app-setup-wizard__body").textContent).toContain(
        "You have skipped the configuration of the Jenkins URL",
      );
    });
  });

  describe("finishing", () => {
    const running = {
      "/updateCenter/installStatus": ok({ state: "RUNNING", jobs: [] }),
    };

    it("completes the setup", async () => {
      await start(running);
      await click(".install-done");

      await vi.waitFor(() => expect(goTo).toHaveBeenCalledWith("/"));
      expect(posted("/setupWizard/completeInstall")).toHaveLength(1);
    });

    it("shows an error when it's unknown whether a restart is needed", async () => {
      await start({ ...running, "/setupWizard/restartStatus": fail(500) });

      await shown("#error-message [data-reason=connection]");
    });

    it("restarts Jenkins and waits for it to come back", async () => {
      await start({
        ...running,
        "/setupWizard/restartStatus": ok({
          restartRequired: true,
          restartSupported: true,
        }),
      });
      const restart = await shown(".install-done-restart");
      const responses = [fail(503), ok({ restartRequired: false })];
      routes["/setupWizard/restartStatus"] = () => responses.shift();
      restart.click();

      await vi.waitFor(() => expect(goTo).toHaveBeenCalledWith("/"), {
        timeout: 3000,
      });
      expect(posted("/updateCenter/safeRestart")).toHaveLength(1);
      expect(responses).toEqual([]);
    });

    it("asks for a manual restart when it can't restart itself", async () => {
      await start({
        ...running,
        "/setupWizard/restartStatus": ok({
          restartRequired: true,
          restartSupported: false,
        }),
      });

      await vi.waitFor(() =>
        expect($(".app-setup-wizard__body")?.textContent).toContain(
          "does not support an automated restart",
        ),
      );
      expect($(".install-done, .install-done-restart")).toBeNull();
    });
  });

  describe("extensions", () => {
    it("starts without an extension that fails", async () => {
      const error = vi.spyOn(console, "error").mockImplementation(() => {});
      window.setupWizardExtensions.push((wizard) => wizard.$wizard.on("x"));
      await start();

      await shown(".install-recommended");
      expect(error).toHaveBeenCalledTimes(1);
      error.mockRestore();
    });

    it("removes what an extension added before it failed", async () => {
      const error = vi.spyOn(console, "error").mockImplementation(() => {});
      const action = vi.fn();
      window.setupWizardExtensions.push((wizard) => {
        wizard.addStateHandlers({ CUSTOM: () => {} });
        wizard.addActions({ ".welcome-panel, .install-recommended": action });
        wizard.translationOverride(() => {});
      });
      await start({
        "/updateCenter/installStatus": ok({ state: "CUSTOM", jobs: [] }),
      });

      await click(".install-recommended");
      expect(action).not.toHaveBeenCalled();
      error.mockRestore();
    });

    it("shows the first step instead of a panel without a template", async () => {
      const error = vi.spyOn(console, "error").mockImplementation(() => {});
      window.setupWizardExtensions.push((wizard) => {
        wizard.addStateHandlers({ CUSTOM: () => wizard.setPanel(() => "") });
      });
      await start({
        "/updateCenter/installStatus": ok({ state: "CUSTOM", jobs: [] }),
      });

      await shown(".install-recommended");
      expect(error).toHaveBeenCalledTimes(1);
      error.mockRestore();
    });

    it("can add states, actions and panels", async () => {
      const action = vi.fn();
      document.body.insertAdjacentHTML(
        "beforeend",
        `<template id="custom"><a href="#" class="custom"></a></template>`,
      );
      window.setupWizardExtensions.push((wizard) => {
        const panel = {
          template: "custom",
          fill: (container, { name }) =>
            (container.querySelector(".custom").textContent = name),
        };
        wizard.addStateHandlers({
          CUSTOM: () => wizard.setPanel(panel, { name: "extension" }),
        });
        wizard.addActions({ ".custom": action });
      });
      await start({
        "/updateCenter/installStatus": ok({ state: "CUSTOM", jobs: [] }),
      });

      await click(".custom");
      expect($(".custom").textContent).toBe("extension");
      expect(action).toHaveBeenCalledTimes(1);
    });
  });
});
