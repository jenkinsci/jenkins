import behaviorShim from "@/util/behavior-shim";

function tabsOf(tabs) {
  return Array.from(tabs.querySelectorAll(":scope > a"));
}

function selectedTab(tabs) {
  return tabsOf(tabs).find((tab) =>
    tab.classList.contains("jenkins-tabs__tab--selected"),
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

function scrollToSelected(tabs) {
  const tab = selectedTab(tabs);
  if (!tab) {
    return;
  }
  tabs.scrollLeft = tab.offsetLeft - (tabs.clientWidth - tab.offsetWidth) / 2;
}

function registerTabs(tabs) {
  if (tabs.classList.contains("jenkins-tabs--sliding")) {
    return;
  }

  const pill = document.createElement("span");
  pill.className = "jenkins-tabs__pill";
  pill.setAttribute("aria-hidden", "true");
  tabs.prepend(pill);
  tabs.classList.add("jenkins-tabs--sliding");

  let currentTab = null;
  let squishAnimation = null;

  /** Briefly squashes the pill as it moves so the slide feels springy rather than rigid. */
  const squish = () => {
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      return;
    }
    const scale = getComputedStyle(pill).scale;
    if (squishAnimation) {
      squishAnimation.cancel();
    }
    squishAnimation = pill.animate(
      [
        { scale: scale === "none" ? "1 1" : scale },
        { scale: "1.015 0.85", offset: 0.4 },
        { scale: "1 1" },
      ],
      { duration: 350, easing: "ease-out" },
    );
  };

  const moveTo = (tab, animate) => {
    if (!tab) {
      return;
    }
    if (tab !== currentTab) {
      if (currentTab) {
        currentTab.classList.remove("jenkins-tabs__current");
      }
      if (animate && currentTab) {
        squish();
      }
      tab.classList.add("jenkins-tabs__current");
      currentTab = tab;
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
  scrollToSelected(tabs);

  tabs.addEventListener("mousemove", (event) => {
    moveTo(tabUnderPointer(tabs, event), true);
  });

  tabs.addEventListener("mouseleave", () => {
    moveTo(selectedTab(tabs), true);
  });

  tabs.addEventListener("focusin", (event) => {
    const tab = event.target.closest(".jenkins-tabs__tab");
    moveTo(tab, true);
    if (!tab || !tab.matches(":focus-visible")) {
      return;
    }
    pill.animate(
      [
        { boxShadow: "var(--focus-ring--hidden)" },
        { boxShadow: "var(--focus-ring--keyboard)" },
      ],
      {
        duration: 200,
        easing: "ease",
        pseudoElement: "::after",
      },
    );
  });

  tabs.addEventListener("focusout", (event) => {
    if (tabs.contains(event.relatedTarget)) {
      return;
    }
    moveTo(selectedTab(tabs), true);
  });

  const resizeObserver = new ResizeObserver(() => moveTo(currentTab, true));
  resizeObserver.observe(tabs);
  tabsOf(tabs).forEach((tab) => resizeObserver.observe(tab));

  new MutationObserver((records) => {
    const selectionChanged = records.some(
      (record) =>
        record.target.tagName === "A" &&
        record.oldValue.includes("jenkins-tabs__tab--selected") !==
          record.target.classList.contains("jenkins-tabs__tab--selected"),
    );
    if (selectionChanged) {
      moveTo(selectedTab(tabs), true);
    }
  }).observe(tabs, {
    attributes: true,
    attributeFilter: ["class"],
    attributeOldValue: true,
    subtree: true,
  });
}

function init() {
  behaviorShim.specify(".jenkins-tabs", "jenkins-tabs", 0, registerTabs);
}

export default { init };
