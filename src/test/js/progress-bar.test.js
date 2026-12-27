import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import ProgressBar from "@/components/progress-bar";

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

describe("progress bar", () => {
  beforeAll(() => ProgressBar.init());

  afterEach(() => vi.unstubAllGlobals());

  it.each([
    [`href="/job/a/1/console"`, "/job/a/1/console"],
    ["", "/current"],
  ])("with %s goes to %s when clicked", (attributes, location) => {
    vi.stubGlobal("location", "/current");
    render(`<div class="app-progress-bar" ${attributes}></div>`);

    document.querySelector(".app-progress-bar").click();

    expect(window.location).toBe(location);
  });
});
