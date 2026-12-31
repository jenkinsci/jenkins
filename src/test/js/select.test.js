/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import selectSource from "../../../core/src/main/resources/lib/form/select/select.js?raw";
import { beforeEach, describe, expect, it, vi } from "vitest";

/**
 * hudson-behavior.js and select.js are classic scripts, so evaluate them in the
 * global scope and run the behaviour select.js registers against the select.
 */
function loadSelect() {
  let apply;
  globalThis.Behaviour = {
    register: () => {},
    specify: (selector, id, priority, fn) => {
      if (selector === "SELECT.select") {
        apply = fn;
      }
    },
    applySubtree: () => {},
  };
  // indirect eval, so that the top level `var`s and functions become globals
  (0, eval)(hudsonBehaviorSource);
  (0, eval)(selectSource);
  globalThis.crumb = { wrap: (headers) => headers };
  return apply;
}

describe("select with a fill method", () => {
  let apply;

  const items = {
    values: [
      { name: "Default", value: "" },
      { name: "claude", value: "claude" },
      { name: "local", value: "local" },
    ],
  };

  beforeEach(() => {
    apply = loadSelect();
    globalThis.fetch = vi.fn(() =>
      Promise.resolve({ ok: true, json: () => Promise.resolve(items) }),
    );
  });

  /** Lets the pending fetch and json promises run. */
  function settle() {
    return new Promise((resolve) => setTimeout(resolve, 0));
  }

  /** A select as select.jelly renders it, depending on its own field. */
  function render(value) {
    document.body.innerHTML = `
      <form>
        <div class="setting-main">
          <div class="jenkins-select">
            <select class="select" name="_.provider" value="${value}"
                    fillUrl="/fill" fillDependsOn="provider">
              <option value="${value}">${value}</option>
            </select>
          </div>
        </div>
        <div class="validation-error-area"></div>
      </form>`;
    const select = document.querySelector("select");
    apply(select);
    return select;
  }

  function choose(select, value) {
    select.value = value;
    select.dispatchEvent(new Event("change"));
  }

  it("selects the stored value after the first fill", async () => {
    const select = render("local");
    await settle();

    expect(select.options.length).toBe(3);
    expect(select.value).toBe("local");
  });

  it("keeps the first choice of an option with an empty value", async () => {
    const select = render("local");
    await settle();

    choose(select, "");
    await settle();

    expect(select.value).toBe("");
  });

  it("keeps the first choice of another option", async () => {
    const select = render("local");
    await settle();

    choose(select, "claude");
    await settle();

    expect(select.value).toBe("claude");
  });
});
