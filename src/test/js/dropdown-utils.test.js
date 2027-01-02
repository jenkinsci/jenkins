import { beforeAll, describe, expect, it } from "vitest";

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
 * Builds the children of a dropdown container, mirroring the template that
 * lib/layout/dropdowns/submenu.jelly renders.
 */
function submenuTemplates(attributes = "") {
  const container = document.createElement("div");
  container.innerHTML = `
    <template data-dropdown-type="SUBMENU"
              data-dropdown-text="History"
              ${attributes}>
      <template data-dropdown-type="CUSTOM"><b class="custom">Custom</b></template>
      <template data-dropdown-type="ITEM"
                data-dropdown-text="Latest"
                data-dropdown-href="/history/latest"></template>
    </template>
  `;
  return container.children;
}

function stubDrillDown(matches) {
  window.matchMedia = () => ({ matches });
}

describe("submenus", () => {
  const HREF = `data-dropdown-href="/history"`;

  it("links the item and shows its badge next to the submenu", () => {
    stubDrillDown(false);
    const items = Utils.convertHtmlToItems(
      submenuTemplates(HREF + BADGE_ATTRIBUTES),
    );
    const item = Utils.generateDropdownItems(items).firstElementChild;

    expect(item.tagName).toBe("A");
    expect(item.getAttribute("href")).toBe("/history");
    expect(
      item.querySelector(".jenkins-dropdown__item__badge").textContent,
    ).toBe("1");
    expect(
      item.querySelector(".jenkins-dropdown__item__chevron"),
    ).not.toBeNull();

    const subMenu = item._tippy.props.content;
    expect(subMenu.querySelector(".custom")).not.toBeNull();
    expect(subMenu.querySelector("a").getAttribute("href")).toBe(
      "/history/latest",
    );
  });

  it("stays a button without a badge when neither is given", () => {
    stubDrillDown(false);
    const items = Utils.convertHtmlToItems(submenuTemplates());
    const item = Utils.generateDropdownItems(items).firstElementChild;

    expect(item.tagName).toBe("BUTTON");
    expect(item.querySelector(".jenkins-dropdown__item__badge")).toBeNull();
    expect(item._tippy).toBeDefined();
  });

  /**
   * Opens a dropdown and returns a function that drills down into its submenu
   */
  function openDropdown(attributes, { matches = true, pointerType } = {}) {
    stubDrillDown(matches);
    const button = document.createElement("button");
    document.body.replaceChildren(button);
    const items = Utils.convertHtmlToItems(submenuTemplates(attributes));
    Utils.generateDropdown(
      button,
      (instance) => instance.setContent(Utils.generateDropdownItems(items)),
      true,
    );
    const item = button._tippy.props.content.firstElementChild;

    return () => {
      document
        .querySelectorAll("[data-tippy-root]")
        .forEach((root) => root.remove());
      button._tippy.show();
      const click = new MouseEvent("click", {
        bubbles: true,
        cancelable: true,
      });
      Object.defineProperty(click, "pointerType", { value: pointerType });
      item.dispatchEvent(click);
      const back = document.querySelector(".jenkins-dropdown__item__back");
      return { click, subMenu: back?.closest(".jenkins-dropdown") };
    };
  }

  it("offers the link inside the submenu when drilling down", () => {
    const { click, subMenu } = openDropdown(HREF)();

    expect(click.defaultPrevented).toBe(true);
    expect(
      Array.from(subMenu.querySelectorAll("a")).map((a) =>
        a.getAttribute("href"),
      ),
    ).toEqual(["/history", "/history/latest"]);
  });

  it("does not add a link when drilling down without one", () => {
    const { subMenu } = openDropdown()();

    expect(subMenu.querySelectorAll("a")).toHaveLength(1);
  });

  it("drills down on touch even if the device can hover", () => {
    const { click, subMenu } = openDropdown(HREF, {
      matches: false,
      pointerType: "touch",
    })();

    expect(click.defaultPrevented).toBe(true);
    expect(subMenu.querySelectorAll("a")).toHaveLength(2);
  });

  it("follows the link on a mouse click", () => {
    const { click, subMenu } = openDropdown(HREF, {
      matches: false,
      pointerType: "mouse",
    })();

    expect(click.defaultPrevented).toBe(false);
    expect(subMenu).toBeUndefined();
  });

  it("ignores elements that are not dropdown items", () => {
    stubDrillDown(false);
    const children = submenuTemplates(HREF);
    children[0].content.append(
      document.createElement("script"),
      document.createElement("a"),
    );

    const items = Utils.convertHtmlToItems(children);

    expect(items[0].subMenu.items.map((item) => item.type)).toEqual([
      "CUSTOM",
      "ITEM",
    ]);
    expect(Utils.generateDropdownItems(items).children).toHaveLength(1);
  });

  it("keeps custom contents when drilling down again", () => {
    const drillDown = openDropdown(HREF);

    expect(drillDown().subMenu.querySelector(".custom")).not.toBeNull();
    expect(drillDown().subMenu.querySelector(".custom")).not.toBeNull();
  });
});
