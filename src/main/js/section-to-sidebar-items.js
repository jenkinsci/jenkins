import { createElementFromHtml, toId } from "./util/dom";

const HEADER_SELECTOR =
  ".config-table .jenkins-app-bar h2, .config-table > .jenkins-section > .jenkins-section__title, .config-table > section > .jenkins-section > .jenkins-section__title";
const DEFAULT_ICON = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><path d="M262.29 192.31a64 64 0 1057.4 57.4 64.13 64.13 0 00-57.4-57.4zM416.39 256a154.34 154.34 0 01-1.53 20.79l45.21 35.46a10.81 10.81 0 012.45 13.75l-42.77 74a10.81 10.81 0 01-13.14 4.59l-44.9-18.08a16.11 16.11 0 00-15.17 1.75A164.48 164.48 0 01325 400.8a15.94 15.94 0 00-8.82 12.14l-6.73 47.89a11.08 11.08 0 01-10.68 9.17h-85.54a11.11 11.11 0 01-10.69-8.87l-6.72-47.82a16.07 16.07 0 00-9-12.22 155.3 155.3 0 01-21.46-12.57 16 16 0 00-15.11-1.71l-44.89 18.07a10.81 10.81 0 01-13.14-4.58l-42.77-74a10.8 10.8 0 012.45-13.75l38.21-30a16.05 16.05 0 006-14.08c-.36-4.17-.58-8.33-.58-12.5s.21-8.27.58-12.35a16 16 0 00-6.07-13.94l-38.19-30A10.81 10.81 0 0149.48 186l42.77-74a10.81 10.81 0 0113.14-4.59l44.9 18.08a16.11 16.11 0 0015.17-1.75A164.48 164.48 0 01187 111.2a15.94 15.94 0 008.82-12.14l6.73-47.89A11.08 11.08 0 01213.23 42h85.54a11.11 11.11 0 0110.69 8.87l6.72 47.82a16.07 16.07 0 009 12.22 155.3 155.3 0 0121.46 12.57 16 16 0 0015.11 1.71l44.89-18.07a10.81 10.81 0 0113.14 4.58l42.77 74a10.8 10.8 0 01-2.45 13.75l-38.21 30a16.05 16.05 0 00-6.05 14.08c.33 4.14.55 8.3.55 12.47z" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="32"/></svg>`;

// Keep the clicked section selected when several sections share the same scroll position.
const SCROLL_KEYS = new Set([
  "ArrowUp",
  "ArrowDown",
  "PageUp",
  "PageDown",
  "Home",
  "End",
  " ",
]);
let clickedSection = null;
let clickedScrollTarget = 0;
let clickedScrollLastY = 0;
let clickedScrollReached = false;

window.addEventListener("load", function () {
  const sidebarItems = document.querySelector("#tasks");
  const sectionHeaders = document.querySelectorAll(HEADER_SELECTOR);

  // Create the sidebar items
  sectionHeaders.forEach(function (header, i) {
    const headerId = toId(header.textContent);
    header.id = headerId;
    const icon = header.querySelector("svg")
      ? header.querySelector("svg").outerHTML
      : DEFAULT_ICON;
    const item = createElementFromHtml(`
        <div class="task">
            <span class="task-link-wrapper">
                <button data-section-id=${headerId} class="task-link">
                    <span class="task-icon-link">
                        ${icon}
                    </span>
                    <span class="task-link-text">
                        ${header.textContent}
                    </span>
                </button>
            </span>
        </div>
    `);
    item.addEventListener("click", () => {
      const headerToScrollTo = document.getElementById(
        item.querySelector(".task-link").dataset.sectionId,
      );

      const sectionTopPosition =
        headerToScrollTo.getBoundingClientRect().top + window.scrollY - 70;
      const maxScroll = Math.max(
        0,
        document.documentElement.scrollHeight - window.innerHeight,
      );
      clickedSection = headerToScrollTo;
      clickedScrollTarget =
        i === 0 ? 0 : Math.max(0, Math.min(sectionTopPosition, maxScroll));
      clickedScrollLastY = Math.max(window.scrollY, 0);
      clickedScrollReached = false;
      onScroll();

      window.scrollTo({
        top: clickedScrollTarget,
        behavior: "smooth",
      });
    });

    sidebarItems.insertAdjacentElement("beforeend", item);
  });

  // TODO - Remove when Matrix-Project plugin has been updated to only have one enable/disable project toggle
  // Having multiple toggles on the same page for the same field corrupts submission for that field, so
  // remove all but the first
  document
    .querySelectorAll(".jenkins-form-item + span input[name='enable']")
    .forEach((input) => {
      input.parentElement.remove();
    });

  // Resume scroll-based selection when the user navigates manually.
  const clearClickedSection = () => {
    if (!clickedSection) {
      return;
    }
    clickedSection = null;
    onScroll();
  };
  document.addEventListener("wheel", clearClickedSection, { passive: true });
  document.addEventListener("touchmove", clearClickedSection, {
    passive: true,
  });
  document.addEventListener(
    "keydown",
    (event) => {
      const target = event.target;
      if (
        target instanceof HTMLElement &&
        (target.isContentEditable ||
          ["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName))
      ) {
        return;
      }
      if (SCROLL_KEYS.has(event.key)) {
        clearClickedSection();
      }
    },
    { passive: true },
  );
  document.addEventListener("scrollend", () => {
    if (
      clickedSection &&
      Math.abs(Math.max(window.scrollY, 0) - clickedScrollTarget) > 2
    ) {
      clearClickedSection();
    }
  });

  document.addEventListener("scroll", () => onScroll());
  onScroll();
});

/**
 * Change the selected item depending on the user's vertical scroll position
 */
function onScroll() {
  const scrollY = Math.max(window.scrollY, 0);
  const sectionHeaders = document.querySelectorAll(HEADER_SELECTOR);
  if (sectionHeaders.length === 0) {
    return;
  }

  // Find the scroll position at which each section normally becomes active.
  const offsets = Array.from(sectionHeaders, (section, i) => {
    if (i === 0) {
      return 0;
    }
    const previousSection =
      i === 1
        ? document.querySelectorAll(".jenkins-section")[0]
        : sectionHeaders[i - 1].parentNode;
    return (
      section.parentNode.getBoundingClientRect().top +
      window.scrollY -
      (previousSection?.offsetHeight || 0) / 2
    );
  });

  // Sections near the bottom may never reach their normal activation positions.
  // Spread those positions over the remaining scrollable distance.
  const maxScroll = Math.max(
    0,
    document.documentElement.scrollHeight - window.innerHeight,
  );
  const lastOffset = offsets[offsets.length - 1];
  const firstUnreachable = offsets.findIndex((offset) => offset > maxScroll);
  if (maxScroll > 0 && lastOffset > maxScroll && firstUnreachable > 0) {
    const anchor = offsets[firstUnreachable - 1];
    const scale = (maxScroll - anchor) / (lastOffset - anchor);
    for (let i = firstUnreachable; i < offsets.length; i++) {
      offsets[i] = anchor + (offsets[i] - anchor) * scale;
    }
  }

  let selectedSection = sectionHeaders[0];
  sectionHeaders.forEach((section, i) => {
    if (scrollY >= offsets[i]) {
      selectedSection = section;
    }
  });

  if (maxScroll > 0 && scrollY >= maxScroll - 1) {
    selectedSection = sectionHeaders[sectionHeaders.length - 1];
  }

  // A later scroll, including dragging the scrollbar, resumes normal selection.
  if (clickedSection) {
    const distance = Math.abs(scrollY - clickedScrollTarget);
    const prevDistance = Math.abs(clickedScrollLastY - clickedScrollTarget);
    if (distance <= 2) {
      clickedScrollReached = true;
    } else if (clickedScrollReached || distance > prevDistance + 1) {
      clickedSection = null;
    }
    clickedScrollLastY = scrollY;
  }
  selectedSection = clickedSection || selectedSection;

  document.querySelectorAll(".task-link--active").forEach(function (selected) {
    selected.classList.remove("task-link--active");
  });

  document
    .querySelector(".task-link[data-section-id='" + selectedSection.id + "']")
    .classList.add("task-link--active");
}
