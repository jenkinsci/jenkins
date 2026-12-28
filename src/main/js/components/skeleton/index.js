import behaviorShim from "@/util/behavior-shim";

function init() {
  behaviorShim.specify(
    "DIV.jenkins-form-skeleton, DIV.jenkins-side-panel-skeleton",
    "div-jenkins-form-skeleton",
    50,
    (element) => element.remove(),
  );
}

export default { init };
