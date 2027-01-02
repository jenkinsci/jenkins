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
import { cloneElement } from "./templates";

const POLL_INTERVAL = 250;

const progressPanel = {
  template: "setup-wizard-progress",
  update(container, { installing }) {
    const list = container.querySelector(".app-setup-wizard__plugins");
    installing.forEach(({ name, title, installStatus, currentDependency }) => {
      const id = `installing-${toElementId(name)}`;
      let row = list.querySelector(`#${id}`);
      if (!row) {
        row = cloneElement("setup-wizard-progress-plugin");
        row.id = id;
        list.append(row);
      }
      row.className = `selected-plugin ${installStatus}`;
      row.querySelector(".app-setup-wizard__plugin-name").textContent = title;
      row.querySelector(".app-setup-wizard__plugin-detail").textContent =
        currentDependency || "";
    });
  },
};

const failuresPanel = {
  template: "setup-wizard-failures",
  fill(container, { causes }) {
    const list = container.querySelector(".app-setup-wizard__failures");
    causes.forEach(({ name, title, errorMessage, neededBy }) => {
      const row = cloneElement("setup-wizard-failure");
      row.dataset.name = toElementId(name);
      row.querySelector("strong").textContent = title;
      row.querySelector(".app-setup-wizard__failure-reason").textContent =
        errorMessage || "";
      const needed = row.querySelector(".app-setup-wizard__needed-by");
      if (neededBy.length > 0) {
        needed.append(` ${neededBy.join(", ")}`);
      } else {
        needed.remove();
      }
      list.append(row);
    });
  },
};

const incompletePanel = {
  template: "setup-wizard-incomplete",
  fill(container, { installing }) {
    const list = container.querySelector(".app-setup-wizard__plugins");
    installing.forEach(({ name, title, installStatus }) => {
      const row = document.createElement("div");
      row.className = `selected-plugin ${installStatus}`;
      row.dataset.name = toElementId(name);
      row.textContent = title;
      list.append(row);
    });
  },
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

function isComplete(installStatus) {
  return ["success", "fail"].includes(toState(installStatus));
}

/**
 * Gets the job that tells the state of each plugin.
 *
 * A plugin has several jobs if it was retried, and if it is selected but was already installed for a plugin that needs
 * it. In that case the later job has nothing left to do.
 */
function relevantJobs(jobs) {
  const relevant = new Map();
  jobs.forEach((job) => {
    const earlier = relevant.get(job.name);
    if (!earlier || toState(earlier.installStatus) === "fail") {
      // in the place of the later job
      relevant.delete(job.name);
      relevant.set(job.name, job);
    }
  });
  return Array.from(relevant.values());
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
  // the jobs that failed, by the name of the plugin
  let failed = new Map();
  let resuming = false;
  // the ID of the row that was last scrolled to
  let followed;
  let timer;

  function initInstalling() {
    installing = plugins.selected
      .map((name) => plugins.get(name))
      .filter(Boolean)
      .map((plugin) => ({ ...plugin, installStatus: "pending" }));
  }

  function trackFailure(job) {
    if (toState(job.installStatus) === "fail") {
      failed.set(job.name, job);
    } else {
      failed.delete(job.name);
    }
  }

  /** Gets the plugins that failed by themselves, with the selected plugins that failed because of them. */
  function failureCauses() {
    const failedDependencies = (name) =>
      plugins.dependenciesOf(name).filter((other) => failed.has(other));
    return Array.from(failed.values())
      .filter(({ name }) => failedDependencies(name).length === 0)
      .map((job) => ({
        ...job,
        neededBy: installing
          .filter(({ name }) => failedDependencies(name).includes(job.name))
          .filter(({ name }) => failed.has(name))
          .map(({ title }) => title),
      }));
  }

  function install(names) {
    plugins.select(names);
    startInstalling(names);
  }

  function startInstalling(names) {
    panels.setButtonsDisabled(true);
    // an object of its own, so that the progress panel is shown afresh once the installation has started
    panels.setPanel({ ...progressPanel }, { installing: [] });
    pluginManager.installPlugins(
      names,
      guard(() => showStatePanel()),
    );
  }

  function showProgress() {
    if (!resuming) {
      initInstalling();
    }
    panels.setPanel(progressPanel, { installing });
    poll();
  }

  function poll() {
    clearTimeout(timer);
    timer = setTimeout(updateProgress, POLL_INTERVAL);
  }

  function updateProgress() {
    pluginManager.installStatus(
      guard(({ jobs: allJobs, state }) => {
        const jobs = relevantJobs(allJobs);
        const complete = jobs.filter(({ installStatus }) =>
          isComplete(installStatus),
        ).length;
        // there may be no jobs yet for the plugins that are pending
        const total = jobs.length || installing.length;

        jobs.forEach(trackFailure);
        updateInstalling(jobs);

        if (state !== "INITIAL_PLUGINS_INSTALLING") {
          showCompleted(total, total);
          showStatePanel(state);
        } else if (complete === total && failed.size > 0) {
          // Jenkins stays in this state until the user decides what to do
          panels.setPanel(failuresPanel, { causes: failureCauses() });
        } else {
          // Jenkins also stays in this state for a while after the last plugin
          panels.setPanel(progressPanel, { installing });
          showCompleted(complete, total);
          follow();
          poll();
        }
      }),
    );
  }

  /**
   * Updates the state of the selected plugins.
   *
   * Jobs run one at a time and in order, and the dependencies that a plugin still needs come right before it.
   */
  function updateInstalling(jobs) {
    const current = jobs.find(
      ({ installStatus }) => !isComplete(installStatus),
    );
    let dependencies = [];
    jobs.forEach((job) => {
      const plugin = installing.find(({ name }) => name === job.name);
      if (!plugin) {
        dependencies.push(job);
        return;
      }
      const isCurrent = job === current || dependencies.includes(current);
      plugin.installStatus = isCurrent
        ? "installing"
        : toState(job.installStatus);
      plugin.currentDependency = dependencies.includes(current)
        ? current.title
        : undefined;
      dependencies = [];
    });
  }

  function showCompleted(complete, total) {
    const bar = wizard.querySelector(".progress-bar");
    if (!bar) {
      return;
    }
    // there is nothing to install if the user skipped it
    const percentage = total > 0 ? (100 * complete) / total : 100;
    bar.style.width = percentage + "%";
    bar.setAttribute("aria-valuenow", Math.round(percentage));
    wizard.querySelector(".app-setup-wizard__progress-count").textContent =
      total > 0 ? `${complete} / ${total}` : "";
  }

  /** Scrolls to the plugin that is being installed, once for each plugin so that the user can still scroll. */
  function follow() {
    const row = wizard.querySelector(".selected-plugin.installing");
    if (row && row.id !== followed) {
      followed = row.id;
      row.scrollIntoView?.({ block: "nearest" });
    }
  }

  function retryFailed() {
    const names = Array.from(failed.keys());
    failed = new Map();
    // the plugins that succeeded stay selected, to show the progress of all of them
    startInstalling(names);
  }

  function continueWithFailed() {
    pluginManager.installPluginsDone(() => {
      pluginManager.installStatus(
        guard(({ state }) => {
          failed = new Map();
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
      // jobs without a correlation ID weren't selected, so they are probably dependencies; others are from a retry
      const correlationId = jobs.find(
        (job) => job.correlationId,
      )?.correlationId;
      plugins.select(
        jobs
          .filter((job) => correlationId && job.correlationId === correlationId)
          .map(({ name }) => name),
      );
      relevantJobs(jobs).forEach(trackFailure);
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
