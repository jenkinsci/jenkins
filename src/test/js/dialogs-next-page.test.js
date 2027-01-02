import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import dialogs from "@/components/dialogs";

vi.mock("@/util/behavior-shim", () => ({
  default: { applySubtree: vi.fn(), specify: vi.fn() },
}));

vi.mock("@/util/jenkins", () => ({
  default: { loadTranslations: vi.fn() },
}));

function form(name, className = "") {
  return `<form method="post" action="/${name}" class="${className}"><input name="${name}" autofocus></form>`;
}

describe("dialog.nextPage", () => {
  const find = (selector) => document.querySelector(`dialog ${selector}`);
  const title = () => find(".jenkins-dialog__title > span").textContent;
  const isHidden = (selector) =>
    find(selector).classList.contains("jenkins-hidden");

  beforeAll(() => {
    HTMLDialogElement.prototype.showModal = function () {
      this.open = true;
    };
    dialogs.init();
    window.dialog.translations = { back: "Back" };
    window.Behaviour = { applySubtree: vi.fn() };
    window.crumb = { wrap: (headers) => headers, appendToForm: vi.fn() };
  });

  beforeEach(async () => {
    document.body.innerHTML = "";
    window.fetch = vi.fn().mockResolvedValue({
      ok: true,
      url: "http://localhost/second",
      headers: new Headers({ "X-Dialog-Title": "Second" }),
      text: () => Promise.resolve(form("second", "no-json")),
    });

    const content = document.createElement("template");
    content.innerHTML = form("first");
    const action = document.createElement("button");
    action.className = "jenkins-button";
    window.dialog.modal(content.content, {
      title: "First",
      titleActions: [action],
    });
    find(".jenkins-dialog__title > span").textContent = "First";
    await window.dialog.nextPage("/second");
  });

  it("shows the next page with a back button", () => {
    expect(title()).toBe("Second");
    expect(isHidden("form[action='/first']")).toBe(true);
    expect(isHidden(".jenkins-dialog__title__actions")).toBe(true);
    expect(find(".jenkins-dialog__title__back-button")).not.toBeNull();
    expect(document.activeElement.name).toBe("second");
  });

  it("ignores a dialog embedded in the page", async () => {
    const page = document.createElement("div");
    page.innerHTML = `<div class="jenkins-dialog"><div class="jenkins-dialog__title"><span>Sample</span></div><div class="jenkins-dialog__contents">${form("sample")}</div></div>`;
    document.body.prepend(page);

    find(".jenkins-dialog__title__back-button").click();
    await window.dialog.nextPage("/second");

    expect(title()).toBe("Second");
    expect(page.querySelectorAll("form")).toHaveLength(1);
    expect(page.querySelector("span").textContent).toBe("Sample");
  });

  it("keeps to its own dialog when one is opened from another", async () => {
    const outer = document.querySelector("dialog");
    window.dialog.wizard("/inner", {});
    const inner = document.querySelector("dialog:last-of-type");
    await vi.waitFor(() =>
      expect(inner.querySelectorAll("form")).toHaveLength(1),
    );

    expect(outer.querySelectorAll("form")).toHaveLength(2);

    await window.dialog.nextPage("/second");

    expect(inner.querySelectorAll("form")).toHaveLength(2);
    expect(outer.querySelectorAll("form")).toHaveLength(2);

    inner.remove();
    find(".jenkins-dialog__title__back-button").click();

    expect(title()).toBe("First");
    expect(outer.querySelectorAll("form")).toHaveLength(1);
  });

  it("goes back to the previous page", () => {
    find(".jenkins-dialog__title__back-button").click();

    expect(title()).toBe("First");
    expect(find("form[action='/second']")).toBeNull();
    expect(isHidden("form[action='/first']")).toBe(false);
    expect(isHidden(".jenkins-dialog__title__actions")).toBe(false);
    expect(
      find(".jenkins-dialog__title__back-button").classList.contains(
        "jenkins-dialog__title__back-button--hidden",
      ),
    ).toBe(true);
    expect(document.activeElement).toBe(
      find(".jenkins-dialog__title__actions .jenkins-button"),
    );
  });

  it("submits a form without JSON natively", () => {
    const event = new Event("submit", { cancelable: true });
    find("form[action='/second']").dispatchEvent(event);

    expect(event.defaultPrevented).toBe(false);
    expect(window.crumb.appendToForm).toHaveBeenCalledOnce();
    expect(window.fetch).toHaveBeenCalledOnce();
  });

  it("runs the scripts of a page in document order", async () => {
    window.fetch.mockResolvedValue({
      ok: true,
      url: "http://localhost/third",
      headers: new Headers({ "X-Dialog-Title": "Third" }),
      text: () =>
        Promise.resolve(
          `<form method="post" action="/third"><script src="/library.js"></script><script src="/independent.js" async></script><script src="/uses-library.js"></script></form>`,
        ),
    });

    await window.dialog.nextPage("/third");

    const scripts = [
      ...document.querySelectorAll("dialog form[action='/third'] script"),
    ];
    expect(
      scripts.map((script) => [script.getAttribute("src"), script.async]),
    ).toEqual([
      ["/library.js", false],
      ["/independent.js", true],
      ["/uses-library.js", false],
    ]);
  });
});
