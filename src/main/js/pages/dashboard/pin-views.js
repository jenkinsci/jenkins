import Sortable from "sortablejs/modular/sortable.core.esm.js";

/**
 * Opens the dialog in which the user chooses the views to pin to the dashboard as tabs, drags them into order, and
 * creates new views. The form posts the checked views in the order they are listed.
 */
export function initPinViews(button) {
  const template = document.querySelector("#dashboard-pin-views-template");
  if (!template) {
    return;
  }
  button.addEventListener("click", () => {
    const content = template.content.firstElementChild.cloneNode(true);
    const pinned = content.querySelector(".app-dashboard-pin-views__pinned");
    const create = content.querySelector(".app-dashboard-pin-views__create");

    new Sortable(content.querySelector(".app-dashboard-pin-views__list"), {
      animation: 150,
      handle: ".app-dashboard-pin-views__handle",
      ghostClass: "app-dashboard-pin-views__item--ghost",
    });

    content.querySelectorAll("form").forEach((form) => {
      form.addEventListener("submit", () => crumb.appendToForm(form));
    });

    const newButton = content.querySelector(".app-dashboard-pin-views__new");
    const backButton = content.querySelector(".app-dashboard-pin-views__back");

    dialog.modal(content, {
      title: template.dataset.title,
      // The same width for choosing views and creating one
      minWidth: "550px",
      maxWidth: "550px",
    });

    if (create && newButton) {
      // In the title bar: back on the left, before the title, and New view on the right, before the close button
      const titleBar = content
        .closest("dialog")
        .querySelector(".jenkins-dialog__title");
      const title = titleBar.querySelector("span");
      title.before(backButton);
      titleBar
        .querySelector(".jenkins-dialog__title__close-button")
        .before(newButton);

      const contents = content.closest(".jenkins-dialog__contents");
      // add and remove rather than toggle, whose second argument is not supported everywhere
      const hide = (element, hidden) =>
        element.classList[hidden ? "add" : "remove"]("jenkins-hidden");
      const toggle = (creating) => {
        hide(pinned, creating);
        hide(create, !creating);
      };
      const show = (form) => {
        const creating = form === create;
        toggle(creating);
        contents.scrollTop = 0;
        hide(newButton, creating);
        hide(backButton, !creating);
        title.innerText = creating
          ? template.dataset.newTitle
          : template.dataset.title;
      };
      // The height of the taller panel, so the dialog stays the same size when switching between them
      const listHeight = contents.offsetHeight;
      toggle(true);
      contents.style.height =
        Math.max(listHeight, contents.offsetHeight) + "px";
      toggle(false);

      newButton.addEventListener("click", () => {
        show(create);
        create.querySelector("input[name=name]").focus();
      });
      backButton.addEventListener("click", () => {
        show(pinned);
        newButton.focus();
      });
    }
  });
}
