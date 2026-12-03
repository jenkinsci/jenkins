import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  layoutBuildColumns,
  observeBuildColumns,
} from "@/pages/project/build-columns";

const PADDING = 44;
const MAX_WIDTH = 500;
const SUMMARY_WIDTH = 140;

function summary() {
  return `<div class="summary" style="min-width: 96px"></div>`;
}

function entry(id, content = "") {
  return `
    <div page-entry-id="${id}">
      <div class="app-build-item--columns">
        <div class="app-build-item__column">#${id}</div>
        <div class="app-build-item__column" style="max-width: ${MAX_WIDTH}px; padding-left: 22px; padding-right: 22px; border-left-width: 0px; border-right-width: 0px">${content}</div>
      </div>
    </div>`;
}

function columnBasis(container, id) {
  return container
    .querySelector(`[page-entry-id="${id}"]`)
    .querySelectorAll(".app-build-item__column")[1].style.flexBasis;
}

describe("build columns", () => {
  let container;
  let summaryWidth;
  let availableWidth;

  beforeEach(() => {
    container = document.createElement("div");
    document.body.append(container);
    summaryWidth = SUMMARY_WIDTH;
    availableWidth = 2000;

    vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(
      function () {
        const width = this.classList?.contains(
          "app-build-item__column--primary",
        )
          ? MAX_WIDTH
          : this.querySelector(".summary")
            ? summaryWidth
            : this.childElementCount === 0 && this.textContent === ""
              ? PADDING
              : 100;

        return { width };
      },
    );

    vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockImplementation(
      () => availableWidth,
    );
  });

  afterEach(() => {
    container.remove();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("offers new shrinkable content all the room, then fits it", () => {
    container.innerHTML = entry(1, summary());

    expect(layoutBuildColumns(container)).toBe(true);
    expect(columnBasis(container, 1)).toBe(`${MAX_WIDTH}px`);

    expect(layoutBuildColumns(container)).toBe(false);
    expect(columnBasis(container, 1)).toBe(`${SUMMARY_WIDTH}px`);
  });

  it("doesn't size a column by the padding of its empty cells", () => {
    container.innerHTML = entry(1) + entry(2);

    expect(layoutBuildColumns(container)).toBe(false);
    expect(layoutBuildColumns(container)).toBe(false);

    container.insertAdjacentHTML("afterbegin", entry(3, summary()));

    expect(layoutBuildColumns(container)).toBe(true);
    expect(columnBasis(container, 3)).toBe(`${MAX_WIDTH}px`);

    expect(layoutBuildColumns(container)).toBe(false);
    expect(columnBasis(container, 3)).toBe(`${SUMMARY_WIDTH}px`);
    expect(columnBasis(container, 1)).toBe(`${SUMMARY_WIDTH}px`);
  });

  it("offers all the room to a cell that was empty when its entry was first seen", () => {
    container.innerHTML = entry(1) + entry(2);

    expect(layoutBuildColumns(container)).toBe(false);

    container
      .querySelector(`[page-entry-id="1"]`)
      .querySelectorAll(".app-build-item__column")[1].innerHTML = summary();

    expect(layoutBuildColumns(container)).toBe(true);
    expect(columnBasis(container, 1)).toBe(`${MAX_WIDTH}px`);

    expect(layoutBuildColumns(container)).toBe(false);
    expect(columnBasis(container, 1)).toBe(`${SUMMARY_WIDTH}px`);
  });

  it("only asks to remeasure content that hasn't rendered once", () => {
    summaryWidth = PADDING;
    container.innerHTML = entry(1, summary());

    expect(layoutBuildColumns(container)).toBe(true);
    expect(layoutBuildColumns(container)).toBe(false);
    expect(columnBasis(container, 1)).toBe(`${MAX_WIDTH}px`);
  });

  it("keeps plugin columns visible when the primary column is capped", () => {
    availableWidth = 700;

    container.innerHTML = `
      <div page-entry-id="1">
        <div class="app-build-item--columns">
          <div
            class="app-build-item__column app-build-item__column--primary"
            style="max-width: ${MAX_WIDTH}px"
          >
            <div style="min-width: 100px">#1</div>
          </div>

          <div
            class="app-build-item__column"
            style="max-width: ${MAX_WIDTH}px; padding-left: 22px; padding-right: 22px"
          >
            ${summary()}
          </div>

          <div class="app-temporary-list__item__actions"></div>
        </div>
      </div>
    `;

    layoutBuildColumns(container);
    layoutBuildColumns(container);

    const columns = container.querySelectorAll(".app-build-item__column");

    expect(columns).toHaveLength(2);
    expect(columns[0].style.flexBasis).toBe(`${MAX_WIDTH}px`);
    expect(
      columns[1].classList.contains("app-build-item__column--hidden"),
    ).toBe(false);
    expect(columns[1].style.flexBasis).toBe(`${SUMMARY_WIDTH}px`);
  });

  it("settles without any further changes to the contents", async () => {
    const frames = [];

    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe() {}
      },
    );

    vi.stubGlobal("requestAnimationFrame", (callback) => frames.push(callback));

    observeBuildColumns(container);
    container.innerHTML = entry(1, summary());
    container.append(document.createElement("div"));

    await Promise.resolve();

    // Laid out in the next frame, once for all the changes made before it
    expect(frames).toHaveLength(1);

    frames.shift()();

    expect(columnBasis(container, 1)).toBe(`${MAX_WIDTH}px`);

    while (frames.length > 0) {
      frames.shift()();
    }

    expect(columnBasis(container, 1)).toBe(`${SUMMARY_WIDTH}px`);
    expect(frames).toHaveLength(0);
  });
});
