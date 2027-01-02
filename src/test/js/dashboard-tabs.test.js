import { beforeEach, describe, expect, it } from "vitest";
import { initTabs } from "@/pages/dashboard/tabs";

describe("dashboard tabs", () => {
  let tabs;

  beforeEach(() => {
    document.body.innerHTML = `<div class="app-dashboard-tabs"></div>`;
    tabs = document.querySelector(".app-dashboard-tabs");
    // jsdom lays nothing out, so the tabs overflow by these sizes
    Object.defineProperty(tabs, "scrollWidth", { value: 2000 });
    Object.defineProperty(tabs, "clientWidth", { value: 500 });
    initTabs(tabs);
  });

  function wheel(deltaY, deltaMode) {
    const event = new WheelEvent("wheel", {
      deltaY,
      deltaMode,
      cancelable: true,
    });
    tabs.dispatchEvent(event);
    return event;
  }

  it("scrolls sideways by the pixels a wheel moves", () => {
    const event = wheel(100, WheelEvent.DOM_DELTA_PIXEL);

    expect(tabs.scrollLeft).toBe(100);
    expect(event.defaultPrevented).toBe(true);
  });

  it("scrolls sideways by lines, as some browsers measure a mouse wheel", () => {
    wheel(3, WheelEvent.DOM_DELTA_LINE);

    expect(tabs.scrollLeft).toBe(48);
  });

  it("scrolls sideways by the width of the tabs for each page", () => {
    wheel(1, WheelEvent.DOM_DELTA_PAGE);

    expect(tabs.scrollLeft).toBe(500);
  });

  it("leaves zooming with Ctrl and the wheel to the browser", () => {
    const event = new WheelEvent("wheel", {
      deltaY: 100,
      ctrlKey: true,
      cancelable: true,
    });
    tabs.dispatchEvent(event);

    expect(tabs.scrollLeft).toBe(0);
    expect(event.defaultPrevented).toBe(false);
  });
});
