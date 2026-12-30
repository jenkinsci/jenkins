import { createElementFromHtml } from "@/util/dom";
import { xmlEscape } from "@/util/security";
import behaviorShim from "@/util/behavior-shim";
import Utils from "./utils";

const hideOnPopperBlur = {
  name: "hideOnPopperBlur",
  defaultValue: true,
  fn(instance) {
    return {
      onCreate() {
        instance.popper.addEventListener("focusout", (event) => {
          if (
            instance.props.hideOnPopperBlur &&
            event.relatedTarget &&
            !instance.popper.contains(event.relatedTarget)
          ) {
            instance.hide();
          }
        });
      },
    };
  },
};

const MINIMUM_HEIGHT = 150;

const preferRoomierSide = {
  name: "preferRoomierSide",
  enabled: true,
  phase: "main",
  requiresIfExists: ["offset", "flip"],
  data: { _skip: false },
  fn({ state, name }) {
    if (state.modifiersData[name]._skip) {
      return;
    }

    const [side, alignment] = state.placement.split("-");
    const content = state.elements.popper.querySelector(".tippy-content");
    if ((side !== "top" && side !== "bottom") || !content) {
      return;
    }

    const reference = state.elements.reference.getBoundingClientRect();
    const above = reference.top;
    const below = window.innerHeight - reference.bottom;
    const preferred =
      content.scrollHeight <= below || below >= above ? "bottom" : "top";

    state.modifiersData[name]._skip = true;
    if (preferred === side) {
      return;
    }

    if (state.modifiersData.flip) {
      state.modifiersData.flip._skip = true;
    }

    state.placement = alignment ? `${preferred}-${alignment}` : preferred;
    state.reset = true;
  },
};

const maxHeightToViewport = {
  name: "maxHeightToViewport",
  enabled: true,
  phase: "beforeWrite",
  requires: ["computeStyles"],
  fn({ state }) {
    const box = state.elements.popper.querySelector(".tippy-box");
    if (!box) {
      return;
    }

    const side = state.placement.split("-")[0];
    if (side === "left" || side === "right") {
      box.style.maxHeight = `calc(${window.innerHeight}px - var(--section-padding) * 2)`;
      return;
    }

    const reference = state.elements.reference.getBoundingClientRect();
    const space =
      side === "top" ? reference.top : window.innerHeight - reference.bottom;

    box.style.maxHeight = `max(${MINIMUM_HEIGHT}px, calc(${space}px - var(--section-padding)))`;
  },
};

function dropdown() {
  return {
    popperOptions: {
      modifiers: [preferRoomierSide, maxHeightToViewport],
    },
    content: "<p class='jenkins-spinner'></p>",
    interactive: true,
    trigger: "click",
    allowHTML: true,
    placement: "bottom-start",
    arrow: false,
    theme: "dropdown",
    appendTo: document.body,
    plugins: [hideOnPopperBlur],
    offset: [0, 0],
    animation: "dropdown",
    duration: 200,
    onShow: (instance) => {
      // Make sure only one instance is visible at all times in case of breadcrumb
      if (
        instance.reference.classList.contains("hoverable-model-link") ||
        instance.reference.classList.contains("hoverable-children-model-link")
      ) {
        const dropdowns = document.querySelectorAll("[data-tippy-root]");
        Array.from(dropdowns).forEach((element) => {
          // Check if the Tippy.js instance exists
          if (element && element._tippy) {
            // To just hide the dropdown
            element._tippy.hide();
          }
        });
      }

      const referenceParent = instance.reference.parentNode;

      if (referenceParent.classList.contains("model-link")) {
        referenceParent.classList.add("model-link--open");
      }
    },
  };
}

function kebabToCamelCase(str) {
  return str.replace(/-([a-z])/g, function (match, char) {
    return char.toUpperCase();
  });
}

function loadScriptIfNotLoaded(url, item) {
  // Check if the script element with the given URL already exists
  const existingScript = document.querySelector(`script[src="${url}"]`);

  if (!existingScript) {
    const script = document.createElement("script");
    script.src = url;
    script.dataset.loading = "true";

    script.addEventListener("load", () => {
      delete script.dataset.loading;
      behaviorShim.applySubtree(item, true);
    });
    script.addEventListener("error", () => delete script.dataset.loading);

    document.body.appendChild(script);
  }
}

function optionalVal(key, val) {
  if (!val) {
    return "";
  }

  return `${key}="${xmlEscape(val)}"`;
}

function optionalVals(keyVals) {
  return Object.keys(keyVals)
    .map((key) => optionalVal(key, keyVals[key]))
    .join(" ");
}

function icon(opt, type) {
  if (!opt.icon) {
    return "";
  }

  const iconMarkup = opt.iconXml
    ? opt.iconXml
    : `<img alt="Icon" aria-hidden="true" src="${opt.icon}" />`;

  // Buttons size their icon directly via CSS and don't want the
  // dropdown item's icon wrapper (and its label-oriented margin)
  if (type === "jenkins-button") {
    return iconMarkup;
  }

  return `<div class="jenkins-dropdown__item__icon">${iconMarkup}</div>`;
}

function badge(opt) {
  if (!opt.badge) {
    return "";
  }

  let badgeText = xmlEscape(opt.badge.text);
  let badgeTooltip = xmlEscape(opt.badge.tooltip);
  let badgeSeverity = xmlEscape(opt.badge.severity);

  return `<span class="jenkins-dropdown__item__badge jenkins-badge jenkins-!-${badgeSeverity}-color" tooltip="${badgeTooltip}">${badgeText}</span>`;
}

/**
 * Generates the contents for the dropdown
 * @param {DropdownItem}  dropdownItem
 * @param {'jenkins-dropdown__item' | 'jenkins-button'}  type
 * @param {string}  context
 * @return {Element}
 */
function menuItem(dropdownItem, type = "jenkins-dropdown__item", context = "") {
  return bindMenuItem(
    buildMenuItem(dropdownItem, type, context),
    dropdownItem,
    type,
    context,
  );
}

/**
 * Whether the menu item is a split button: a primary action, and a menu of others
 */
function isSplitButton(dropdownItem, type) {
  return (
    type !== "jenkins-dropdown__item" &&
    dropdownItem.event &&
    dropdownItem.event.event
  );
}

/**
 * The primary action of a split button, which is all a dropdown shows of it
 */
function primaryOf(dropdownItem) {
  return Object.assign({}, dropdownItem, { event: dropdownItem.event.event });
}

/**
 * Draws a menu item, without what it does. The app bar draws the same on the server, then calls
 * {@link bindMenuItem} on what it drew, so a change to the markup of a button here must be made in
 * lib/layout/actions.jelly and lib/layout/app-bar-button.jelly too.
 * @param {DropdownItem}  dropdownItem
 * @param {'jenkins-dropdown__item' | 'jenkins-button'}  type
 * @param {string}  context
 * @return {Element}
 */
function buildMenuItem(dropdownItem, type, context) {
  context = dropdownItem.baseUrl || context;

  /**
   * @type {DropdownItem}
   */
  const itemOptions = Object.assign(
    {
      type: "link",
    },
    dropdownItem,
  );

  // In a dropdown, only show the primary action of a split button
  if (
    type === "jenkins-dropdown__item" &&
    itemOptions.event &&
    itemOptions.event.event
  ) {
    return buildMenuItem(primaryOf(dropdownItem), type, context);
  }

  const label = xmlEscape(itemOptions.displayName);
  const description = itemOptions.description
    ? `<span class="jenkins-dropdown__item__description">${xmlEscape(itemOptions.description)}</span>`
    : "";

  const clazz = [
    type,
    itemOptions.clazz,
    itemOptions.semantic
      ? " jenkins-!-" + itemOptions.semantic.toLowerCase() + "-color"
      : null,
  ]
    .filter(Boolean)
    .join(" ");

  if (isSplitButton(itemOptions, type)) {
    const wrapper = createElementFromHtml(
      `<div class="jenkins-split-button"></div>`,
    );
    wrapper.appendChild(
      buildMenuItem(primaryOf(dropdownItem), "jenkins-button", context),
    );
    wrapper.appendChild(
      createElementFromHtml(
        `<button type="button" class="${clazz}"><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><path fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="48" d="M112 184l144 144 144-144"/></svg></button>`,
      ),
    );
    return wrapper;
  }

  const tag =
    itemOptions.event && itemOptions.event.type === "GET" ? "a" : "button";

  // Do not prepend the context path for root-relative or absolute URLs
  if (tag === "a") {
    if (
      itemOptions.event.url.startsWith("/") ||
      itemOptions.event.url.startsWith("http")
    ) {
      context = "";
    }
  }

  const url = tag === "a" ? context + xmlEscape(itemOptions.event.url) : null;

  return createElementFromHtml(`
      <${tag}
        ${optionalVals({
          class: clazz,
          href: url,
          id: itemOptions.id,
          tooltip: itemOptions.tooltip,
          type: tag === "button" ? "button" : null,
          role: type === "jenkins-dropdown__item" ? "menuitem" : null,
        })}>
          ${icon(itemOptions, type)}
          ${label ? `<span class="jenkins-dropdown__item__label">${label}</span>` : ""}
          ${description}
          ${badge(itemOptions)}
          ${
            itemOptions.event &&
            itemOptions.event.actions &&
            type === "jenkins-dropdown__item"
              ? `<span class="jenkins-dropdown__item__chevron"></span>`
              : ``
          }
      </${tag}>
    `);
}

/**
 * Adds what a menu item does to its element, as drawn by {@link buildMenuItem} or, in the app bar, on the server
 * @param {Element}  element
 * @param {DropdownItem}  dropdownItem
 * @param {'jenkins-dropdown__item' | 'jenkins-button'}  type
 * @param {string}  context
 * @return {Element} the element
 */
function bindMenuItem(
  element,
  dropdownItem,
  type = "jenkins-dropdown__item",
  context = "",
) {
  context = dropdownItem.baseUrl || context;

  if (dropdownItem.event && dropdownItem.event.event) {
    if (!isSplitButton(dropdownItem, type)) {
      return bindMenuItem(element, primaryOf(dropdownItem), type, context);
    }

    bindMenuItem(
      element.firstElementChild,
      primaryOf(dropdownItem),
      "jenkins-button",
      context,
    );
    bindSubMenu(element.lastElementChild, dropdownItem, context);
    return element;
  }

  // A dropdown drills down into its menu, while a button opens it
  if (
    type === "jenkins-button" &&
    dropdownItem.event &&
    dropdownItem.event.actions
  ) {
    bindSubMenu(element, dropdownItem, context);
  }

  // Handle special cases
  tryOnClickEvent(element, dropdownItem);
  tryOnKeyPressEvent(element, dropdownItem);
  tryLoadScripts(element, dropdownItem, context);
  tryPost(element, dropdownItem, context);
  tryConfirmationPost(element, dropdownItem, context);

  return element;
}

/**
 * Opens the menu of a button, such as that of a split button, on click
 */
function bindSubMenu(element, dropdownItem, context) {
  Utils.generateDropdown(
    element,
    (instance) => {
      instance.setContent(
        Utils.generateDropdownItems(dropdownItem.subMenu.items, false, context),
      );
      instance.loaded = true;
    },
    false,
    {
      appendTo: "parent",
    },
  );
}

/**
 * If the menu item has a custom onClick event, add it to the element
 */
function tryOnClickEvent(element, opt) {
  if (!opt.onClick) {
    return;
  }

  element.addEventListener("click", opt.onClick);
}

/**
 * If the menu item has a custom onKeyPress handler, assign it to the element.
 * Set as a DOM property (not a listener) so it is invoked as
 * selectedItem.onkeypress(evt) by the dropdown keyboard-navigation callback
 * registered in utils.js, which makeKeyboardNavigable (util/keyboard.js)
 * dispatches to.
 */
function tryOnKeyPressEvent(element, opt) {
  if (!opt.onKeyPress) {
    return;
  }

  element.onkeypress = opt.onKeyPress;
}

/**
 * If scripts have been provided with the menu item, load them
 */
function tryLoadScripts(element, opt, context) {
  if (!opt.event || !opt.event.attributes) {
    return;
  }

  for (const key in opt.event.attributes) {
    element.dataset[kebabToCamelCase(key)] =
      opt.event.attributes[key].toString();
  }

  element.dataset.baseUrl = context;

  // Dialog URLs should open relative to the context path, not the base URL
  if (element.dataset.dialogUrl) {
    element.dataset.dialogUrl = context + element.dataset.dialogUrl;
  }

  if (opt.event.javascriptUrl) {
    loadScriptIfNotLoaded(opt.event.javascriptUrl, element);
  }
}

/**
 * If the menu item requires a POST, add a confirmation dialog and submit the form
 */
function tryConfirmationPost(element, opt, context) {
  if (!opt.event || !opt.event.postTo) {
    return;
  }

  element.addEventListener("click", () => {
    const options = {
      message: opt.event.description,
      type: opt.semantic?.toLowerCase() ?? "default",
    };
    if (opt.event.okText) {
      options.okText = opt.event.okText;
    }
    if (opt.event.cancelText) {
      options.cancelText = opt.event.cancelText;
    }
    dialog.confirm(opt.event.title, options).then(
      () => {
        const form = document.createElement("form");
        form.setAttribute("method", "POST");
        if (opt.event.postTo.startsWith("/")) {
          form.setAttribute("action", xmlEscape(opt.event.postTo));
        } else {
          form.setAttribute("action", context + xmlEscape(opt.event.postTo));
        }
        crumb.appendToForm(form);
        document.body.appendChild(form);
        form.submit();
      },
      () => {},
    );
  });
}

/**
 * If the menu item requires a POST, do a POST rather than a GET
 */
function tryPost(element, opt, context) {
  if (!opt.event || !opt.event.url || opt.event.type !== "POST") {
    return;
  }

  // Do not prepend the context path for root-relative URLs
  if (opt.event.url.startsWith("/")) {
    context = "";
  }

  element.addEventListener("click", () => {
    fetch(context + xmlEscape(opt.event.url), {
      method: "post",
      headers: crumb.wrap({}),
    }).then((rsp) => {
      sessionStorage.setItem(
        "jenkins-dropdown-notification",
        JSON.stringify({
          message: rsp.ok
            ? opt.displayName + ": Done."
            : opt.displayName + ": Failed.",
          type: rsp.ok ? "SUCCESS" : "ERROR",
        }),
      );

      window.location.href = ".";
    });
  });
}

function backItem(label) {
  return createElementFromHtml(`
    <button type="button" class="jenkins-dropdown__item" data-dropdown-keep-open>
      <div class="jenkins-dropdown__item__icon jenkins-dropdown__item__back"></div>
      <span class="jenkins-dropdown__item__label">${xmlEscape(label)}</span>
    </button>
  `);
}

function heading(label) {
  return createElementFromHtml(
    `<p class="jenkins-dropdown__heading">${label}</p>`,
  );
}

function separator() {
  return createElementFromHtml(
    `<div class="jenkins-dropdown__separator"></div>`,
  );
}

function placeholder(label) {
  return createElementFromHtml(
    `<p class="jenkins-dropdown__placeholder">${label}</p>`,
  );
}

function disabled(label) {
  return createElementFromHtml(
    `<p class="jenkins-dropdown__disabled">${label}</p>`,
  );
}

export default {
  dropdown,
  menuItem,
  bindMenuItem,
  backItem,
  heading,
  separator,
  placeholder,
  disabled,
};
