import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import computeBreadcrumbs from "@/components/header/breadcrumbs-overflow";

vi.mock("@/components/header/actions-touch", () => ({ default: vi.fn() }));
vi.mock("@/components/header/breadcrumbs-overflow", () => ({
  default: vi.fn(),
}));

describe("header overflow", () => {
  let listeners;

  beforeEach(() => {
    vi.resetModules();
    vi.clearAllMocks();
    document.body.innerHTML =
      '<header class="jenkins-header"><div id="breadcrumbBar"></div></header>';
    listeners = vi.spyOn(window, "addEventListener");
  });

  afterEach(() => {
    for (const [event, listener] of listeners.mock.calls) {
      window.removeEventListener(event, listener);
    }
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    document.body.replaceChildren();
  });

  it("initializes and handles viewport resizes without ResizeObserver", async () => {
    vi.stubGlobal("ResizeObserver", undefined);
    vi.stubGlobal("innerWidth", 800);

    await import("@/components/header");

    expect(computeBreadcrumbs).toHaveBeenCalledTimes(1);
    vi.stubGlobal("innerWidth", 700);
    window.dispatchEvent(new Event("resize"));
    expect(computeBreadcrumbs).toHaveBeenCalledTimes(2);
  });

  it("recomputes when the breadcrumb bar shrinks without a window resize", async () => {
    const bar = document.querySelector("#breadcrumbBar");
    let width = 400;
    bar.getBoundingClientRect = () => ({ width });
    let notify;
    const observe = vi.fn();
    vi.stubGlobal(
      "ResizeObserver",
      class {
        constructor(callback) {
          notify = callback;
        }
        observe = observe;
      },
    );

    await import("@/components/header");

    expect(observe).toHaveBeenCalledWith(bar);
    notify();
    expect(computeBreadcrumbs).toHaveBeenCalledTimes(1);
    width -= 15;
    notify();
    expect(computeBreadcrumbs).toHaveBeenCalledTimes(2);
  });
});
