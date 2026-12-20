import behaviorShim from "@/util/behavior-shim";
import { xmlEscape } from "@/util/security";

// Rows rendered at once; the rest come with "Show more", so a folder with thousands of files stays responsive
const PAGE_SIZE = 200;
// Bytes of a text file read for its preview
const PREVIEW_BYTES = 256 * 1024;

/**
 * Fills in {0}, {1}… in a message from the page.
 */
function format(message, ...args) {
  return String(message || "").replace(/\{(\d+)\}/g, (match, index) =>
    args[index] === undefined ? match : args[index],
  );
}

// Whether a segment of a URL, encoded or not, names the given file or folder
function isSegment(segment, name) {
  if (segment === name) {
    return true;
  }
  try {
    return decodeURIComponent(segment) === name;
  } catch {
    return false;
  }
}

/**
 * Encodes each segment of a path for a URL, keeping the slashes between them.
 *
 * @param {string} path a path such as "reports/test results.xml"
 * @returns {string} the path for a URL
 */
export function encodePath(path) {
  return path
    .split("/")
    .filter((segment) => segment !== "")
    .map(encodeURIComponent)
    .join("/");
}

/**
 * Formats a size in bytes as the rest of Jenkins does, in powers of 1024.
 *
 * @param {number} bytes the size
 * @param {string} lang the language of the page
 * @returns {string} the size, such as "1.5 MiB"
 */
export function formatSize(bytes, lang) {
  if (bytes < 1024) {
    return new Intl.NumberFormat(lang).format(bytes) + " B";
  }
  const units = ["KiB", "MiB", "GiB", "TiB"];
  let value = bytes;
  let unit = -1;
  do {
    value /= 1024;
    unit++;
  } while (value >= 1024 && unit < units.length - 1);
  const number = new Intl.NumberFormat(lang, {
    maximumFractionDigits: value < 10 ? 1 : 0,
  }).format(value);
  return number + " " + units[unit];
}

/**
 * How a file can be shown on the page, as the server knows its type.
 *
 * @param {{image?: boolean, binary?: boolean}} file a file of the tree
 * @returns {"text"|"image"|null} the kind of preview, or null for none
 */
export function previewKind(file) {
  if (file.image) {
    return "image";
  }
  // Files of an unknown type are previewed as text, unless their content turns out to be binary
  return file.binary ? null : "text";
}

function folderNode(name, path) {
  return {
    name,
    path,
    folder: true,
    children: new Map(),
    // Whether the children are known: always in a full listing, once opened when listed folder by folder
    loaded: false,
    files: 0,
    size: 0,
  };
}

/**
 * Adds entries from the {@code *tree*} listing to a folder of the tree.
 *
 * @param {object} folder the folder that was listed
 * @param {Array<{path: string, folder?: boolean, size?: number, modified?: number}>} entries paths relative to it
 */
export function addEntries(folder, entries) {
  for (const entry of entries) {
    const segments = entry.path.split("/");
    let parent = folder;
    for (let i = 0; i < segments.length - 1; i++) {
      parent = child(parent, segments[i], true);
    }
    const name = segments[segments.length - 1];
    if (entry.folder) {
      child(parent, name, true);
    } else {
      parent.children.set(name, {
        name,
        path: join(parent.path, name),
        folder: false,
        size: entry.size || 0,
        modified: entry.modified || 0,
        // The server knows the type by its name: an image, or not text
        image: entry.image === true,
        binary: entry.binary === true,
        // A plugin renders it as a page
        render: entry.render === true,
        icon: entry.icon || null,
      });
    }
  }
}

function child(parent, name, folder) {
  let node = parent.children.get(name);
  if (!node) {
    node = folder
      ? folderNode(name, join(parent.path, name))
      : { name, path: join(parent.path, name), folder: false };
    parent.children.set(name, node);
  }
  return node;
}

function join(parent, name) {
  return parent ? parent + "/" + name : name;
}

/**
 * Counts the files and their size in each folder, once all of them are known.
 */
export function summarize(folder) {
  folder.loaded = true;
  folder.files = 0;
  folder.size = 0;
  for (const node of folder.children.values()) {
    if (node.folder) {
      summarize(node);
      folder.files += node.files;
      folder.size += node.size;
    } else {
      folder.files++;
      folder.size += node.size;
    }
  }
}

/**
 * Builds the tree of a complete listing.
 *
 * @param {Array} entries the entries of the {@code *tree*} listing of the root
 * @returns {object} the root folder
 */
export function buildTree(entries) {
  const root = folderNode("", "");
  addEntries(root, entries);
  summarize(root);
  return root;
}

/**
 * @returns {object|null} the folder at the path, or null if there is none
 */
export function folderAt(root, path) {
  let node = root;
  for (const segment of path.split("/").filter((s) => s !== "")) {
    node = node.folder ? node.children.get(segment) : undefined;
    if (!node || !node.folder) {
      return null;
    }
  }
  return node;
}

/**
 * Sorts folders before files, then by name as people read numbers, so "build-10" follows "build-9".
 */
export function sortNodes(nodes, lang) {
  const collator = new Intl.Collator(lang, {
    numeric: true,
    sensitivity: "base",
  });
  return nodes.sort(
    (a, b) =>
      (a.folder === b.folder ? 0 : a.folder ? -1 : 1) ||
      collator.compare(a.name, b.name),
  );
}

/**
 * A folder that holds nothing but one other folder is shown as one row, "a/b/c", as code hosts do.
 *
 * @returns {{node: object, label: string}} the deepest folder of the chain, and the label for the row
 */
export function collapse(node) {
  let label = node.name;
  while (node.folder && node.loaded && node.children.size === 1) {
    const only = node.children.values().next().value;
    if (!only.folder) {
      break;
    }
    node = only;
    label += "/" + node.name;
  }
  return { node, label };
}

/**
 * The files under a folder whose path contains every word of the query, ignoring case.
 *
 * @param {object} folder the folder searched
 * @param {string} query the words
 * @param {boolean} [deep] whether to search its folders too, rather than only its own files
 */
export function search(folder, query, deep = true) {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean);
  const matches = [];
  (function walk(node) {
    for (const kid of node.children.values()) {
      if (kid.folder) {
        if (deep) {
          walk(kid);
        }
      } else {
        const path = kid.path.toLowerCase();
        if (words.every((word) => path.includes(word))) {
          matches.push(kid);
        }
      }
    }
  })(folder);
  return matches;
}

// The page's styles don't reach into the shadow root of a plugin's icon, which inherits its color, and fills
// shapes with it unless they say otherwise, as for other symbols
const PLUGIN_ICON_STYLE =
  "<style>:host { display: flex; fill: currentColor; } svg { width: 1.25rem; height: 1.25rem; }</style>";

/**
 * Sets up the artifacts page.
 *
 * @param {HTMLElement} root the element with the page's data
 * @param {object} [options] for tests: fetch, the language
 * @returns {{ready: Promise}} resolves when the first listing is shown
 */
export function initArtifacts(root, options = {}) {
  const fetchImpl = options.fetch || window.fetch.bind(window);
  const lang = options.lang || document.documentElement.lang || undefined;
  const baseUrl = root.dataset.url;
  const i18n = document.getElementById("artifacts-i18n").dataset;
  const fingerprints = root.dataset.fingerprints === "true";
  const icons = {};
  root.querySelectorAll("template[data-icon]").forEach((template) => {
    icons[template.dataset.icon] = template.innerHTML.trim();
  });
  // Icons for file types, from plugins, as the listing names them
  // Without a prototype, so that no icon name finds an inherited value
  const fileIcons = Object.create(null);

  const elements = {
    list: document.getElementById("artifacts-list"),
    path: document.getElementById("artifacts-path"),
    more: document.getElementById("artifacts-more"),
    results: document.getElementById("artifacts-results"),
    truncated: document.getElementById("artifacts-truncated"),
    building: document.getElementById("artifacts-building"),
    empty: document.getElementById("artifacts-empty"),
    nomatch: document.getElementById("artifacts-nomatch"),
    missing: document.getElementById("artifacts-missing"),
    error: document.getElementById("artifacts-error"),
    search: document.getElementById("artifacts-search"),
    zip: document.getElementById("artifacts-zip"),
  };

  const dateFormat = new Intl.DateTimeFormat(lang, {
    dateStyle: "medium",
    timeStyle: "short",
  });

  const state = {
    tree: null,
    // Whether the listing was too large, so folders are listed when opened
    lazy: false,
    path: trimSlashes(root.dataset.path || ""),
    query: elements.search ? elements.search.value.trim() : "",
    shown: PAGE_SIZE,
    // The rows of the folder or search, and whether they are search results
    rows: [],
    searching: false,
  };

  function trimSlashes(path) {
    return path.replace(/^\/+|\/+$/g, "");
  }

  function folderUrl(path) {
    return baseUrl + (path ? encodePath(path) + "/" : "");
  }

  function fileUrl(path) {
    return baseUrl + encodePath(path);
  }

  function listing(path, recursive) {
    const url =
      folderUrl(path) + "*tree*" + (recursive ? "" : "?recursive=false");
    return fetchImpl(url, {
      headers: { Accept: "application/json" },
      credentials: "same-origin",
    }).then((response) => {
      if (!response.ok) {
        throw new Error(response.status);
      }
      return response.json().then((data) => {
        for (const [name, svg] of Object.entries(data.icons || {})) {
          fileIcons[name] = svg;
        }
        return data;
      });
    });
  }

  // Responses of loads and navigations that were overtaken are ignored
  let loads = 0;
  let navigations = 0;

  function load() {
    const current = ++loads;
    // what folders were being opened is listed again, so their answers are no longer wanted
    navigations++;
    // the folder being shown once the tree is replaced, unless another is opened after that
    let opened = null;
    const wanted = () =>
      current === loads && (opened === null || opened === navigations);
    elements.error.hidden = true;
    elements.list.setAttribute("aria-busy", "true");
    return listing("", true)
      .then((data) => {
        if (current !== loads) {
          return;
        }
        if (!data.truncated) {
          state.tree = buildTree(data.entries);
          state.lazy = false;
          return;
        }
        // Too many to list at once: list the open folder, and each one opened after it
        state.lazy = true;
        state.tree = folderNode("", "");
        elements.truncated.textContent = format(
          elements.truncated.dataset.text,
          new Intl.NumberFormat(lang).format(data.limit),
        );
        opened = navigations;
        return loadFolder(state.path);
      })
      .then(
        () => {
          if (wanted()) {
            render();
          }
        },
        () => {
          if (wanted()) {
            showError();
          }
        },
      );
  }

  // Says that listing failed, in place of anything about the listing shown before
  function showError() {
    elements.list.removeAttribute("aria-busy");
    elements.list.hidden = true;
    elements.more.hidden = true;
    elements.results.hidden = true;
    elements.empty.hidden = true;
    elements.nomatch.hidden = true;
    elements.missing.hidden = true;
    // nothing to download, as what was shown before isn't what the page shows
    if (elements.zip) {
      elements.zip.hidden = true;
    }
    // the folder that failed, with links to those above it
    renderPath();
    elements.error.hidden = false;
  }

  // Lists a folder, and the folders above it, when they are listed one at a time
  function loadFolder(path) {
    const segments = path.split("/").filter(Boolean);
    let chain = Promise.resolve();
    for (let i = 0; i <= segments.length; i++) {
      const prefix = segments.slice(0, i).join("/");
      chain = chain.then(() => {
        const folder = folderAt(state.tree, prefix);
        if (!folder || folder.loaded) {
          return;
        }
        // One listing of a folder at a time, so that an older answer can't follow a newer one
        if (!folder.listing) {
          folder.listing = listing(prefix, false)
            .then((data) => {
              addEntries(folder, data.entries);
              folder.loaded = true;
              folder.truncated = data.truncated;
            })
            .finally(() => {
              // a folder that failed is listed again when asked
              folder.listing = null;
            });
        }
        return folder.listing;
      });
    }
    return chain;
  }

  // The artifacts of the build, and of the URL the page was opened at, such as a permalink
  const bases = [new URL(baseUrl, window.location.href).pathname];
  // whether the URL the page was opened at ends with the folder
  let openedAtFolder = false;
  // that is, the URL without the segments of the folder, however they are encoded
  const openedSegments = window.location.pathname.split("/");
  if (openedSegments[openedSegments.length - 1] === "") {
    openedSegments.pop();
  }
  const folderSegments = state.path ? state.path.split("/") : [];
  const openedFolder = openedSegments.slice(
    openedSegments.length - folderSegments.length,
  );
  if (
    openedSegments.length > folderSegments.length &&
    openedFolder.every((segment, i) => isSegment(segment, folderSegments[i]))
  ) {
    bases.push(
      openedSegments
        .slice(0, openedSegments.length - folderSegments.length)
        .join("/") + "/",
    );
    openedAtFolder = true;
  }

  // The folder and search of a URL under the artifacts, or null for any other URL
  function stateFromUrl() {
    const here = window.location.pathname;
    const base = bases.find((candidate) => here.startsWith(candidate));
    if (base === undefined) {
      return null;
    }
    try {
      return {
        path: here
          .substring(base.length)
          .split("/")
          .filter(Boolean)
          .map(decodeURIComponent)
          .join("/"),
        query: new URLSearchParams(window.location.search).get("q") || "",
      };
    } catch {
      return null;
    }
  }

  // The links to the previous and next builds, and their menus, lead to the folder that is open
  const buildLinks = Array.from(
    document.querySelectorAll("a.jenkins-jumplist-link[data-href]"),
  ).map((link) => ({
    link,
    href: link.getAttribute("href"),
    menu: link.dataset.href,
  }));

  function followFolder() {
    if (!openedAtFolder) {
      return;
    }
    const tail = state.path ? encodePath(state.path) + "/" : "";
    // The server may write the folder differently from the browser, such as with spaces that aren't encoded
    const swap = (url) => {
      const segments = url.split("/");
      const start = segments.length - 1 - folderSegments.length;
      const atFolder =
        start > 0 &&
        segments[segments.length - 1] === "" &&
        folderSegments.every((name, i) => isSegment(segments[start + i], name));
      return atFolder ? segments.slice(0, start).join("/") + "/" + tail : url;
    };
    buildLinks.forEach(({ link, href, menu }) => {
      if (href) {
        link.setAttribute("href", swap(href));
      }
      const menuUrl = new URL(menu, window.location.href);
      const rest = menuUrl.searchParams.get("rest");
      if (rest !== null) {
        menuUrl.searchParams.set("rest", swap(rest));
        const changed = menuUrl.pathname + menuUrl.search;
        if (link.dataset.href !== changed) {
          link.dataset.href = changed;
          // A menu that was shown loads again
          if (link._tippy) {
            link._tippy.loaded = false;
          }
        }
      }
    });
  }

  function historyState() {
    return { path: state.path, query: state.query };
  }

  // Opens a folder, and resolves to whether it is shown: it may fail to list, or another be opened before it lists
  function navigate(path, push) {
    const current = ++navigations;
    state.path = trimSlashes(path);
    state.shown = PAGE_SIZE;
    followFolder();
    if (push) {
      const url = new URL(folderUrl(state.path), window.location.href);
      if (state.query) {
        url.searchParams.set("q", state.query);
      }
      window.history.pushState(historyState(), "", url);
    }
    if (!state.tree) {
      // Nothing was listed yet, or listing it failed
      const loading = load();
      const opened = navigations;
      return loading.then(
        () => opened === navigations && elements.error.hidden,
      );
    }
    // Listing the build again replaces the tree, and then shows the folder itself
    const tree = state.tree;
    const wanted = () => current === navigations && tree === state.tree;
    if (state.lazy && elements.zip) {
      // It downloads the folder shown before until this one is listed
      elements.zip.hidden = true;
    }
    const ready = state.lazy ? loadFolder(state.path) : Promise.resolve();
    return ready.then(
      () => {
        const shown = wanted();
        if (shown) {
          render();
        }
        return shown;
      },
      () => {
        if (wanted()) {
          showError();
        }
        return false;
      },
    );
  }

  function renderPath() {
    const segments = state.path.split("/").filter(Boolean);
    elements.path.hidden = segments.length === 0;
    if (segments.length === 0) {
      elements.path.innerHTML = "";
      return;
    }
    const crumbs = [
      `<a href="${xmlEscape(folderUrl(""))}" data-path="">${xmlEscape(i18n.root)}</a>`,
    ];
    segments.forEach((segment, index) => {
      const path = segments.slice(0, index + 1).join("/");
      if (index === segments.length - 1) {
        crumbs.push(`<span aria-current="page">${xmlEscape(segment)}</span>`);
      } else {
        crumbs.push(
          `<a href="${xmlEscape(folderUrl(path))}" data-path="${xmlEscape(path)}">${xmlEscape(segment)}</a>`,
        );
      }
    });
    elements.path.innerHTML = crumbs.join(
      '<span class="app-artifacts__separator" aria-hidden="true"></span>',
    );
  }

  function renderZip(folder) {
    if (!elements.zip) {
      return;
    }
    const label = elements.zip.querySelector("span");
    if (state.path && folder) {
      elements.zip.href =
        folderUrl(state.path) +
        "*zip*/" +
        encodeURIComponent(folder.name) +
        ".zip";
      label.textContent = elements.zip.dataset.folderText;
    } else {
      elements.zip.href = baseUrl + "*zip*/archive.zip";
      label.textContent = elements.zip.dataset.allText;
    }
    // A folder that isn't there, or a build without artifacts, has nothing to download
    const nothing = !folder || folder.children.size === 0;
    elements.zip.hidden = nothing;
  }

  function describeFolder(node) {
    if (!node.loaded) {
      return "";
    }
    if (state.lazy) {
      // Only the folder's own children are known, not the files under them
      return "";
    }
    return (
      countText(node.files, i18n.file, i18n.files) +
      " · " +
      formatSize(node.size, lang)
    );
  }

  function countText(count, one, many) {
    return count === 1
      ? one
      : format(many, new Intl.NumberFormat(lang).format(count));
  }

  function action(href, icon, label, extra) {
    return `<a class="jenkins-button jenkins-button--tertiary" href="${xmlEscape(href)}" tooltip="${xmlEscape(label)}" aria-label="${xmlEscape(label)}"${extra || ""}>${icons[icon]}</a>`;
  }

  function row(node, label, showFolder) {
    // A plugin's icon is drawn in a shadow root, which keeps its IDs and styles to itself
    const icon = node.folder
      ? icons.folder
      : node.icon && node.icon in fileIcons
        ? ""
        : icons.file;
    const iconAttribute =
      !node.folder && node.icon && node.icon in fileIcons
        ? ` data-icon="${xmlEscape(node.icon)}"`
        : "";
    if (node.folder) {
      return `<div class="jenkins-item-list__item app-artifacts__item">
        <span class="app-artifacts__icon">${icon}</span>
        <div class="app-artifacts__name">
          <a class="jenkins-item-list__item__label" href="${xmlEscape(folderUrl(node.path))}" data-path="${xmlEscape(node.path)}">${xmlEscape(label)}</a>
        </div>
        <span class="app-artifacts__meta">${xmlEscape(describeFolder(node))}</span>
        <span class="app-artifacts__date"></span>
        <div class="jenkins-item-list__item__actions"></div>
      </div>`;
    }
    const href = fileUrl(node.path);
    const parent = node.path.substring(0, node.path.lastIndexOf("/"));
    const kind = node.render ? "render" : previewKind(node);
    let view = "";
    if (kind === "image" || kind === "render") {
      view = action(
        href,
        "view",
        i18n.preview,
        ` data-preview="${kind}" data-file="${xmlEscape(node.path)}" data-size="${node.size}"`,
      );
    } else if (!node.binary) {
      // Files of an unknown type may still turn out to be binary, which the server then serves as they are
      view = action(href + "/*view*/", "view", i18n.view);
    }
    const actions = [
      view,
      fingerprints
        ? action(href + "/*fingerprint*/", "fingerprint", i18n.fingerprint)
        : "",
      action(
        href + "/*download*/",
        "download",
        i18n.download,
        ` download="${xmlEscape(node.name)}"`,
      ),
    ].join("");
    return `<div class="jenkins-item-list__item app-artifacts__item">
      <span class="app-artifacts__icon"${iconAttribute}>${icon}</span>
      <div class="app-artifacts__name">
        <a class="jenkins-item-list__item__label" href="${xmlEscape(href)}"${kind ? ` data-preview="${kind}" data-file="${xmlEscape(node.path)}" data-size="${node.size}"` : ""}>${xmlEscape(node.name)}</a>
        ${showFolder && parent ? `<span class="app-artifacts__folder">${xmlEscape(parent)}</span>` : ""}
      </div>
      <span class="app-artifacts__meta">${xmlEscape(formatSize(node.size, lang))}</span>
      <span class="app-artifacts__date">${node.modified > 0 ? xmlEscape(dateFormat.format(new Date(node.modified))) : ""}</span>
      <div class="jenkins-item-list__item__actions">${actions}</div>
    </div>`;
  }

  // A file's URL with a slash after it names the file, not a folder
  function fileAtPath() {
    const slash = state.path.lastIndexOf("/");
    const parent = folderAt(
      state.tree,
      slash < 0 ? "" : state.path.substring(0, slash),
    );
    const node = parent && parent.children.get(state.path.substring(slash + 1));
    return node && !node.folder ? node : null;
  }

  function render() {
    elements.list.removeAttribute("aria-busy");
    elements.error.hidden = true;
    const folder = folderAt(state.tree, state.path);
    if (!folder && fileAtPath()) {
      window.location.replace(fileUrl(state.path));
      return;
    }
    renderPath();
    renderZip(folder);
    elements.truncated.hidden = !(state.lazy || (folder && folder.truncated));

    let rows;
    const searching = state.query !== "";
    if (!folder) {
      rows = [];
    } else if (searching) {
      rows = sortNodes(search(folder, state.query, !state.lazy), lang).map(
        (node) => ({
          node,
          label: node.name,
        }),
      );
    } else {
      rows = sortNodes(Array.from(folder.children.values()), lang).map(
        (node) => (state.lazy ? { node, label: node.name } : collapse(node)),
      );
    }

    elements.missing.hidden = folder !== null;
    elements.empty.hidden = !(folder && !searching && rows.length === 0);
    elements.nomatch.hidden = !(folder && searching && rows.length === 0);
    elements.list.hidden = rows.length === 0;

    state.rows = rows;
    state.searching = searching;
    elements.list.innerHTML = "";
    appendRows(0);
  }

  // Adds the rows from the given one up to the number shown
  function appendRows(start) {
    const rows = state.rows;
    const shown = Math.min(state.shown, rows.length);
    const added = document.createElement("template");
    added.innerHTML = rows
      .slice(start, shown)
      .map(({ node, label }) => row(node, label, state.searching))
      .join("");
    const elementsAdded = Array.from(added.content.children);
    elements.list.append(added.content);
    elementsAdded.forEach((element) => {
      const icon = element.querySelector(".app-artifacts__icon[data-icon]");
      if (icon) {
        icon.attachShadow({ mode: "open" }).innerHTML =
          PLUGIN_ICON_STYLE + fileIcons[icon.dataset.icon];
      }
      behaviorShim.applySubtree(element, true);
    });
    elements.more.hidden = rows.length <= shown;

    elements.results.hidden = !state.searching || rows.length === 0;
    if (state.searching) {
      const count = new Intl.NumberFormat(lang);
      elements.results.textContent =
        rows.length > shown
          ? format(
              i18n.resultsShown,
              count.format(shown),
              count.format(rows.length),
            )
          : format(i18n.results, count.format(rows.length));
    }
  }

  function preview(link) {
    const path = link.dataset.file;
    const name = path.substring(path.lastIndexOf("/") + 1);
    const href = fileUrl(path);
    const kind = link.dataset.preview;
    const content = document.createElement("div");
    content.className = "app-artifacts__preview";

    // New tabs get what the dialog shows, as the browser may download the file itself
    const pages = {
      render: href + "/*render*/",
      image: href,
      text: href + "/*view*/",
    };
    const open = titleAction(
      pages[kind],
      icons.open,
      i18n.open,
      ' target="_blank" rel="noopener noreferrer"',
    );
    const titleActions = [
      open,
      titleAction(
        href + "/*download*/",
        icons.download,
        i18n.download,
        ` download="${xmlEscape(name)}"`,
      ),
    ];

    const body = document.createElement("div");
    body.className = "app-artifacts__preview-body";
    content.append(body);

    const failed = () => {
      body.innerHTML = `<p class="app-artifacts__preview-message">${xmlEscape(i18n.previewFailed)}</p>`;
    };

    // Each view of the preview is a load of its own; only the latest may fill the body
    let loads = 0;
    const show = (shown) => {
      const current = ++loads;
      body.replaceChildren();
      body.removeAttribute("aria-busy");
      open.href = pages[shown];
      if (shown === "render") {
        // Served like the file itself: sandboxed, without scripts
        const frame = document.createElement("iframe");
        frame.className = "app-artifacts__preview-frame";
        frame.title = name;
        frame.setAttribute("sandbox", "allow-same-origin");
        // Pages that follow the color scheme follow the theme rather than the operating system
        const scheme = getComputedStyle(document.documentElement).colorScheme;
        frame.style.colorScheme =
          scheme && scheme !== "normal" ? scheme : "light";
        frame.src = pages.render;
        body.append(frame);
      } else if (shown === "image") {
        const image = document.createElement("img");
        image.alt = name;
        image.addEventListener("error", failed);
        image.src = href;
        body.append(image);
      } else {
        showText(
          body,
          href,
          Number(link.dataset.size),
          failed,
          () => current === loads,
        );
      }
    };

    if (kind === "render") {
      content.classList.add("app-artifacts__preview--page");
      // The text behind the rendered page
      const source = document.createElement("button");
      source.type = "button";
      source.className = "jenkins-button jenkins-dialog__title__button";
      source.innerHTML = icons.source;
      // Behaviours, such as its tooltip, apply to an element that has a parent, as the title's links do
      document.createDocumentFragment().append(source);
      // A toggle keeps its name, which aria-pressed says is on or off; the tooltip says what a click does
      source.setAttribute("aria-label", i18n.source);
      const label = (pressed) => {
        source.setAttribute("aria-pressed", String(pressed));
        source.setAttribute("tooltip", pressed ? i18n.rendered : i18n.source);
        behaviorShim.applySubtree(source, true);
      };
      label(false);
      source.addEventListener("click", () => {
        const pressed = source.getAttribute("aria-pressed") !== "true";
        label(pressed);
        show(pressed ? "text" : "render");
      });
      titleActions.unshift(source);
    }

    show(kind);

    window.dialog.modal(content, {
      title: name,
      maxWidth: "1100px",
      minWidth: "1100px",
      titleActions,
    });
  }

  // size: the size the listing gave, for stores that don't tell the browser
  function showText(body, href, size, failed, active) {
    body.setAttribute("aria-busy", "true");
    // An empty file has no first byte to ask for
    fetchImpl(href + "/*view*/", {
      headers: size === 0 ? {} : { Range: "bytes=0-" + (PREVIEW_BYTES - 1) },
      credentials: "same-origin",
    })
      .then((response) => {
        if (!response.ok) {
          throw new Error(response.status);
        }
        const total = totalSize(response, size);
        // Storage elsewhere may send its own content type, or the whole file when it ignores the range
        return readAtMost(response, PREVIEW_BYTES).then(
          ({ bytes, clipped }) => {
            if (isBinary(bytes)) {
              throw new Error("binary");
            }
            return {
              text: new TextDecoder().decode(bytes),
              clipped,
              total,
            };
          },
        );
      })
      .then(({ text, clipped, total }) => {
        if (!active()) {
          // Switched away while loading
          return;
        }
        body.removeAttribute("aria-busy");
        const pre = document.createElement("pre");
        pre.className = "app-artifacts__preview-text";
        pre.textContent = text;
        body.append(pre);
        if (clipped || (total !== null && total > PREVIEW_BYTES)) {
          const note = document.createElement("p");
          note.className = "app-artifacts__preview-message";
          note.textContent = format(
            i18n.previewTruncated,
            formatSize(PREVIEW_BYTES, lang),
            formatSize(total !== null ? total : PREVIEW_BYTES, lang),
          );
          body.append(note);
        }
      })
      .catch(() => {
        if (active()) {
          body.removeAttribute("aria-busy");
          failed();
        }
      });
  }

  function titleAction(href, icon, label, extra) {
    const link = document.createElement("template");
    link.innerHTML = `<a class="jenkins-button jenkins-dialog__title__button" href="${xmlEscape(href)}" tooltip="${xmlEscape(label)}" aria-label="${xmlEscape(label)}"${extra}>${icon}</a>`;
    const element = link.content.firstElementChild;
    behaviorShim.applySubtree(element, true);
    return element;
  }

  // Reads the first bytes of a response, and stops reading after them
  function readAtMost(response, limit) {
    if (!response.body || !response.body.getReader) {
      return response.arrayBuffer().then((buffer) => ({
        bytes: new Uint8Array(buffer, 0, Math.min(buffer.byteLength, limit)),
        clipped: buffer.byteLength > limit,
      }));
    }
    const reader = response.body.getReader();
    const chunks = [];
    let length = 0;
    const next = () =>
      reader.read().then(({ done, value }) => {
        if (!done) {
          chunks.push(value);
          length += value.length;
          if (length <= limit) {
            return next();
          }
          reader.cancel();
        }
        const bytes = new Uint8Array(Math.min(length, limit));
        let offset = 0;
        for (const chunk of chunks) {
          const part = chunk.subarray(0, bytes.length - offset);
          bytes.set(part, offset);
          offset += part.length;
        }
        return { bytes, clipped: length > limit };
      });
    return next();
  }

  // Binary as git decides: a NUL byte near the start
  function isBinary(bytes) {
    return bytes.subarray(0, 8000).includes(0);
  }

  function totalSize(response, size) {
    const range = response.headers.get("Content-Range");
    const match = range && /\/(\d+)$/.exec(range);
    if (match) {
      return Number(match[1]);
    }
    const length =
      response.status === 200 && response.headers.get("Content-Length");
    if (length) {
      return Number(length);
    }
    return Number.isFinite(size) ? size : null;
  }

  // A search waits for typing to pause
  let searchTimer;

  // Folders open in place, and previewable files open in a dialog, unless asked to open in a new tab
  root.addEventListener("click", (event) => {
    if (
      event.defaultPrevented ||
      event.button !== 0 ||
      event.metaKey ||
      event.ctrlKey ||
      event.shiftKey ||
      event.altKey
    ) {
      return;
    }
    const link = event.target.closest("a[data-path], a[data-preview]");
    if (!link || !root.contains(link)) {
      return;
    }
    event.preventDefault();
    if (link.dataset.preview) {
      preview(link);
      return;
    }
    // A folder opens with its contents, also when a search is still being typed
    window.clearTimeout(searchTimer);
    state.query = "";
    if (elements.search) {
      elements.search.value = "";
    }
    const keyboard = event.detail === 0;
    navigate(link.dataset.path, true).then((shown) => {
      const first = elements.list.querySelector("a");
      // A search may be being typed by the time a slow folder is listed
      if (
        keyboard &&
        shown &&
        first &&
        document.activeElement !== elements.search
      ) {
        first.focus({ preventScroll: true });
      }
    });
  });

  elements.more.querySelector("button").addEventListener("click", () => {
    const start = state.shown;
    state.shown += PAGE_SIZE;
    appendRows(start);
    // Keyboard users go on from the first row added, as the button moves below them or goes
    const added = elements.list.children[start];
    if (added) {
      added.querySelector(".jenkins-item-list__item__label").focus();
    }
  });

  document.getElementById("artifacts-retry").addEventListener("click", load);

  const refresh = document.getElementById("artifacts-refresh");
  if (root.dataset.building === "true") {
    elements.building.hidden = false;
    refresh.addEventListener("click", load);
  }

  if (elements.search) {
    elements.search.addEventListener("input", () => {
      window.clearTimeout(searchTimer);
      searchTimer = window.setTimeout(() => {
        state.query = elements.search.value.trim();
        state.shown = PAGE_SIZE;
        const url = new URL(window.location.href);
        if (state.query) {
          url.searchParams.set("q", state.query);
        } else {
          url.searchParams.delete("q");
        }
        window.history.replaceState(historyState(), "", url);
        if (!elements.error.hidden) {
          // Nothing is listed: try again, rather than search nothing
          if (state.lazy) {
            navigate(state.path, false);
          } else {
            load();
          }
        } else if (state.tree) {
          render();
        }
      }, 150);
    });
  }

  // The page may be opened at another URL of the build, such as a permalink, so history keeps the folder itself
  window.history.replaceState(historyState(), "");
  window.addEventListener("popstate", (event) => {
    // Entries that others add, such as on closing a dialog, have no state, but may still have a folder's URL
    const previous =
      event.state && typeof event.state.path === "string"
        ? event.state
        : stateFromUrl();
    if (!previous) {
      return;
    }
    state.query = previous.query || "";
    if (elements.search) {
      elements.search.value = state.query;
    }
    navigate(previous.path, false);
  });

  const ready = load();
  root.artifacts = { ready };
  return root.artifacts;
}

const root = document.getElementById("artifacts");
if (root) {
  initArtifacts(root);
}
