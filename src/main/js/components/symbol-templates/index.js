import behaviorShim from "@/util/behavior-shim";

const SELECTOR = "svg[data-symbol-template]";
const TEMPLATE_SELECTOR = 'template[id^="jenkins-symbol-"]';
// Match Symbol.get() attribute insertion order so hydrated outerHTML matches inline SVGs
const INSTANCE_ATTR_ORDER = ["class", "id", "data-html-tooltip", "tooltip"];

/**
 * Finds the <template> matching the given ID, preferring the provided root
 * (e.g. a detached container fetched by refreshPart) before falling back to document.
 * @param {string} id
 * @param {ParentNode} root
 * @return {HTMLTemplateElement | null}
 */
function findTemplate(id, root) {
  if (root && root !== document) {
    const local = root.querySelector(`template[id="${CSS.escape(id)}"]`);
    if (local) {
      return local;
    }
  }
  return document.getElementById(id);
}

/**
 * Populates a placeholder <svg data-symbol-template="..."> in place from its
 * shared <template>, keeping instance-specific attributes (id, class, tooltip, etc.).
 * @param {Element} element
 * @param {ParentNode} [root=document]
 */
export function hydrateSymbol(element, root = document) {
  const id = element.getAttribute("data-symbol-template");
  if (!id) {
    return;
  }
  const template = findTemplate(id, root);
  const source = template?.content?.firstElementChild;
  if (!source) {
    return;
  }

  const existing = new Map(
    Array.from(element.attributes, (attr) => [attr.name, attr.value]),
  );
  existing.delete("data-symbol-template");

  const next = new Map();
  for (const name of INSTANCE_ATTR_ORDER) {
    if (existing.has(name)) {
      next.set(name, existing.get(name));
      existing.delete(name);
    }
  }
  for (const attr of source.attributes) {
    if (!next.has(attr.name)) {
      next.set(
        attr.name,
        existing.has(attr.name) ? existing.get(attr.name) : attr.value,
      );
      existing.delete(attr.name);
    }
  }
  for (const [name, value] of existing) {
    next.set(name, value);
  }

  for (const attr of Array.from(element.attributes)) {
    element.removeAttribute(attr.name);
  }
  for (const [name, value] of next) {
    element.setAttribute(name, value);
  }
  // Avoid spread syntax (`...`) and replaceChildren for HtmlUnit compatibility
  while (element.firstChild) {
    element.removeChild(element.firstChild);
  }
  const children = Array.from(source.childNodes);
  for (let i = 0; i < children.length; i++) {
    element.appendChild(children[i].cloneNode(true));
  }
  element.dispatchEvent(new CustomEvent("jenkins:symbol-hydrated"));
}

/**
 * Hydrates all placeholder symbols within the given root.
 * @param {ParentNode} [root=document]
 */
export function hydrateSymbolTemplates(root = document) {
  root.querySelectorAll(SELECTOR).forEach((el) => hydrateSymbol(el, root));
}

/**
 * Ensures one canonical symbol <template> sits directly under document.body and
 * removes duplicate copies so deleting an AJAX fragment never drops definitions
 * needed by remaining placeholders.
 * @param {Element} root
 * @return {Set<string>} template IDs present in root
 */
function deduplicateTemplates(root) {
  const candidates = root.matches(TEMPLATE_SELECTOR)
    ? [root]
    : Array.from(root.querySelectorAll(TEMPLATE_SELECTOR));
  if (candidates.length === 0) {
    return new Set();
  }

  const candidateIds = new Set();
  for (const tpl of candidates) {
    if (tpl.id && tpl.isConnected) {
      candidateIds.add(tpl.id);
    }
  }
  if (candidateIds.size === 0) {
    return new Set();
  }

  // Query once and group connected symbol templates by ID
  const byId = new Map();
  const allTemplates = document.querySelectorAll(TEMPLATE_SELECTOR);
  for (const tpl of allTemplates) {
    if (!tpl.id || !candidateIds.has(tpl.id)) {
      continue;
    }
    let group = byId.get(tpl.id);
    if (!group) {
      group = [];
      byId.set(tpl.id, group);
    }
    group.push(tpl);
  }

  const seenIds = new Set();
  for (const [id, matches] of byId) {
    let canonical = matches[0];
    for (let i = 0; i < matches.length; i++) {
      if (matches[i].parentElement === document.body) {
        canonical = matches[i];
        break;
      }
    }
    if (canonical.parentElement !== document.body) {
      document.body.appendChild(canonical);
    }
    for (let i = 0; i < matches.length; i++) {
      if (matches[i] !== canonical) {
        matches[i].remove();
      }
    }
    seenIds.add(id);
  }
  return seenIds;
}

/**
 * Retries any placeholders already in the document that match newly added
 * symbol <template> IDs.
 * @param {Set<string>} templateIds
 */
function retryPendingPlaceholders(templateIds) {
  if (templateIds.size === 0) {
    return;
  }
  const pending = document.querySelectorAll(SELECTOR);
  for (const el of pending) {
    const id = el.getAttribute("data-symbol-template");
    if (id && templateIds.has(id)) {
      hydrateSymbol(el, document);
    }
  }
}

/**
 * Watches for dynamically inserted placeholders (e.g. cloned <template> modals
 * or plugin innerHTML updates that do not invoke Behaviour.applySubtree).
 * @param {Node} [target=document.body]
 * @return {MutationObserver | null}
 */
export function observeSymbolTemplates(target = document.body) {
  if (!target || typeof MutationObserver === "undefined") {
    return null;
  }
  const observer = new MutationObserver((mutations) => {
    for (const mutation of mutations) {
      for (const node of mutation.addedNodes) {
        if (node.nodeType !== Node.ELEMENT_NODE) {
          continue;
        }
        if (node.matches(SELECTOR)) {
          hydrateSymbol(node);
        }
        hydrateSymbolTemplates(node);
        const templateIds = deduplicateTemplates(node);
        retryPendingPlaceholders(templateIds);
      }
    }
  });
  observer.observe(target, { childList: true, subtree: true });
  return observer;
}

function init() {
  // Run before tooltips (priority 1000) so hydrated SVGs keep tooltip bindings
  behaviorShim.specify(SELECTOR, "symbol-template", -1000, (element) => {
    hydrateSymbol(element);
  });
  hydrateSymbolTemplates(document);
  deduplicateTemplates(document.body);
  observeSymbolTemplates(document.body);
}

export default { init };
