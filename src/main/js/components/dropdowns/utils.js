import Templates from "@/components/dropdowns/templates";
import makeKeyboardNavigable from "@/util/keyboard";
import tippy from "tippy.js";
import behaviorShim from "@/util/behavior-shim";

const SELECTED_ITEM_CLASS = "jenkins-dropdown__item--selected";

/*
 * Generates the dropdowns for the given element
 * Preloads the data on hover for speed
 * @param element - the element to generate the dropdown for
 * @param callback - called to retrieve the list of dropdown items
 */
function generateDropdown(element, callback, immediate, options = {}) {
  if (element._tippy && element._tippy.props.theme === "dropdown") {
    element._tippy.destroy();
  }

  tippy(
    element,
    Object.assign(
      {},
      Templates.dropdown(),
      {
        onCreate(instance) {
          // Suggestion dropdowns on inputs and hover-only dropdowns are not menu buttons
          if (
            instance.props.trigger.includes("click") &&
            instance.reference.tagName !== "INPUT"
          ) {
            instance.reference.setAttribute("aria-haspopup", "menu");
          }

          const onload = () => {
            if (instance.loaded) {
              return;
            }

            document.addEventListener("click", (event) => {
              const isClickOnReference = instance.reference.contains(
                event.target,
              );
              // Don't close the dropdown if the user is interacting with a SELECT menu inside of it
              const isSelect = event.target.tagName === "SELECT";
              const keepOpen =
                event.target.closest("[data-dropdown-keep-open]") != null;

              if (!isClickOnReference && !isSelect && !keepOpen) {
                instance.clickToHide = true;
                instance.hide();
              }
            });

            callback(instance);
          };
          if (immediate) {
            onload();
          } else {
            ["mouseenter", "focus"].forEach((event) => {
              instance.reference.addEventListener(event, onload);
            });
          }
        },
        onHide(instance) {
          const referenceParent = instance.reference.parentNode;
          referenceParent.classList.remove("model-link--open");
          if (
            instance.props.trigger === "mouseenter" &&
            !instance.clickToHide
          ) {
            const dropdowns = document.querySelectorAll("[data-tippy-root]");
            const isMouseOverAnyDropdown = Array.from(dropdowns).some(
              (dropdown) => dropdown.matches(":hover"),
            );

            return !isMouseOverAnyDropdown;
          }

          instance.clickToHide = false;
          return true;
        },
      },
      options,
    ),
  );
}

const DRILL_DOWN_QUERY = "(hover: none), (max-width: 900px)";

function drillDown(menuItems, item, compact) {
  const parent = menuItems.closest("[data-tippy-root]")?._tippy;
  if (!parent) {
    return;
  }

  const back = Templates.backItem(item.displayName);
  const subMenu = generateDropdownItems(item.subMenu.items, compact);
  if (item.event.url) {
    // Selecting the item opens the submenu, so offer its link there instead
    const link = Object.assign({}, item, {
      event: { url: item.event.url, type: item.event.type },
    });
    subMenu.prepend(Templates.menuItem(link), Templates.separator());
  }
  subMenu.prepend(back, Templates.separator());

  const instance = tippy(
    document.createElement("div"),
    Object.assign({}, Templates.dropdown(), {
      content: subMenu,
      trigger: "manual",
      placement: parent.props.placement,
      offset: parent.props.offset,
      getReferenceClientRect: () => parent.reference.getBoundingClientRect(),
      onShow: () => parent.reference.setAttribute("aria-expanded", "true"),
      onHide: () => parent.reference.setAttribute("aria-expanded", "false"),
      onHidden: (subMenuInstance) => subMenuInstance.destroy(),
    }),
  );

  subMenu.addEventListener("click", (event) => {
    if (event.target.closest("[data-dropdown-keep-open]")) {
      return;
    }

    if (event.target.closest(".jenkins-dropdown__item")) {
      instance.hide();
    }
  });

  back.addEventListener("click", () => {
    instance.hide();
    parent.show();
  });

  parent.hide();
  instance.show();
}

/**
 * Generates the contents for the dropdown
 * @param {DropdownItem[]}  items
 * @param {boolean}  compact
 * @param {string}  context
 */
function generateDropdownItems(items, compact = false, context = "") {
  const menuItems = document.createElement("div");
  menuItems.classList.add("jenkins-dropdown");
  menuItems.setAttribute("role", "menu");
  if (compact === true) {
    menuItems.classList.add("jenkins-dropdown--compact");
  }

  items
    .map((item) => {
      if (item.type === "CUSTOM") {
        // Submenus can be generated repeatedly, and appending a fragment empties it
        return item.contents.cloneNode(true);
      }

      if (item.type === "HEADER") {
        return Templates.heading(item.displayName);
      }

      if (item.type === "SEPARATOR") {
        return Templates.separator();
      }

      if (item.type === "DISABLED") {
        return Templates.disabled(item.displayName);
      }

      const menuItem = Templates.menuItem(
        item,
        "jenkins-dropdown__item",
        context,
      );

      // Split buttons only show their primary action in a dropdown, so get no submenu
      if (item.event && item.event.actions != null && !item.event.event) {
        menuItem.dataset.dropdownKeepOpen = "";

        const alwaysDrillDown = window.matchMedia(DRILL_DOWN_QUERY).matches;
        menuItem.addEventListener("click", (event) => {
          // A touchscreen can't hover, even if the device also has a mouse
          if (alwaysDrillDown || event.pointerType === "touch") {
            event.preventDefault();
            menuItem._tippy?.hide();
            drillDown(menuItems, item, compact);
          }
        });

        if (alwaysDrillDown) {
          return menuItem;
        }

        tippy(
          menuItem,
          Object.assign({}, Templates.dropdown(), {
            content: generateDropdownItems(item.subMenu.items, false, context),
            trigger: "mouseenter",
            hideOnClick: false,
            placement: "right-start",
            offset: [-8, 0],
          }),
        );
      }

      return menuItem;
    })
    .forEach((item) => menuItems.appendChild(item));

  if (items.length === 0) {
    menuItems.appendChild(Templates.placeholder("No items"));
  }

  makeKeyboardNavigable(
    menuItems,
    () => menuItems.querySelectorAll(".jenkins-dropdown__item"),
    SELECTED_ITEM_CLASS,
    (selectedItem, key, evt) => {
      if (!selectedItem) {
        return;
      }
      switch (key) {
        case "ArrowLeft": {
          const root = selectedItem.closest("[data-tippy-root]");
          if (root) {
            const tippyReference = root._tippy;
            if (tippyReference) {
              tippyReference.hide();
            }
          }
          break;
        }
        case "ArrowRight": {
          const tippyRef = selectedItem._tippy;
          if (!tippyRef) {
            break;
          }

          tippyRef.show();
          tippyRef.props.content
            .querySelector(".jenkins-dropdown__item")
            .classList.add(SELECTED_ITEM_CLASS);
          break;
        }
        default:
          if (selectedItem.onkeypress) {
            selectedItem.onkeypress(evt);
          }
      }
    },
    (container) => {
      const isVisible =
        window.getComputedStyle(container).visibility === "visible";
      const isLastDropdown = Array.from(
        document.querySelectorAll(".jenkins-dropdown"),
      )
        .filter((dropdown) => container !== dropdown)
        .filter(
          (dropdown) =>
            window.getComputedStyle(dropdown).visibility === "visible",
        )
        .every(
          (dropdown) =>
            !(
              container.compareDocumentPosition(dropdown) &
              Node.DOCUMENT_POSITION_FOLLOWING
            ),
        );

      return isVisible && isLastDropdown;
    },
  );

  behaviorShim.applySubtree(menuItems);

  return menuItems;
}

function validateDropdown(e) {
  if (e.targetUrl) {
    const method = e.getAttribute("checkMethod") || "post";
    try {
      FormChecker.delayedCheck(e.targetUrl(), method, e.targetElement);
    } catch (x) {
      console.warn(x);
    }
  }
}

function getMaxSuggestionCount(e, defaultValue) {
  return parseInt(e.dataset["maxsuggestions"]) || defaultValue;
}

function debounce(callback) {
  callback.running = false;
  return () => {
    if (!callback.running) {
      callback.running = true;
      setTimeout(() => {
        callback();
        callback.running = false;
      }, 300);
    }
  };
}

/**
 * Generates the contents for the dropdown
 * @param {DropdownItem[]}  items
 * @return {DropdownItem[]}
 */
function mapChildrenItemsToDropdownItems(items) {
  /** @type {number | null} */
  let initialGroup = null;

  return items.flatMap((item) => {
    if (item.type === "HEADER") {
      return {
        type: "HEADER",
        displayName: item.displayName,
      };
    }

    if (item.type === "SEPARATOR") {
      return {
        type: "SEPARATOR",
      };
    }

    const response = [];

    if (
      initialGroup != null &&
      item.group?.order !== initialGroup &&
      item.group.order > 2
    ) {
      response.push({
        type: "SEPARATOR",
      });
    }
    initialGroup = item.group?.order;

    response.push(item);
    return response;
  });
}

/**
 * @param {DOMStringMap} attributes
 * @return {{text: string, tooltip: string, severity: string} | undefined}
 */
function convertBadge(attributes) {
  if (!attributes.dropdownBadgeSeverity) {
    return undefined;
  }

  return {
    text: attributes.dropdownBadgeText,
    tooltip: attributes.dropdownBadgeTooltip,
    severity: attributes.dropdownBadgeSeverity,
  };
}

/**
 * @param {HTMLElement[]} children
 * @return {DropdownItem[]}
 */
function convertHtmlToItems(children) {
  return Array.from(children).flatMap((child) => {
    const attributes = child.dataset;

    /** @type {DropdownItemType} */
    const type = child.dataset.dropdownType;

    switch (type) {
      case "ITEM": {
        /** @type {MenuItemDropdownItem} */
        const item = {
          type: "ITEM",
          displayName: attributes.dropdownText,
          id: attributes.dropdownId,
          icon: attributes.dropdownIcon,
          iconXml: attributes.dropdownIcon,
          clazz: attributes.dropdownClazz,
          semantic: attributes.dropdownSemantic,
        };

        if (attributes.dropdownConfirmationTitle) {
          item.event = {
            title: attributes.dropdownConfirmationTitle,
            description: attributes.dropdownConfirmationDescription,
            postTo: attributes.dropdownConfirmationUrl,
          };
        }

        if (attributes.dropdownHref) {
          item.event = {
            url: attributes.dropdownHref,
            type: "GET",
          };
        }

        item.badge = convertBadge(attributes);

        return item;
      }
      case "SUBMENU": {
        /** @type {MenuItemDropdownItem} */
        const item = {
          type: "ITEM",
          displayName: attributes.dropdownText,
          icon: attributes.dropdownIcon,
          iconXml: attributes.dropdownIcon,
          event: {
            actions: [],
          },
          subMenu: {
            items: convertHtmlToItems(child.content.children),
          },
          badge: convertBadge(attributes),
        };

        if (attributes.dropdownHref) {
          item.event.url = attributes.dropdownHref;
          item.event.type = "GET";
        }

        return item;
      }
      case "SEPARATOR":
        return { type: type };
      case "HEADER":
        return { type: type, displayName: attributes.dropdownText };
      case "CUSTOM":
        return { type: type, contents: child.content.cloneNode(true) };
      default:
        // Plugins provide jumplists, so don't let an unknown element break the whole menu
        return [];
    }
  });
}

export default {
  generateDropdown,
  generateDropdownItems,
  validateDropdown,
  getMaxSuggestionCount,
  debounce,
  mapChildrenItemsToDropdownItems,
  convertHtmlToItems,
};
