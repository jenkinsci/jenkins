import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

function deferred() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

function responseBody(id, label) {
  return `<div data-page-has-up="false" data-page-has-down="false" data-page-entry-newest="${id}" data-page-entry-oldest="${id}">
    <div page-entry-id="${id}">${label}</div>
  </div>`;
}

describe("experimental build history search", () => {
  let requests;
  let input;
  let history;
  let windowListeners;

  beforeEach(async () => {
    vi.resetModules();
    vi.useFakeTimers();
    vi.spyOn(document, "hidden", "get").mockReturnValue(false);
    windowListeners = vi.spyOn(window, "addEventListener");
    vi.stubGlobal(
      "toQueryString",
      (params) => `?${new URLSearchParams(params)}`,
    );
    requests = [];
    vi.stubGlobal("fetch", (url) => {
      const request = deferred();
      requests.push({
        ...request,
        search: new URL(url, "http://localhost").searchParams.get("search"),
      });
      return request.promise;
    });
    document.body.innerHTML = `
      <div id="buildHistoryPage" page-ajax="/job/demo/buildHistory/ajax" data-page-has-up="false">
        <div class="jenkins-search-container">
          <div class="jenkins-search"><input id="build-history-search"></div>
        </div>
        <div><button id="build-status-filter-button"></button></div>
        <div id="jenkins-builds">
          <div id="jenkins-build-history">${responseBody(1, "Previous build")}</div>
          <div id="loading-builds"></div>
        </div>
        <div id="no-builds" class="jenkins-hidden"></div>
        <div id="no-builds-yet" class="jenkins-hidden"></div>
      </div>
      <div id="controls"><button id="up"></button><button id="down"></button></div>`;
    const page = document.querySelector("#buildHistoryPage");
    input = page.querySelector("#build-history-search");
    history = page.querySelector("#jenkins-build-history");
    vi.stubGlobal("Behaviour", {
      specify(selector, _id, _priority, initialize) {
        initialize(document.querySelector(selector));
      },
      applySubtree() {},
    });
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe() {}
      },
    );
    await import("@/pages/project/builds-card-new");
  });

  afterEach(() => {
    for (const args of windowListeners.mock.calls) {
      window.removeEventListener(...args);
    }
    document.body.replaceChildren();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  function type(value) {
    input.value = value;
    input.dispatchEvent(new Event("input"));
  }

  async function respondTo(request, id, label) {
    request.resolve({ ok: true, text: async () => responseBody(id, label) });
    await vi.advanceTimersByTimeAsync(0);
  }

  it.each([false, true])(
    "keeps newer results after an older response arrives (headers already received: %s)",
    async (headersReceived) => {
      await respondTo(requests[0], 1, "Previous build");

      type("alpha");
      await vi.advanceTimersByTimeAsync(150);
      const alpha = requests[1];
      expect(alpha.search).toBe("alpha");

      const alphaBody = deferred();
      if (headersReceived) {
        const text = vi.fn(() => alphaBody.promise);
        alpha.resolve({ ok: true, text });
        await vi.advanceTimersByTimeAsync(0);
        expect(text).toHaveBeenCalledOnce();
      }

      type("beta");
      await vi.advanceTimersByTimeAsync(150);
      const beta = requests[2];
      expect(beta.search).toBe("beta");
      await respondTo(beta, 3, "Beta build");
      expect(history.textContent.trim()).toBe("Beta build");

      if (headersReceived) {
        alphaBody.resolve(responseBody(2, "Alpha build"));
        await vi.advanceTimersByTimeAsync(0);
      } else {
        await respondTo(alpha, 2, "Alpha build");
      }

      expect(input.value).toBe("beta");
      expect(history.textContent.trim()).toBe("Beta build");
    },
  );

  it("ignores an old response even before the new search is sent", async () => {
    const initial = requests[0];
    type("beta");
    await respondTo(initial, 2, "Unfiltered build");

    expect(requests).toHaveLength(1);
    expect(history.textContent.trim()).toBe("Previous build");

    await vi.advanceTimersByTimeAsync(150);
    const beta = requests[1];
    expect(beta.search).toBe("beta");
    await respondTo(beta, 3, "Beta build");
    expect(history.textContent.trim()).toBe("Beta build");
  });
});
