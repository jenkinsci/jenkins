import behaviorShim from "@/util/behavior-shim";
import { xmlEscape } from "@/util/security";

const POLL_INTERVAL = 5000;
const MAX_BACKOFF = 60000;
const QUEUE_COLLAPSED = 50;
// Running builds an agent card lists, so that one busy agent doesn't stretch the cards beside it
const RUNS_SHOWN = 4;
const AGENTS_PAGE = 60;

const QUEUE_FILTERS = {
  all: () => true,
  stuck: (item) => item.stuck === true,
  blocked: (item) => item.state === "blocked",
  buildable: (item) => item.state === "buildable" || item.state === "pending",
  waiting: (item) => item.state === "waiting",
};

const AGENT_FILTERS = {
  all: () => true,
  busy: (agent) => agent.running.length > 0,
  // Nothing running, counting lightweight builds such as a Pipeline's, which use no executor of the agent's
  idle: (agent) =>
    agent.state === "online" &&
    agent.executors > 0 &&
    agent.running.length === 0,
  stuck: (agent) => agent.running.some((run) => run.likelyStuck),
  // As the summary counts them: agents not accepting tasks are still connected
  offline: (agent) => agent.state === "offline" || agent.state === "connecting",
};

/**
 * The name of a filter, or "all" for anything that isn't one, such as a hand-edited URL.
 *
 * @param {object} filters the filters by name
 * @param {string|null|undefined} name the name asked for
 * @returns {string} the name of a filter
 */
function filterName(filters, name) {
  return name && Object.hasOwn(filters, name) ? name : "all";
}

/**
 * Reads from local storage, which browsers may refuse, for example in private windows.
 *
 * @param {string} key the key
 * @returns {string|null} the value, or null
 */
function readStorage(key) {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

/**
 * @param {string} key the key
 * @param {string} value the value, or an empty string to remove it
 */
function writeStorage(key, value) {
  try {
    if (value) {
      window.localStorage.setItem(key, value);
    } else {
      window.localStorage.removeItem(key);
    }
  } catch {
    // The sections open expanded on the next visit
  }
}

/**
 * Fills in {0}, {1}… in a message from the page.
 */
function format(message, ...args) {
  return String(message || "").replace(/\{(\d+)\}/g, (match, index) =>
    args[index] === undefined ? match : args[index],
  );
}

/**
 * Formats a duration in its largest unit, or two for hours and days.
 */
function durationFormatter(lang) {
  const formats = {};
  function unit(name, value) {
    try {
      formats[name] =
        formats[name] ||
        new Intl.NumberFormat(lang, {
          style: "unit",
          unit: name,
          unitDisplay: "long",
        });
      return formats[name].format(value);
    } catch {
      return value + " " + name + (value === 1 ? "" : "s");
    }
  }
  return function (millis) {
    const seconds = Math.max(0, Math.floor(millis / 1000));
    const days = Math.floor(seconds / 86400);
    const hours = Math.floor((seconds % 86400) / 3600);
    const minutes = Math.floor((seconds % 3600) / 60);
    if (days > 0) {
      return unit("day", days) + (hours ? " " + unit("hour", hours) : "");
    }
    if (hours > 0) {
      return (
        unit("hour", hours) + (minutes ? " " + unit("minute", minutes) : "")
      );
    }
    if (minutes > 0) {
      return unit("minute", minutes);
    }
    return unit("second", seconds);
  };
}

/**
 * Renders the build queue and agents from the JSON its `data-url` serves, and keeps them up to date while the
 * page is visible.
 *
 * Rows and cards are keyed, and a refresh only replaces those whose data changed, so the focus and open
 * tooltips in the others are kept. The server answers a refresh with no content when nothing changed (ETag),
 * and times are sent as absolute values, so they count up in the browser without asking the server.
 *
 * @param {HTMLElement} root
 * @param {{fetch?: typeof fetch, interval?: number}} [options]
 */
export function initQueueOverview(root, options = {}) {
  if (root.queueOverview) {
    return root.queueOverview;
  }
  const fetchImpl = options.fetch || window.fetch.bind(window);
  const interval = options.interval || POLL_INTERVAL;
  const i18n = document.getElementById("queue-i18n").dataset;
  const rootUrl = root.dataset.rootUrl;
  const dataUrl = root.dataset.url;
  const duration = durationFormatter(
    document.documentElement.lang || undefined,
  );
  const icons = {};
  root.querySelectorAll("template[data-icon]").forEach((template) => {
    icons[template.dataset.icon] = template.innerHTML.trim();
  });

  const byId = (id) => document.getElementById(id);
  const els = {
    search: byId("queue-search"),
    items: byId("queue-items"),
    itemsLoading: byId("queue-items-loading"),
    itemsEmpty: byId("queue-items-empty"),
    itemsNoMatch: byId("queue-items-nomatch"),
    itemsMore: byId("queue-items-more"),
    itemsTruncated: byId("queue-items-truncated"),
    agents: byId("queue-agents"),
    agentsNoMatch: byId("queue-agents-nomatch"),
    agentsMore: byId("queue-agents-more"),
    labels: byId("queue-labels"),
    labelsList: byId("queue-labels-list"),
    error: byId("queue-error"),
  };
  els.itemsEmpty.hidden = true;
  els.itemsNoMatch.hidden = true;
  els.agentsNoMatch.hidden = true;

  const params = new URLSearchParams(window.location.search);
  const state = {
    data: null,
    etag: null,
    // The difference between the clock of the server and this one
    clockOffset: 0,
    query: (els.search && els.search.value) || "",
    queueFilter: filterName(QUEUE_FILTERS, params.get("queue")),
    agentFilter: filterName(AGENT_FILTERS, params.get("agents")),
    queueExpanded: false,
    agentLimit: AGENTS_PAGE,
    // The search and filter the server applied, which it only does when it can't send the whole queue
    serverQuery: "",
    // Counts the requests for data, so that an answer to one that was overtaken is ignored
    generation: 0,
    truncated: false,
    failures: 0,
    timeout: null,
    stopped: false,
  };

  const now = () => Date.now() + state.clockOffset;
  const url = (path) => rootUrl + "/" + path;
  const icon = (name) => icons[name] || "";
  const ago = (timestamp, message) =>
    `<span data-since="${timestamp}" data-message="${xmlEscape(message)}">${xmlEscape(
      format(message, duration(now() - timestamp)),
    )}</span>`;
  const why = (html) => `<span class="app-queue__why">${html}</span>`;
  const joined = (texts) =>
    texts
      .map((text, index) => (index ? why(xmlEscape(text)) : xmlEscape(text)))
      .join("");

  // ----------------------------------------------------------------------------------------------------------
  // Rows and cards, in the markup of the components they look like

  /** As l:stopButton renders it, so its behaviour asks for confirmation and posts. */
  function stopButton(href, confirm, alt) {
    return `<a class="stop-button-link" href="${xmlEscape(href)}" data-confirm="${xmlEscape(
      confirm,
    )}" tooltip="${xmlEscape(alt)}" data-tooltip-append-to-parent="true">${icon("close")}</a>`;
  }

  function queueRow(item) {
    const causes = item.causes ? ` tooltip="${xmlEscape(item.causes)}"` : "";
    const description = [
      `<span${causes}>${ago(item.since, i18n.waitingFor)}</span>`,
    ];
    if (item.quietUntil) {
      description.push(
        why(
          `<span data-until="${item.quietUntil}" data-message="${xmlEscape(
            i18n.quietPeriod,
          )}" data-done="${xmlEscape(i18n.quietPeriodOver)}">${xmlEscape(
            format(i18n.quietPeriod, duration(item.quietUntil - now())),
          )}</span>`,
        ),
      );
    } else if (item.why) {
      description.push(why(xmlEscape(item.why)));
    }
    if (item.params) {
      description.push(why(xmlEscape(item.params)));
    }
    const statusIcon = item.stuck
      ? `<a class="app-build-item__icon jenkins-!-warning-color" href="https://www.jenkins.io/redirect/troubleshooting/executor-starvation" target="_blank" rel="noopener noreferrer" tooltip="${xmlEscape(
          i18n.stuck,
        )}">${icon("stuck")}</a>`
      : `<div class="app-build-item__icon">${icon("queued")}</div>`;
    const actions = item.cancellable
      ? stopButton(
          url("queue/cancelItem?id=" + item.id),
          format(i18n.cancelConfirm, item.name),
          i18n.cancel,
        )
      : "";
    return `<div class="jenkins-item-list__item">
      <div class="app-build-item">
        ${statusIcon}
        <div class="jenkins-item-list__item__details">
          <div class="jenkins-item-list__item__details__text">
            <a class="jenkins-item-list__item__label" href="${xmlEscape(url(item.url))}">${xmlEscape(item.name)}</a>
            <div class="jenkins-item-list__item__description">${description.join("")}</div>
          </div>
        </div>
        <div class="jenkins-item-list__item__actions">${actions}</div>
      </div>
    </div>`;
  }

  function labelRow(label) {
    const description = [format(i18n.labelQueued, label.queued)];
    if (label.nodes === 0) {
      description.push(i18n.labelNoAgents);
    } else {
      description.push(i18n.labelAllOffline);
      description.push(format(i18n.labelAgents, label.online, label.nodes));
    }
    return `<div class="jenkins-item-list__item">
      <div class="app-build-item">
        <div class="app-build-item__icon jenkins-!-warning-color">${icon("warning")}</div>
        <div class="jenkins-item-list__item__details">
          <div class="jenkins-item-list__item__details__text">
            <a class="jenkins-item-list__item__label" href="${xmlEscape(
              url("label/" + encodeURIComponent(label.name) + "/"),
            )}">${xmlEscape(label.name)}</a>
            <div class="jenkins-item-list__item__description">${joined(description)}</div>
          </div>
        </div>
        <div class="jenkins-item-list__item__actions"></div>
      </div>
    </div>`;
  }

  function remaining(startedAt, estimate) {
    const left = startedAt + estimate - now();
    return left >= 0
      ? format(i18n.remaining, duration(left))
      : format(i18n.overdue, duration(-left));
  }

  /** As t:progressBar renders it. */
  function progress(run) {
    if (run.pending || !run.estimatedDuration) {
      return `<div class="app-progress-bar app-queue-run__progress"><span class="app-progress-bar--animate app-progress-bar--unknown"></span></div>`;
    }
    const pct = Math.min(
      99,
      Math.max(0, ((now() - run.startedAt) * 100) / run.estimatedDuration),
    );
    return `<div class="app-progress-bar app-queue-run__progress${
      run.likelyStuck ? " app-progress-bar--error" : ""
    }" data-started="${run.startedAt}" data-estimate="${run.estimatedDuration}"><span style="width: ${pct.toFixed(
      1,
    )}%;"></span></div>`;
  }

  function runRow(run) {
    if (run.hidden) {
      return `<li class="app-queue-run">
        <div class="app-queue-run__icon">${icon("lock")}</div>
        <div class="app-queue-run__text"><span class="app-queue-run__hidden">${xmlEscape(i18n.unknownTask)}</span></div>
      </li>`;
    }
    const statusIcon =
      run.icon && icons["status-" + run.icon]
        ? `<span tooltip="${xmlEscape(run.iconAlt || "")}">${icon("status-" + run.icon)}</span>`
        : icon("status-nobuilt-anime");
    const name = run.buildUrl
      ? `<a href="${xmlEscape(url(run.buildUrl))}">${xmlEscape(run.task)}<span class="app-queue__run-name">${xmlEscape(
          run.build,
        )}</span></a>`
      : `<a href="${xmlEscape(url(run.taskUrl))}">${xmlEscape(run.task)}</a>`;
    const meta = [];
    if (run.pending) {
      meta.push(xmlEscape(i18n.pending));
    } else {
      meta.push(ago(run.startedAt, i18n.started));
      if (run.estimatedDuration) {
        meta.push(
          why(
            `<span data-remaining-start="${run.startedAt}" data-estimate="${run.estimatedDuration}">${xmlEscape(
              remaining(run.startedAt, run.estimatedDuration),
            )}</span>`,
          ),
        );
      }
    }
    if (run.likelyStuck) {
      meta.push(
        why(
          `<span class="jenkins-!-error-color">${xmlEscape(i18n.likelyStuck)}</span>`,
        ),
      );
    }
    if (run.executor === "") {
      meta.push(why(xmlEscape(i18n.flyweight)));
    }
    const stop = run.stopUrl
      ? stopButton(
          url(run.stopUrl),
          format(
            i18n.stopConfirm,
            run.task + (run.build ? " " + run.build : ""),
          ),
          i18n.stop,
        )
      : "";
    return `<li class="app-queue-run">
      <div class="app-queue-run__icon">${statusIcon}</div>
      <div class="app-queue-run__text">
        <div class="app-queue-run__name">${name}</div>
        ${progress(run)}
        <div class="app-queue-run__meta">${meta.join("")}</div>
      </div>
      <div class="app-queue-run__actions">${stop}</div>
    </li>`;
  }

  /** As l:card renders it, with the title linking to the agent. */
  function agentCard(agent) {
    const status = [];
    if (agent.state === "online") {
      status.push(
        agent.executors > 0
          ? format(i18n.executors, agent.busy, agent.executors)
          : i18n.noExecutors,
      );
    } else {
      status.push(
        i18n[
          "state" + agent.state.charAt(0).toUpperCase() + agent.state.slice(1)
        ] || agent.state,
      );
      if (agent.offlineReason) {
        status.push(agent.offlineReason);
      }
    }
    const more = agent.running.length - RUNS_SHOWN;
    const running = agent.running.length
      ? `<ul class="app-queue-runs">${agent.running
          .slice(0, more > 0 ? RUNS_SHOWN : undefined)
          .map(runRow)
          .join("")}</ul>`
      : "";
    const moreLink =
      more > 0
        ? `<a class="app-queue-agent__more" href="${xmlEscape(url(agent.url))}">${xmlEscape(
            format(i18n.moreRunning, more),
          )}</a>`
        : "";
    const labels = agent.labels
      .map((label) => `<span class="jenkins-badge">${xmlEscape(label)}</span>`)
      .join("");
    return `<div class="jenkins-card app-queue-agent">
      <div class="jenkins-card__title">
        <a href="${xmlEscape(url(agent.url))}" class="jenkins-card__title-link jenkins-card__reveal">
          ${xmlEscape(agent.displayName)}
          ${icon("chevron")}
        </a>
        <div class="jenkins-card__controls">
          <span class="app-queue-agent__icon" tooltip="${xmlEscape(agent.state === "online" ? i18n.online : status[0])}">${
            icon(agent.icon) || icon("symbol-computer-offline")
          }</span>
        </div>
      </div>
      <div class="jenkins-card__content">
        <p class="app-queue-agent__status">${joined(status)}</p>
        ${labels ? `<p class="app-queue-agent__labels">${labels}</p>` : ""}
        ${running}
        ${moreLink}
      </div>
    </div>`;
  }

  /**
   * Makes the children of the container the elements for the entries, in order, reusing those whose entry
   * didn't change.
   */
  function reconcile(container, entries, key, render) {
    const existing = new Map();
    Array.from(container.children).forEach((child) => {
      if (child.dataset.key) {
        existing.set(child.dataset.key, child);
      } else {
        child.remove();
      }
    });
    const created = [];
    let previous = null;
    entries.forEach((entry) => {
      const k = key(entry);
      const signature = JSON.stringify(entry);
      let element = existing.get(k);
      existing.delete(k);
      if (!element || element.queueSignature !== signature) {
        const template = document.createElement("template");
        template.innerHTML = render(entry).trim();
        const fresh = template.content.firstElementChild;
        fresh.dataset.key = k;
        fresh.queueSignature = signature;
        if (element) {
          element.replaceWith(fresh);
        }
        element = fresh;
        created.push(fresh);
      }
      const expected = previous
        ? previous.nextElementSibling
        : container.firstElementChild;
      if (expected !== element) {
        container.insertBefore(element, expected);
      }
      previous = element;
    });
    existing.forEach((element) => element.remove());
    // Tooltips, and the stop buttons with their confirmation
    created.forEach((element) => behaviorShim.applySubtree(element, true));
  }

  // ----------------------------------------------------------------------------------------------------------
  // Searching

  function terms() {
    return state.query.toLowerCase().split(/\s+/).filter(Boolean);
  }

  function matches(texts, words) {
    if (!words.length) {
      return true;
    }
    const haystack = texts.filter(Boolean).join("\n").toLowerCase();
    return words.every((word) => haystack.includes(word));
  }

  function queueMatches(item, words) {
    return matches(
      [item.name, item.why, item.label, item.params, item.causes],
      words,
    );
  }

  function agentMatches(agent, words) {
    return (
      matches(
        [agent.displayName, agent.labels.join(" "), agent.offlineReason],
        words,
      ) ||
      (words.length > 0 &&
        agent.running.some(
          (run) => !run.hidden && matches([run.task, run.build], words),
        ))
    );
  }

  // ----------------------------------------------------------------------------------------------------------
  // Rendering

  function setText(name, value) {
    root.querySelectorAll(`[data-value="${name}"]`).forEach((element) => {
      const text = String(value);
      if (element.textContent !== text) {
        element.textContent = text;
      }
      if (element.classList.contains("jenkins-badge")) {
        element.hidden = !value;
      }
    });
  }

  /**
   * @param {boolean} [fromRefresh] whether new data arrived, rather than the user changing what is shown
   */
  function render(fromRefresh) {
    const data = state.data;
    if (!data) {
      return;
    }
    const words = terms();
    const summary = data.summary;
    setText("queued", summary.queued);
    setText("stuck", summary.stuck);
    setText("blocked", summary.blocked);
    setText("buildable", summary.buildable);
    setText("waiting", summary.waiting);
    setText("agents", data.agents.length);
    setText("offline", summary.offline);
    setText("busy", summary.busy);
    setText("executors", summary.executors);
    setText("total", summary.online + summary.offline);
    // Colour only when there is something to look at
    root.querySelectorAll("[data-alert]").forEach((element) => {
      const value = summary[element.dataset.value];
      element.classList.toggle(
        "jenkins-!-" + element.dataset.alert + "-color",
        value > 0,
      );
    });
    root.querySelectorAll('[data-value="capacity"]').forEach((element) => {
      element.textContent = format(
        element.dataset.text,
        summary.busy,
        summary.executors,
      );
    });

    // Nothing below the totals moves while the mouse is over a list, so that a click lands on what was aimed
    // at. The sections are stacked, so showing, hiding or changing any of them would move the others.
    if (fromRefresh && held.size > 0) {
      return;
    }

    const queueFilter = QUEUE_FILTERS[state.queueFilter];
    const items = data.queue.filter(
      (item) => queueFilter(item) && queueMatches(item, words),
    );
    const shown = state.queueExpanded ? items : items.slice(0, QUEUE_COLLAPSED);
    reconcile(els.items, shown, (item) => "q" + item.id, queueRow);
    els.itemsLoading.hidden = true;
    els.items.hidden = items.length === 0;
    els.itemsEmpty.hidden = summary.queued > 0;
    els.itemsNoMatch.hidden = summary.queued === 0 || items.length > 0;
    els.itemsMore.hidden = items.length <= QUEUE_COLLAPSED;
    els.itemsMore.textContent = state.queueExpanded
      ? els.itemsMore.dataset.hideText
      : format(els.itemsMore.dataset.showText, items.length);
    els.itemsMore.setAttribute("aria-expanded", String(state.queueExpanded));
    // The server's results are cut short too when more than the most it sends match
    const available = state.serverQuery ? summary.matched : summary.queued;
    els.itemsTruncated.hidden = available <= data.queue.length;
    els.itemsTruncated.textContent = format(
      els.itemsTruncated.dataset.text,
      data.queue.length,
      available,
    );

    const agentFilter = AGENT_FILTERS[state.agentFilter];
    const agents = data.agents.filter(
      (agent) => agentFilter(agent) && agentMatches(agent, words),
    );
    reconcile(
      els.agents,
      agents.slice(0, state.agentLimit),
      (agent) => "a" + agent.name,
      agentCard,
    );
    els.agentsNoMatch.hidden = agents.length > 0;
    els.agentsMore.hidden = agents.length <= state.agentLimit;

    // Labels that nothing can build, which is why their items are stuck
    const starving = data.labels.filter(
      (label) => label.online === 0 && matches([label.name], words),
    );
    els.labels.hidden = starving.length === 0;
    reconcile(els.labelsList, starving, (label) => "l" + label.name, labelRow);
  }

  /**
   * Updates the times and progress bars, which depend on the time rather than on the data.
   */
  function tick() {
    const t = now();
    const update = (element, text) => {
      if (element.textContent !== text) {
        element.textContent = text;
      }
    };
    root.querySelectorAll("[data-since]").forEach((element) => {
      update(
        element,
        format(
          element.dataset.message,
          duration(t - Number(element.dataset.since)),
        ),
      );
    });
    root.querySelectorAll("[data-until]").forEach((element) => {
      const left = Number(element.dataset.until) - t;
      update(
        element,
        left > 0
          ? format(element.dataset.message, duration(left))
          : element.dataset.done,
      );
    });
    root.querySelectorAll("[data-remaining-start]").forEach((element) => {
      update(
        element,
        remaining(
          Number(element.dataset.remainingStart),
          Number(element.dataset.estimate),
        ),
      );
    });
    root.querySelectorAll(".app-progress-bar[data-started]").forEach((bar) => {
      const pct = Math.min(
        99,
        Math.max(
          0,
          ((t - Number(bar.dataset.started)) * 100) /
            Number(bar.dataset.estimate),
        ),
      );
      bar.firstElementChild.style.width = pct.toFixed(1) + "%";
    });
  }

  function updateFilters() {
    root.querySelectorAll("[data-filters]").forEach((group) => {
      const current =
        group.dataset.filters === "queue"
          ? state.queueFilter
          : state.agentFilter;
      group.querySelectorAll("[data-filter]").forEach((button) => {
        const selected = button.dataset.filter === current;
        button.classList.toggle("jenkins-tabs__tab--selected", selected);
        if (selected) {
          button.setAttribute("aria-current", "true");
        } else {
          button.removeAttribute("aria-current");
        }
      });
    });
  }

  function updateUrl() {
    const search = new URLSearchParams(window.location.search);
    const set = (key, value, fallback) =>
      value && value !== fallback ? search.set(key, value) : search.delete(key);
    set("q", state.query.trim(), "");
    set("queue", state.queueFilter, "all");
    set("agents", state.agentFilter, "all");
    const query = search.toString();
    window.history.replaceState(
      window.history.state,
      "",
      window.location.pathname +
        (query ? "?" + query : "") +
        window.location.hash,
    );
  }

  // ----------------------------------------------------------------------------------------------------------
  // Loading

  function schedule(delay) {
    window.clearTimeout(state.timeout);
    if (!state.stopped) {
      state.timeout = window.setTimeout(refresh, delay);
    }
  }

  function refresh() {
    window.clearTimeout(state.timeout);
    if (document.hidden) {
      // Resumed by the visibilitychange listener
      return Promise.resolve();
    }
    // A queue too long to be sent whole is searched and filtered on the server, before it is cut short
    const serverParams = new URLSearchParams();
    if (state.truncated) {
      if (state.query.trim()) {
        serverParams.set("q", state.query.trim());
      }
      if (state.queueFilter !== "all") {
        serverParams.set("queue", state.queueFilter);
      }
    }
    const serverQuery = serverParams.toString();
    const headers = { Accept: "application/json" };
    if (state.etag && serverQuery === state.serverQuery) {
      headers["If-None-Match"] = state.etag;
    }
    const requested = Date.now();
    // A search can start a request while a poll is still out: only the latest one's answer counts
    const generation = ++state.generation;
    const current = () => generation === state.generation;
    return fetchImpl(dataUrl + (serverQuery ? "?" + serverQuery : ""), {
      headers: headers,
      credentials: "same-origin",
    })
      .then((response) => {
        if (!current() || response.status === 304) {
          return null;
        }
        if (!response.ok) {
          throw new Error("HTTP " + response.status);
        }
        return response.json().then((data) => ({
          data,
          etag: response.headers.get("ETag"),
        }));
      })
      .then((result) => {
        if (!current()) {
          return;
        }
        state.failures = 0;
        els.error.hidden = true;
        if (result) {
          const { data, etag } = result;
          // Only an unfiltered response tells us whether the whole queue fits.
          if (!serverQuery) {
            state.truncated = data.summary.queued > data.queue.length;
            // A search or filter may already be active when the first page arrives.
            if (
              state.truncated &&
              !state.stopped &&
              (state.query.trim() || state.queueFilter !== "all")
            ) {
              return refresh();
            }
          }
          // Times in the data are the server's, so measure them against its clock
          state.clockOffset = data.timestamp - (requested + Date.now()) / 2;
          state.data = data;
          state.etag = etag;
          state.serverQuery = serverQuery;
          render(true);
        }
        tick();
        schedule(interval);
      })
      .catch(() => {
        if (!current()) {
          return;
        }
        state.failures++;
        els.error.hidden = false;
        schedule(Math.min(MAX_BACKOFF, interval * Math.pow(2, state.failures)));
      });
  }

  // ----------------------------------------------------------------------------------------------------------
  // Interaction

  // Lists the mouse is over: a refresh leaves the page as it is until it leaves
  const held = new Set();
  [els.items, els.agents, els.labelsList].forEach((section) => {
    section.addEventListener("pointerenter", (event) => {
      if (event.pointerType === "mouse") {
        held.add(section);
      }
    });
    section.addEventListener("pointerleave", () => {
      if (held.delete(section) && held.size === 0) {
        render(true);
      }
    });
  });

  // Sections the viewer collapsed, remembered across visits
  const COLLAPSED_KEY = "jenkins:queue:collapsed";
  const collapsed = new Set(
    (readStorage(COLLAPSED_KEY) || "").split(",").filter(Boolean),
  );

  function setCollapsed(section, isCollapsed) {
    const name = section.dataset.section;
    if (isCollapsed) {
      collapsed.add(name);
    } else {
      collapsed.delete(name);
    }
    section.classList.toggle("app-queue__section--collapsed", isCollapsed);
    section
      .querySelector(".app-queue__collapse")
      .setAttribute("aria-expanded", String(!isCollapsed));
    writeStorage(COLLAPSED_KEY, Array.from(collapsed).join(","));
  }

  root.querySelectorAll(".app-queue__section").forEach((section) => {
    if (collapsed.has(section.dataset.section)) {
      setCollapsed(section, true);
    }
    section
      .querySelector(".app-queue__collapse")
      .addEventListener("click", () => {
        setCollapsed(
          section,
          !section.classList.contains("app-queue__section--collapsed"),
        );
      });
  });

  let searchTimeout;
  if (els.search) {
    els.search.addEventListener("input", () => {
      state.query = els.search.value;
      state.agentLimit = AGENTS_PAGE;
      render();
      updateUrl();
      // A queue too long to be sent whole is searched on the server
      if (state.truncated || state.serverQuery) {
        window.clearTimeout(searchTimeout);
        searchTimeout = window.setTimeout(refresh, 300);
      }
    });
  }

  root.querySelectorAll("[data-filters]").forEach((group) => {
    group.addEventListener("click", (event) => {
      const button = event.target.closest("[data-filter]");
      if (!button) {
        return;
      }
      event.preventDefault();
      if (group.dataset.filters === "queue") {
        state.queueFilter = filterName(QUEUE_FILTERS, button.dataset.filter);
        if (state.truncated) {
          refresh();
        }
      } else {
        state.agentFilter = filterName(AGENT_FILTERS, button.dataset.filter);
        state.agentLimit = AGENTS_PAGE;
      }
      updateFilters();
      updateUrl();
      render();
    });
  });

  // The links of the summary cards filter the page
  root.querySelectorAll(".app-queue__summary a[href^='?']").forEach((link) => {
    link.addEventListener("click", (event) => {
      event.preventDefault();
      const target = new URLSearchParams(
        link.getAttribute("href").split("#")[0].slice(1),
      );
      if (target.has("queue")) {
        state.queueFilter = filterName(QUEUE_FILTERS, target.get("queue"));
        if (state.truncated) {
          refresh();
        }
      }
      if (target.has("agents")) {
        state.agentFilter = filterName(AGENT_FILTERS, target.get("agents"));
        state.agentLimit = AGENTS_PAGE;
      }
      updateFilters();
      updateUrl();
      render();
      const section = byId(link.getAttribute("href").split("#")[1]);
      if (section.classList.contains("app-queue__section")) {
        setCollapsed(section, false);
      }
      section.scrollIntoView({
        block: "start",
      });
    });
  });

  els.itemsMore.addEventListener("click", () => {
    state.queueExpanded = !state.queueExpanded;
    render();
  });
  els.agentsMore.querySelector("button").addEventListener("click", () => {
    state.agentLimit += AGENTS_PAGE;
    render();
  });

  // The stop buttons post on their own, so the page only has to catch up
  root.addEventListener("click", (event) => {
    if (event.target.closest(".stop-button-link")) {
      window.setTimeout(() => {
        state.etag = null;
        refresh();
      }, 1000);
    }
  });

  document.addEventListener("visibilitychange", () => {
    if (!document.hidden && !state.stopped) {
      refresh();
    }
  });

  const ticker = window.setInterval(() => {
    if (!document.hidden && state.data) {
      tick();
    }
  }, 1000);

  updateFilters();
  const ready = refresh();

  root.queueOverview = {
    ready,
    refresh,
    stop() {
      state.stopped = true;
      window.clearTimeout(state.timeout);
      window.clearInterval(ticker);
    },
  };
  return root.queueOverview;
}

const root = document.getElementById("queue-overview");
if (root) {
  initQueueOverview(root);
}
