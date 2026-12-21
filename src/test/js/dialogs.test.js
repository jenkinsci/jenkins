import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import dialogs from "@/components/dialogs";

vi.mock("@/util/behavior-shim", () => ({
  default: { applySubtree: vi.fn(), specify: vi.fn() },
}));

const translations = vi.hoisted(() => ({ handlers: [] }));

vi.mock("@/util/jenkins", () => ({
  default: {
    loadTranslations: (bundle, handler) => translations.handlers.push(handler),
  },
}));

// jsdom does not implement the modal dialog API
function stubDialogApi() {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    if (this.open) {
      this.open = false;
      setTimeout(() => this.dispatchEvent(new Event("close")));
    }
  };
}

function openDialog() {
  return document.querySelector("dialog.jenkins-dialog");
}

function closeWithAnimation(dialog) {
  dialog.dispatchEvent(new Event("cancel"));
  dialog.dispatchEvent(new Event("animationend"));
}

describe("dialogs", () => {
  beforeAll(() => {
    stubDialogApi();
    dialogs.init();
    translations.handlers.forEach((handler) =>
      handler({ cancel: "Cancel", ok: "OK", yes: "Yes" }),
    );
  });

  beforeEach(() => {
    document.body.innerHTML = "";
  });

  it("closes the modal before removing it", async () => {
    const closed = vi.fn();

    window.dialog.modal(document.createElement("div"), { title: "Modal" });
    const dialog = openDialog();
    dialog.addEventListener("close", closed);
    expect(dialog.open).toBe(true);

    closeWithAnimation(dialog);

    expect(dialog.open).toBe(false);
    expect(dialog.isConnected).toBe(false);
    await vi.waitFor(() => expect(closed).toHaveBeenCalledOnce());
  });

  it("resolves the promise of a modal once it has been closed", async () => {
    const closed = vi.fn();

    window.dialog
      .modal(document.createElement("div"), { title: "Modal" })
      .then(closed);
    const dialog = openDialog();

    dialog.dispatchEvent(new Event("cancel"));
    await new Promise((resolve) => setTimeout(resolve));
    expect(closed).not.toHaveBeenCalled();

    dialog.dispatchEvent(new Event("animationend"));
    await vi.waitFor(() => expect(closed).toHaveBeenCalledOnce());
  });

  it("resolves the promise of a modal that has been closed directly", async () => {
    const content = document.createElement("div");
    const closed = vi.fn();

    window.dialog.modal(content, { title: "Modal" }).then(closed);
    content.closest("dialog").close();

    await vi.waitFor(() => expect(closed).toHaveBeenCalledOnce());
  });

  it("resolves the promise of an alert once it has been closed", async () => {
    const closed = vi.fn();

    window.dialog.alert("Alert").then(closed);
    const dialog = openDialog();

    dialog.querySelector("[data-id=ok]").dispatchEvent(new Event("click"));
    await new Promise((resolve) => setTimeout(resolve));
    expect(closed).not.toHaveBeenCalled();

    dialog.dispatchEvent(new Event("animationend"));
    await vi.waitFor(() => expect(closed).toHaveBeenCalledOnce());
    expect(dialog.isConnected).toBe(false);
  });
});
