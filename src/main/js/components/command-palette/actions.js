import Templates from "@/components/dropdowns/templates";
import behaviorShim from "@/util/behavior-shim";

const runner = document.createElement("div");
runner.hidden = true;

/**
 * Runs a page action the same way its dropdown menu item would
 * @param {Object} menuItem - the action's context menu item
 * @param {string} baseUrl - the URL relative links resolve against
 */
export function runAction(menuItem, baseUrl) {
  const scriptUrl = (menuItem.event?.event ?? menuItem.event)?.javascriptUrl;
  const pendingScript =
    scriptUrl && !document.querySelector(`script[src="${scriptUrl}"]`);

  const element = Templates.menuItem(
    menuItem,
    "jenkins-dropdown__item",
    baseUrl,
  );
  runner.replaceChildren(element);
  document.body.append(runner);

  if (pendingScript) {
    document
      .querySelector(`script[src="${scriptUrl}"]`)
      ?.addEventListener("load", () => element.click(), {
        once: true,
      });
    return;
  }

  behaviorShim.applySubtree(runner, true);
  element.click();
}
