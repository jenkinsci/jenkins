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

import { toElementId } from "./html";

const POLL_INTERVAL = 250;

const progressPanel = {
  template: "setup-wizard-progress",
  update(container, { installing }) {
    const list = container.querySelector(".app-setup-wizard__plugins");
    installing.forEach(({ name, title, installStatus }) => {
      const id = `installing-${toElementId(name)}`;
      let row = document.getElementById(id);
      if (!row) {
        row = document.createElement("div");
        row.id = id;
        list.append(row);
      }
      row.className = `selected-plugin ${installStatus}`;
      row.textContent = title;
    });
  },
};

function listInstalled(container, { installing }) {
  const list = container.querySelector(".app-setup-wizard__plugins");
  installing.forEach(({ name, title, installStatus }) => {
    const row = document.createElement("div");
    row.className = `selected-plugin ${installStatus}`;
    row.dataset.name = toElementId(name);
    row.textContent = title;
    list.append(row);
  });
}

const failuresPanel = {
  template: "setup-wizard-failures",
  fill: listInstalled,
};

const incompletePanel = {
  template: "setup-wizard-incomplete",
  fill: listInstalled,
};

/** Turns a status from the update center, such as SuccessButRequiresRestart, into the class that shows it. */
function toState(installStatus) {
  if (installStatus.includes("Success")) {
    return "success";
  }
  if (installStatus.includes("Install")) {
    return "installing";
  }
  if (installStatus.includes("Fail")) {
    return "fail";
  }
  return "pending";
}

/**
 * The step that installs the selected plugins.
 */
export default function createInstallation({
  wizard,
  plugins,
  pluginManager,
  panels,
  guard,
  showStatePanel,
}) {
  // the selected plugins, with their state as `installStatus`
  let installing = [];
  let failed = new Set();
  let resuming = false;

  function initInstalling() {
    installing = plugins.selected
      .map((name) => plugins.get(name))
      .filter(Boolean)
      .map((plugin) => ({ ...plugin, installStatus: "pending" }));
  }

  function trackFailure({ name, installStatus }) {
    if (toState(installStatus) === "fail") {
      failed.add(name);
    } else {
      failed.delete(name);
    }
  }

  function install(names) {
    plugins.select(names);
    // an object of its own, so that the progress panel is shown afresh once the installation has started
    panels.setPanel({ ...progressPanel }, { installing: [] });
    pluginManager.installPlugins(
      names,
      guard(() => showStatePanel()),
    );
  }

  function showProgress() {
    if (failed.size > 0) {
      panels.setPanel(failuresPanel, { installing });
      return;
    }
    if (!resuming) {
      initInstalling();
    }
    panels.setPanel(progressPanel, { installing });
    setTimeout(updateProgress, POLL_INTERVAL);
  }

  function updateProgress() {
    pluginManager.installStatus(
      guard(({ jobs, state }) => {
        const complete = jobs.filter(({ installStatus }) =>
          ["success", "fail"].includes(toState(installStatus)),
        ).length;
        // there may be no jobs yet for the plugins that are pending
        const total = jobs.length || installing.length;

        jobs.forEach((job) => {
          trackFailure(job);
          updateInstalling(job);
        });

        if (complete < total && state === "INITIAL_PLUGINS_INSTALLING") {
          panels.setPanel(progressPanel, { installing });
          showJobs(jobs, (100 * complete) / total);
          setTimeout(updateProgress, POLL_INTERVAL);
        } else {
          showJobs(jobs, 100);
          showStatePanel(state);
        }
      }),
    );
  }

  function updateInstalling({ name, installStatus }) {
    const state = toState(installStatus);
    if (state === "pending") {
      return;
    }
    installing.forEach((plugin) => {
      if (plugin.name === name) {
        plugin.installStatus = state;
      } else if (
        plugin.installStatus === "pending" &&
        state !== "fail" &&
        plugins.dependenciesOf(plugin.name).includes(name)
      ) {
        // a plugin is being installed once its dependencies are
        plugin.installStatus = "installing";
      }
    });
  }

  /** Updates the progress bar and the log of plugins. */
  function showJobs(jobs, percentage) {
    const bar = wizard.querySelector(".progress-bar");
    const log = wizard.querySelector(".install-console-scroll");
    if (!bar || !log) {
      return;
    }
    bar.style.width = percentage + "%";
    bar.setAttribute("aria-valuenow", Math.round(percentage));

    // follow the log, unless the user has scrolled up
    const following = log.scrollTop + log.clientHeight >= log.scrollHeight - 1;
    const text = log.querySelector(".install-text");
    text.replaceChildren();
    jobs
      .filter(({ installStatus }) => toState(installStatus) !== "pending")
      .forEach(({ name, title }) => {
        const line = document.createElement("div");
        line.className = plugins.isSelected(name) ? "selected" : "dependent";
        line.textContent = title;
        text.append(line);
      });
    if (following) {
      log.scrollTop = log.scrollHeight;
    }
  }

  function retryFailed() {
    const names = [...failed];
    failed = new Set();
    install(names);
  }

  function continueWithFailed() {
    pluginManager.installPluginsDone(() => {
      pluginManager.installStatus(
        guard(({ state }) => {
          failed = new Set();
          showStatePanel(state);
        }),
      );
    });
  }

  function resume() {
    // keeps the state of the plugins that were installed before the restart
    resuming = true;
    install(
      installing
        .filter(({ installStatus }) => installStatus === "pending")
        .map(({ name }) => name),
    );
  }

  return {
    install,
    showProgress,

    /** Continues to show an installation that was started before the page was loaded. */
    attach(jobs) {
      // jobs without a correlation ID weren't selected, so they are probably dependencies
      plugins.select(
        jobs.filter((job) => job.correlationId).map(({ name }) => name),
      );
      jobs.forEach(trackFailure);
    },

    /** Offers to continue an installation that a restart interrupted. */
    showIncomplete(statuses) {
      plugins.select(Object.keys(statuses));
      initInstalling();
      installing.forEach((plugin) => {
        const state = toState(statuses[plugin.name]);
        plugin.installStatus = state === "installing" ? "pending" : state;
      });
      panels.setPanel(incompletePanel, { installing });
    },

    actions: {
      ".retry-failed-plugins": retryFailed,
      ".continue-with-failed-plugins": continueWithFailed,
      ".resume-installation": resume,
    },
  };
}
