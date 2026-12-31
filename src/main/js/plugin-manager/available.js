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

import { escapeHtml } from "@/util/security";

// the status-aborted symbol
const NO_HEALTH_SCORE = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><ellipse cx="256" cy="256" rx="210" ry="210" fill="none" stroke="var(--text-color-secondary)" stroke-linecap="round" stroke-miterlimit="10" stroke-width="36" /><path fill="none" stroke="var(--text-color-secondary)" stroke-linecap="round" stroke-linejoin="round" stroke-width="36" d="M192 320l128-128" /></svg>`;

/**
 * Renders the table rows for plugins that can be installed.
 *
 * @param {Object[]} plugins the plugins, as returned by the plugin search
 * @param {boolean} admin whether the user can select plugins to install
 * @param {boolean} includeHealthScores whether the table has a column for the health score
 * @returns {string} HTML
 */
export default function availablePlugins({
  plugins,
  admin,
  includeHealthScores,
}) {
  return plugins
    .map(
      (plugin) => `
        <tr data-plugin-id="${escapeHtml(plugin.name)}" data-plugin-version="${escapeHtml(plugin.version)}">
          ${admin ? checkbox(plugin) : ""}
          <td class="app-plugin-manager__details">
            <div>${title(plugin)}</div>
            ${categories(plugin)}
            ${plugin.excerpt ? `<div class="except">${plugin.excerpt}</div>` : ""}
            ${alert("danger", plugin.newerCoreRequired)}
            ${securityWarnings(plugin)}
            ${alert("warning", plugin.deprecated)}
            ${alert("warning", plugin.adoptMe)}
          </td>
          ${released(plugin)}
          ${includeHealthScores ? healthScore(plugin) : ""}
        </tr>`,
    )
    .join("");
}

function checkbox({ name, sourceId }) {
  const id = `plugin.${escapeHtml(name)}.${escapeHtml(sourceId)}`;
  return `
    <td class="jenkins-table__cell--checkbox">
      <span class="jenkins-checkbox">
        <input type="checkbox" name="${id}" id="${id}">
        <label for="${id}"></label>
      </span>
    </td>`;
}

function title({ wiki, displayName, version }) {
  const name = escapeHtml(displayName);
  return `
    ${wiki ? `<a href="${escapeHtml(wiki)}" target="_blank" rel="noopener noreferrer">${name}</a>` : name}
    <span class="jenkins-visually-hidden">Version</span>
    <span class="jenkins-label jenkins-label--tertiary">${escapeHtml(version)}</span>`;
}

function categories({ categories }) {
  if (!categories?.length) {
    return "";
  }
  return `
    <div class="app-plugin-manager__categories">
      ${categories
        .map(
          (category) =>
            `<a href="?filter=${escapeHtml(category)}" class="jenkins-badge">${escapeHtml(category)}</a>`,
        )
        .join("")}
    </div>`;
}

/** @param {string} [html] the message, or nothing to show no alert */
function alert(type, html) {
  return html
    ? `<div class="jenkins-alert jenkins-alert-${type}">${html}</div>`
    : "";
}

function securityWarnings({ unresolvedSecurityWarnings }) {
  if (!unresolvedSecurityWarnings) {
    return "";
  }
  const { text, warnings } = unresolvedSecurityWarnings;
  return alert(
    "danger",
    `${escapeHtml(text)}
     <ul>
       ${warnings
         .map(
           ({ url, message }) =>
             `<li><a href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(message)}</a></li>`,
         )
         .join("")}
     </ul>`,
  );
}

function released({ releaseTimestamp }) {
  if (!releaseTimestamp) {
    return `<td style="width: 20%"></td>`;
  }
  const iso8601 = escapeHtml(releaseTimestamp.iso8601);
  return `
    <td style="width: 20%" data="${iso8601}">
      <time datetime="${iso8601}">${escapeHtml(releaseTimestamp.displayValue)}</time>
    </td>`;
}

function healthScore({ healthScore, healthScoreClass, wiki }) {
  let content = `<div class="icon-lg">${NO_HEALTH_SCORE}</div>`;
  if (healthScore) {
    const classes = `jenkins-button jenkins-health-score jenkins-health-score--${escapeHtml(healthScoreClass)}-color`;
    content = wiki
      ? `<a href="${escapeHtml(wiki)}/healthScore" class="${classes}" target="_blank" rel="noopener noreferrer">${escapeHtml(healthScore)}</a>`
      : `<span class="${classes}">${escapeHtml(healthScore)}</span>`;
  }
  return `<td style="width: 15%"><div>${content}</div></td>`;
}
