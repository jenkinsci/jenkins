import progressiveTextSource from "../../../core/src/main/resources/lib/hudson/progressive-text.js?raw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/**
 * progressive-text.js is a classic script that registers its behaviour with
 * Behaviour.specify, so evaluate it in the global scope and run the
 * registered callback against a holder element ourselves.
 */
function loadProgressiveText() {
  let apply;
  globalThis.Behaviour = {
    specify: (selector, id, priority, fn) => {
      apply = fn;
    },
    applySubtree: () => {},
  };
  globalThis.crumb = { wrap: (headers) => headers };
  globalThis.AutoScroller = class {
    isSticking() {
      return false;
    }
    scrollToBottom() {}
  };
  // indirect eval, so that the script runs in the global scope
  (0, eval)(progressiveTextSource);
  return apply;
}

describe("progressive-text", () => {
  /** The requests handed to fetch, each one settled by the test. */
  let requests;

  beforeEach(() => {
    vi.useFakeTimers();
    requests = [];
    globalThis.fetch = vi.fn(
      (url, options) =>
        new Promise((resolve) => {
          requests.push({ url, options, resolve });
        }),
    );

    document.body.innerHTML = `
      <pre id="out"></pre>
      <div class="progressiveText-holder" data-href="logText/progressiveHtml"
           data-idref="out" data-spinner="" data-start-offset=""
           data-on-finish-event="" data-error-message="failed"></div>`;
    loadProgressiveText()(document.querySelector(".progressiveText-holder"));
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  /**
   * Answers a request the way the streaming progressiveHtml endpoint does,
   * then lets the client schedule and send its next request.
   */
  async function respondWith(request, text, meta) {
    request.resolve({
      status: 200,
      headers: {
        get: (name) =>
          name === "Content-Type"
            ? "multipart/form-data;boundary=b;charset=utf-8"
            : null,
      },
      formData: () =>
        Promise.resolve({
          get: (name) => ({ text, meta: JSON.stringify(meta) })[name],
        }),
    });
    await vi.advanceTimersByTimeAsync(1000);
  }

  function sentAnnotator(request) {
    return request.options.headers["X-ConsoleAnnotator"];
  }

  function sentStart(request) {
    return request.options.body.get("start");
  }

  it("keeps sending the console annotator after a poll without new output", async () => {
    expect(sentAnnotator(requests[0])).toBeUndefined();
    await respondWith(requests[0], "line1\n", {
      completed: false,
      start: 0,
      end: 6,
      consoleAnnotator: "state-1",
    });
    expect(sentAnnotator(requests[1])).toBe("state-1");

    // No new output: the server sends no annotator state for an empty chunk.
    await respondWith(requests[1], "", { completed: false, start: 6, end: 6 });

    expect(sentStart(requests[2])).toBe("6");
    expect(sentAnnotator(requests[2])).toBe("state-1");
  });

  it("sends the new console annotator after more output", async () => {
    await respondWith(requests[0], "line1\n", {
      completed: false,
      start: 0,
      end: 6,
      consoleAnnotator: "state-1",
    });
    await respondWith(requests[1], "", { completed: false, start: 6, end: 6 });
    await respondWith(requests[2], "line2\n", {
      completed: false,
      start: 6,
      end: 12,
      consoleAnnotator: "state-2",
    });

    expect(sentStart(requests[3])).toBe("12");
    expect(sentAnnotator(requests[3])).toBe("state-2");
    expect(document.getElementById("out").textContent).toBe("line1\nline2\n");
  });
});

describe("progressive-text output limit", () => {
  let behaviorCallback;
  let isStickingValue;
  let scrollToBottomMock;

  beforeEach(() => {
    vi.useFakeTimers();
    isStickingValue = true;
    scrollToBottomMock = vi.fn();

    globalThis.Behaviour = {
      specify: vi.fn((selector, id, priority, callback) => {
        if (selector === ".progressiveText-holder") {
          behaviorCallback = callback;
        }
      }),
      applySubtree: vi.fn(),
    };

    globalThis.AutoScroller = vi.fn().mockImplementation(function () {
      return {
        isSticking: () => isStickingValue,
        scrollToBottom: scrollToBottomMock,
      };
    });

    globalThis.crumb = {
      wrap: (headers) => headers,
    };

    document.body.innerHTML = "";
    (0, eval)(progressiveTextSource);
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  function createFixture({
    maxLines = "3",
    startOffset = "0",
    href = "logText/progressiveHtml",
  } = {}) {
    const container = document.createElement("div");
    container.className = "progressive-text-container";

    const pre = document.createElement("pre");
    pre.id = "out";
    container.appendChild(pre);

    const holder = document.createElement("div");
    holder.className = "progressiveText-holder";
    holder.setAttribute("data-href", href);
    holder.setAttribute("data-idref", "out");
    holder.setAttribute("data-spinner", "");
    holder.setAttribute("data-start-offset", startOffset);
    holder.setAttribute("data-max-lines", maxLines);
    holder.setAttribute(
      "data-hidden-lines-message",
      "Earlier output hidden ({0} line(s)).",
    );
    holder.setAttribute("data-show-earlier-text", "Show all");
    holder.setAttribute("data-error-message", "Error loading log");
    container.appendChild(holder);

    document.body.appendChild(container);
    return { container, pre, holder };
  }

  function mockTextResponse({
    text,
    end = "100",
    completed = false,
    annotator = "token",
  }) {
    return Promise.resolve({
      status: 200,
      headers: {
        get: (h) => {
          if (h === "X-Text-Size") {
            return end;
          }
          if (h === "X-ConsoleAnnotator") {
            return annotator;
          }
          if (h === "X-More-Data") {
            return completed ? "false" : "true";
          }
          return null;
        },
      },
      text: () => Promise.resolve(text),
    });
  }

  it("registers Behaviour for .progressiveText-holder", () => {
    expect(globalThis.Behaviour.specify).toHaveBeenCalledWith(
      ".progressiveText-holder",
      "progressive-text",
      0,
      expect.any(Function),
    );
  });

  it("bounds DOM nodes and displays expansion banner when exceeding maxLines", async () => {
    const { pre, holder, container } = createFixture({ maxLines: "2" });

    const chunks = ["First chunk", "Second chunk", "Third chunk"];
    let callIdx = 0;

    globalThis.fetch = vi.fn(() => {
      const text = chunks[callIdx] || "";
      callIdx++;
      const completed = callIdx >= chunks.length;
      return mockTextResponse({
        text,
        end: String(callIdx * 100),
        completed,
      });
    });

    behaviorCallback(holder);

    // Initial fetch (Chunk 1)
    await vi.advanceTimersByTimeAsync(0);
    expect(pre.children.length).toBe(1);
    expect(pre.children[0].innerHTML).toBe("First chunk");

    // Advance timer for Chunk 2
    await vi.advanceTimersByTimeAsync(1000);
    expect(pre.children.length).toBe(2);
    expect(pre.children[0].innerHTML).toBe("First chunk");
    expect(pre.children[1].innerHTML).toBe("Second chunk");

    // Advance timer for Chunk 3 (exceeds maxLines=2, so Chunk 1 pruned)
    await vi.advanceTimersByTimeAsync(1000);
    expect(pre.children.length).toBe(2);
    expect(pre.children[0].innerHTML).toBe("Second chunk");
    expect(pre.children[1].innerHTML).toBe("Third chunk");

    // Banner should be visible before pre
    const banner = container.querySelector(".progressive-text-expand-button");
    expect(banner).not.toBeNull();
    expect(banner.style.display).toBe("");
    expect(banner.textContent).toContain("Earlier output hidden (1 line(s))");

    // Clicking banner restores the first chunk
    banner.click();

    expect(pre.children.length).toBe(3);
    expect(pre.children[0].innerHTML).toBe("First chunk");
    expect(pre.children[1].innerHTML).toBe("Second chunk");
    expect(pre.children[2].innerHTML).toBe("Third chunk");
    expect(banner.style.display).toBe("none");
  });

  it("does not prune chunks when user is scrolled up (not sticking to bottom)", async () => {
    isStickingValue = false; // user is scrolled up reading
    const { pre, holder, container } = createFixture({ maxLines: "2" });

    const chunks = ["Line A", "Line B", "Line C"];
    let callIdx = 0;

    globalThis.fetch = vi.fn(() => {
      const text = chunks[callIdx] || "";
      callIdx++;
      const completed = callIdx >= chunks.length;
      return mockTextResponse({
        text,
        end: String(callIdx * 100),
        completed,
      });
    });

    behaviorCallback(holder);

    // Initial fetch
    await vi.advanceTimersByTimeAsync(0);
    expect(pre.children.length).toBe(1);

    // Chunk 2
    await vi.advanceTimersByTimeAsync(1000);
    expect(pre.children.length).toBe(2);

    // Chunk 3 (because isSticking is false, no chunks pruned)
    await vi.advanceTimersByTimeAsync(1000);
    expect(pre.children.length).toBe(3);
    expect(pre.children[0].innerHTML).toBe("Line A");
    expect(pre.children[1].innerHTML).toBe("Line B");
    expect(pre.children[2].innerHTML).toBe("Line C");

    const banner = container.querySelector(".progressive-text-expand-button");
    expect(banner).toBeNull();
  });

  it("disables pruning when maxLines is 0", async () => {
    const { pre, holder } = createFixture({ maxLines: "0" });

    const chunks = ["Alpha", "Beta", "Gamma"];
    let callIdx = 0;

    globalThis.fetch = vi.fn(() => {
      const text = chunks[callIdx] || "";
      callIdx++;
      const completed = callIdx >= chunks.length;
      return mockTextResponse({
        text,
        end: String(callIdx * 100),
        completed,
      });
    });

    behaviorCallback(holder);

    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(1000);
    await vi.advanceTimersByTimeAsync(1000);

    expect(pre.children.length).toBe(3);
    expect(pre.children[0].innerHTML).toBe("Alpha");
    expect(pre.children[1].innerHTML).toBe("Beta");
    expect(pre.children[2].innerHTML).toBe("Gamma");
  });

  it("handles HTTP error response by displaying errorMessage and hiding spinner", async () => {
    const { pre, holder, container } = createFixture({ maxLines: "2" });
    const spinner = document.createElement("div");
    spinner.id = "spinner";
    spinner.style.display = "block";
    container.appendChild(spinner);
    holder.setAttribute("data-spinner", "spinner");

    globalThis.fetch = vi.fn(() =>
      Promise.resolve({
        status: 404,
        headers: { get: () => null },
        text: () => Promise.resolve("Not Found"),
      }),
    );

    behaviorCallback(holder);

    await vi.advanceTimersByTimeAsync(0);

    expect(pre.children.length).toBe(1);
    expect(pre.children[0].innerHTML).toContain("Error loading log");
    expect(spinner.style.display).toBe("none");
  });

  it("prunes accumulated chunks when scrolling back to bottom", async () => {
    isStickingValue = false; // user is scrolled up
    const { pre, holder, container } = createFixture({ maxLines: "2" });

    const chunks = ["Chunk 1", "Chunk 2", "Chunk 3", "Chunk 4"];
    let callIdx = 0;

    globalThis.fetch = vi.fn(() => {
      const text = chunks[callIdx] || "";
      callIdx++;
      const completed = callIdx >= chunks.length;
      return mockTextResponse({
        text,
        end: String(callIdx * 100),
        completed,
      });
    });

    behaviorCallback(holder);

    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(1000);
    await vi.advanceTimersByTimeAsync(1000);
    await vi.advanceTimersByTimeAsync(1000);

    expect(pre.children.length).toBe(4);

    // User scrolls back to bottom
    isStickingValue = true;
    container.dispatchEvent(new Event("scroll"));

    expect(pre.children.length).toBe(2);
    expect(pre.children[0].innerHTML).toBe("Chunk 3");
    expect(pre.children[1].innerHTML).toBe("Chunk 4");

    const banner = container.querySelector(".progressive-text-expand-button");
    expect(banner).not.toBeNull();
    expect(banner.style.display).toBe("");
    expect(banner.textContent).toContain("Earlier output hidden (2 line(s))");
  });

  it("enforces pruning on log completion when sticking to bottom", async () => {
    isStickingValue = false; // user was scrolled up during fetches
    const { pre, holder } = createFixture({ maxLines: "2" });

    let callIdx = 0;
    globalThis.fetch = vi.fn(() => {
      callIdx++;
      if (callIdx === 1) {
        return mockTextResponse({
          text: "First",
          end: "100",
          completed: false,
        });
      }
      if (callIdx === 2) {
        return mockTextResponse({
          text: "Second",
          end: "200",
          completed: false,
        });
      }
      if (callIdx === 3) {
        return mockTextResponse({
          text: "Third",
          end: "300",
          completed: false,
        });
      }
      isStickingValue = true;
      return mockTextResponse({
        text: "",
        end: "300",
        completed: true,
      });
    });

    behaviorCallback(holder);

    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(1000);
    await vi.advanceTimersByTimeAsync(1000);
    expect(pre.children.length).toBe(3);

    await vi.advanceTimersByTimeAsync(1000);

    expect(pre.children.length).toBe(2);
    expect(pre.children[0].innerHTML).toBe("Second");
    expect(pre.children[1].innerHTML).toBe("Third");
  });

  /** Answers the polls with the given texts, one per second. */
  async function receive(holder, texts) {
    let callIdx = 0;
    globalThis.fetch = vi.fn(() => {
      const text = texts[callIdx] || "";
      callIdx++;
      return mockTextResponse({
        text,
        end: String(callIdx * 100),
        completed: callIdx >= texts.length,
      });
    });
    behaviorCallback(holder);
    for (let i = 0; i < texts.length; i++) {
      await vi.advanceTimersByTimeAsync(i === 0 ? 0 : 1000);
    }
  }

  it("counts lines, so that a few large responses are bounded too", async () => {
    const { pre, holder, container } = createFixture({ maxLines: "1000" });
    const large = "<span>line</span>\n".repeat(1000);

    await receive(holder, [large, large, large, large, large]);

    expect(pre.querySelectorAll("span").length).toBe(1000);
    const banner = container.querySelector(".progressive-text-expand-button");
    expect(banner.textContent).toContain(
      "Earlier output hidden (4000 line(s))",
    );

    banner.click();
    expect(pre.querySelectorAll("span").length).toBe(5000);
  });

  it("counts an annotated line once when the markup wraps its newline", async () => {
    const { pre, holder, container } = createFixture({ maxLines: "2" });

    // MavenWarningNote and MavenErrorNote wrap the whole line like this.
    await receive(holder, [
      '<span class="warning-inline">warning 1\n</span>',
      '<span class="warning-inline">warning 2\n</span>',
      '<span class="warning-inline">warning 3\n</span>',
    ]);

    expect(pre.textContent).toBe("warning 2\nwarning 3\n");
    const banner = container.querySelector(".progressive-text-expand-button");
    expect(banner.textContent).toContain("Earlier output hidden (1 line(s))");
  });

  it("never keeps fewer lines than the limit", async () => {
    const { pre, holder, container } = createFixture({ maxLines: "5" });

    // Hiding the first response would leave only a single line.
    await receive(holder, ["line\n".repeat(10), "last line\n"]);

    expect(pre.children.length).toBe(2);
    expect(
      container.querySelector(".progressive-text-expand-button"),
    ).toBeNull();
  });

  it("applies behaviours to restored output only once", async () => {
    // Like the jump list behaviour, which appends a chevron to every model link.
    globalThis.Behaviour.applySubtree = (node) =>
      node.querySelectorAll("a.model-link").forEach((link) => {
        link.appendChild(document.createElement("button"));
      });
    const { pre, holder, container } = createFixture({ maxLines: "1" });

    await receive(holder, [
      '<a class="model-link" href="/job/a/">a</a>\n',
      '<a class="model-link" href="/job/b/">b</a>\n',
    ]);
    container.querySelector(".progressive-text-expand-button").click();

    const chevrons = [...pre.querySelectorAll("a.model-link")].map(
      (link) => link.querySelectorAll("button").length,
    );
    expect(chevrons).toEqual([1, 1]);
  });

  describe("hidden output for the copy button", () => {
    beforeEach(() => {
      // jsdom does not implement innerText, which leaves out what is not rendered.
      Object.defineProperty(HTMLElement.prototype, "innerText", {
        configurable: true,
        get() {
          const copy = this.cloneNode(true);
          copy
            .querySelectorAll(".expandable-detail")
            .forEach((detail) => detail.remove());
          return copy.textContent;
        },
      });
    });

    afterEach(() => {
      delete HTMLElement.prototype.innerText;
    });

    it("exposes the hidden output as text until it is restored", async () => {
      const { pre, holder, container } = createFixture({ maxLines: "1" });

      await receive(holder, ["<b>one</b> &lt;1&gt;\n", "two\n", "three\n"]);

      expect(pre.textContent).toBe("three\n");
      expect(pre.getHiddenText()).toBe("one <1>\ntwo\n");

      container.querySelector(".progressive-text-expand-button").click();
      expect(pre.getHiddenText()).toBe("");
      expect(pre.textContent).toBe("one <1>\ntwo\nthree\n");
    });

    it("leaves out details that were not shown on the page", async () => {
      const { pre, holder } = createFixture({ maxLines: "1" });

      await receive(holder, [
        'error<div class="expandable-detail">stack trace</div>\n',
        "last\n",
      ]);

      expect(pre.textContent).toBe("last\n");
      expect(pre.getHiddenText()).toBe("error\n");
    });
  });
});
