/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

import { describe, expect, it } from "vitest";
import availablePlugins from "@/plugin-manager/available";

function render(plugin, options = {}) {
  const tbody = document.createElement("tbody");
  tbody.innerHTML = availablePlugins({
    plugins: [
      {
        name: "git",
        version: "5.0",
        sourceId: "default",
        displayName: "Git",
        ...plugin,
      },
    ],
    admin: true,
    includeHealthScores: true,
    ...options,
  });
  return tbody.firstElementChild;
}

const alerts = (row) =>
  Array.from(row.querySelectorAll(".jenkins-alert")).map((e) =>
    e.textContent.replace(/\s+/g, " ").trim(),
  );

describe("available plugins", () => {
  it("renders a plugin with few details", () => {
    const row = render({ categories: [] });

    expect(row.dataset.pluginId).toBe("git");
    expect(row.dataset.pluginVersion).toBe("5.0");
    expect(row.querySelector("input").name).toBe("plugin.git.default");
    expect(row.querySelector("label").htmlFor).toBe("plugin.git.default");
    expect(row.querySelector("a")).toBeNull();
    expect(row.querySelector(".app-plugin-manager__categories")).toBeNull();
    expect(row.querySelector(".icon-lg svg")).not.toBeNull();
    expect(row.cells).toHaveLength(4);
    expect(alerts(row)).toEqual([]);
  });

  it("renders links, categories, the release date and the health score", () => {
    const row = render({
      wiki: "https://plugins.jenkins.io/git",
      categories: ["scm", "a&b"],
      excerpt: "Integrates <b>Git</b>",
      releaseTimestamp: {
        iso8601: "2026-12-01T00:00:00Z",
        displayValue: "26d",
      },
      healthScore: 97,
      healthScoreClass: "success",
    });

    const title = row.querySelector(
      ".app-plugin-manager__details > div:first-child",
    );
    expect(title.textContent.replace(/\s+/g, " ").trim()).toBe(
      "Git Version 5.0",
    );
    const link = title.querySelector("a");
    expect(link.getAttribute("href")).toBe("https://plugins.jenkins.io/git");
    expect(link.textContent).toBe("Git");
    expect(
      Array.from(row.querySelectorAll(".jenkins-badge")).map((e) => [
        e.getAttribute("href"),
        e.textContent,
      ]),
    ).toEqual([
      ["?filter=scm", "scm"],
      ["?filter=a&b", "a&b"],
    ]);
    expect(row.querySelector(".except b").textContent).toBe("Git");
    expect(row.querySelector("time").dateTime).toBe("2026-12-01T00:00:00Z");
    const score = row.querySelector(".jenkins-health-score");
    expect(score.classList).toContain("jenkins-health-score--success-color");
    expect(score.getAttribute("href")).toBe(
      "https://plugins.jenkins.io/git/healthScore",
    );
    expect(score.textContent).toBe("97");
  });

  it("renders warnings", () => {
    const row = render({
      newerCoreRequired: "Needs a <b>newer</b> Jenkins",
      deprecated: "Deprecated",
      adoptMe: "Up for adoption",
      unresolvedSecurityWarnings: {
        text: "Warnings:",
        warnings: [{ url: "https://example.com/1", message: "<XSS>" }],
      },
    });

    expect(alerts(row)).toEqual([
      "Needs a newer Jenkins",
      "Warnings: <XSS>",
      "Deprecated",
      "Up for adoption",
    ]);
    expect(row.querySelector("li a").href).toBe("https://example.com/1");
  });

  it("escapes names", () => {
    const row = render({ displayName: `<img src="x">` });

    expect(row.querySelector("img")).toBeNull();
    expect(row.textContent).toContain(`<img src="x">`);
  });

  it("escapes attributes", () => {
    const wiki = `https://example.com/"onclick="alert(1)`;
    const row = render({ name: `a"b`, wiki });

    expect(row.dataset.pluginId).toBe(`a"b`);
    expect(
      row.querySelector(".app-plugin-manager__details a").getAttribute("href"),
    ).toBe(wiki);
  });

  it("leaves out the columns that aren't shown", () => {
    const row = render({}, { admin: false, includeHealthScores: false });

    expect(row.querySelector("input")).toBeNull();
    expect(row.cells).toHaveLength(2);
  });
});
