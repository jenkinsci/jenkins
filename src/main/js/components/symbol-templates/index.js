import behaviorShim from "@/util/behavior-shim";

const SELECTOR = "svg[data-symbol-template]";
const TEMPLATE_SELECTOR = 'template[id^="jenkins-symbol-"]';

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

  for (const attr of source.attributes) {
    if (!element.hasAttribute(attr.name)) {
      element.setAttribute(attr.name, attr.value);
    }
  }
  element.replaceChildren(
    ...Array.from(source.childNodes, (node) => node.cloneNode(true)),
  );
  element.removeAttribute("data-symbol-template");
}

/**
 * Hydrates all placeholder symbols within the given root.
 * @param {ParentNode} [root=document]
 */
export function hydrateSymbolTemplates(root = document) {
  root.querySelectorAll(SELECTOR).forEach((el) => hydrateSymbol(el, root));
}

/**
 * Removes duplicate symbol <template> elements introduced by AJAX fragments
 * once hydration has run, keeping the DOM free of duplicate IDs.
 * @param {Element} root
 */
function deduplicateTemplates(root) {
  const candidates = root.matches(TEMPLATE_SELECTOR)
    ? [root]
    : Array.from(root.querySelectorAll(TEMPLATE_SELECTOR));
  for (const tpl of candidates) {
    const matches = document.querySelectorAll(
      `template[id="${CSS.escape(tpl.id)}"]`,
    );
    if (matches.length > 1) {
      tpl.remove();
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
        deduplicateTemplates(node);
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
  window.hydrateSymbolTemplates = hydrateSymbolTemplates;
}

export default { init };
