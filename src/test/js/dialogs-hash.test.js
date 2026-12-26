import { afterEach, describe, expect, it, vi } from "vitest";
import dialogs from "@/components/dialogs";

vi.mock("@/util/behavior-shim", () => ({
  default: { applySubtree: vi.fn(), specify: vi.fn() },
}));

vi.mock("@/util/jenkins", () => ({
  default: { loadTranslations: vi.fn() },
}));

function addDialogTemplate(hash) {
  const template = document.createElement("template");
  template.className = `dialog-id42-template dialog-${hash}-hash`;
  document.body.appendChild(template);
  return template;
}

describe("dialogs opened by the hash of the URL", () => {
  afterEach(() => {
    document.body.innerHTML = "";
    window.history.replaceState(null, "", "/");
    vi.unstubAllGlobals();
  });

  it("opens the dialog of the hash", () => {
    const renderOnDemand = vi.fn();
    vi.stubGlobal("renderOnDemand", renderOnDemand);
    const template = addDialogTemplate("about");
    window.history.replaceState(null, "", "/#about");

    dialogs.init();

    expect(renderOnDemand).toHaveBeenCalledWith(template, expect.any(Function));
  });

  it.each(["#tool=cpd&show=all", "#a.b", "#[x]", "#1", "#a b"])(
    "ignores the hash %s without a dialog, even if it is no valid selector",
    (hash) => {
      const renderOnDemand = vi.fn();
      vi.stubGlobal("renderOnDemand", renderOnDemand);
      addDialogTemplate("about");
      window.history.replaceState(null, "", "/" + hash);

      expect(() => dialogs.init()).not.toThrow();
      expect(renderOnDemand).not.toHaveBeenCalled();
    },
  );
});
