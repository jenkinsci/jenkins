import behaviorShim from "@/util/behavior-shim";

function registerStopButton(link) {
  let question = link.getAttribute("data-confirm");
  let url = link.getAttribute("href");
  link.addEventListener("click", function (e) {
    e.preventDefault();
    var execute = function () {
      fetch(url, {
        method: "post",
        headers: crumb.wrap({}),
      });
    };
    if (question != null) {
      dialog
        .confirm(question, {
          type: "destructive",
          okText: dialog.translations.stop,
          cancelText: dialog.translations.cancel,
        })
        .then(() => {
          execute();
        });
    } else {
      execute();
    }
  });
}

function init() {
  behaviorShim.specify(
    ".stop-button-link, [data-type='stop-button']",
    "stop-button-link",
    0,
    (element) => {
      registerStopButton(element);
    },
  );
}

export default { init };
