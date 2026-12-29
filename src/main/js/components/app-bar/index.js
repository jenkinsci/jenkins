import behaviorShim from "@/util/behavior-shim";
import Utils from "@/components/dropdowns/utils";
import Templates from "@/components/dropdowns/templates";
import { xmlEscape } from "@/util/security";

function registerBottomAppBarShadow(element) {
  const observer = new IntersectionObserver(
    ([entry]) =>
      entry.target.classList.toggle(
        "jenkins-bottom-app-bar__shadow--stuck",
        entry.intersectionRatio < 1,
      ),
    {
      threshold: [1],
      root: element.closest("dialog"),
    },
  );

  observer.observe(element);
}

function init() {
  // Generates inline actions and an overflow menu if necessary
  behaviorShim.specify(
    "[data-type='auto-overflow']",
    "-dropdowns-",
    1000,
    (element) => {
      const template = JSON.parse(element.nextSibling.content.textContent);
      const topLevelActions = Utils.mapChildrenItemsToDropdownItems(
        template.items,
      );
      const compact = element.dataset.compact === "true";
      const drawn = new Map(
        Array.from(element.parentNode.children)
          .filter((child) => child.dataset.appBarIndex)
          .map((child) => [Number(child.dataset.appBarIndex), child]),
      );

      // Add top-level items before the overflow menu: those drawn on the server, so that they show with the page,
      // only need what they do; any others are drawn here, in their places
      const buttons = topLevelActions.map((item, index) => {
        if (compact) {
          // Dense contexts such as list rows have no room for labels,
          // so fall back to a tooltip and match the tertiary button styling
          item.tooltip = xmlEscape(item.displayName);
          item.displayName = "";
          item.clazz = [item.clazz, "jenkins-button--tertiary"]
            .filter(Boolean)
            .join(" ");
        } else if (index > 0) {
          // Only the first button in an app bar should have an icon
          item.icon = null;
          item.iconXml = null;
        }
        if (drawn.has(index)) {
          return Templates.bindMenuItem(
            drawn.get(index),
            item,
            "jenkins-button",
            template.url,
          );
        }
        const button = Templates.menuItem(item, "jenkins-button", template.url);
        button.dataset.appBarIndex = index;
        return button;
      });
      // Each button that was not drawn goes before the one after it
      buttons.reduceRight((next, button) => {
        if (button.parentNode !== element.parentNode) {
          element.parentNode.insertBefore(button, next);
        }
        return button;
      }, element);
      buttons.forEach((button) => behaviorShim.applySubtree(button, true));
    },
  );

  behaviorShim.specify(
    ".jenkins-bottom-app-bar__shadow",
    "jenkins-bottom-app-bar__shadow",
    0,
    registerBottomAppBarShadow,
  );
}

export default { init };
