import copyButtonSource from "../../../core/src/main/resources/lib/layout/copyButton/copyButton.js?raw";
import { beforeEach, describe, expect, it, vi } from "vitest";

describe("copyButton", () => {
  let writeText;
  let output;

  beforeEach(() => {
    let apply;
    globalThis.Behaviour = {
      specify: (selector, id, priority, fn) => {
        apply = fn;
      },
    };
    globalThis.isSecureContext = true;
    writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, "clipboard", {
      value: { writeText },
      configurable: true,
    });

    document.body.innerHTML = `
      <pre id="out"></pre>
      <button class="jenkins-copy-button" ref="out"></button>`;
    output = document.getElementById("out");
    // jsdom has no layout, so it does not implement innerText
    Object.defineProperty(output, "innerText", { value: "line 2\n" });

    // indirect eval, so that the script runs in the global scope
    (0, eval)(copyButtonSource);
    apply(document.querySelector(".jenkins-copy-button"));
  });

  it("copies the text of the referenced element", () => {
    document.querySelector(".jenkins-copy-button").click();

    expect(writeText).toHaveBeenCalledWith("line 2\n");
  });

  it("includes progressive output that is hidden from the page", () => {
    output.getHiddenText = () => "line 1\n";

    document.querySelector(".jenkins-copy-button").click();

    expect(writeText).toHaveBeenCalledWith("line 1\nline 2\n");
  });
});
