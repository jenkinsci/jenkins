import Sortable, { AutoScroll } from "sortablejs/modular/sortable.core.esm.js";

import behaviorShim from "@/util/behavior-shim";

// Scrolls a long list while dragging a view to its edge
Sortable.mount(new AutoScroll());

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

    const list = content.querySelector(".app-dashboard-pin-views__list");
    new Sortable(list, {
      scroll: true,
      forceFallback: true,
      animation: 150,
      handle: ".app-dashboard-pin-views__handle",
      ghostClass: "app-dashboard-pin-views__item--ghost",
    });
    initKeyboardReordering(
      list,
      content.querySelector(".app-dashboard-pin-views__status"),
      template.dataset.moved,
    );

    content.querySelectorAll("form").forEach((form) => {
      form.addEventListener("submit", () => crumb.appendToForm(form));
    });

    if (create) {
      initViewTypes(create);
    }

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

    // Tooltips, and the shadow of the sticky Save bar, for the dialog's contents and the buttons in its title bar
    behaviorShim.applySubtree(content.closest("dialog"), true);
  });
}

/**
 * Moves a view up or down the list with the arrow keys when its handle has focus, as an alternative to dragging,
 * and announces its new place.
 */
function initKeyboardReordering(list, status, message) {
  list.addEventListener("keydown", (event) => {
    const handle = event.target.closest(".app-dashboard-pin-views__handle");
    if (!handle || (event.key !== "ArrowUp" && event.key !== "ArrowDown")) {
      return;
    }
    event.preventDefault();
    const item = handle.closest(".app-dashboard-pin-views__item");
    if (event.key === "ArrowUp" && item.previousElementSibling) {
      item.previousElementSibling.before(item);
    } else if (event.key === "ArrowDown" && item.nextElementSibling) {
      item.nextElementSibling.after(item);
    }
    handle.focus();

    const items = Array.from(list.children);
    const name = item.querySelector("label").firstChild.textContent.trim();
    status.textContent = message
      .replace("{0}", name)
      .replace("{1}", items.indexOf(item) + 1)
      .replace("{2}", items.length);
  });
}

/**
 * Shows the types of view for whoever the new view is for, everyone or the user only, as each has its own. The other
 * list is disabled, so that it is not sent.
 */
function initViewTypes(form) {
  form.querySelectorAll("input[name=personal]").forEach((radio) => {
    radio.addEventListener("change", () => {
      form
        .querySelectorAll(".app-dashboard-pin-views__types")
        .forEach((types) => {
          const hidden = types.dataset.personal !== radio.value;
          types.classList[hidden ? "add" : "remove"]("jenkins-hidden");
          types.disabled = hidden;
          // Both lists share a name, so checking a type in one clears the other
          if (!hidden && !types.querySelector("input:checked")) {
            types.querySelector("input").checked = true;
          }
        });
    });
  });
}
