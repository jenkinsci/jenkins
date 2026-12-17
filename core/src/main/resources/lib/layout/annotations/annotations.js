Behaviour.specify(
  ".app-annotations__details",
  "annotations",
  0,
  function (details) {
    // One request at a time, so the state of the last toggle is the one remembered
    let saved = Promise.resolve();
    details.addEventListener("toggle", function () {
      const collapsed = !details.open;
      if (String(collapsed) === details.dataset.collapsed) {
        // The initial state, rendered by the server
        return;
      }
      details.dataset.collapsed = String(collapsed);
      saved = saved
        .then(function () {
          return fetch(details.dataset.toggleUrl + "&collapsed=" + collapsed, {
            method: "post",
            headers: crumb.wrap({}),
            redirect: "manual",
          });
        })
        .catch(function () {
          // Not remembered; the next toggle tries again
        });
    });
  },
);
