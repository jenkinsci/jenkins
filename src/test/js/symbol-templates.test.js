import { afterEach, describe, expect, it, vi } from "vitest";
import BuildProgress from "@/components/build-progress";
import {
  hydrateSymbol,
  hydrateSymbolTemplates,
  observeSymbolTemplates,
} from "@/components/symbol-templates";
import { rememberEntries, updateEntries } from "@/pages/project/build-entries";

const TEMPLATE_ID = "jenkins-symbol-4-core-settings";
const RAW_SVG =
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" aria-hidden="true"><path d="M0 0h10v10H0z"></path></svg>';

describe("symbol-templates", () => {
  afterEach(() => {
    document.body.replaceChildren();
  });

  it("hydrates multiple placeholders from one shared template preserving instance attributes", () => {
    document.body.innerHTML = `
      <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="first" class="icon-sm" tooltip="One"></svg>
      <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="second" class="icon-lg" data-html-tooltip="<b>Two</b>"></svg>
      <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
    `;

    hydrateSymbolTemplates(document);

    const first = document.getElementById("first");
    const second = document.getElementById("second");

    expect(first.hasAttribute("data-symbol-template")).toBe(false);
    expect(first.getAttribute("viewBox")).toBe("0 0 512 512");
    expect(first.getAttribute("class")).toBe("icon-sm");
    expect(first.getAttribute("tooltip")).toBe("One");
    expect(first.querySelector("path")?.getAttribute("d")).toBe(
      "M0 0h10v10H0z",
    );

    expect(second.hasAttribute("data-symbol-template")).toBe(false);
    expect(second.getAttribute("viewBox")).toBe("0 0 512 512");
    expect(second.getAttribute("class")).toBe("icon-lg");
    expect(second.getAttribute("data-html-tooltip")).toBe("<b>Two</b>");

    // Mutating one hydrated icon must not affect the other or the template
    first.querySelector("path").setAttribute("fill", "red");
    expect(second.querySelector("path").hasAttribute("fill")).toBe(false);
  });

  it("is idempotent when called repeatedly", () => {
    document.body.innerHTML = `
      <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="icon"></svg>
      <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
    `;

    const icon = document.getElementById("icon");
    hydrateSymbol(icon);
    hydrateSymbol(icon);

    expect(icon.querySelectorAll("path")).toHaveLength(1);
  });

  it("hydrates a detached container using its own trailing templates (refreshPart flow)", () => {
    const detached = document.createElement("div");
    detached.innerHTML = `
      <div id="widget">
        <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="refreshed"></svg>
      </div>
      <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
    `;

    hydrateSymbolTemplates(detached);

    const refreshed = detached.querySelector("#refreshed");
    expect(refreshed.hasAttribute("data-symbol-template")).toBe(false);
    expect(refreshed.getAttribute("viewBox")).toBe("0 0 512 512");
    expect(refreshed.querySelectorAll("path")).toHaveLength(1);
  });

  it("falls back to document templates when hydrating a detached container", () => {
    document.body.innerHTML = `<template id="${TEMPLATE_ID}">${RAW_SVG}</template>`;

    const detached = document.createElement("div");
    detached.innerHTML = `<svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="partial"></svg>`;

    hydrateSymbolTemplates(detached);

    const partial = detached.querySelector("#partial");
    expect(partial.hasAttribute("data-symbol-template")).toBe(false);
    expect(partial.querySelectorAll("path")).toHaveLength(1);
  });

  it("leaves placeholder intact when template is missing", () => {
    document.body.innerHTML = `<svg data-symbol-template="missing-id" aria-hidden="true" id="orphan"></svg>`;

    hydrateSymbolTemplates(document);

    const orphan = document.getElementById("orphan");
    expect(orphan.getAttribute("data-symbol-template")).toBe("missing-id");
    expect(orphan.children).toHaveLength(0);
  });

  it("auto-hydrates cloned templates inserted without Behaviour.applySubtree", async () => {
    document.body.innerHTML = `
      <template id="modal-tpl">
        <dl><dt><svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="modal-icon"></svg></dt></dl>
      </template>
      <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
    `;

    const observer = observeSymbolTemplates(document.body);
    try {
      const content = document
        .getElementById("modal-tpl")
        .content.cloneNode(true);
      document.body.appendChild(content);

      // MutationObserver callbacks run as microtasks
      await Promise.resolve();

      const modalIcon = document.getElementById("modal-icon");
      expect(modalIcon.hasAttribute("data-symbol-template")).toBe(false);
      expect(modalIcon.getAttribute("viewBox")).toBe("0 0 512 512");
      expect(modalIcon.querySelectorAll("path")).toHaveLength(1);
    } finally {
      observer?.disconnect();
    }
  });

  it("removes duplicate symbol templates added by AJAX fragments after hydrating", async () => {
    document.body.innerHTML = `<template id="${TEMPLATE_ID}">${RAW_SVG}</template>`;

    const observer = observeSymbolTemplates(document.body);
    try {
      const fragment = document.createElement("div");
      fragment.innerHTML = `
        <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="ajax-icon"></svg>
        <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
        <template id="jenkins-symbol-4-core-unique">${RAW_SVG}</template>
      `;
      // Prepend so the AJAX fragment sits earlier in DOM order than the BODY template
      document.body.prepend(fragment);

      await Promise.resolve();

      const ajaxIcon = document.getElementById("ajax-icon");
      expect(ajaxIcon.hasAttribute("data-symbol-template")).toBe(false);
      expect(ajaxIcon.querySelectorAll("path")).toHaveLength(1);
      expect(
        document.querySelectorAll(`template[id="${TEMPLATE_ID}"]`),
      ).toHaveLength(1);
      expect(
        document.querySelectorAll(
          'template[id="jenkins-symbol-4-core-unique"]',
        ),
      ).toHaveLength(1);
    } finally {
      observer?.disconnect();
    }
  });

  it("hoists canonical template to document.body so removing its fragment keeps definitions", async () => {
    const observer = observeSymbolTemplates(document.body);
    try {
      const fragment = document.createElement("div");
      fragment.id = "removable-fragment";
      fragment.innerHTML = `
        <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="frag-icon"></svg>
        <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
      `;
      document.body.appendChild(fragment);
      await Promise.resolve();

      const canonical = document.getElementById(TEMPLATE_ID);
      expect(canonical).not.toBeNull();
      expect(canonical.parentElement).toBe(document.body);

      fragment.remove();
      expect(document.getElementById(TEMPLATE_ID)).toBe(canonical);

      // A later placeholder inserted in another fragment still hydrates cleanly
      const later = document.createElement("div");
      later.innerHTML = `
        <svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="later-icon"></svg>
        <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
      `;
      document.body.appendChild(later);
      await Promise.resolve();

      const laterIcon = document.getElementById("later-icon");
      expect(laterIcon.hasAttribute("data-symbol-template")).toBe(false);
      expect(laterIcon.querySelectorAll("path")).toHaveLength(1);
      expect(
        document.querySelectorAll(`template[id="${TEMPLATE_ID}"]`),
      ).toHaveLength(1);
      expect(document.getElementById(TEMPLATE_ID).parentElement).toBe(
        document.body,
      );
    } finally {
      observer?.disconnect();
    }
  });

  it("matches Symbol.get() attribute order so Recent-tab rows are not replaced on refresh", () => {
    const inlineSvg =
      '<svg class="icon-sm" id="row-icon" tooltip="Tip" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" aria-hidden="true"><path d="M0 0h10v10H0z"></path></svg>';

    const container = document.createElement("div");
    container.innerHTML = `
      <div class="entries">
        <div page-entry-id="e1">
          <div class="app-build-item">
            <div class="icon-cell"><svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" tooltip="Tip" id="row-icon" class="icon-sm"></svg></div>
          </div>
        </div>
      </div>
      <template id="${TEMPLATE_ID}">${RAW_SVG}</template>
    `;
    document.body.appendChild(container);

    hydrateSymbolTemplates(document);

    const hydratedSvg = document.getElementById("row-icon");
    const expected = document.createElement("template");
    expected.innerHTML = inlineSvg;
    expect(hydratedSvg.outerHTML).toBe(
      expected.content.firstElementChild.outerHTML,
    );

    rememberEntries(container);
    const originalCell = container.querySelector(".icon-cell");
    const inserted = updateEntries(
      container,
      `<div class="entries"><div page-entry-id="e1"><div class="app-build-item"><div class="icon-cell">${inlineSvg}</div></div></div></div>`,
    );
    expect(inserted).toHaveLength(0);
    expect(container.querySelector(".icon-cell")).toBe(originalCell);
  });

  it("preserves instance class and custom attributes when source template also has attributes", () => {
    document.body.innerHTML = `
      <svg data-symbol-template="tpl-extra" aria-hidden="false" data-custom="keep" tooltip="Tip" id="custom-id" class="instance-cls"></svg>
      <template id="tpl-extra"><svg xmlns="http://www.w3.org/2000/svg" class="source-cls" viewBox="0 0 24 24" aria-hidden="true"><path d="M0 0"></path></svg></template>
    `;

    hydrateSymbolTemplates(document);

    const icon = document.getElementById("custom-id");
    expect(icon.getAttribute("class")).toBe("instance-cls");
    expect(icon.getAttribute("aria-hidden")).toBe("false");
    expect(icon.getAttribute("data-custom")).toBe("keep");
    expect(icon.getAttribute("viewBox")).toBe("0 0 24 24");
    expect(icon.getAttribute("tooltip")).toBe("Tip");
  });

  it("retries earlier placeholders when their symbol template arrives in a later batch", async () => {
    const observer = observeSymbolTemplates(document.body);
    try {
      const placeholder = document.createElement("div");
      placeholder.innerHTML = `<svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="late-hydrated" class="icon-sm"></svg>`;
      document.body.appendChild(placeholder);
      await Promise.resolve();

      const icon = document.getElementById("late-hydrated");
      expect(icon.getAttribute("data-symbol-template")).toBe(TEMPLATE_ID);
      expect(icon.children).toHaveLength(0);

      const template = document.createElement("template");
      template.id = TEMPLATE_ID;
      template.innerHTML = RAW_SVG;
      document.body.appendChild(template);
      await Promise.resolve();

      expect(icon.hasAttribute("data-symbol-template")).toBe(false);
      expect(icon.getAttribute("class")).toBe("icon-sm");
      expect(icon.getAttribute("viewBox")).toBe("0 0 512 512");
      expect(icon.querySelectorAll("path")).toHaveLength(1);
    } finally {
      observer?.disconnect();
    }
  });

  it("defers build-progress ring rendering until late symbol hydration completes", async () => {
    const callbacks = new Map();
    const prevBehaviour = globalThis.Behaviour;
    globalThis.Behaviour = {
      specify(selector, id, priority, fn) {
        callbacks.set(id, fn);
      },
      applySubtree() {},
    };
    const observer = observeSymbolTemplates(document.body);
    try {
      BuildProgress.init();

      const wrapper = document.createElement("a");
      wrapper.dataset.buildProgress = "40";
      wrapper.dataset.buildProgressKey = "job/1";
      wrapper.innerHTML = `<svg data-symbol-template="${TEMPLATE_ID}" aria-hidden="true" id="progress-icon"></svg>`;
      document.body.appendChild(wrapper);
      await Promise.resolve();

      // Simulate Behaviour running before the symbol template arrives
      callbacks.get("build-progress")(wrapper);
      const icon = document.getElementById("progress-icon");
      expect(icon.querySelector("[data-build-progress-ring]")).toBeNull();

      const template = document.createElement("template");
      template.id = TEMPLATE_ID;
      template.innerHTML =
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" aria-hidden="true"><circle cx="256" cy="256" r="200" fill="none" stroke="#123456"></circle></svg>';
      document.body.appendChild(template);
      await Promise.resolve();

      expect(icon.hasAttribute("data-symbol-template")).toBe(false);
      const ring = icon.querySelector("[data-build-progress-ring]");
      expect(ring).not.toBeNull();
      expect(ring.getAttribute("stroke")).toBe("#123456");
      expect(ring.getAttribute("r")).toBe("200");
    } finally {
      observer?.disconnect();
      globalThis.Behaviour = prevBehaviour;
    }
  });

  it("queries document templates once per batch instead of once per template ID", async () => {
    const spy = vi.spyOn(document, "querySelectorAll");
    const observer = observeSymbolTemplates(document.body);
    try {
      const existing = document.createElement("template");
      existing.id = "jenkins-symbol-4-core-alpha";
      existing.innerHTML = RAW_SVG;
      document.body.appendChild(existing);
      await Promise.resolve();
      spy.mockClear();

      const batch = document.createElement("div");
      batch.innerHTML = `
        <template id="jenkins-symbol-4-core-alpha">${RAW_SVG}</template>
        <template id="jenkins-symbol-4-core-beta">${RAW_SVG}</template>
        <template id="jenkins-symbol-4-core-gamma">${RAW_SVG}</template>
      `;
      document.body.prepend(batch);
      await Promise.resolve();

      const perIdQueries = spy.mock.calls.filter(([selector]) =>
        selector.startsWith('template[id="'),
      );
      expect(perIdQueries).toHaveLength(0);
      expect(
        document.querySelectorAll('template[id="jenkins-symbol-4-core-alpha"]'),
      ).toHaveLength(1);
      expect(
        document.getElementById("jenkins-symbol-4-core-alpha").parentElement,
      ).toBe(document.body);
      expect(
        document.getElementById("jenkins-symbol-4-core-beta").parentElement,
      ).toBe(document.body);
      expect(
        document.getElementById("jenkins-symbol-4-core-gamma").parentElement,
      ).toBe(document.body);
    } finally {
      observer?.disconnect();
      spy.mockRestore();
    }
  });
});
