import { beforeAll, describe, expect, it, vi } from "vitest";
import AppBar from "@/components/app-bar";

const rules = vi.hoisted(() => []);

vi.mock("@/util/behavior-shim", () => ({
  default: {
    applySubtree: vi.fn(),
    specify: (selector, id, priority, behavior) =>
      rules.push({ selector, behavior }),
  },
}));

function render(html) {
  document.body.innerHTML = html;
  rules.forEach(({ selector, behavior }) =>
    document.querySelectorAll(selector).forEach(behavior),
  );
}

describe("bottom app bar", () => {
  let observer;

  beforeAll(() => {
    globalThis.IntersectionObserver = class {
      constructor(callback, options) {
        observer = this;
        this.callback = callback;
        this.root = options.root;
      }

      observe(element) {
        this.element = element;
      }
    };
    AppBar.init();
  });

  it("shows a shadow only while stuck to the bottom", () => {
    render(`<div class="jenkins-bottom-app-bar__shadow"></div>`);
    const { callback, element } = observer;
    const stuck = () =>
      element.classList.contains("jenkins-bottom-app-bar__shadow--stuck");

    callback([{ target: element, intersectionRatio: 0.5 }]);
    expect(stuck()).toBe(true);

    callback([{ target: element, intersectionRatio: 1 }]);
    expect(stuck()).toBe(false);
  });

  it("follows the scrolling of its dialog, or else the page", () => {
    render(`<div class="jenkins-bottom-app-bar__shadow"></div>`);
    expect(observer.root).toBeNull();

    render(
      `<dialog><div class="jenkins-bottom-app-bar__shadow"></div></dialog>`,
    );
    expect(observer.root).toBe(document.querySelector("dialog"));
  });
});

// The behaviours are registered once, by the set-up of "bottom app bar" above
describe("app bar", () => {
  const item = (displayName, url) => ({
    type: "ITEM",
    displayName,
    group: { order: 1 },
    event: { type: "GET", url },
  });

  it("draws only the buttons the server did not, in their places", () => {
    const template = {
      items: [
        item("First", "first"),
        { ...item("Second"), event: { attributes: {}, javascriptUrl: null } },
        item("Third", "third"),
      ],
      url: "/jenkins/job/a/",
    };
    render(
      `<div id="bar"><a class="jenkins-button" href="/jenkins/job/a/first" data-app-bar-index="0">First</a>` +
        `<a class="jenkins-button" href="/jenkins/job/a/third" data-app-bar-index="2">Third</a>` +
        `<button data-type="auto-overflow"></button><template>${JSON.stringify(template)}</template></div>`,
    );

    const buttons = Array.from(
      document.querySelectorAll("#bar .jenkins-button"),
    );
    expect(buttons.map((b) => b.textContent.trim())).toEqual([
      "First",
      "Second",
      "Third",
    ]);
  });

  it("adds what a button drawn by the server does", () => {
    const template = {
      items: [
        {
          ...item("Build Now"),
          event: { url: "build", type: "POST" },
        },
      ],
      url: "/jenkins/job/a/",
    };
    render(
      `<div id="bar"><button type="button" class="jenkins-button" data-app-bar-index="0">Build Now</button>` +
        `<button data-type="auto-overflow"></button><template>${JSON.stringify(template)}</template></div>`,
    );
    globalThis.crumb = { wrap: (headers) => headers };
    const fetch = vi.fn(() => new Promise(() => {}));
    vi.stubGlobal("fetch", fetch);

    document.querySelector("[data-app-bar-index]").click();

    expect(document.querySelectorAll("#bar .jenkins-button")).toHaveLength(1);
    expect(fetch).toHaveBeenCalledWith("/jenkins/job/a/build", {
      method: "post",
      headers: {},
    });
    vi.unstubAllGlobals();
  });

  it("draws every button when the server drew none", () => {
    const template = {
      items: [item("First", "first")],
      url: "/jenkins/job/a/",
    };
    render(
      `<div id="bar"><button data-type="auto-overflow"></button><template>${JSON.stringify(template)}</template></div>`,
    );

    expect(
      Array.from(document.querySelectorAll("#bar .jenkins-button")).map((b) =>
        b.textContent.trim(),
      ),
    ).toEqual(["First"]);
  });
});
