Behaviour.specify(
  "#disabled-banner #enable-disable-project",
  "make-disabled-banner",
  0,
  function (toggle) {
    toggle.addEventListener("change", function () {
      if (toggle.checked) {
        toggle.form.requestSubmit();
      }
    });
  },
);
