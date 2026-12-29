import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";

/**
 * The dropdown modules call into Behaviour (a global published by
 * hudson-behavior.js) when rendering, so stub it before they are loaded.
 */
let Utils;
let Templates;

beforeAll(async () => {
  globalThis.Behaviour = {
    register: () => {},
    specify: () => {},
    applySubtree: () => {},
  };
  Utils = (await import("@/components/dropdowns/utils")).default;
  Templates = (await import("@/components/dropdowns/templates")).default;
});

/**
 * Builds the children of a dropdown container, mirroring the templates that
 * lib/layout/dropdowns/item.jelly renders.
 */
function itemTemplates(badgeAttributes = "") {
  const container = document.createElement("div");
  container.innerHTML = `
    <template data-dropdown-type="ITEM"
              data-dropdown-text="Security"
              data-dropdown-href="/user/admin/security"
              ${badgeAttributes}></template>
  `;
  return container.children;
}

const BADGE_ATTRIBUTES = `
  data-dropdown-badge-text="1"
  data-dropdown-badge-tooltip="1 token about to expire"
  data-dropdown-badge-severity="warning"
`;

describe("Utils.convertHtmlToItems", () => {
  it("maps the badge attributes of an ITEM template", () => {
    const items = Utils.convertHtmlToItems(itemTemplates(BADGE_ATTRIBUTES));

    expect(items).toHaveLength(1);
    expect(items[0].displayName).toBe("Security");
    expect(items[0].event).toEqual({
      url: "/user/admin/security",
      type: "GET",
    });
    expect(items[0].badge).toEqual({
      text: "1",
      tooltip: "1 token about to expire",
      severity: "warning",
    });
  });

  it("leaves the badge undefined when the template has none", () => {
    const items = Utils.convertHtmlToItems(itemTemplates());

    expect(items).toHaveLength(1);
    expect(items[0].badge).toBeUndefined();
  });

  it("renders the mapped badge into the dropdown item", () => {
    const items = Utils.convertHtmlToItems(itemTemplates(BADGE_ATTRIBUTES));
    const dropdown = Utils.generateDropdownItems(items);

    const badge = dropdown.querySelector(
      ".jenkins-dropdown__item .jenkins-dropdown__item__badge",
    );
    expect(badge).not.toBeNull();
    expect(badge.textContent).toBe("1");
    expect(badge.classList.contains("jenkins-!-warning-color")).toBe(true);
    expect(badge.getAttribute("tooltip")).toBe("1 token about to expire");
  });
});

describe("dropdown accessibility", () => {
  it("renders the dropdown as a menu with menu items", () => {
    const items = Utils.convertHtmlToItems(itemTemplates());
    const dropdown = Utils.generateDropdownItems(items);

    expect(dropdown.getAttribute("role")).toBe("menu");
    expect(
      dropdown.querySelector(".jenkins-dropdown__item").getAttribute("role"),
    ).toBe("menuitem");
  });

  it("does not use the menu item role for inline buttons", () => {
    const button = Templates.menuItem(
      { displayName: "Build Now", event: { url: "build", type: "GET" } },
      "jenkins-button",
    );

    expect(button.hasAttribute("role")).toBe(false);
  });

  it("marks click-triggered dropdowns as menu buttons", () => {
    const button = document.createElement("button");
    document.body.appendChild(button);

    Utils.generateDropdown(button, () => {});

    expect(button.getAttribute("aria-haspopup")).toBe("menu");
    expect(button.getAttribute("aria-expanded")).toBe("false");
  });

  it("does not mark suggestion or hover dropdowns as menu buttons", () => {
    const input = document.createElement("input");
    const link = document.createElement("a");
    document.body.append(input, link);

    Utils.generateDropdown(input, () => {}, true);
    Utils.generateDropdown(link, () => {}, false, { trigger: "mouseenter" });

    expect(input.hasAttribute("aria-haspopup")).toBe(false);
    expect(link.hasAttribute("aria-haspopup")).toBe(false);
  });
});

/**
 * A split button item, shaped like the JSON SplitButtonEvent produces.
 */
function splitButtonItem() {
  const subItem = {
    type: "ITEM",
    displayName: "Edit and replay",
    event: { url: "replay", type: "GET" },
  };
  return {
    type: "ITEM",
    displayName: "Replay",
    semantic: "BUILD",
    event: {
      event: { url: "replay/rebuild", type: "GET" },
      actions: [subItem],
    },
    subMenu: { items: [subItem] },
  };
}

describe("split buttons", () => {
  it("renders as a split button in the app bar", () => {
    const element = Templates.menuItem(splitButtonItem(), "jenkins-button");

    expect(element.classList.contains("jenkins-split-button")).toBe(true);
    expect(element.children).toHaveLength(2);
    expect(element.firstElementChild.getAttribute("href")).toBe(
      "replay/rebuild",
    );
  });

  it("renders only the primary action in a dropdown", () => {
    const dropdown = Utils.generateDropdownItems([splitButtonItem()]);

    expect(dropdown.querySelector(".jenkins-split-button")).toBeNull();
    expect(dropdown.querySelector(".jenkins-button")).toBeNull();
    expect(dropdown.children).toHaveLength(1);

    const item = dropdown.firstElementChild;
    expect(item.classList.contains("jenkins-dropdown__item")).toBe(true);
    expect(item.classList.contains("jenkins-!-build-color")).toBe(true);
    expect(item.getAttribute("href")).toBe("replay/rebuild");
    expect(item.querySelector(".jenkins-dropdown__item__chevron")).toBeNull();
    expect(item._tippy).toBeUndefined();
  });
});

/**
 * Draws an element as the server draws the buttons of an app bar, which bindMenuItem then sets up
 */
function drawn(html) {
  const container = document.createElement("div");
  container.innerHTML = html.trim();
  document.body.appendChild(container);
  return container.firstElementChild;
}

describe("Templates.bindMenuItem", () => {
  afterEach(() => {
    document.body.innerHTML = "";
    vi.unstubAllGlobals();
  });

  it("leaves a link as it is", () => {
    const element = drawn(`<a class="jenkins-button" href="/a/b">B</a>`);
    const html = element.outerHTML;

    expect(
      Templates.bindMenuItem(
        element,
        { type: "ITEM", displayName: "B", event: { url: "b", type: "GET" } },
        "jenkins-button",
        "/a/",
      ),
    ).toBe(element);
    expect(element.outerHTML).toBe(html);
  });

  it("posts to the target of a POST link", () => {
    vi.stubGlobal("crumb", { wrap: (headers) => headers });
    const fetch = vi.fn(() => new Promise(() => {}));
    vi.stubGlobal("fetch", fetch);
    const element = drawn(`<button type="button">Build Now</button>`);

    Templates.bindMenuItem(
      element,
      { displayName: "Build Now", event: { url: "build", type: "POST" } },
      "jenkins-button",
      "/jenkins/job/a/",
    );
    element.click();

    expect(fetch).toHaveBeenCalledWith("/jenkins/job/a/build", {
      method: "post",
      headers: {},
    });
  });

  it("asks for confirmation, then posts with the crumb", async () => {
    const confirm = vi.fn(() => Promise.resolve());
    vi.stubGlobal("dialog", { confirm });
    const appendToForm = vi.fn();
    vi.stubGlobal("crumb", { appendToForm });
    const submit = vi
      .spyOn(HTMLFormElement.prototype, "submit")
      .mockImplementation(() => {});
    const element = drawn(`<button type="button">Delete</button>`);

    Templates.bindMenuItem(
      element,
      {
        displayName: "Delete",
        semantic: "DESTRUCTIVE",
        event: {
          title: "Delete the job?",
          description: "It cannot be undone",
          postTo: "doDelete",
          okText: "Delete",
        },
      },
      "jenkins-button",
      "/jenkins/job/a/",
    );
    element.click();
    await Promise.resolve();

    expect(confirm).toHaveBeenCalledWith("Delete the job?", {
      message: "It cannot be undone",
      type: "destructive",
      okText: "Delete",
    });
    const form = document.querySelector("form");
    expect(form.getAttribute("action")).toBe("/jenkins/job/a/doDelete");
    expect(appendToForm).toHaveBeenCalledWith(form);
    expect(submit).toHaveBeenCalled();
    submit.mockRestore();
  });

  it("sets the attributes of a JavaScript action and loads its script", () => {
    const element = drawn(`<button type="button">Rename</button>`);

    Templates.bindMenuItem(
      element,
      {
        displayName: "Rename",
        event: {
          attributes: { type: "dialog-opener", "dialog-url": "confirmRename" },
          javascriptUrl: "/jenkins/static/abc/rename.js",
        },
      },
      "jenkins-button",
      "/jenkins/job/a/",
    );

    expect(element.dataset.type).toBe("dialog-opener");
    expect(element.dataset.dialogUrl).toBe("/jenkins/job/a/confirmRename");
    expect(element.dataset.baseUrl).toBe("/jenkins/job/a/");
    expect(
      document.querySelector('script[src="/jenkins/static/abc/rename.js"]'),
    ).not.toBeNull();
  });

  it("sets up both parts of a split button", () => {
    const element = drawn(
      `<div class="jenkins-split-button"><button type="button">Replay</button><button type="button"></button></div>`,
    );
    const item = splitButtonItem();
    item.event.event = { url: "replay/rebuild", type: "POST" };
    vi.stubGlobal("crumb", { wrap: (headers) => headers });
    const fetch = vi.fn(() => new Promise(() => {}));
    vi.stubGlobal("fetch", fetch);

    Templates.bindMenuItem(
      element,
      item,
      "jenkins-button",
      "/jenkins/job/a/1/",
    );
    element.firstElementChild.click();

    expect(fetch).toHaveBeenCalledWith(
      "/jenkins/job/a/1/replay/rebuild",
      expect.anything(),
    );
    expect(element.firstElementChild._tippy).toBeUndefined();
    expect(element.lastElementChild._tippy.props.theme).toBe("dropdown");
    expect(element.lastElementChild.getAttribute("aria-haspopup")).toBe("menu");
  });

  it("opens the menu of a dropdown button", () => {
    const element = drawn(`<button type="button">Feeds</button>`);
    const subItem = {
      type: "ITEM",
      displayName: "All",
      event: { url: "rssAll", type: "GET" },
    };

    Templates.bindMenuItem(
      element,
      {
        type: "ITEM",
        displayName: "Feeds",
        event: { actions: [subItem] },
        subMenu: { items: [subItem] },
      },
      "jenkins-button",
      "/jenkins/",
    );

    expect(element._tippy.props.theme).toBe("dropdown");
  });
});

describe("Templates.menuItem", () => {
  it("draws and sets up a split button, as before", () => {
    const element = Templates.menuItem(
      splitButtonItem(),
      "jenkins-button",
      "/jenkins/job/a/1/",
    );

    const [primary, chevron] = element.children;
    expect(primary.tagName).toBe("A");
    expect(primary.getAttribute("href")).toBe(
      "/jenkins/job/a/1/replay/rebuild",
    );
    expect([...primary.classList]).toEqual([
      "jenkins-button",
      "jenkins-!-build-color",
    ]);
    expect(primary.textContent.trim()).toBe("Replay");
    expect([...chevron.classList]).toEqual([
      "jenkins-button",
      "jenkins-!-build-color",
    ]);
    expect(chevron.querySelector("svg path").getAttribute("d")).toBe(
      "M112 184l144 144 144-144",
    );
    expect(element.lastElementChild._tippy.props.theme).toBe("dropdown");
  });

  it("sets up nothing for a dropdown item with a menu, which drills down", () => {
    const subItem = {
      type: "ITEM",
      displayName: "All",
      event: { url: "rssAll", type: "GET" },
    };
    const element = Templates.menuItem({
      type: "ITEM",
      displayName: "Feeds",
      event: { actions: [subItem] },
      subMenu: { items: [subItem] },
    });

    expect(element._tippy).toBeUndefined();
    expect(
      element.querySelector(".jenkins-dropdown__item__chevron"),
    ).not.toBeNull();
  });

  it("posts from a dropdown item, as before", () => {
    vi.stubGlobal("crumb", { wrap: (headers) => headers });
    const fetch = vi.fn(() => new Promise(() => {}));
    vi.stubGlobal("fetch", fetch);

    const element = Templates.menuItem(
      { displayName: "Build Now", event: { url: "build", type: "POST" } },
      "jenkins-dropdown__item",
      "/jenkins/job/a/",
    );
    element.click();

    expect(element.getAttribute("role")).toBe("menuitem");
    expect(fetch).toHaveBeenCalledWith("/jenkins/job/a/build", {
      method: "post",
      headers: {},
    });
    vi.unstubAllGlobals();
  });
});
