import { beforeAll, describe, expect, it, vi } from "vitest";
import Skeleton from "@/components/skeleton";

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

describe("skeleton", () => {
  beforeAll(() => Skeleton.init());

  it("removes the placeholders and keeps the content", () => {
    render(`
      <div class="jenkins-side-panel-skeleton"></div>
      <div class="jenkins-form-skeleton"></div>
      <form></form>`);

    expect(Array.from(document.body.children, (e) => e.tagName)).toEqual([
      "FORM",
    ]);
  });
});
