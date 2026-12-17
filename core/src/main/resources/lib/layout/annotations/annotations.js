Behaviour.specify(
  ".app-annotations__details",
  "annotations",
  0,
  function (details) {
    details.addEventListener("toggle", function () {
      const collapsed = !details.open;
      if (String(collapsed) === details.dataset.collapsed) {
        // The initial state, rendered by the server
        return;
      }
      details.dataset.collapsed = String(collapsed);
      fetch(details.dataset.toggleUrl + "&collapsed=" + collapsed, {
        method: "post",
        headers: crumb.wrap({}),
        redirect: "manual",
      });
    });
  },
);
