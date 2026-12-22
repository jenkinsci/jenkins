import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  buildTree,
  collapse,
  encodePath,
  folderAt,
  formatSize,
  initArtifacts,
  previewKind,
  search,
  sortNodes,
} from "@/pages/run/artifacts";

vi.mock("@/util/behavior-shim", () => ({
  default: { applySubtree: vi.fn() },
}));

const ENTRIES = [
  { path: "build", folder: true },
  { path: "build/libs", folder: true },
  { path: "build/libs/app-10.jar", size: 3000, modified: 1 },
  { path: "build/libs/app-9.jar", size: 2000, modified: 1 },
  { path: "reports", folder: true },
  { path: "reports/tests", folder: true },
  { path: "reports/tests/index.html", size: 100, modified: 1 },
  { path: "reports/coverage.xml", size: 50, modified: 1 },
  { path: "notes.txt", size: 10, modified: 1 },
  { path: "empty", folder: true },
];

describe("artifact tree", () => {
  it("counts files and sizes in every folder", () => {
    const root = buildTree(ENTRIES);
    expect(root.files).toBe(5);
    expect(root.size).toBe(5160);
    expect(folderAt(root, "reports").files).toBe(2);
    expect(folderAt(root, "empty").files).toBe(0);
  });

  it("finds folders but not files or missing paths", () => {
    const root = buildTree(ENTRIES);
    expect(folderAt(root, "").path).toBe("");
    expect(folderAt(root, "/build/libs/").path).toBe("build/libs");
    expect(folderAt(root, "notes.txt")).toBeNull();
    expect(folderAt(root, "nowhere")).toBeNull();
  });

  it("shows a chain of single folders as one row", () => {
    const root = buildTree(ENTRIES);
    const { node, label } = collapse(root.children.get("build"));
    expect(label).toBe("build/libs");
    expect(node.path).toBe("build/libs");
    // reports holds a file as well as a folder
    expect(collapse(root.children.get("reports")).label).toBe("reports");
  });

  it("sorts folders first and numbers as numbers", () => {
    const root = buildTree(ENTRIES);
    expect(
      sortNodes(Array.from(root.children.values()), "en").map((n) => n.name),
    ).toEqual(["build", "empty", "reports", "notes.txt"]);
    expect(
      sortNodes(
        Array.from(folderAt(root, "build/libs").children.values()),
        "en",
      ).map((n) => n.name),
    ).toEqual(["app-9.jar", "app-10.jar"]);
  });

  it("searches paths under a folder for every word", () => {
    const root = buildTree(ENTRIES);
    expect(search(root, "REPORTS xml").map((n) => n.path)).toEqual([
      "reports/coverage.xml",
    ]);
    expect(search(folderAt(root, "build"), "notes")).toEqual([]);
  });

  it("searches only a folder's own files when asked", () => {
    const root = buildTree(ENTRIES);
    expect(search(root, "txt", false).map((node) => node.path)).toEqual([
      "notes.txt",
    ]);
    expect(search(root, "xml", false)).toEqual([]);
  });
});

describe("formatting", () => {
  it("encodes each segment of a path", () => {
    expect(encodePath("a b/c#d/e%f")).toBe("a%20b/c%23d/e%25f");
  });

  it("formats sizes in powers of 1024", () => {
    expect(formatSize(512, "en")).toBe("512 B");
    expect(formatSize(1536, "en")).toBe("1.5 KiB");
    expect(formatSize(50 * 1024 * 1024, "en")).toBe("50 MiB");
  });

  it("previews text and images as the server knows them", () => {
    expect(previewKind({})).toBe("text");
    expect(previewKind({ image: true })).toBe("image");
    expect(previewKind({ image: true, binary: true })).toBe("image");
    expect(previewKind({ binary: true })).toBeNull();
  });
});

function response(body) {
  return Promise.resolve({
    ok: true,
    status: 200,
    headers: { get: () => null },
    json: () => Promise.resolve(body),
  });
}

function labels() {
  return Array.from(
    document.querySelectorAll(
      "#artifacts-list .jenkins-item-list__item__label",
    ),
  ).map((a) => a.textContent);
}

const flush = () => new Promise((resolve) => setTimeout(resolve, 0));

describe("artifacts page", () => {
  beforeEach(() => {
    window.history.replaceState(null, "", "/job/p/1/artifact/");
    document.body.innerHTML = `
      <input id="artifacts-search" />
      <a id="artifacts-zip" href="#" data-all-text="Download all" data-folder-text="Download folder"><span>Download all</span></a>
      <div id="artifacts" data-url="/job/p/1/artifact/" data-path="" data-building="false" data-fingerprints="false">
        <nav id="artifacts-path" hidden></nav>
        <p id="artifacts-building" hidden><button id="artifacts-refresh"></button></p>
        <p id="artifacts-truncated" hidden data-text="More than {0}"></p>
        <p id="artifacts-results" hidden></p>
        <div id="artifacts-list"></div>
        <div id="artifacts-more" hidden><button></button></div>
        <div id="artifacts-empty" hidden></div>
        <div id="artifacts-nomatch" hidden></div>
        <div id="artifacts-missing" hidden></div>
        <div id="artifacts-error" hidden><button id="artifacts-retry"></button></div>
        <template id="artifacts-i18n" data-root="Artifacts" data-file="1 file" data-files="{0} files"
          data-results="{0} matching artifacts" data-results-shown="Showing {0} of {1}"
          data-view="View" data-preview="Preview" data-preview-failed="Can’t preview" data-preview-truncated="First {0} of {1}" data-open="Open" data-source="Show source" data-rendered="Show rendered" data-download="Download" data-fingerprint="Fingerprint"></template>
        <template data-icon="folder"><svg></svg></template>
        <template data-icon="file"><svg></svg></template>
        <template data-icon="view"><svg></svg></template>
        <template data-icon="download"><svg></svg></template>
        <template data-icon="open"><svg></svg></template>
        <template data-icon="source"><svg></svg></template>
      </div>`;
  });

  it("lists the root once and opens folders without asking again", async () => {
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: ENTRIES }),
    );
    const page = initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    });
    await page.ready;

    expect(fetch).toHaveBeenCalledTimes(1);
    expect(fetch.mock.calls[0][0]).toBe("/job/p/1/artifact/*tree*");
    expect(labels()).toEqual(["build/libs", "empty", "reports", "notes.txt"]);
    expect(document.getElementById("artifacts-zip").href).toContain(
      "/job/p/1/artifact/*zip*/archive.zip",
    );

    document.querySelector('a[data-path="reports"]').click();
    await flush();

    expect(fetch).toHaveBeenCalledTimes(1);
    expect(labels()).toEqual(["tests", "coverage.xml"]);
    expect(window.location.pathname).toBe("/job/p/1/artifact/reports/");
    expect(document.getElementById("artifacts-path").textContent).toContain(
      "Artifacts",
    );
    expect(document.getElementById("artifacts-zip").href).toContain(
      "/job/p/1/artifact/reports/*zip*/reports.zip",
    );
  });

  it("offers text views only for files that may be text", async () => {
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        entries: [
          { path: "app.jar", size: 1, modified: 1, binary: true },
          {
            path: "chart.png",
            size: 1,
            modified: 1,
            image: true,
            binary: true,
          },
          { path: "notes.txt", size: 1, modified: 1 },
        ],
      }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    const rows = Array.from(
      document.querySelectorAll("#artifacts-list .jenkins-item-list__item"),
    );
    const views = rows.map((row) =>
      Array.from(row.querySelectorAll(".jenkins-item-list__item__actions a"))
        .map((a) => a.getAttribute("aria-label"))
        .join(","),
    );
    expect(views).toEqual(["Download", "Preview,Download", "View,Download"]);
    expect(
      rows[0]
        .querySelector(
          '.jenkins-item-list__item__actions a[aria-label="Download"]',
        )
        .getAttribute("href"),
    ).toBe("/job/p/1/artifact/app.jar/*download*/");
    expect(
      rows[1].querySelector(
        '.jenkins-item-list__item__actions a[data-preview="image"]',
      ),
    ).not.toBeNull();
  });

  it("uses icons from plugins", async () => {
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        icons: {
          "symbol-archive plugin-icons": '<svg class="from-plugin"></svg>',
        },
        entries: [
          {
            path: "app.jar",
            size: 1,
            modified: 1,
            binary: true,
            icon: "symbol-archive plugin-icons",
          },
          { path: "notes.txt", size: 1, modified: 1 },
        ],
      }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    const rows = document.querySelectorAll(
      "#artifacts-list .jenkins-item-list__item",
    );
    const plugin = rows[0].querySelector(".app-artifacts__icon").shadowRoot;
    expect(plugin.querySelector(".from-plugin")).not.toBeNull();
    expect(rows[1].querySelector(".app-artifacts__icon").shadowRoot).toBeNull();
  });

  it("keeps the IDs and styles of each plugin icon to itself", async () => {
    const a =
      '<svg><style>.cls-1 { fill: url(#g); }</style><linearGradient id="g"></linearGradient><path class="cls-1"></path></svg>';
    const b =
      '<svg><style>.cls-1 { fill: red; }</style><clipPath id="g"></clipPath><use href="#g"></use></svg>';
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        icons: { a, b },
        entries: [
          { path: "one.txt", size: 1, modified: 1, icon: "a" },
          { path: "two.txt", size: 1, modified: 1, icon: "b" },
          { path: "three.txt", size: 1, modified: 1, icon: "__proto__" },
        ],
      }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    const [one, three, two] = Array.from(
      document.querySelectorAll("#artifacts-list .app-artifacts__icon"),
    );
    // filled with the text color unless they say otherwise, as other symbols are
    expect(one.shadowRoot.querySelector("style").textContent).toContain(
      "fill: currentColor",
    );
    // each in its own shadow root, as the plugin sent it
    expect(one.shadowRoot.innerHTML).toContain(a);
    expect(two.shadowRoot.innerHTML).toContain(b);
    expect(one.shadowRoot.getElementById("g").localName).toBe("linearGradient");
    expect(two.shadowRoot.getElementById("g").localName).toBe("clipPath");
    expect(document.getElementById("g")).toBeNull();
    expect(document.querySelectorAll("style")).toHaveLength(0);
    // an icon the server didn't send gets the generic one
    expect(three.shadowRoot).toBeNull();
    expect(three.innerHTML).toBe("<svg></svg>");
  });

  it("previews files that plugins render, and their source", async () => {
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        entries: [{ path: "readme.md", size: 1, modified: 1, render: true }],
      }),
    );
    window.dialog = { modal: vi.fn() };
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    document.querySelector('a[data-preview="render"]').click();
    const dialogBody = window.dialog.modal.mock.calls[0][0];
    const frame = dialogBody.querySelector("iframe");
    expect(frame.getAttribute("src")).toBe(
      "/job/p/1/artifact/readme.md/*render*/",
    );
    expect(frame.getAttribute("sandbox")).toBe("allow-same-origin");
    expect(frame.style.colorScheme).toBe("light");
    const [source, open] = window.dialog.modal.mock.calls[0][1].titleActions;
    expect(open.getAttribute("href")).toBe(
      "/job/p/1/artifact/readme.md/*render*/",
    );
    expect(source.getAttribute("aria-label")).toBe("Show source");
    expect(source.getAttribute("aria-pressed")).toBe("false");
    // ready for its tooltip before the dialog shows it
    expect(source.parentNode).not.toBeNull();
    source.click();
    expect(source.getAttribute("aria-pressed")).toBe("true");
    expect(source.getAttribute("aria-label")).toBe("Show source");
    expect(source.getAttribute("tooltip")).toBe("Show rendered");
    expect(open.getAttribute("href")).toBe(
      "/job/p/1/artifact/readme.md/*view*/",
    );
    expect(dialogBody.querySelector("iframe")).toBeNull();
    expect(fetch).toHaveBeenLastCalledWith(
      "/job/p/1/artifact/readme.md/*view*/",
      expect.anything(),
    );
    source.click();
    expect(dialogBody.querySelector("iframe")).not.toBeNull();
  });

  it("shows the source of the latest switch, whatever an earlier load does", async () => {
    const views = [];
    const fetch = vi.fn((url) => {
      if (url.endsWith("*view*/")) {
        return new Promise((resolve, reject) =>
          views.push({ resolve, reject }),
        );
      }
      return response({
        truncated: false,
        limit: 10000,
        entries: [{ path: "readme.md", size: 1, modified: 1, render: true }],
      });
    });
    window.dialog = { modal: vi.fn() };
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    document.querySelector('a[data-preview="render"]').click();
    const dialogBody = window.dialog.modal.mock.calls[0][0];
    const [source] = window.dialog.modal.mock.calls[0][1].titleActions;
    source.click();
    source.click();
    source.click();
    expect(views.length).toBe(2);

    views[0].reject(new Error("too late"));
    await flush();
    views[1].resolve(
      new Response("# Notes", {
        status: 206,
        headers: { "Content-Range": "bytes 0-6/7" },
      }),
    );
    await flush();
    await flush();
    expect(dialogBody.querySelector("pre").textContent).toBe("# Notes");
    expect(
      dialogBody.querySelector(".app-artifacts__preview-message"),
    ).toBeNull();
  });

  it("says a folder is missing", async () => {
    document.getElementById("artifacts").dataset.path = "gone";
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: ENTRIES }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    expect(document.getElementById("artifacts-missing").hidden).toBe(false);
    expect(document.getElementById("artifacts-zip").hidden).toBe(true);
  });

  it("says when there are no artifacts", async () => {
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: [] }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    expect(document.getElementById("artifacts-empty").hidden).toBe(false);
    expect(document.getElementById("artifacts-list").hidden).toBe(true);
  });

  it("lists folder by folder when there are too many artifacts", async () => {
    document.getElementById("artifacts").dataset.path = "reports";
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      if (url === "/job/p/1/artifact/reports/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "coverage.xml", size: 50, modified: 1 }],
        });
      }
      return Promise.reject(new Error(url));
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    expect(labels()).toEqual(["coverage.xml"]);
    expect(document.getElementById("artifacts-truncated").hidden).toBe(false);
    expect(document.getElementById("artifacts-truncated").textContent).toBe(
      "More than 2",
    );
  });

  it("offers no download of the folder before one that failed to list", async () => {
    document.getElementById("artifacts").dataset.path = "reports";
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      if (url === "/job/p/1/artifact/reports/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [
            { path: "coverage.xml", size: 50, modified: 1 },
            { path: "broken", folder: true },
          ],
        });
      }
      return Promise.reject(new Error(url));
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    const zip = document.getElementById("artifacts-zip");
    expect(zip.hidden).toBe(false);
    const current = () =>
      document.querySelector("#artifacts-path [aria-current]").textContent;
    expect(current()).toBe("reports");

    // as after a search with more results than shown
    const notices = [
      "artifacts-more",
      "artifacts-results",
      "artifacts-empty",
      "artifacts-nomatch",
      "artifacts-missing",
    ].map((id) => document.getElementById(id));
    notices.forEach((notice) => (notice.hidden = false));
    document.querySelector('a[data-path="reports/broken"]').click();
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(false);
    expect(zip.hidden).toBe(true);
    expect(notices.filter((notice) => !notice.hidden)).toEqual([]);

    // the path is that of the folder that failed, and leads back
    expect(current()).toBe("broken");
    document.querySelector('#artifacts-path a[data-path="reports"]').click();
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(true);
    expect(current()).toBe("reports");
    expect(labels()).toContain("coverage.xml");
  });

  it.each([
    ["", "notes.txt"],
    ["reports", "coverage.xml"],
  ])(
    "lists the build on leaving a folder for '%s' when nothing was listed",
    async (parent, expected) => {
      document.getElementById("artifacts").dataset.path = "reports/tests";
      const fetch = vi
        .fn()
        .mockImplementationOnce(() =>
          Promise.resolve({ ok: false, status: 500 }),
        )
        .mockImplementation(() =>
          response({ truncated: false, limit: 10000, entries: ENTRIES }),
        );
      await initArtifacts(document.getElementById("artifacts"), {
        fetch,
        lang: "en",
      }).ready;
      expect(document.getElementById("artifacts-error").hidden).toBe(false);

      document
        .querySelector(`#artifacts-path a[data-path="${parent}"]`)
        .click();
      await flush();
      await flush();
      expect(document.getElementById("artifacts-error").hidden).toBe(true);
      expect(document.getElementById("artifacts-missing").hidden).toBe(true);
      expect(labels()).toContain(expected);
      expect(document.activeElement).toBe(
        document.querySelector("#artifacts-list a"),
      );
    },
  );

  it("lists a folder that failed again, rather than search nothing", async () => {
    vi.useFakeTimers();
    try {
      let broken = true;
      const fetch = vi.fn((url) => {
        if (url === "/job/p/1/artifact/*tree*") {
          return response({ truncated: true, limit: 2, entries: [] });
        }
        if (url === "/job/p/1/artifact/*tree*?recursive=false") {
          return response({
            truncated: false,
            limit: 2,
            entries: [{ path: "reports", folder: true }],
          });
        }
        if (url === "/job/p/1/artifact/reports/*tree*?recursive=false") {
          return broken
            ? Promise.reject(new Error(url))
            : response({
                truncated: false,
                limit: 2,
                entries: [{ path: "coverage.xml", size: 1, modified: 1 }],
              });
        }
        return Promise.reject(new Error(url));
      });
      await initArtifacts(document.getElementById("artifacts"), {
        fetch,
        lang: "en",
      }).ready;
      document.querySelector('a[data-path="reports"]').click();
      await vi.runAllTimersAsync();
      expect(document.getElementById("artifacts-error").hidden).toBe(false);

      broken = false;
      const search = document.getElementById("artifacts-search");
      search.value = "coverage";
      search.dispatchEvent(new Event("input"));
      await vi.runAllTimersAsync();
      expect(document.getElementById("artifacts-error").hidden).toBe(true);
      expect(labels()).toEqual(["coverage.xml"]);
    } finally {
      vi.useRealTimers();
    }
  });

  it("points the links to other builds at the folder that is open", async () => {
    window.history.replaceState(null, "", "/job/p/1/artifact/reports/");
    document.getElementById("artifacts").dataset.path = "reports";
    document.body.insertAdjacentHTML(
      "beforeend",
      '<a id="previous" class="jenkins-jumplist-link" href="/job/p/0/artifact/reports/" data-href="/job/p/1/previousBuildsMenu?rest=%2Fartifact%2Freports%2F"></a>',
    );
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: ENTRIES }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    const previous = document.getElementById("previous");
    // as the menu is once shown
    previous._tippy = { loaded: true };
    document.querySelector('a[data-path="reports/tests"]').click();
    await flush();
    expect(previous.getAttribute("href")).toBe(
      "/job/p/0/artifact/reports/tests/",
    );
    expect(
      new URL(previous.dataset.href, window.location.href).searchParams.get(
        "rest",
      ),
    ).toBe("/artifact/reports/tests/");
    expect(previous._tippy.loaded).toBe(false);

    document.querySelector('#artifacts-path a[data-path=""]').click();
    await flush();
    expect(previous.getAttribute("href")).toBe("/job/p/0/artifact/");
  });

  it("points those links at the folder when they spell it differently from the browser", async () => {
    window.history.replaceState(
      null,
      "",
      "/job/p/1/artifact/reports%20100%25/",
    );
    document.getElementById("artifacts").dataset.path = "reports 100%";
    document.body.insertAdjacentHTML(
      "beforeend",
      `<a id="previous" class="jenkins-jumplist-link" href="/job/p/0/artifact/reports 100%/" data-href="/job/p/1/previousBuildsMenu?rest=${encodeURIComponent("/artifact/reports 100%/")}"></a>`,
    );
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        entries: [
          { path: "reports 100%", folder: true },
          { path: "reports 100%/a", folder: true },
          { path: "reports 100%/a/one.txt", size: 1, modified: 1 },
          { path: "reports 100%/b.txt", size: 1, modified: 1 },
        ],
      }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    const previous = document.getElementById("previous");
    document.querySelector('a[data-path="reports 100%/a"]').click();
    await flush();
    expect(previous.getAttribute("href")).toBe(
      "/job/p/0/artifact/reports%20100%25/a/",
    );
    expect(
      new URL(previous.dataset.href, window.location.href).searchParams.get(
        "rest",
      ),
    ).toBe("/artifact/reports%20100%25/a/");
  });

  it("offers no download of the folder before one that is still listing", async () => {
    let list;
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      return new Promise((resolve) => {
        list = () =>
          resolve(
            response({
              truncated: false,
              limit: 2,
              entries: [{ path: "coverage.xml", size: 1, modified: 1 }],
            }),
          );
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    const zip = document.getElementById("artifacts-zip");
    expect(zip.hidden).toBe(false);

    document.querySelector('a[data-path="reports"]').click();
    await flush();
    expect(zip.hidden).toBe(true);

    list();
    await flush();
    expect(zip.hidden).toBe(false);
    expect(zip.getAttribute("href")).toBe(
      "/job/p/1/artifact/reports/*zip*/reports.zip",
    );
  });

  it("lists a folder once when it is opened again while listing", async () => {
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      return response({
        truncated: false,
        limit: 2,
        entries: [{ path: "coverage.xml", size: 1, modified: 1 }],
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    const reports = document.querySelector('a[data-path="reports"]');
    reports.click();
    reports.click();
    await flush();
    expect(
      fetch.mock.calls.filter(
        ([url]) => url === "/job/p/1/artifact/reports/*tree*?recursive=false",
      ),
    ).toHaveLength(1);
    expect(labels()).toEqual(["coverage.xml"]);
  });

  it("keeps a refreshed listing whatever an earlier folder request does", async () => {
    const folderRequests = [];
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      return new Promise((resolve, reject) => {
        folderRequests.push({ resolve, reject });
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    document.querySelector('a[data-path="reports"]').click();

    // listed again, as Refresh does, and then the first request for the folder fails
    document.getElementById("artifacts-retry").click();
    await flush();
    expect(folderRequests).toHaveLength(2);
    folderRequests[1].resolve({
      ok: true,
      status: 200,
      headers: { get: () => null },
      json: () =>
        Promise.resolve({
          truncated: false,
          limit: 2,
          entries: [{ path: "coverage.xml", size: 1, modified: 1 }],
        }),
    });
    await flush();
    folderRequests[0].reject(new Error("gone"));
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(true);
    expect(labels()).toEqual(["coverage.xml"]);
  });

  describe("opening a folder while the artifacts are listed again", () => {
    const answer = (data) => ({
      ok: true,
      status: 200,
      headers: { get: () => null },
      json: () => Promise.resolve(data),
    });
    const root = {
      truncated: false,
      limit: 2,
      entries: [
        { path: "logs", folder: true },
        { path: "reports", folder: true },
      ],
    };
    let refreshed;
    let folders;

    beforeEach(async () => {
      let listings = 0;
      folders = {};
      const fetch = vi.fn((url) => {
        if (url === "/job/p/1/artifact/*tree*") {
          return ++listings === 1
            ? response({ truncated: true, limit: 2, entries: [] })
            : new Promise((resolve) => (refreshed = resolve));
        }
        if (url === "/job/p/1/artifact/*tree*?recursive=false") {
          return response(root);
        }
        return new Promise((resolve, reject) => {
          const name = url.split("/")[5];
          (folders[name] ??= []).push({ resolve, reject });
        });
      });
      await initArtifacts(document.getElementById("artifacts"), {
        fetch,
        lang: "en",
      }).ready;
    });

    it("keeps the new listing when the folder fails to list in the old one", async () => {
      document.getElementById("artifacts-retry").click();
      document.querySelector('a[data-path="reports"]').click();
      await flush();
      refreshed(
        answer({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports/coverage.xml", size: 1, modified: 1 }],
        }),
      );
      await flush();
      expect(labels()).toEqual(["coverage.xml"]);

      folders.reports[0].reject(new Error("gone"));
      await flush();
      expect(document.getElementById("artifacts-error").hidden).toBe(true);
      expect(labels()).toEqual(["coverage.xml"]);
    });

    const file = (path) =>
      answer({
        truncated: false,
        limit: 2,
        entries: [{ path, size: 1, modified: 1 }],
      });

    it("moves the focus only to a folder that is shown", async () => {
      const logs = document.querySelector('a[data-path="logs"]');
      document.querySelector('a[data-path="reports"]').click();
      logs.click();
      await flush();
      folders.logs[0].resolve(file("build.log"));
      await flush();
      expect(document.activeElement.textContent).toBe("build.log");

      // the folder opened first is listed last
      document.activeElement.blur();
      folders.reports[0].resolve(file("coverage.xml"));
      await flush();
      expect(document.activeElement).toBe(document.body);
    });

    it("leaves the focus in the search when a slow folder is listed", async () => {
      const search = document.getElementById("artifacts-search");
      document.querySelector('a[data-path="reports"]').click();
      await flush();
      search.focus();
      folders.reports[0].resolve(file("coverage.xml"));
      await flush();
      expect(labels()).toEqual(["coverage.xml"]);
      expect(document.activeElement).toBe(search);
    });

    it("shows the folder opened last when the one before it fails to list", async () => {
      const logs = document.querySelector('a[data-path="logs"]');
      document.querySelector('a[data-path="reports"]').click();
      document.getElementById("artifacts-retry").click();
      refreshed(answer({ truncated: true, limit: 2, entries: [] }));
      await flush();

      // the new listing is waiting for the folder that was open
      logs.click();
      await flush();
      folders.logs[0].resolve(
        answer({
          truncated: false,
          limit: 2,
          entries: [{ path: "build.log", size: 1, modified: 1 }],
        }),
      );
      await flush();
      folders.reports[1].reject(new Error("gone"));
      await flush();
      expect(document.getElementById("artifacts-error").hidden).toBe(true);
      expect(labels()).toEqual(["build.log"]);
    });
  });

  it("hides the error on going back to a folder already listed", async () => {
    const fetch = vi.fn((url) => {
      if (url === "/job/p/1/artifact/*tree*") {
        return response({ truncated: true, limit: 2, entries: [] });
      }
      if (url === "/job/p/1/artifact/*tree*?recursive=false") {
        return response({
          truncated: false,
          limit: 2,
          entries: [{ path: "reports", folder: true }],
        });
      }
      return Promise.reject(new Error(url));
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    const start = window.history.state;

    document.querySelector('a[data-path="reports"]').click();
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(false);

    window.dispatchEvent(new PopStateEvent("popstate", { state: start }));
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(true);
    expect(labels()).toEqual(["reports"]);
  });

  it("goes back to the folder and search it was at, whatever the build's URL", async () => {
    window.history.replaceState(
      null,
      "",
      "/job/p/lastSuccessfulBuild/artifact/",
    );
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: ENTRIES }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    const start = window.history.state;
    document.querySelector('a[data-path="reports"]').click();
    await flush();
    expect(labels()).toEqual(["tests", "coverage.xml"]);

    window.dispatchEvent(new PopStateEvent("popstate", { state: start }));
    await flush();
    expect(labels()).toEqual(["build/libs", "empty", "reports", "notes.txt"]);

    window.dispatchEvent(
      new PopStateEvent("popstate", { state: { path: "", query: "notes" } }),
    );
    await flush();
    expect(labels()).toEqual(["notes.txt"]);
    expect(document.getElementById("artifacts-search").value).toBe("notes");
  });

  it("goes back to folders whose entries others added, such as on closing a dialog", async () => {
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries: ENTRIES }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    document.querySelector('a[data-path="reports"]').click();
    await flush();

    // as the dialog does on closing
    window.history.pushState(
      "",
      "",
      window.location.pathname + window.location.search,
    );
    document.querySelector('#artifacts-path a[data-path=""]').click();
    await flush();
    expect(labels()).toEqual(["build/libs", "empty", "reports", "notes.txt"]);

    window.history.replaceState(null, "", "/job/p/1/artifact/reports/");
    window.dispatchEvent(new PopStateEvent("popstate", { state: "" }));
    await flush();
    expect(labels()).toEqual(["tests", "coverage.xml"]);
  });

  it("goes back to such entries of the URL the page was opened at, such as a permalink", async () => {
    window.history.replaceState(
      null,
      "",
      "/job/p/lastSuccessfulBuild/artifact/reports+logs@1/",
    );
    document.getElementById("artifacts").dataset.path = "reports+logs@1";
    const fetch = vi.fn(() =>
      response({
        truncated: false,
        limit: 10000,
        entries: [
          { path: "notes.txt", size: 1, modified: 1 },
          { path: "reports+logs@1/coverage.xml", size: 1, modified: 1 },
        ],
      }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    expect(labels()).toEqual(["coverage.xml"]);

    document.querySelector('#artifacts-path a[data-path=""]').click();
    await flush();
    expect(labels()).toEqual(["reports+logs@1", "notes.txt"]);

    // the entry closing a dialog added, before going elsewhere
    window.history.replaceState(
      null,
      "",
      "/job/p/lastSuccessfulBuild/artifact/reports+logs@1/",
    );
    window.dispatchEvent(new PopStateEvent("popstate", { state: "" }));
    await flush();
    expect(labels()).toEqual(["coverage.xml"]);
  });

  it("opens a folder with its contents while a search is still being typed", async () => {
    vi.useFakeTimers();
    try {
      const fetch = vi.fn(() =>
        response({ truncated: false, limit: 10000, entries: ENTRIES }),
      );
      await initArtifacts(document.getElementById("artifacts"), {
        fetch,
        lang: "en",
      }).ready;
      const search = document.getElementById("artifacts-search");
      search.value = "notes";
      search.dispatchEvent(new Event("input"));

      document.querySelector('a[data-path="reports"]').click();
      await vi.runAllTimersAsync();
      expect(labels()).toEqual(["tests", "coverage.xml"]);
      expect(search.value).toBe("");
    } finally {
      vi.useRealTimers();
    }
  });

  it("adds rows with Show more, keeping those shown", async () => {
    const entries = [];
    for (let i = 0; i < 250; i++) {
      entries.push({ path: `file-${i}.txt`, size: 1, modified: 1 });
    }
    const fetch = vi.fn(() =>
      response({ truncated: false, limit: 10000, entries }),
    );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    expect(labels().length).toBe(200);
    const first = document.querySelector(
      "#artifacts-list .jenkins-item-list__item",
    );

    document.querySelector("#artifacts-more button").click();
    expect(labels().length).toBe(250);
    expect(document.activeElement.textContent).toBe(labels()[200]);
    expect(document.getElementById("artifacts-more").hidden).toBe(true);
    expect(
      document.querySelector("#artifacts-list .jenkins-item-list__item"),
    ).toBe(first);
  });

  it("says a preview is cut short when storage doesn't expose the file's size", async () => {
    window.dialog = { modal: vi.fn() };
    const fetch = vi.fn((url) => {
      if (url.endsWith("build.log/*view*/")) {
        return Promise.resolve(
          new Response(new Uint8Array(256 * 1024).fill(97), { status: 206 }),
        );
      }
      return response({
        truncated: false,
        limit: 10000,
        entries: [{ path: "build.log", size: 1024 * 1024, modified: 1 }],
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    document.querySelector('a[data-preview="text"]').click();
    await flush();
    await flush();
    const body = window.dialog.modal.mock.calls[0][0];
    expect(
      body.querySelector(".app-artifacts__preview-message").textContent,
    ).toBe(
      `First ${formatSize(256 * 1024, "en")} of ${formatSize(1024 * 1024, "en")}`,
    );
  });

  it("previews empty files without asking for a range", async () => {
    window.dialog = { modal: vi.fn() };
    const fetch = vi.fn((url, options) => {
      if (url.endsWith("empty.txt/*view*/")) {
        return Promise.resolve(
          options.headers.Range
            ? new Response(null, { status: 416 })
            : new Response("", { status: 200 }),
        );
      }
      return response({
        truncated: false,
        limit: 10000,
        entries: [{ path: "empty.txt", size: 0, modified: 1 }],
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    document.querySelector('a[data-preview="text"]').click();
    await flush();
    await flush();
    const body = window.dialog.modal.mock.calls[0][0];
    expect(body.querySelector("pre").textContent).toBe("");
    expect(body.querySelector(".app-artifacts__preview-message")).toBeNull();
  });

  it("previews text from storage that sends its own content type, but not binary content", async () => {
    window.dialog = { modal: vi.fn() };
    const view = (bytes) =>
      Promise.resolve(
        new Response(bytes, {
          status: 206,
          headers: {
            "Content-Type": "application/octet-stream",
            "Content-Range": `bytes 0-${bytes.length - 1}/${bytes.length}`,
          },
        }),
      );
    const fetch = vi.fn((url) => {
      if (url.endsWith("notes.txt/*view*/")) {
        return view(new TextEncoder().encode("hello ✓"));
      }
      if (url.endsWith("data.txt/*view*/")) {
        return view(new Uint8Array([104, 0, 105]));
      }
      return response({
        truncated: false,
        limit: 10000,
        entries: [
          { path: "notes.txt", size: 9, modified: 1 },
          { path: "data.txt", size: 3, modified: 1 },
        ],
      });
    });
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;

    document
      .querySelector('a[data-preview="text"][data-file="notes.txt"]')
      .click();
    await flush();
    await flush();
    const text = window.dialog.modal.mock.calls[0][0];
    expect(text.querySelector("pre").textContent).toBe("hello ✓");

    document
      .querySelector('a[data-preview="text"][data-file="data.txt"]')
      .click();
    await flush();
    await flush();
    const binary = window.dialog.modal.mock.calls[1][0];
    expect(binary.querySelector("pre")).toBeNull();
    expect(
      binary.querySelector(".app-artifacts__preview-message"),
    ).not.toBeNull();
  });

  it("shows an error and tries again", async () => {
    const fetch = vi
      .fn()
      .mockImplementationOnce(() => Promise.resolve({ ok: false, status: 500 }))
      .mockImplementation(() =>
        response({ truncated: false, limit: 10000, entries: ENTRIES }),
      );
    await initArtifacts(document.getElementById("artifacts"), {
      fetch,
      lang: "en",
    }).ready;
    expect(document.getElementById("artifacts-error").hidden).toBe(false);

    document.getElementById("artifacts-retry").click();
    await flush();
    await flush();
    expect(document.getElementById("artifacts-error").hidden).toBe(true);
    expect(labels()).toContain("notes.txt");
  });
});
