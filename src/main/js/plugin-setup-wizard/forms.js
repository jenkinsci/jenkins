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

import jenkins from "@/util/jenkins";
import securityConfig from "@/api/securityConfig";

const proxyPanel = { template: "setup-wizard-proxy" };
const firstUserPanel = { template: "setup-wizard-first-user" };
const configureInstancePanel = { template: "setup-wizard-configure-instance" };

/**
 * The steps that show a form of Jenkins in a frame.
 */
export default function createForms({
  wizard,
  panels,
  showStatePanel,
  showCompletePanel,
  showError,
}) {
  let firstUserSkipped = false;

  const frame = () => wizard.querySelector("iframe[src]");
  const form = () =>
    frame().contentDocument.querySelector("form:not(.no-json)");

  /** Saves the form when pressing Enter in a field, as the button to save it is outside the frame. */
  function saveOnEnter(event) {
    if (
      event.key === "Enter" &&
      !event.isComposing &&
      event.target.matches("input:not([type=button], [type=submit])")
    ) {
      // the browser submits a form with a single field by itself
      event.preventDefault();
      wizard
        .querySelector(".app-setup-wizard__footer .jenkins-button--primary")
        .click();
    }
  }

  function enable() {
    const page = frame().contentDocument;
    page.addEventListener("keydown", saveOnEnter);
    // the browser ignores autofocus after a click in the frame, even one from before the field was there
    if (!page.activeElement || page.activeElement === page.body) {
      const field =
        page.querySelector("[autofocus]") ||
        page.querySelector("form:not(.no-json) input:not([type=hidden])");
      field?.focus();
    }
    panels.setButtonsDisabled(false);
  }

  function show(panel) {
    panels.setPanel(panel, {}, () => {
      frame().addEventListener("load", enable);
    });
  }

  const showFirstUser = () => show(firstUserPanel);
  const showConfigureInstance = () => show(configureInstancePanel);

  /** Shows the page that the server responded with, without its header and footer. */
  function showResponse({ responseText }) {
    if (!responseText) {
      showError({ reason: "connection" });
      return;
    }
    const main = new DOMParser()
      .parseFromString(responseText, "text/html")
      .querySelector("#main-panel");
    const page = frame().contentDocument;
    page.open();
    // The whole document is replaced, because its scripts would not run otherwise
    page.write(
      main
        ? responseText.replace(
            /(<body[^>]*>)[\s\S]*(<\/body)/,
            (match, start, end) => start + main.innerHTML + end,
          )
        : responseText,
    );
    page.close();
    enable();
  }

  /** @param {Object} errors messages by the name of the field */
  function showFieldErrors(errors) {
    Object.entries(errors || {}).forEach(([name, message]) => {
      const field = frame().contentDocument.querySelector(
        `[name="${CSS.escape(name)}"]`,
      );
      const error = field
        ?.closest(".jenkins-form-item")
        ?.querySelector(".error-panel");
      if (error) {
        field.classList.add("jenkins-input--error");
        field.setAttribute("aria-invalid", true);
        error.textContent = message;
      }
    });
  }

  function saveProxy() {
    panels.setButtonsDisabled(true);
    securityConfig.saveProxy(
      form(),
      // tests the connection again
      () => jenkins.goTo("/"),
      showResponse,
    );
  }

  function saveFirstUser() {
    panels.setButtonsDisabled(true);
    securityConfig.saveFirstUser(
      form(),
      (response) => {
        if (response.status === "ok") {
          showStatePanel();
        } else {
          showError({
            details:
              "Error trying to create first user: " + response.statusText,
          });
        }
      },
      showResponse,
    );
  }

  function skipFirstUser() {
    panels.setButtonsDisabled(true);
    firstUserSkipped = true;
    jenkins.get(
      "/api/json?tree=url",
      ({ url }) => {
        // as in InstallState.ConfigureInstance.initializeState
        if (url) {
          showCompletePanel(["first-user"]);
        } else {
          showConfigureInstance();
        }
      },
      { error: showConfigureInstance },
    );
  }

  function saveConfigureInstance() {
    panels.setButtonsDisabled(true);
    securityConfig.saveConfigureInstance(
      form(),
      (response) => {
        if (response.status !== "ok") {
          panels.setButtonsDisabled(false);
          showFieldErrors(response.data);
        } else if (firstUserSkipped) {
          showCompletePanel(["first-user"]);
        } else {
          showStatePanel();
        }
      },
      showResponse,
    );
  }

  function skipConfigureInstance() {
    panels.setButtonsDisabled(true);
    showCompletePanel(firstUserSkipped ? ["first-user", "url"] : ["url"]);
  }

  return {
    showFirstUser,
    showConfigureInstance,
    actions: {
      ".show-proxy-config": () => show(proxyPanel),
      ".save-proxy-config": saveProxy,
      ".save-first-user": saveFirstUser,
      ".skip-first-user": skipFirstUser,
      ".save-configure-instance": saveConfigureInstance,
      ".skip-configure-instance": skipConfigureInstance,
      ".close": () => {
        firstUserSkipped = true;
        skipConfigureInstance();
      },
    },
  };
}
