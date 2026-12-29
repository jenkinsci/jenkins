import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import HeteroList from "@/components/dropdowns/hetero-list";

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

describe("hetero list", () => {
  beforeAll(() => {
    globalThis.Behaviour = { applySubtree: vi.fn() };
    globalThis.isInsideRemovable = () => false;
    globalThis.layoutUpdateCallback = { call: vi.fn() };
    globalThis.registerSortableDragDrop = () => false;
    globalThis.renderOnDemand = (element, callback) => callback();
    HeteroList.init();
  });

  afterEach(() => vi.restoreAllMocks());

  function stubLayout({ top, height }) {
    const stickers = { "jenkins-breadcrumbs": 50, "bottom-sticker": 70 };
    window.innerHeight = 1000;
    document.documentElement.scrollTop = 200;
    vi.spyOn(Element.prototype, "clientHeight", "get").mockImplementation(
      function () {
        return stickers[this.id || this.className] || 0;
      },
    );
    vi.spyOn(HTMLElement.prototype, "offsetHeight", "get").mockReturnValue(
      height,
    );
    vi.spyOn(Element.prototype, "getBoundingClientRect").mockReturnValue({
      top,
    });
  }

  it.each([
    ["stays put when the new item is visible", 100, 300, 200],
    ["scrolls just enough to clear the bottom bar", 900, 300, 470],
    ["scrolls to the top of an item taller than the page", 900, 2000, 1050],
  ])("%s", (name, top, height, scrollTop) => {
    render(`
      <div class="jenkins-breadcrumbs"></div>
      <div class="hetero-list-container">
        <div class="repeatable-insertion-point"></div>
        <div class="prototypes">
          <div title="Shell" descriptorId="shell"></div>
        </div>
        <div><button class="hetero-list-add">Add</button></div>
      </div>
      <div id="bottom-sticker"></div>`);
    stubLayout({ top, height });

    document.querySelector(".hetero-list-add").click();
    document.querySelector(".jenkins-dropdown__item").click();

    expect(
      document.querySelectorAll(".repeated-chunk[descriptorId='shell']"),
    ).toHaveLength(1);
    expect(document.documentElement.scrollTop).toBe(scrollTop);
  });
});
