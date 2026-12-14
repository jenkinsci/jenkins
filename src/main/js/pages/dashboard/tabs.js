/**
 * Keeps the dashboard's tabs on one row: fades the edges that have more tabs beyond them, and lets a mouse wheel
 * scroll them sideways. The tabs component scrolls the current tab into view.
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

  tabs.addEventListener("scroll", update, { passive: true });
  tabs.addEventListener(
    "wheel",
    (event) => {
      // Ctrl and the wheel, or a pinch on a trackpad, zooms the page
      if (event.ctrlKey) {
        return;
      }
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
