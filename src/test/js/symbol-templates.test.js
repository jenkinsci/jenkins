import { afterEach, describe, expect, it } from "vitest";
import {
  hydrateSymbol,
  hydrateSymbolTemplates,
  observeSymbolTemplates,
} from "@/components/symbol-templates";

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
});
