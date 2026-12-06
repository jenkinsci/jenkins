document.addEventListener("DOMContentLoaded", function () {
  function initSearchBar() {
    const searchBarInput = document.querySelector("#settings-search-bar");
    const rootUrl = document.head.dataset.rooturl;
    let settings = [];

    function normalizeUrl(url) {
      return new URL(url, window.location.href).href.replace(/\/$/, "");
    }

    function suggestions() {
      const links = Array.from(
        document.querySelectorAll(
          ".jenkins-section__item, #tasks .task-link-wrapper",
        ),
      )
        .map((item) => ({
          url: item.querySelector("a").href,
          icon: item.querySelector(
            ".jenkins-section__item__icon svg, .jenkins-section__item__icon img, .task-icon-link svg, .task-icon-link img",
          ).outerHTML,
          label: (
            item.querySelector("dt") ||
            item.querySelector(".task-link-text") ||
            item.querySelector(".task-link")
          ).textContent,
        }))
        .filter((item) => !item.url.endsWith("#"));

      // The server also returns the links shown on this page, only add what's new
      const linkUrls = new Set(links.map((item) => normalizeUrl(item.url)));
      return links.concat(
        settings.filter((item) => !linkUrls.has(normalizeUrl(item.url))),
      );
    }

    searchBarInput.suggestions = suggestions;

    // Settings live on other pages, so ask the server which ones can be reached
    fetch(`${rootUrl}/manage/search/suggest?query=&scoped=true`)
      .then((rsp) => (rsp.ok ? rsp.json() : { suggestions: [] }))
      .then((data) => {
        settings = data.suggestions.map((item) => ({
          url: `${rootUrl}${item.url}`,
          icon: item.icon,
          label: item.name,
        }));
        // Reassigning re-renders the results if the user has already typed something
        searchBarInput.suggestions = suggestions;
      })
      .catch(() => {});
  }

  function initMessages() {
    const messagesContainer = document.querySelector(".manage-messages");
    if (!messagesContainer) {
      return;
    }

    const updateLastVisibleMessageMargin = () => {
      const messageDivs = Array.from(messagesContainer.children).filter(
        (el) => el.tagName === "DIV",
      );

      const visibleDivs = messageDivs.filter((el) => {
        const style = window.getComputedStyle(el);
        return (
          style.display !== "none" &&
          style.visibility !== "hidden" &&
          !el.hasAttribute("hidden") &&
          el.getClientRects().length > 0
        );
      });

      const lastVisible = visibleDivs[visibleDivs.length - 1];
      messageDivs.forEach((el) => {
        const margin = el === lastVisible ? "var(--section-padding)" : "";
        // This observer also watches style changes, so avoid redundant writes.
        if (el.style.marginBottom !== margin) {
          el.style.marginBottom = margin;
        }
      });
    };

    let rafId = null;
    const scheduleUpdate = () => {
      if (rafId !== null) {
        return;
      }
      rafId = requestAnimationFrame(() => {
        rafId = null;
        updateLastVisibleMessageMargin();
      });
    };

    updateLastVisibleMessageMargin();

    const observer = new MutationObserver(scheduleUpdate);
    observer.observe(messagesContainer, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["style", "class", "hidden", "aria-hidden"],
    });
  }

  initSearchBar();
  initMessages();
});
