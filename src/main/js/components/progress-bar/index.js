import behaviorShim from "@/util/behavior-shim";

function init() {
  behaviorShim.specify(
    "TABLE.progress-bar, div.app-progress-bar",
    "table-progress-bar",
    22,
    (element) => {
      element.onclick = () => {
        const href = element.getAttribute("href");
        if (href != null) {
          window.location = href;
        }
      };
    },
  );
}

export default { init };
