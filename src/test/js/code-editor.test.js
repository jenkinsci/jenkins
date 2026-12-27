import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";
import CodeEditor from "@/components/code-editor";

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

describe("code editor", () => {
  const editor = { save: vi.fn(), setSize: vi.fn() };
  let options;
  let submit;

  beforeAll(() => CodeEditor.init());

  beforeEach(() => {
    vi.clearAllMocks();
    globalThis.CodeMirror = {
      fromTextArea: (textarea, config) => {
        options = config;
        const wrapper = document.createElement("div");
        wrapper.className = "CodeMirror";
        wrapper.style.height = "300px";
        wrapper.CodeMirror = editor;
        textarea.after(wrapper);
      },
    };
    submit = vi
      .spyOn(HTMLFormElement.prototype, "submit")
      .mockImplementation(() => {});
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  function renderEditor(attributes = "") {
    render(`<form><textarea class="script" ${attributes}></textarea></form>`);
  }

  function press(key, modifiers) {
    const event = { type: "keydown", key, stop: vi.fn(), ...modifiers };
    options.onKeyEvent(editor, event);
  }

  it("defaults to Groovy", () => {
    renderEditor();
    expect(options.mode).toBe("text/x-groovy");

    renderEditor(`script-mode="text/x-sh"`);
    expect(options.mode).toBe("text/x-sh");
  });

  it.each([
    ["Macintosh", "Meta", { metaKey: true }],
    ["Windows", "Control", { ctrlKey: true }],
  ])("submits only with the shortcut on %s", (userAgent, key, modifiers) => {
    vi.stubGlobal("navigator", { userAgent });
    renderEditor();

    press("Enter");
    expect(submit).not.toHaveBeenCalled();

    press(key, modifiers);
    press("Enter", modifiers);
    expect(editor.save).toHaveBeenCalledOnce();
    expect(submit).toHaveBeenCalledOnce();
  });

  it("resizes while dragging the handle", () => {
    vi.spyOn(Element.prototype, "clientHeight", "get").mockReturnValue(300);
    renderEditor();
    const drag = (target, type, clientY) =>
      target.dispatchEvent(new MouseEvent(type, { clientY, bubbles: true }));

    drag(
      document.querySelector(".jenkins-codemirror-resizer"),
      "mousedown",
      100,
    );
    drag(document.body, "mousemove", 150);
    expect(editor.setSize).toHaveBeenLastCalledWith(null, "350px");

    drag(document.body, "mousemove", -500);
    expect(editor.setSize).toHaveBeenLastCalledWith(null, "200px");

    drag(document.body, "mouseup", 0);
    drag(document.body, "mousemove", 400);
    expect(editor.setSize).toHaveBeenCalledTimes(2);
  });
});
