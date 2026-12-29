import { createElementFromHtml, setClass } from "@/util/dom";
import { CHEVRON_BACK } from "@/util/symbols";

export function setBackButton(dialogElement, onBack) {
  const title = dialogElement.querySelector(".jenkins-dialog__title");
  let button = title.querySelector(".jenkins-dialog__title__back-button");

  if (button === null) {
    if (onBack === null) {
      return;
    }
    button = createElementFromHtml(`
      <button type="button" class="jenkins-button jenkins-dialog__title__button jenkins-dialog__title__back-button">
        <span class="jenkins-visually-hidden"></span>
        ${CHEVRON_BACK}
      </button>
    `);
    button.querySelector("span").textContent = window.dialog.translations.back;
    title.prepend(button);
  }

  button.onclick = onBack;
  setClass(
    button,
    "jenkins-dialog__title__back-button--hidden",
    onBack === null,
  );
}
