import behaviorShim from "@/util/behavior-shim";

function tabsOf(tabs) {
  return Array.from(tabs.querySelectorAll(":scope > a"));
}

function selectedTab(tabs) {
  return tabsOf(tabs).find(
    (tab) => !tab.classList.contains("jenkins-button--tertiary"),
  );
}

function tabUnderPointer(tabs, event) {
  return tabsOf(tabs).find((tab) => {
    const rect = tab.getBoundingClientRect();
    return (
      event.clientX >= rect.left &&
      event.clientX <= rect.right &&
      event.clientY >= rect.top &&
      event.clientY <= rect.bottom
    );
  });
}

function registerTabs(tabs) {
  if (tabs.classList.contains("app-build-tabs--sliding")) {
    return;
  }

  const pill = document.createElement("span");
  pill.className = "app-build-tabs__pill";
  pill.setAttribute("aria-hidden", "true");
  tabs.prepend(pill);
  tabs.classList.add("app-build-tabs--sliding");

  const moveTo = (tab, animate) => {
    if (!tab) {
      return;
    }
    if (!animate) {
      pill.style.transition = "none";
    }
    pill.style.translate = `${tab.offsetLeft}px ${tab.offsetTop}px`;
    pill.style.width = `${tab.offsetWidth}px`;
    pill.style.height = `${tab.offsetHeight}px`;
    if (!animate) {
      pill.getBoundingClientRect();
      pill.style.transition = "";
    }
  };

  moveTo(selectedTab(tabs), false);

  tabs.addEventListener("mousemove", (event) => {
    moveTo(tabUnderPointer(tabs, event), true);
  });

  tabs.addEventListener("mouseleave", () => {
    moveTo(selectedTab(tabs), true);
  });

  new MutationObserver(() => moveTo(selectedTab(tabs), true)).observe(tabs, {
    attributes: true,
    attributeFilter: ["class"],
    subtree: true,
  });
}

function init() {
  behaviorShim.specify(".app-build-tabs", "app-build-tabs", 0, registerTabs);
}

export default { init };
