(function () {
  const buildBar = document.querySelector(".app-build-bar[data-actions-url]");
  if (!buildBar) {
    return;
  }

  const headline = buildBar.querySelector("[data-build-progress-url]");
  const title = document.title;

  function setTitle(progress) {
    const percentage = Number.parseFloat(progress);
    if (!Number.isFinite(percentage) || percentage < 0) {
      return;
    }

    document.title = "(" + Math.min(100, percentage) + "%) " + title;
  }

  function refreshControls() {
    fetch(buildBar.dataset.actionsUrl).then((rsp) => {
      if (!rsp.ok) {
        return;
      }

      rsp.text().then((responseText) => {
        const controls = buildBar.querySelector(".app-build-bar__controls");
        document.startViewTransition(() => {
          controls.innerHTML = responseText;
          Behaviour.applySubtree(controls);
        });
      });
    });
  }

  buildBar.addEventListener("jenkins:build-progress", (event) => {
    if (event.detail.building) {
      setTitle(event.detail.progress);
      return;
    }

    document.title = title;
    if (headline) {
      delete headline.dataset.buildProgressUrl;
    }
    refreshControls();
  });

  setTitle(headline?.dataset.buildProgress);
})();
