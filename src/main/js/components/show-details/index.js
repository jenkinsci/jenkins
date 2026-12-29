import behaviorShim from "@/util/behavior-shim";

function init() {
  behaviorShim.specify("A.showDetails", "a-showdetails", 49, (element) => {
    element.onclick = () => {
      element.style.display = "none";
      element.nextElementSibling.style.display = "block";
      layoutUpdateCallback.call();
      return false;
    };
  });
}

export default { init };
