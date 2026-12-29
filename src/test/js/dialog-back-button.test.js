import { beforeEach, describe, expect, it, vi } from "vitest";
import { setBackButton } from "@/components/dialogs/back-button";

describe("dialog back button", () => {
  let dialogElement;

  const backButtons = () =>
    dialogElement.querySelectorAll(".jenkins-dialog__title__back-button");

  beforeEach(() => {
    window.dialog = { translations: { back: "Back" } };
    dialogElement = document.createElement("dialog");
    dialogElement.innerHTML =
      '<div class="jenkins-dialog__title"><span>Title</span></div>';
  });

  it("shows a labelled button before the title", () => {
    const onBack = vi.fn();
    setBackButton(dialogElement, onBack);

    const [button] = backButtons();
    expect(button.textContent.trim()).toBe("Back");
    expect(button.nextElementSibling.textContent).toBe("Title");

    button.click();
    expect(onBack).toHaveBeenCalledOnce();
  });

  it("replaces the previous button", () => {
    const first = vi.fn();
    const second = vi.fn();
    setBackButton(dialogElement, first);
    setBackButton(dialogElement, second);

    expect(backButtons()).toHaveLength(1);
    backButtons()[0].click();
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledOnce();
  });

  it("hides the button and shows it again", () => {
    const isHidden = () =>
      backButtons()[0].classList.contains(
        "jenkins-dialog__title__back-button--hidden",
      );

    setBackButton(dialogElement, vi.fn());
    expect(isHidden()).toBe(false);

    setBackButton(dialogElement, null);
    expect(isHidden()).toBe(true);

    setBackButton(dialogElement, vi.fn());
    expect(isHidden()).toBe(false);
    expect(backButtons()).toHaveLength(1);
  });

  it("adds no button when there is nothing to go back to", () => {
    setBackButton(dialogElement, null);

    expect(backButtons()).toHaveLength(0);
  });
});
