import { registerSortableDragDrop } from "@/sortable-drag-drop";
import behaviorShim from "@/util/behavior-shim";

/**
 * Opens the dialog in which the user chooses the views to pin to the dashboard as tabs, drags the tabs into order,
 * and creates new views. The form posts Recent, All and the checked views in the order they are listed.
 */
export function initPinViews(button) {
  const template = document.querySelector("#dashboard-pin-views-template");
  if (!template) {
    return;
  }
  button.addEventListener("click", () => {
    const content = template.content.cloneNode(true);
    const pinned = content.querySelector(".app-dashboard-pin-views__pinned");

    const list = content.querySelector(".app-dashboard-pin-views__list");
    registerSortableDragDrop(list);
    initKeyboardReordering(
      list,
      content.querySelector(".app-dashboard-pin-views__status"),
      template.dataset.moved,
    );

    pinned.addEventListener("submit", () => crumb.appendToForm(pinned));

    const newButton = content.querySelector(".app-dashboard-pin-views__new");
    newButton?.addEventListener("click", () => {
      newButton.disabled = true;
      dialog.nextPage(newButton.dataset.url).finally(() => {
        newButton.disabled = false;
      });
    });

    dialog.modal(content, {
      title: template.dataset.title,
      minWidth: "480px",
      maxWidth: "480px",
      titleActions: newButton ? [newButton] : [],
    });

    // Tooltips, and the shadow of the sticky Save bar, for the dialog's contents and the buttons in its title bar
    behaviorShim.applySubtree(pinned.closest("dialog"), true);
  });
}

/**
 * Moves a tab up or down the list with the arrow keys when its handle has focus, as an alternative to dragging,
 * and announces its new place.
 */
function initKeyboardReordering(list, status, message) {
  list.addEventListener("keydown", (event) => {
    const handle = event.target.closest(".app-dashboard-pin-views__handle");
    if (!handle || (event.key !== "ArrowUp" && event.key !== "ArrowDown")) {
      return;
    }
    event.preventDefault();
    const item = handle.closest(".repeated-chunk");
    if (event.key === "ArrowUp" && item.previousElementSibling) {
      item.previousElementSibling.before(item);
    } else if (event.key === "ArrowDown" && item.nextElementSibling) {
      item.nextElementSibling.after(item);
    }
    handle.focus();

    const items = Array.from(list.children);
    const name = item
      .querySelector(".app-dashboard-pin-views__name")
      .textContent.trim();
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
export function initViewTypes(form) {
  const personal = form.querySelector("input[name=personal]");
  personal?.addEventListener("change", () => {
    form
      .querySelectorAll(".app-dashboard-pin-views__types")
      .forEach((types) => {
        const hidden = types.dataset.personal !== String(personal.checked);
        types.classList[hidden ? "add" : "remove"]("jenkins-hidden");
        types.disabled = hidden;
        // Both lists share a name, so checking a type in one clears the other
        if (!hidden && !types.querySelector("input:checked")) {
          types.querySelector("input").checked = true;
        }
      });
  });
}
