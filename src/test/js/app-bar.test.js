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
