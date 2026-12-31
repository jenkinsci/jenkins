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
import pluginManager from "@/api/pluginManager";
import createForms from "./forms";
import createInstallation from "./installation";
import createPanelHost from "./panel-host";
import {
  completePanel,
  errorPanel,
  loadingPanel,
  offlinePanel,
  welcomePanel,
} from "./panels";
import createPlugins from "./plugins";
import createSelection from "./selection";
import { cloneElement } from "./templates";

const RESTART_POLL_INTERVAL = 1000;

/**
 * The wizard that sets up Jenkins when it runs for the first time.
 *
 * @param {HTMLElement} parent the element to add the wizard to
 */
export default function createPluginSetupWizard(parent) {
  const wizard = cloneElement("setup-wizard");
  parent.append(wizard);

  const panels = createPanelHost(
    wizard.querySelector(".app-setup-wizard__content"),
  );
  const plugins = createPlugins();

  function showError(error) {
    panels.setPanel(errorPanel, error);
  }

  /**
   * Wraps a callback of the plugin manager, which reports errors through `this`, to show the error instead.
   */
  function guard(success) {
    return function (...args) {
      if (!this?.isError) {
        // HtmlUnit doesn't support spread syntax in calls
        success.apply(null, args);
      } else if (!this.errorMessage || this.errorMessage === "timeout") {
        showError({ reason: "connection" });
      } else {
        showError({ reason: "installation", details: this.errorMessage });
      }
    };
  }

  function loadPlugins(onComplete) {
    plugins.load(guard, onComplete, () => showError({ reason: "update-site" }));
  }

  /** Loads the plugins for a button of the current panel. */
  function continueWithPlugins(onComplete) {
    panels.setButtonsDisabled(true);
    // downloading the metadata of the update site can take a while
    panels.setPanel(loadingPanel);
    loadPlugins(onComplete);
  }

  /** Shows the panel for an install state, by default the one that Jenkins is in. */
  function showStatePanel(state) {
    if (!state) {
      pluginManager.installStatus(guard((data) => showStatePanel(data.state)));
      return;
    }
    try {
      (stateHandlers[state] || stateHandlers.DEFAULT)();
    } catch (e) {
      console.error(`Failed to show the setup wizard step ${state}`, e);
      stateHandlers.DEFAULT();
    }
  }

  /** @param {string[]} [skipped] the steps that the user skipped */
  function showCompletePanel(skipped) {
    pluginManager.getRestartStatus(
      guard((restartStatus) => {
        panels.setPanel(completePanel, { ...restartStatus, skipped });
      }),
    );
  }

  const selection = createSelection({ wizard, plugins, pluginManager, panels });
  const installation = createInstallation({
    wizard,
    plugins,
    pluginManager,
    panels,
    guard,
    showStatePanel,
  });
  const forms = createForms({
    wizard,
    panels,
    showStatePanel,
    showCompletePanel,
    showError,
  });

  // by the name of the InstallState
  let stateHandlers = {
    DEFAULT: () =>
      panels.setPanel(welcomePanel, {}, () =>
        wizard.querySelector(".install-recommended").focus(),
      ),
    CREATE_ADMIN_USER: forms.showFirstUser,
    CONFIGURE_INSTANCE: forms.showConfigureInstance,
    RUNNING: () => showCompletePanel(),
    INITIAL_SETUP_COMPLETED: () => showCompletePanel(),
    INITIAL_PLUGINS_INSTALLING: installation.showProgress,
  };

  function restart() {
    pluginManager.restartJenkins(() => {
      panels.setPanel(loadingPanel);
      waitForRestart();
    });
  }

  function waitForRestart() {
    pluginManager.getRestartStatus(function (status) {
      if (!this.isError && !status.restartRequired) {
        jenkins.goTo("/");
      } else if (this.isError || status.restartSupported) {
        setTimeout(waitForRestart, RESTART_POLL_INTERVAL);
      } else {
        showError({ reason: "restart" });
      }
    });
  }

  // what clicking an element does, by its selector; called with the element
  let actions = {
    ...selection.actions,
    ...installation.actions,
    ...forms.actions,
    ".install-recommended": () =>
      continueWithPlugins(() =>
        installation.install(pluginManager.recommendedPluginNames()),
      ),
    ".install-custom": () => continueWithPlugins(selection.show),
    ".install-selected": () => installation.install(plugins.selected),
    ".skip-plugin-installs": () => installation.install([]),
    ".install-home": () => showStatePanel(),
    ".install-done": () =>
      pluginManager.completeInstall(guard(() => jenkins.goTo("/"))),
    ".install-done-restart": restart,
    ".start-over": () => jenkins.goTo("/"),
  };

  wizard.addEventListener("click", (event) => {
    Object.entries(actions).forEach(([selector, action]) => {
      const element = event.target.closest(selector);
      if (element && wizard.contains(element)) {
        event.preventDefault();
        action.call(element, element, event);
      }
    });
  });

  function applyExtensions() {
    (window.setupWizardExtensions || []).forEach((extension) => {
      const previous = { actions, stateHandlers };
      try {
        extension({
          wizard,
          jenkins,
          pluginManager,
          setPanel: panels.setPanel,
          addActions: (added) => {
            actions = { ...actions, ...added };
          },
          addStateHandlers: (added) => {
            stateHandlers = { ...stateHandlers, ...added };
          },
          setSelectedPluginNames: plugins.select,
          showStatePanel,
          installPlugins: installation.install,
          pluginSelectionPanelData: selection.panelData,
          loadPluginCategories: (onComplete) => loadPlugins(onComplete),
        });
      } catch (e) {
        // Jenkins can still be set up without it
        ({ actions, stateHandlers } = previous);
        console.error("Failed to load an extension of the setup wizard", e);
      }
    });
  }

  /** Shows the step that Jenkins is at, which is not the first one if the page was reloaded. */
  function start() {
    pluginManager.installStatus(
      guard(({ jobs, state }) => {
        if (jobs.length > 0) {
          loadPlugins(() => {
            installation.attach(jobs);
            showStatePanel(state);
          });
          return;
        }
        pluginManager.incompleteInstallStatus(
          guard((statuses) => {
            if (Object.keys(statuses).length > 0) {
              loadPlugins(() => installation.showIncomplete(statuses));
            } else {
              showStatePanel();
            }
          }),
        );
      }),
    );
  }

  // the page isn't blank while the connection is tested
  panels.setPanel(loadingPanel);
  applyExtensions();

  jenkins.testConnectivity(
    window.defaultUpdateSiteId,
    guard((isConnected, isFatal, errorMessage) => {
      if (!isConnected) {
        if (isFatal) {
          console.error(
            "Failed to check the connection to the default update site: " +
              errorMessage,
          );
        }
        panels.setPanel(offlinePanel);
        return;
      }
      pluginManager.init(
        guard(() => {
          plugins.select(pluginManager.recommendedPluginNames());
          start();
        }),
      );
    }),
  );
}
