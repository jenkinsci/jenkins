import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import HelpButton from "@/components/help-button";

const HELP_AREA = `
  <div class="help-area tr">
    <div class="help">Loading...</div>
  </div>`;

const HELP_BUTTON = `
  <a href="#" class="jenkins-help-button" helpURL="/help/name.html">
    <span>?</span>
  </a>`;

const FORM_ITEM = `
  <div class="jenkins-form-item tr">
    <div class="jenkins-form-label">Name ${HELP_BUTTON}</div>
    ${HELP_AREA}
  </div>`;

describe("help button", () => {
  const rules = [];
  let layoutUpdated;

  beforeAll(() => {
    globalThis.Behaviour = {
      register: () => {},
      specify: () => {},
      applySubtree: () => {},
    };
    (0, eval)(hudsonBehaviorSource);
    globalThis.Behaviour.specify = (selector, id, priority, behavior) =>
      rules.push({ selector, behavior });
    HelpButton.init();
  });

  beforeEach(() => {
    layoutUpdated = vi.fn();
    layoutUpdateCallback.callbacks = [layoutUpdated];
    respondWith("<div>Some help</div>");
  });

  function respondWith(html, { ok = true, statusText = "", plugin } = {}) {
    globalThis.fetch = vi.fn(() =>
      Promise.resolve({
        ok,
        statusText,
        headers: new Headers(plugin ? { "X-Plugin-From": plugin } : {}),
        text: () => Promise.resolve(html),
      }),
    );
  }

  function render(html) {
    document.body.innerHTML = html;
    rules.forEach(({ selector, behavior }) =>
      document.querySelectorAll(selector).forEach(behavior),
    );
  }

  function button() {
    return document.querySelector("a[helpURL]");
  }

  function helpArea() {
    return document.querySelector(".help-area");
  }

  async function openHelp() {
    button().click();
    await vi.waitFor(() => expect(layoutUpdated).toHaveBeenCalled());
  }

  it("loads the help text", async () => {
    render(FORM_ITEM);

    await openHelp();

    expect(fetch).toHaveBeenCalledExactlyOnceWith("/help/name.html");
    expect(helpArea().style.display).toBe("block");
    expect(helpArea().querySelector(".help").textContent).toBe("Some help");
  });

  it("skips the button when navigating with the keyboard", () => {
    render(FORM_ITEM);

    expect(button().tabIndex).toBe(9999);
  });

  it("does not follow the link of the button", () => {
    render(FORM_ITEM);
    const click = new MouseEvent("click", { bubbles: true, cancelable: true });

    button().dispatchEvent(click);

    expect(click.defaultPrevented).toBe(true);
  });

  it("hides the help without loading it again", async () => {
    render(FORM_ITEM);
    await openHelp();

    button().click();

    expect(helpArea().style.display).toBe("none");
    expect(fetch).toHaveBeenCalledOnce();
    expect(layoutUpdated).toHaveBeenCalledTimes(2);
  });

  it("uses the help area of its own repeated chunk", async () => {
    render(`
      <div class="repeated-chunk" id="first">
        <div class="repeated-chunk__header">Shell</div>
        ${HELP_AREA}
      </div>
      <div class="repeated-chunk" id="second">
        <div class="repeated-chunk__header">Batch ${HELP_BUTTON}</div>
        ${HELP_AREA}
      </div>`);

    await openHelp();

    expect(document.querySelector("#first .help-area").style.display).toBe("");
    expect(document.querySelector("#second .help").textContent).toBe(
      "Some help",
    );
  });

  it("says which plugin the help is from", async () => {
    respondWith("<div>Some help</div>", { plugin: "Git" });
    render(FORM_ITEM);

    await openHelp();

    expect(helpArea().querySelector(".from-plugin").textContent).toBe("Git");
  });

  it("opens links in a new tab unless they say otherwise", async () => {
    respondWith(`
      <a id="plain" href="/docs">Docs</a>
      <a id="custom" href="/docs" target="_self" rel="help">Docs</a>
      <a id="anchor" name="section">Section</a>`);
    render(FORM_ITEM);

    await openHelp();

    const attributes = (id) => {
      const link = document.getElementById(id);
      return [link.getAttribute("target"), link.getAttribute("rel")];
    };
    expect(attributes("plain")).toEqual(["_blank", "noopener noreferrer"]);
    expect(attributes("custom")).toEqual(["_self", "help"]);
    expect(attributes("anchor")).toEqual([null, null]);
  });

  it("shows an error when the help fails to load", async () => {
    respondWith("<div>Oops</div>", { ok: false, statusText: "Not Found" });
    render(FORM_ITEM);

    await openHelp();

    expect(helpArea().querySelector(".help").textContent).toBe(
      "ERROR: Failed to load help file: Not Found",
    );
  });
});
