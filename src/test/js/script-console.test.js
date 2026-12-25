import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

describe("Script Console shortcut on macOS", () => {
  let editor;
  let submit;

  beforeEach(() => {
    vi.spyOn(navigator, "userAgent", "get").mockReturnValue(
      "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)",
    );

    let initialize;
    globalThis.Behaviour = {
      register: () => {},
      specify: (selector, id, priority, behaviour) => {
        if (selector === "TEXTAREA.script") {
          initialize = behaviour;
        }
      },
      applySubtree: () => {},
    };
    let onKeyEvent;
    globalThis.CodeMirror = {
      fromTextArea: (textarea, options) => {
        onKeyEvent = options.onKeyEvent;
        return { getWrapperElement: () => textarea };
      },
    };
    // a classic script, see form-checker.test.js
    (0, eval)(hudsonBehaviorSource);

    document.body.innerHTML = `<form><textarea class="script"></textarea></form>`;
    submit = vi.fn();
    document.querySelector("form").submit = submit;
    editor = document.querySelector("textarea");
    initialize(editor);

    // like CodeMirror, hand the native key events over with a stop() method
    for (const type of ["keydown", "keyup"]) {
      editor.addEventListener(type, (event) => {
        event.stop = () => event.preventDefault();
        onKeyEvent({ save: () => {} }, event);
      });
    }
  });

  afterEach(() => {
    vi.restoreAllMocks();
    delete globalThis.Behaviour;
    delete globalThis.CodeMirror;
    document.body.innerHTML = "";
  });

  function keydown(key, modifiers = {}) {
    editor.dispatchEvent(new KeyboardEvent("keydown", { key, ...modifiers }));
  }

  it("does not submit on Enter after the Command keyup was missed", () => {
    keydown("Meta", { metaKey: true });
    keydown("Enter");

    expect(submit).not.toHaveBeenCalled();
  });

  it("submits on Command + Enter", () => {
    keydown("Meta", { metaKey: true });
    keydown("Enter", { metaKey: true });

    expect(submit).toHaveBeenCalledOnce();
  });
});
