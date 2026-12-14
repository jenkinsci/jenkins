import behaviorShim from "@/util/behavior-shim";

export const BUILD_SCHEDULED_EVENT = "jenkins:build-scheduled";

const REFRESH_INTERVAL = 1000;
const MAX_REFRESHES = 10;

function refreshRunControls() {
  const buildBar = document.querySelector(".app-build-bar[data-actions-url]");
  const controls = buildBar?.querySelector(".app-build-bar__controls");
  if (!controls) {
    return;
  }

  let previousResponse;
  let attempts = 0;

  function refresh() {
    attempts++;
    fetch(buildBar.dataset.actionsUrl)
      .then((rsp) => (rsp.ok ? rsp.text() : undefined))
      .then((responseText) => {
        if (responseText !== undefined && responseText !== previousResponse) {
          previousResponse = responseText;
          document.startViewTransition(() => {
            controls.innerHTML = responseText;
            behaviorShim.applySubtree(controls);
          });
        }

        if (attempts < MAX_REFRESHES) {
          setTimeout(refresh, REFRESH_INTERVAL);
        }
      });
  }

  refresh();
}

function init() {
  document.addEventListener(BUILD_SCHEDULED_EVENT, refreshRunControls);
}

export default { init };
