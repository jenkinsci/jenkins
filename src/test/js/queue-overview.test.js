import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { initQueueOverview } from "@/pages/queue/index";

vi.mock("@/util/behavior-shim", () => ({
  default: { applySubtree: vi.fn() },
}));

function data(names, summary = {}) {
  return {
    timestamp: Date.now(),
    queue: names.map((name, i) => ({
      id: i + 1,
      name,
      url: "job/" + name + "/",
      state: "buildable",
      since: Date.now(),
    })),
    agents: [],
    labels: [],
    summary: {
      queued: names.length,
      matched: names.length,
      shown: names.length,
      stuck: 0,
      blocked: 0,
      buildable: names.length,
      waiting: 0,
      executors: 0,
      busy: 0,
      online: 0,
      offline: 0,
      ...summary,
    },
  };
}

function response(body, etag) {
  return {
    ok: true,
    status: 200,
    headers: { get: () => etag },
    json: () => Promise.resolve(body),
  };
}

/** A fetch whose answers the test gives, in whatever order it likes. */
function controlledFetch() {
  const calls = [];
  const fetch = vi.fn(
    (url, init) =>
      new Promise((resolve) => {
        calls.push({ url, init, resolve });
      }),
  );
  return { fetch, calls };
}

const flush = () => new Promise((resolve) => setTimeout(resolve, 0));

function names() {
  return Array.from(
    document.querySelectorAll("#queue-items .jenkins-item-list__item"),
  ).map((row) => row.querySelector("a").textContent.trim());
}

describe("queue overview", () => {
  let overview;

  beforeEach(() => {
    document.body.innerHTML = `
      <input id="queue-search" />
      <div id="queue-overview" data-url="/jenkins/computer/queue/data" data-root-url="/jenkins">
        <p id="queue-error" hidden></p>
        <section class="app-queue__section" id="queue-labels" data-section="labels">
          <button class="app-queue__collapse"></button>
          <div id="queue-labels-list"></div>
        </section>
        <section class="app-queue__section" data-section="queue">
          <button class="app-queue__collapse"></button>
          <div data-filters="queue">
            <a href="?queue=all" data-filter="all">All</a>
            <a href="?queue=blocked" data-filter="blocked">Blocked</a>
          </div>
          <button id="queue-items-more" data-show-text="Show all {0}" data-hide-text="Show fewer"></button>
          <p id="queue-items-truncated" hidden data-text="Showing the first {0} of {1} queued builds."></p>
          <div id="queue-items" hidden></div>
          <div id="queue-items-loading"></div>
          <div id="queue-items-empty"></div>
          <div id="queue-items-nomatch"></div>
        </section>
        <section class="app-queue__section" data-section="agents">
          <button class="app-queue__collapse"></button>
          <div data-filters="agents">
            <a href="?agents=all" data-filter="all">All</a>
            <a href="?agents=idle" data-filter="idle">Idle</a>
          </div>
          <div id="queue-agents"></div>
          <div id="queue-agents-nomatch"></div>
          <div id="queue-agents-more" hidden><button></button></div>
        </section>
      </div>
      <template id="queue-i18n" data-waiting-for="Waiting {0}" data-started="Started {0} ago"
        data-remaining="{0} left" data-overdue="{0} over" data-likely-stuck="Likely stuck" data-stop="Stop"
        data-stop-confirm="Abort {0}?" data-unknown-task="Unknown Task" data-pending="Pending"
        data-executors="{0} of {1} executors busy" data-no-executors="No executors" data-online="Online"
        data-state-online="Idle" data-state-offline="Offline" data-flyweight="Light weight executor"
        data-more-running="{0} more running"></template>`;
  });

  afterEach(() => {
    overview?.stop();
    window.history.replaceState(null, "", "/");
  });

  it("ignores an answer that a later request overtook", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    overview.refresh();
    expect(calls).toHaveLength(2);

    calls[1].resolve(response(data(["newer"]), '"new"'));
    await flush();
    calls[0].resolve(response(data(["older"]), '"old"'));
    await flush();

    expect(names()).toEqual(["newer"]);
    // The next poll asks whether the newer data changed, not the older
    overview.refresh();
    expect(calls[2].init.headers["If-None-Match"]).toBe('"new"');
  });

  it("says when the results of a search on the server are cut short", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    calls[0].resolve(
      response(data(["p0", "p1"], { queued: 5, shown: 2, matched: 5 }), '"a"'),
    );
    await flush();
    const note = document.getElementById("queue-items-truncated");
    expect(note.hidden).toBe(false);

    const search = document.getElementById("queue-search");
    search.value = "p";
    search.dispatchEvent(new Event("input"));
    await new Promise((resolve) => setTimeout(resolve, 350));
    expect(calls[1].url).toContain("?q=p");
    calls[1].resolve(
      response(data(["p0", "p1"], { queued: 5, shown: 2, matched: 4 }), '"b"'),
    );
    await flush();

    expect(note.hidden).toBe(false);
    expect(note.textContent).toBe("Showing the first 2 of 4 queued builds.");
  });

  it("shows everything for a filter in the URL that isn't one", async () => {
    window.history.replaceState(
      null,
      "",
      "/?queue=__proto__&agents=constructor",
    );
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    calls[0].resolve(response(data(["a", "b"]), '"a"'));
    await flush();

    expect(names()).toEqual(["a", "b"]);
    expect(document.getElementById("queue-error").hidden).toBe(true);
  });

  it("restores a search beyond the queue limit before polling", async () => {
    window.history.replaceState(null, "", "/?q=p4&queue=waiting");
    document.getElementById("queue-search").value = "p4";
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    calls[0].resolve(
      response(data(["p0", "p1"], { queued: 5, matched: 5 }), '"a"'),
    );
    await flush();

    expect(calls).toHaveLength(2);
    expect(calls[1].url).toBe(
      "/jenkins/computer/queue/data?q=p4&queue=waiting",
    );
    expect(calls[1].init.headers["If-None-Match"]).toBeUndefined();
    const result = data(["p4"], { queued: 5, matched: 1, waiting: 1 });
    result.queue[0].state = "waiting";
    calls[1].resolve(response(result, '"b"'));
    await overview.ready;
    expect(names()).toEqual(["p4"]);
    expect(calls).toHaveLength(2);
  });

  it("does not reuse the first ETag before rendering its data", async () => {
    const search = document.getElementById("queue-search");
    search.value = "p4";
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    calls[0].resolve(response(data(["p0", "p1"], { queued: 5 }), '"a"'));
    await flush();
    expect(calls[1].url).toContain("?q=p4");

    search.value = "";
    search.dispatchEvent(new Event("input"));
    await new Promise((resolve) => setTimeout(resolve, 350));
    expect(calls[2].url).toBe(calls[0].url);
    const validator = calls[2].init.headers["If-None-Match"];
    calls[2].resolve(
      validator === '"a"'
        ? { status: 304 }
        : response(data(["p0", "p1"], { queued: 5 }), '"a"'),
    );
    await flush();
    calls[1].resolve(response(data(["p4"], { queued: 5 }), '"b"'));
    await overview.ready;
    expect(names()).toEqual(["p0", "p1"]);
    expect(validator).toBeUndefined();
    overview.refresh();
    expect(calls[3].init.headers["If-None-Match"]).toBe('"a"');
  });

  it("filters on the server when the queue is cut short", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    calls[0].resolve(
      response(data(["p0", "p1"], { queued: 5, shown: 2, matched: 5 }), '"a"'),
    );
    await flush();

    document.querySelector('[data-filter="blocked"]').click();
    expect(calls).toHaveLength(2);
    expect(calls[1].url).toBe("/jenkins/computer/queue/data?queue=blocked");
  });

  it("doesn't count an agent running a lightweight build as idle", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    const agent = (name, running) => ({
      name,
      displayName: name,
      url: "computer/" + name + "/",
      icon: "symbol-computer",
      state: "online",
      labels: [],
      executors: 2,
      busy: 0,
      running,
    });
    const body = data([]);
    body.agents = [
      agent("quiet", []),
      agent("pipeline", [
        {
          executor: "",
          task: "flow",
          taskUrl: "job/flow/",
          startedAt: Date.now(),
        },
      ]),
    ];
    calls[0].resolve(response(body, '"a"'));
    await flush();

    document.querySelector('[data-filter="idle"]').click();
    const shown = Array.from(
      document.querySelectorAll("#queue-agents .jenkins-card__title-link"),
    ).map((link) => link.textContent.trim());
    expect(shown).toEqual(["quiet"]);
  });

  it("leaves the page as it is while the mouse is over a list", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    const starving = data(["first", "second"]);
    starving.labels = [
      {
        name: "gpu",
        queued: 2,
        stuck: 0,
        total: 0,
        busy: 0,
        idle: 0,
        online: 0,
        nodes: 0,
      },
    ];
    calls[0].resolve(response(starving, '"a"'));
    await flush();
    const labels = document.getElementById("queue-labels");
    expect(labels.hidden).toBe(false);

    const list = document.getElementById("queue-items");
    const pointer = (type) => {
      const event = new Event(type);
      event.pointerType = "mouse";
      list.dispatchEvent(event);
    };
    pointer("pointerenter");
    overview.refresh();
    // An agent with the label comes online, and the first item starts
    calls[1].resolve(response(data(["second"]), '"b"'));
    await flush();
    expect(labels.hidden).toBe(false);
    expect(names()).toEqual(["first", "second"]);

    pointer("pointerleave");
    expect(labels.hidden).toBe(true);
    expect(names()).toEqual(["second"]);
  });

  it("lists a few of the builds an agent runs and links to the rest", async () => {
    const { fetch, calls } = controlledFetch();
    overview = initQueueOverview(document.getElementById("queue-overview"), {
      fetch,
      interval: 60_000,
    });
    const body = data([]);
    body.agents = [
      {
        name: "big",
        displayName: "big",
        url: "computer/big/",
        icon: "symbol-computer",
        state: "online",
        labels: ["linux", "x64"],
        executors: 6,
        busy: 6,
        running: [1, 2, 3, 4, 5, 6].map((n) => ({
          executor: String(n),
          task: "job" + n,
          taskUrl: "job/job" + n + "/",
          startedAt: Date.now(),
        })),
      },
    ];
    calls[0].resolve(response(body, '"a"'));
    await flush();

    const card = document.querySelector("#queue-agents .app-queue-agent");
    expect(card.querySelectorAll(".app-queue-run")).toHaveLength(4);
    const more = card.querySelector(".app-queue-agent__more");
    expect(more.textContent).toBe("2 more running");
    expect(more.getAttribute("href")).toBe("/jenkins/computer/big/");
    expect(
      Array.from(
        card.querySelectorAll(".app-queue-agent__labels .jenkins-badge"),
      ).map((badge) => badge.textContent),
    ).toEqual(["linux", "x64"]);
  });
});
