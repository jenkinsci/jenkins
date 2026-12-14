/**
 * Keeps the dashboard's tabs on one row: shows the current tab, fades the edges that have more tabs beyond them,
 * and lets a mouse wheel scroll them sideways.
 */
export function initTabs(tabs) {
  const update = () => {
    const end = tabs.scrollWidth - tabs.clientWidth;
    tabs.classList.toggle(
      "app-dashboard-tabs--fade-start",
      tabs.scrollLeft > 1,
    );
    tabs.classList.toggle(
      "app-dashboard-tabs--fade-end",
      end > 1 && tabs.scrollLeft < end - 1,
    );
  };

  const current = tabs.querySelector("[aria-current=page]");
  if (current && tabs.scrollWidth > tabs.clientWidth) {
    tabs.scrollLeft =
      current.offsetLeft - (tabs.clientWidth - current.offsetWidth) / 2;
  }

  tabs.addEventListener("scroll", update, { passive: true });
  tabs.addEventListener(
    "wheel",
    (event) => {
      const overflowing = tabs.scrollWidth > tabs.clientWidth;
      if (overflowing && Math.abs(event.deltaY) > Math.abs(event.deltaX)) {
        event.preventDefault();
        tabs.scrollLeft += event.deltaY;
      }
    },
    { passive: false },
  );
  if (window.ResizeObserver) {
    new ResizeObserver(update).observe(tabs);
  } else {
    window.addEventListener("resize", update);
  }
  update();
}
