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

import { cloneTemplate, getTemplate } from "./templates";

const FADE_DURATION = 250;

/**
 * Shows one panel of the wizard at a time.
 *
 * A panel is an object with the ID of its `template`, and these functions, which take the container and the data given
 * to `setPanel`:
 * - `fill` completes the panel when it is shown
 * - `update` applies new data to the panel while it is shown, and also when it is shown. Panels without it are shown
 *   again to apply new data.
 *
 * @param {HTMLElement} container the element to show panels in
 */
export default function createPanelHost(container) {
  let currentPanel;
  // the panel that replaces the current one after it has faded out
  let next;

  function setPanel(panel, data = {}, onComplete) {
    // fails before the current panel fades out, so that it stays if the template is missing
    getTemplate(panel.template);
    if (next?.panel === panel) {
      next.data = data;
      next.onComplete.push(onComplete);
      return;
    }

    const fading = next !== undefined;
    next = undefined;
    if (panel === currentPanel) {
      const body = container.querySelector(".app-setup-wizard__body");
      const animations = body?.getAnimations?.() || [];
      animations.forEach((animation) => animation.cancel());
      if (panel.update) {
        panel.update(container, data);
      } else if (panel.fill) {
        show(panel, data);
      }
      onComplete?.();
      return;
    }

    next = { panel, data, onComplete: [onComplete] };
    if (!fading) {
      fadeOut().then(showNext);
    }
  }

  /** Fades out the current panel, if it has anything to fade. */
  function fadeOut() {
    const body = container.querySelector(".app-setup-wizard__body");
    if (!body?.animate) {
      return Promise.resolve();
    }
    const animation = body.animate(
      { opacity: [1, 0] },
      { duration: FADE_DURATION, fill: "forwards" },
    );
    // rejects when cancelled
    return animation.finished.catch(() => {});
  }

  function showNext() {
    if (!next) {
      return;
    }
    const { panel, data, onComplete } = next;
    next = undefined;
    currentPanel = panel;
    show(panel, data);
    onComplete.forEach((callback) => callback?.());
  }

  function show(panel, data) {
    container.replaceChildren(cloneTemplate(panel.template));
    panel.fill?.(container, data);
    panel.update?.(container, data);
  }

  return {
    setPanel,
    /** Shows the current panel again with new data, unless another one is about to replace it. */
    refresh(data) {
      if (!next) {
        setPanel(currentPanel, data);
      }
    },
    /** Disables or enables the buttons of the current panel, such as while waiting for a response. */
    setButtonsDisabled(disabled) {
      container.querySelectorAll("button").forEach((button) => {
        button.disabled = disabled;
      });
    },
  };
}
