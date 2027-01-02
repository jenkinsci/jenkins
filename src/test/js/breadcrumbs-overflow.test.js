import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import computeBreadcrumbs from "@/components/header/breadcrumbs-overflow";

describe("computeBreadcrumbs", () => {
  beforeEach(() => {
    document.body.innerHTML = "";
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("does not throw when breadcrumbs bar is absent", () => {
    document.body.innerHTML = "<div></div>";
    expect(() => computeBreadcrumbs()).not.toThrow();
  });

  it("does not throw when breadcrumb item is absent even if bar exists", () => {
    document.body.innerHTML = '<div id="breadcrumbBar"></div>';
    expect(() => computeBreadcrumbs()).not.toThrow();
  });

  it("does not throw when breadcrumb item is absent during overflow", () => {
    document.body.innerHTML = '<div id="breadcrumbBar"></div>';
    const bar = document.querySelector("#breadcrumbBar");
    Object.defineProperty(bar, "scrollWidth", {
      configurable: true,
      get: () => 500,
    });
    Object.defineProperty(bar, "offsetWidth", {
      configurable: true,
      get: () => 300,
    });

    expect(() => computeBreadcrumbs()).not.toThrow();
  });

  it("collapses an ancestor when the breadcrumb list overflows by a fraction of a pixel", () => {
    document.body.innerHTML = `
      <div id="breadcrumbBar">
        <ol id="breadcrumbs">
          <li class="jenkins-breadcrumbs__list-item"><a href="/">Dashboard</a></li>
          <li class="jenkins-breadcrumbs__list-item" data-type="breadcrumb-item">
            <a href="/job/folder/">Folder</a>
          </li>
          <li class="jenkins-breadcrumbs__list-item" data-type="breadcrumb-item">
            <span>Configuration</span>
          </li>
        </ol>
      </div>
    `;
    vi.stubGlobal("Behaviour", { applySubtree: () => {} });
    const bar = document.querySelector("#breadcrumbBar");
    const list = document.querySelector("#breadcrumbs");
    const folder = list.querySelector("[data-type='breadcrumb-item']");
    Object.defineProperties(bar, {
      scrollWidth: { value: 300 },
      offsetWidth: { value: 300 },
    });
    bar.getBoundingClientRect = () => ({ width: 300 });
    list.getBoundingClientRect = () => ({
      width: folder.classList.contains("jenkins-hidden") ? 280 : 300.25,
    });

    computeBreadcrumbs();

    expect(folder.classList.contains("jenkins-hidden")).toBe(true);
    expect(list.lastElementChild.classList.contains("jenkins-hidden")).toBe(
      false,
    );
  });

  it("removes overflow button when breadcrumbs bar does not overflow", () => {
    document.body.innerHTML = `
      <div id="breadcrumbBar">
        <ol class="jenkins-breadcrumbs">
          <li class="jenkins-breadcrumbs__list-item"><a href="/">Dashboard</a></li>
          <li class="jenkins-breadcrumbs__list-item"><button class="jenkins-button">...</button></li>
        </ol>
      </div>
    `;

    computeBreadcrumbs();

    const overflowBtn = document.querySelector(
      ".jenkins-breadcrumbs__list-item .jenkins-button",
    );
    expect(overflowBtn).toBeNull();
  });
});
