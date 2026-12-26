import debounce from "lodash/debounce";
import BehaviorShim from "@/util/behavior-shim";
import { setClass } from "@/util/dom";
import { observeBuildColumns } from "@/pages/project/build-columns";
import { updateEntries } from "@/pages/project/build-entries";

const STATUS_ITEM_CLASS = "jenkins-search__filter-item";
const MUTED_STATUS_ITEM_CLASS = `${STATUS_ITEM_CLASS}--muted`;
const STATUS_ITEM_ID_PREFIX = "build-status-filter-";
const RESET_BUTTON_ID = "build-status-filter-reset";

BehaviorShim.specify(
  "#buildHistoryPage",
  "build-history-page",
  1000,
  (buildHistoryPage) => {
    // Card/item controls
    const pageSearchInput = document.querySelector("#build-history-search");
    const pageSearch = pageSearchInput.closest(".jenkins-search");
    const pageSearchContainer = pageSearchInput.closest(
      ".jenkins-search-container",
    );
    const statusFilterButton = document.querySelector(
      "#build-status-filter-button",
    );
    const ajaxUrl = buildHistoryPage.getAttribute("page-ajax");
    const container = document.querySelector("#jenkins-builds");
    const contents = container.querySelector("#jenkins-build-history");
    const loadingBuilds = container.querySelector("#loading-builds");
    const noBuilds = buildHistoryPage.querySelector("#no-builds");
    const noBuildsYet = buildHistoryPage.querySelector("#no-builds-yet");

    // Pagination controls
    const paginationControls = document.querySelector("#controls");
    const paginationPrevious = document.querySelector("#up");
    const paginationNext = document.querySelector("#down");

    // Refresh variables
    let buildRefreshTimeout;
    let requestGeneration = 0;
    const updateBuildsRefreshInterval = 5000;
    const fastBuildsRefreshInterval = 1000;
    const fastRefreshDuration = 10000;
    let fastRefreshUntil = 0;

    // Status filter state. Empty means "show everything".
    let selectedStatuses = new Set();

    /**
     * There's nothing to search/filter until the job has had a first build, so
     * hide the controls entirely until then.
     * @param {boolean}  visible
     */
    function setSearchControlsVisible(visible) {
      setClass(pageSearchContainer, "jenkins-hidden", !visible);
      setClass(statusFilterButton, "jenkins-hidden", !visible);
    }

    /**
     * Refresh the 'Builds' card
     * @param {QueryParameters}  options
     */
    function load(options = {}) {
      /** @type {QueryParameters} */
      cancelRefreshTimeout();
      const params = Object.assign({}, options, {
        search: pageSearchInput.value,
        status: Array.from(selectedStatuses).join(","),
      });
      const paginationOrFirst =
        buildHistoryPage.dataset.pageHasUp === "false" ||
        "older-than" in params ||
        "newer-than" in params;

      // Avoid fetching if the page isn't visible
      if (document.hidden) {
        return;
      }

      createRefreshTimeout();

      // When we're not on the first page and this is not a load due to pagination
      // we need to set the correct value for older-than so we fetch the same set of runs
      if (!paginationOrFirst) {
        params["older-than"] = (
          BigInt(buildHistoryPage.dataset.pageEntryNewest) + 1n
        ).toString();
      }

      const generation = ++requestGeneration;
      fetch(ajaxUrl + toQueryString(params)).then((rsp) => {
        if (generation !== requestGeneration) {
          return;
        }
        if (rsp.ok) {
          rsp.text().then((responseText) => {
            if (generation !== requestGeneration) {
              return;
            }
            container.classList.remove("jenkins-item-list--loading");
            debouncedSpinner.cancel();
            pageSearch.classList.remove("jenkins-search--loading");

            // A search term or an active status filter narrows the results, so an
            // empty response then means "no results", not "no builds ever"
            const isFiltered = Boolean(params.search) || Boolean(params.status);

            // Show the 'No results found' notice if there are no builds
            if (responseText.trim() === "") {
              contents.innerHTML = "";
              container.classList.add("jenkins-hidden");
              if (isFiltered) {
                noBuilds.classList.remove("jenkins-hidden");
              } else {
                noBuildsYet.classList.remove("jenkins-hidden");
                setSearchControlsVisible(false);
              }
              loadingBuilds.style.display = "none";
              updateCardControls({
                pageHasUp: false,
                pageHasDown: false,
                pageEntryNewest: false,
                pageEntryOldest: false,
              });
              return;
            }

            // Show the refreshed builds list, only redrawing the builds that changed
            const insertedEntries = updateEntries(contents, responseText);
            container.classList.remove("jenkins-hidden");
            noBuilds.classList.add("jenkins-hidden");
            if (!isFiltered) {
              noBuildsYet.classList.add("jenkins-hidden");
              setSearchControlsVisible(true);
            }
            loadingBuilds.style.display = "none";
            BehaviorShim.applySubtree(insertedEntries, true);

            // Show the card controls
            const dataset = contents.firstElementChild.dataset;
            updateCardControls({
              pageHasUp: dataset.pageHasUp === "true",
              pageHasDown: dataset.pageHasDown === "true",
              pageEntryNewest: dataset.pageEntryNewest,
              pageEntryOldest: dataset.pageEntryOldest,
            });
          });
        } else {
          console.error(
            "Failed to load 'Builds' card, response from API is:",
            rsp,
          );
        }
      });
    }

    /**
     * Shows/hides the card's pagination controls depending on the passed parameter
     * @param {CardControlsOptions}  parameters
     */
    function updateCardControls(parameters) {
      setClass(
        paginationControls,
        "jenkins-hidden",
        !parameters.pageHasUp && !parameters.pageHasDown,
      );
      paginationPrevious.disabled = !parameters.pageHasUp;
      paginationNext.disabled = !parameters.pageHasDown;

      buildHistoryPage.dataset.pageEntryNewest = parameters.pageEntryNewest;
      buildHistoryPage.dataset.pageEntryOldest = parameters.pageEntryOldest;
      buildHistoryPage.dataset.pageHasUp = parameters.pageHasUp;
    }

    paginationPrevious.addEventListener("click", () => {
      load({ "newer-than": buildHistoryPage.dataset.pageEntryNewest });
    });

    paginationNext.addEventListener("click", () => {
      load({ "older-than": buildHistoryPage.dataset.pageEntryOldest });
    });

    function createRefreshTimeout() {
      cancelRefreshTimeout();
      const interval =
        Date.now() < fastRefreshUntil
          ? fastBuildsRefreshInterval
          : updateBuildsRefreshInterval;
      buildRefreshTimeout = window.setTimeout(() => load(), interval);
    }

    function cancelRefreshTimeout() {
      if (buildRefreshTimeout) {
        window.clearTimeout(buildRefreshTimeout);
        buildRefreshTimeout = undefined;
      }
    }

    const debouncedSpinner = debounce(() => {
      pageSearch.classList.add("jenkins-search--loading");
    }, 150);

    const debouncedLoad = debounce(() => {
      load();
    }, 150);

    /**
     * Forces the next call to load() to fetch the first page. Used whenever the
     * search term or status filter changes, since the current page boundaries
     * were computed against the previous, now stale, filter criteria.
     */
    function resetPaging() {
      buildHistoryPage.dataset.pageHasUp = "false";
    }

    pageSearchInput.addEventListener("input", function () {
      // Do not apply results for the old search while the new one is debounced.
      requestGeneration++;
      container.classList.add("jenkins-item-list--loading");
      resetPaging();
      debouncedSpinner();
      debouncedLoad();
    });

    // The dropdown's contents are built by the overflow button's behaviour and
    // appended to the trigger's parent, so delegate from there.
    const statusFilterDropdown = statusFilterButton.parentElement;

    /**
     * @param {Element}  item
     * @return {string}
     */
    function statusOf(item) {
      return item.id.slice(STATUS_ITEM_ID_PREFIX.length);
    }

    /**
     * Applies the current selection to the dropdown's rows, the Reset link, and
     * the funnel trigger button. The rows are only created the first time the
     * dropdown is opened; the observer below re-applies the (initially empty)
     * selection as soon as they exist, so assistive technologies always see an
     * up to date aria-pressed state.
     */
    function renderStatusSelection() {
      const hasSelection = selectedStatuses.size > 0;

      statusFilterDropdown
        .querySelectorAll(`.${STATUS_ITEM_CLASS}`)
        .forEach((item) => {
          const isSelected = selectedStatuses.has(statusOf(item));
          setClass(item, MUTED_STATUS_ITEM_CLASS, hasSelection && !isSelected);
          item.setAttribute("aria-pressed", String(isSelected));
        });

      const resetButton = statusFilterDropdown.querySelector(
        `#${RESET_BUTTON_ID}`,
      );
      if (resetButton) {
        setClass(resetButton, "jenkins-hidden", !hasSelection);
      }

      setClass(statusFilterButton, "jenkins-button--tertiary", !hasSelection);
      setClass(statusFilterButton, "jenkins-!-accent-color", hasSelection);
    }

    statusFilterDropdown.addEventListener("click", (event) => {
      const item = event.target.closest(
        `.${STATUS_ITEM_CLASS}, #${RESET_BUTTON_ID}`,
      );
      if (!item) {
        return;
      }

      // Dropdowns close on any click outside of their trigger, which is no use
      // for a filter you pick several values from - keep this one open.
      event.stopPropagation();

      if (item.id === RESET_BUTTON_ID) {
        selectedStatuses = new Set();
      } else {
        const status = statusOf(item);
        if (selectedStatuses.size === 0) {
          selectedStatuses = new Set([status]);
        } else if (selectedStatuses.has(status)) {
          selectedStatuses.delete(status);
        } else {
          selectedStatuses.add(status);
        }
      }

      renderStatusSelection();
      container.classList.add("jenkins-item-list--loading");
      resetPaging();
      debouncedSpinner();
      load();
    });

    // The status rows are generated lazily (on hover/focus/click of the
    // trigger), so initialize their aria-pressed state as soon as they exist.
    const statusItemsObserver = new MutationObserver(() => {
      if (statusFilterDropdown.querySelector(`.${STATUS_ITEM_CLASS}`)) {
        renderStatusSelection();
        statusItemsObserver.disconnect();
      }
    });
    statusItemsObserver.observe(statusFilterDropdown, {
      childList: true,
      subtree: true,
    });

    observeBuildColumns(contents);

    container.classList.add("jenkins-item-list--loading");
    load();

    window.addEventListener("focus", function () {
      load();
    });

    document.addEventListener("jenkins:build-scheduled", function () {
      fastRefreshUntil = Date.now() + fastRefreshDuration;
      load();
    });
  },
);
