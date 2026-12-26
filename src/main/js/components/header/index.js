import updateActionsForTouch from "@/components/header/actions-touch";
import computeBreadcrumbs from "@/components/header/breadcrumbs-overflow";

function init() {
  computeOverflow();
  updateActionsForTouch();

  // Page content can introduce a scrollbar without resizing the window.
  const breadcrumbBar = document.querySelector("#breadcrumbBar");
  if (breadcrumbBar && typeof ResizeObserver === "function") {
    let lastWidth = breadcrumbBar.getBoundingClientRect().width;
    new ResizeObserver(() => {
      const width = breadcrumbBar.getBoundingClientRect().width;
      if (width !== lastWidth) {
        lastWidth = width;
        computeOverflow();
      }
    }).observe(breadcrumbBar);
  } else if (breadcrumbBar) {
    // HtmlUnit and browsers without ResizeObserver still handle viewport resizes.
    let lastWidth = window.innerWidth;
    window.addEventListener("resize", () => {
      if (window.innerWidth !== lastWidth) {
        lastWidth = window.innerWidth;
        computeOverflow();
      }
    });
  }

  window.addEventListener("computeHeaderOverflow", () => {
    computeOverflow();
  });

  window.addEventListener("load", () => {
    // We can't use :has due to HtmlUnit CSS Parser not supporting it, so
    // these are workarounds for that same behaviour
    if (!document.querySelector(".jenkins-breadcrumbs__list-item")) {
      document
        .querySelector(".jenkins-header")
        .classList.add("jenkins-header--no-breadcrumbs");
    }
  });
}

function computeOverflow() {
  computeBreadcrumbs();
}

init();
