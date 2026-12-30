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
  const findScript = () =>
    scriptUrl && document.querySelector(`script[src="${scriptUrl}"]`);
  const existingScript = findScript();

  const element = Templates.menuItem(
    menuItem,
    "jenkins-dropdown__item",
    baseUrl,
  );
  runner.replaceChildren(element);
  document.body.append(runner);

  if (!existingScript && findScript()) {
    // The menu item started loading the script, and applies its behaviours to the item once it has loaded
    findScript().addEventListener("load", () => element.click(), {
      once: true,
    });
    return;
  }

  const run = () => {
    behaviorShim.applySubtree(runner, true);
    element.click();
  };

  if (existingScript?.dataset.loading) {
    // Another menu item is still loading the script
    existingScript.addEventListener("load", run, { once: true });
    return;
  }

  run();
}
