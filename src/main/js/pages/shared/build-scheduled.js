import behaviorShim from "@/util/behavior-shim";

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
      })
      .then(scheduleNext, scheduleNext);
  }

  function scheduleNext() {
    if (attempts < MAX_REFRESHES) {
      setTimeout(refresh, REFRESH_INTERVAL);
    }
  }

  refresh();
}

/**
 * Refreshes the build bar's controls when a new build is scheduled from a job or build page.
 */
function init() {
  document.addEventListener("jenkins:build-scheduled", refreshRunControls);
}

init();
