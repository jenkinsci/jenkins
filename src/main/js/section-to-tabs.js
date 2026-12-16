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
tabBar.className = "jenkins-tabs jenkins-!-margin-bottom-3";

// Add tabs for each tab pane
tabPanes.forEach((tabPane, index) => {
  const tabPaneTitle = tabPane.querySelector(".jenkins-tab-pane__title");
  tabPaneTitle.style.display = "none";

  const tab = document.createElement("a");
  tab.setAttribute("href", "#");
  tab.className = "jenkins-tabs__tab";

  const label = document.createElement("span");
  label.className = "jenkins-tabs__label";
  label.dataset.label = tabPaneTitle.textContent;
  label.textContent = tabPaneTitle.textContent;
  tab.append(label);

  if (index === 0) {
    tab.classList.add("jenkins-tabs__tab--selected");
  }

  tab.addEventListener("click", function (e) {
    e.preventDefault();
    tabBar.querySelectorAll("a").forEach((otherTab) => {
      otherTab.classList.remove("jenkins-tabs__tab--selected");
    });
    tab.classList.add("jenkins-tabs__tab--selected");

    tabPanes.forEach((tabPane) => {
      tabPane.style.display = "none";
    });
    tabPanes[index].style.display = "block";
  });

  tabBar.append(tab);
});

tabPanes[0].parentElement.insertBefore(tabBar, tabPanes[0]);
behaviorShim.applySubtree(tabBar, true);
