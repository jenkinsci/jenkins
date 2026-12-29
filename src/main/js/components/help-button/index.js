import behaviorShim from "@/util/behavior-shim";

function findHelpArea(button) {
  // Custom condition for repeatable chunks
  if (button.parentNode.classList.contains("repeated-chunk__header")) {
    return button.closest(".repeated-chunk").querySelector(".help-area");
  }

  return (
    findFollowingTR(button, "help-area", "help-sibling") ||
    findFollowingTR(button, "help-area", "setting-help") ||
    findFollowingTR(button, "help-area")
  );
}

function renderHelp(div, rsp, responseText) {
  if (!rsp.ok) {
    div.innerHTML = "<b>ERROR</b>: Failed to load help file: " + rsp.statusText;
    return;
  }

  // Which plugin is this from?
  const from = rsp.headers.get("X-Plugin-From");
  div.innerHTML =
    responseText + (from ? "<div class='from-plugin'>" + from + "</div>" : "");

  // Ensure links open in new window unless explicitly specified otherwise
  div.querySelectorAll("a[href]").forEach((link) => {
    if (!link.hasAttribute("target")) {
      link.setAttribute("target", "_blank");
    }
    if (!link.hasAttribute("rel")) {
      link.setAttribute("rel", "noopener noreferrer");
    }
  });
}

function toggleHelp() {
  const helpArea = findHelpArea(this);
  if (!helpArea) {
    return false;
  }

  let div = helpArea.firstElementChild;
  if (!div.classList.contains("help")) {
    div = div.nextElementSibling.firstElementChild;
  }

  if (helpArea.style.display === "block") {
    helpArea.style.display = "none";
    layoutUpdateCallback.call();
    return false;
  }

  helpArea.style.display = "block";

  fetch(this.getAttribute("helpURL")).then((rsp) => {
    rsp.text().then((responseText) => {
      renderHelp(div, rsp, responseText);
      layoutUpdateCallback.call();
    });
  });

  return false;
}

function registerHelpButton(element) {
  element.onclick = toggleHelp;
  element.tabIndex = 9999; // make help link unnavigable from keyboard
}

function init() {
  behaviorShim.specify(
    "A.jenkins-help-button",
    "a-jenkins-help-button",
    33,
    registerHelpButton,
  );

  // legacy class name
  behaviorShim.specify(
    "A.help-button",
    "a-help-button",
    34,
    registerHelpButton,
  );
}

export default { init };
