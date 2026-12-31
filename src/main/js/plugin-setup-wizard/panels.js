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

/** Removes the elements that are for other values of a data attribute, which can list several. */
function keepOnly(container, attribute, values) {
  container.querySelectorAll(`[data-${attribute}]`).forEach((element) => {
    const wanted = element.dataset[attribute].split(" ");
    if (!wanted.some((value) => values.includes(value))) {
      element.remove();
    }
  });
}

export const loadingPanel = { template: "setup-wizard-loading" };

export const welcomePanel = { template: "setup-wizard-welcome" };

export const offlinePanel = { template: "setup-wizard-offline" };

export const errorPanel = {
  template: "setup-wizard-error",
  /**
   * @param {string} [data.reason] which of the messages in the template to show
   * @param {string} [data.details] text to show after it
   */
  fill(container, { reason, details = "" }) {
    keepOnly(container, "reason", [reason]);
    container.querySelector(".app-setup-wizard__error-details").textContent =
      ` ${details}`;
  },
};

export const completePanel = {
  template: "setup-wizard-complete",
  /** @param {string[]} [data.skipped] the steps that the user skipped: first-user and url */
  fill(container, { restartRequired, restartSupported, skipped = [] }) {
    const restart = restartSupported ? "supported" : "unsupported";
    keepOnly(container, "restart", [restartRequired ? restart : "none"]);
    keepOnly(container, "skipped", skipped);
  },
};
