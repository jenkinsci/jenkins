import behaviorShim from "@/util/behavior-shim";

// Converts a page's section headings into clickable tabs, see 'About Jenkins' page for example
const tabPanes = document.querySelectorAll(".jenkins-tab-pane");

// Hide tab panes
tabPanes.forEach((tabPane) => {
  tabPane.style.display = "none";
});

// Show the first
tabPanes[0].style.display = "block";

const tabBar = document.createElement("div");
tabBar.className = "app-build-tabs jenkins-!-margin-bottom-3";

// Add tabs for each tab pane
tabPanes.forEach((tabPane, index) => {
  const tabPaneTitle = tabPane.querySelector(".jenkins-tab-pane__title");
  tabPaneTitle.style.display = "none";

  const tab = document.createElement("a");
  tab.setAttribute("href", "#");
  tab.className = "jenkins-button";

  const label = document.createElement("span");
  label.className = "app-build-tabs__label";
  label.dataset.label = tabPaneTitle.textContent;
  label.textContent = tabPaneTitle.textContent;
  tab.append(label);

  if (index !== 0) {
    tab.classList.add("jenkins-button--tertiary");
  }

  tab.addEventListener("click", function (e) {
    e.preventDefault();
    tabBar.querySelectorAll("a").forEach((otherTab) => {
      otherTab.classList.add("jenkins-button--tertiary");
    });
    tab.classList.remove("jenkins-button--tertiary");

    tabPanes.forEach((tabPane) => {
      tabPane.style.display = "none";
    });
    tabPanes[index].style.display = "block";
  });

  tabBar.append(tab);
});

tabPanes[0].parentElement.insertBefore(tabBar, tabPanes[0]);
behaviorShim.applySubtree(tabBar, true);
