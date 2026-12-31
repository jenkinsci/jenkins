import createPluginSetupWizard from "./plugin-setup-wizard";

function init() {
  document
    .querySelectorAll(".plugin-setup-wizard-container")
    .forEach((container) => {
      // this may get double-initialized
      if (container.children.length === 0) {
        createPluginSetupWizard(container);
      }
    });
}

if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", init);
} else {
  init();
}
