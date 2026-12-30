import { beforeAll, describe, expect, it, vi } from "vitest";
import Checkbox from "@/components/checkbox";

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

describe("checkbox", () => {
  beforeAll(() => Checkbox.init());

  it("toggles the checkbox before the label", () => {
    render(`
      <input type="checkbox" id="other" />
      <input type="checkbox" id="own" />
      <span></span>
      <label class="attach-previous">Name</label>`);
    const label = document.querySelector("label");

    label.click();
    expect(document.querySelector("#own").checked).toBe(true);
    expect(document.querySelector("#other").checked).toBe(false);

    label.click();
    expect(document.querySelector("#own").checked).toBe(false);
  });

  it("tightens the spacing of form items with a checkbox", () => {
    render(`
      <div class="jenkins-form-item" id="checkbox">
        <div><span class="jenkins-checkbox"></span></div>
      </div>
      <div class="jenkins-form-item" id="optional">
        <div class="optional-block-start"><input type="checkbox" /></div>
      </div>
      <div class="jenkins-form-item" id="text"><input type="text" /></div>`);

    window.dispatchEvent(new Event("load"));

    expect(
      Array.from(
        document.querySelectorAll(".jenkins-form-item--tight"),
        (e) => e.id,
      ),
    ).toEqual(["checkbox", "optional"]);
  });
});
