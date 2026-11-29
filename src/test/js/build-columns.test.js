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

  beforeEach(() => {
    container = document.createElement("div");
    document.body.append(container);
    summaryWidth = SUMMARY_WIDTH;
    vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(
      function () {
        const width = this.querySelector(".summary")
          ? summaryWidth
          : this.childElementCount === 0 && this.textContent === ""
            ? PADDING
            : 100;
        return { width };
      },
    );
    vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(2000);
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

  it("fits the columns against the row with the widest actions", () => {
    const row = (id, actionsWidth) => `
      <div page-entry-id="${id}">
        <div class="app-build-item--columns">
          <div class="app-build-item__column">#${id}</div>
          <div class="app-build-item__column">details</div>
          <div class="app-temporary-list__item__actions" data-width="${actionsWidth}"></div>
        </div>
      </div>`;
    vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(
      function () {
        return { width: this.dataset.width ? Number(this.dataset.width) : 100 };
      },
    );
    vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(260);
    const detailsHidden = (id) =>
      container
        .querySelector(`[page-entry-id="${id}"]`)
        .querySelectorAll(".app-build-item__column")[1]
        .classList.contains("app-build-item__column--hidden");

    container.innerHTML = row(1, 40);
    layoutBuildColumns(container);
    expect(detailsHidden(1)).toBe(false);

    // A later row's wider actions leave no room for the column in that row, so
    // it's hidden in every row to keep them lined up
    container.innerHTML = row(1, 40) + row(2, 200);
    layoutBuildColumns(container);
    expect(detailsHidden(1)).toBe(true);
    expect(detailsHidden(2)).toBe(true);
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
