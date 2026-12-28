import { beforeAll, describe, expect, it, vi } from "vitest";
import ShowDetails from "@/components/show-details";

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

describe("show details", () => {
  beforeAll(() => ShowDetails.init());

  it("replaces the link with the details", () => {
    globalThis.layoutUpdateCallback = { call: vi.fn() };
    render(`
      <a href="#" class="showDetails">Detail...</a>
      <pre style="display: none">Stack trace</pre>`);

    document.querySelector("a").click();

    expect(document.querySelector("a").style.display).toBe("none");
    expect(document.querySelector("pre").style.display).toBe("block");
    expect(layoutUpdateCallback.call).toHaveBeenCalledOnce();
  });
});
