Behaviour.specify("#filter-box", "_table", 0, function (e) {
  /**
   * Returns the text a plugin row is matched against when filtering: the
   * plugin id plus the visible name, version, description and categories.
   * Other content of the row (e.g. the hidden list of dependencies or the
   * visually hidden "Version" label) is deliberately not searched.
   */
  function getPluginSearchText(row) {
    var parts = [row.getAttribute("data-plugin-id")];
    row
      .querySelectorAll(
        ".app-plugin-manager__name, .app-plugin-manager__version, .app-plugin-manager__description, .app-plugin-manager__categories",
      )
      .forEach(function (element) {
        parts.push(element.textContent);
      });
    return parts.join(" ").toLowerCase();
  }

  function applyFilter() {
    var filterParts = e.value
      .toLowerCase()
      .trim()
      .split(/ +/)
      .filter(function (word) {
        return word.length > 0;
      });
    document.querySelectorAll("tr.plugin").forEach(function (row) {
      var content = getPluginSearchText(row);
      var makeVisible = filterParts.every(function (part) {
        return content.indexOf(part) >= 0;
      });
      if (makeVisible) {
        row.classList.remove("jenkins-hidden");
      } else {
        row.classList.add("jenkins-hidden");
      }
    });

    const noResults = document.querySelector("#plugins-no-results");
    if (noResults) {
      const table = document.querySelector("#plugins");
      if (table.querySelector("tbody tr:not(.jenkins-hidden)")) {
        table.classList.remove("jenkins-hidden");
        noResults.classList.add("jenkins-hidden");
      } else {
        table.classList.add("jenkins-hidden");
        noResults.classList.remove("jenkins-hidden");
      }
    }

    layoutUpdateCallback.call();
  }
  e.addEventListener("input", () => applyFilter());

  applyFilter();
});

Behaviour.specify(
  ".app-plugin-manager__blocked-action",
  "_table",
  0,
  function (element) {
    const row = document.querySelector(
      "tr.plugin[data-plugin-id='" + element.dataset.pluginId + "']",
    );
    const names = Array.from(row.jenkinsPluginMetadata.dependents || [])
      .filter((span) => !span.dataset.implied)
      .map((span) => span.textContent);
    if (names.length === 0) {
      return;
    }

    element.setAttribute(
      "tooltip",
      formatPluginList(i18n("required-by"), names),
    );
  },
);

function formatPluginList(title, names) {
  const maxNames = 10;
  const sortedNames = names.slice().sort((a, b) => a.localeCompare(b));
  const lines = [title].concat(sortedNames.slice(0, maxNames));
  if (names.length > maxNames) {
    lines.push("...");
  }
  return lines.join("\n");
}

/**
 * Code for handling the enable/disable behavior based on plugin
 * dependencies and dependents.
 */
(function () {
  function selectAll(selector, element) {
    if (element) {
      return element.querySelectorAll(selector);
    } else {
      return document.querySelectorAll(selector);
    }
  }
  function select(selector, element) {
    var elementsBySelector = selectAll(selector, element);
    if (elementsBySelector.length > 0) {
      return elementsBySelector[0];
    } else {
      return undefined;
    }
  }

  /**
   * Wait for document onload.
   */
  window.addEventListener("load", function () {
    var pluginsTable = select("#plugins");
    var pluginTRs = selectAll(".plugin", pluginsTable);

    if (!pluginTRs) {
      return;
    }

    // Create a map of the plugin rows, making it easy to index them.
    var plugins = {};
    for (var i = 0; i < pluginTRs.length; i++) {
      var pluginTR = pluginTRs[i];
      var pluginId = pluginTR.getAttribute("data-plugin-id");

      plugins[pluginId] = pluginTR;
    }

    function getPluginTR(pluginId) {
      return plugins[pluginId];
    }
    function getPluginName(pluginId) {
      var pluginTR = getPluginTR(pluginId);
      if (pluginTR) {
        return pluginTR.getAttribute("data-plugin-name");
      } else {
        return pluginId;
      }
    }

    function processSpanSet(spans) {
      var ids = [];
      for (var i = 0; i < spans.length; i++) {
        var span = spans[i];
        var pluginId = span.getAttribute("data-plugin-id");
        var pluginName = getPluginName(pluginId);

        span.textContent = pluginName;
        ids.push(pluginId);
      }
      return ids;
    }

    function markAllDependentsDisabled(pluginTR) {
      var jenkinsPluginMetadata = pluginTR.jenkinsPluginMetadata;
      var dependentIds = jenkinsPluginMetadata.dependentIds;

      if (dependentIds) {
        // If the only dependent is jenkins-core (it's a bundle plugin), then lets
        // treat it like all its dependents are disabled. We're really only interested in
        // dependent plugins in this case.
        // Note: This does not cover "implied" dependencies ala detached plugins. See https://goo.gl/lQHrUh
        if (dependentIds.length === 1 && dependentIds[0] === "jenkins-core") {
          pluginTR.classList.add("all-dependents-disabled");
          return;
        }

        for (var i = 0; i < dependentIds.length; i++) {
          var dependentId = dependentIds[i];

          if (dependentId === "jenkins-core") {
            // Jenkins core is always enabled. So, make sure it's not possible to disable/uninstall
            // any plugins that it "depends" on. (we sill have bundled plugins)
            pluginTR.classList.remove("all-dependents-disabled");
            return;
          }

          // The dependent is a plugin....
          var dependentPluginTr = getPluginTR(dependentId);
          if (
            dependentPluginTr &&
            dependentPluginTr.jenkinsPluginMetadata.enableInput.checked
          ) {
            // One of the plugins that depend on this plugin, is marked as enabled.
            pluginTR.classList.remove("all-dependents-disabled");
            return;
          }
        }
      }

      pluginTR.classList.add("all-dependents-disabled");
    }

    function markHasDisabledDependencies(pluginTR) {
      var jenkinsPluginMetadata = pluginTR.jenkinsPluginMetadata;
      var dependencyIds = jenkinsPluginMetadata.dependencyIds;

      if (dependencyIds) {
        for (var i = 0; i < dependencyIds.length; i++) {
          var dependencyPluginTr = getPluginTR(dependencyIds[i]);
          if (
            dependencyPluginTr &&
            !dependencyPluginTr.jenkinsPluginMetadata.enableInput.checked
          ) {
            // One of the plugins that this plugin depend on, is marked as disabled.
            pluginTR.classList.add("has-disabled-dependency");
            return;
          }
        }
      }

      pluginTR.classList.remove("has-disabled-dependency");
    }

    function setEnableWidgetStates() {
      for (var i = 0; i < pluginTRs.length; i++) {
        var pluginMetadata = pluginTRs[i].jenkinsPluginMetadata;
        if (pluginTRs[i].classList.contains("has-dependents-but-disabled")) {
          if (pluginMetadata.enableInput.checked) {
            pluginTRs[i].classList.remove("has-dependents-but-disabled");
          }
        }
        markAllDependentsDisabled(pluginTRs[i]);
        markHasDisabledDependencies(pluginTRs[i]);
        updateEnableToggle(pluginTRs[i]);
      }
    }

    function isBlockedByDependents(pluginTR) {
      return (
        pluginTR.jenkinsPluginMetadata.enableInput.checked &&
        pluginTR.classList.contains("has-dependents") &&
        !pluginTR.classList.contains("all-dependents-disabled")
      );
    }

    function isBlockedByDependencies(pluginTR) {
      return (
        !pluginTR.jenkinsPluginMetadata.enableInput.checked &&
        pluginTR.classList.contains("has-disabled-dependency")
      );
    }

    function getEnableTooltip(pluginTR) {
      const metadata = pluginTR.jenkinsPluginMetadata;

      if (isBlockedByDependencies(pluginTR)) {
        return formatPluginList(
          i18n("requires-disabled"),
          Array.from(metadata.dependencies)
            .filter((span) => !isPluginEnabled(span.dataset.pluginId))
            .map((span) => span.textContent),
        );
      }

      const enabledDependents = Array.from(metadata.dependents || [])
        .filter(
          (span) =>
            span.dataset.pluginId === "jenkins-core" ||
            isPluginEnabled(span.dataset.pluginId),
        )
        .map((span) => span.textContent);

      if (isBlockedByDependents(pluginTR)) {
        return formatPluginList(i18n("required-by"), enabledDependents);
      }

      if (pluginTR.classList.contains("possibly-has-implied-dependents")) {
        const manyDependents = select("p", metadata.dependentsDiv);
        return formatPluginList(
          [i18n("detached-disable"), i18n("detached-possible-dependents")]
            .concat(manyDependents ? manyDependents.textContent.trim() : [])
            .join("\n"),
          enabledDependents,
        );
      }

      return null;
    }

    function isPluginEnabled(pluginId) {
      const pluginTR = getPluginTR(pluginId);
      return (
        pluginTR !== undefined &&
        pluginTR.jenkinsPluginMetadata.enableInput.checked
      );
    }

    function updateEnableToggle(pluginTR) {
      const metadata = pluginTR.jenkinsPluginMetadata;
      if (!metadata.enableInput) {
        return;
      }

      metadata.enableInput.disabled =
        metadata.enableInput.dataset.readOnly === "true" ||
        isBlockedByDependents(pluginTR) ||
        isBlockedByDependencies(pluginTR);

      const toggle = metadata.enableInput.parentNode;
      const tooltip = getEnableTooltip(pluginTR);
      if (tooltip === toggle.getAttribute("tooltip")) {
        return;
      }

      if (tooltip === null) {
        if (toggle._tippy) {
          toggle._tippy.destroy();
        }
        toggle.removeAttribute("tooltip");
        toggle.removeAttribute("title");
        return;
      }

      toggle.setAttribute("tooltip", tooltip);
      Behaviour.applySubtree(toggle, true);
    }

    function initPluginRowHandling(pluginTR) {
      var enableInput = select(".enable input", pluginTR);
      var dependenciesDiv = select(".dependency-list", pluginTR);
      var dependentsDiv = select(".dependent-list", pluginTR);

      pluginTR.jenkinsPluginMetadata = {
        enableInput: enableInput,
        dependenciesDiv: dependenciesDiv,
        dependentsDiv: dependentsDiv,
      };

      if (dependenciesDiv) {
        pluginTR.jenkinsPluginMetadata.dependencies = selectAll(
          "span",
          dependenciesDiv,
        );
        pluginTR.jenkinsPluginMetadata.dependencyIds = processSpanSet(
          pluginTR.jenkinsPluginMetadata.dependencies,
        );
      }
      if (dependentsDiv) {
        pluginTR.jenkinsPluginMetadata.dependents = selectAll(
          "span",
          dependentsDiv,
        );
        pluginTR.jenkinsPluginMetadata.dependentIds = processSpanSet(
          pluginTR.jenkinsPluginMetadata.dependents,
        );
      }

      // Setup event handlers...
      if (enableInput) {
        // Toggling of the enable/disable checkbox requires a check and possible
        // change of visibility on the same checkbox on other plugins.
        enableInput.addEventListener("click", function () {
          setEnableWidgetStates();
        });
      }
    }

    for (let j = 0; j < pluginTRs.length; j++) {
      initPluginRowHandling(pluginTRs[j]);
    }

    setEnableWidgetStates();
  });
})();

window.addEventListener("load", function () {
  const compatibleCheckbox = document.querySelector(
    "[data-select='compatible']",
  );
  if (compatibleCheckbox) {
    compatibleCheckbox.addEventListener("click", () => {
      const inputs = document.getElementsByTagName("input");
      for (let i = 0; i < inputs.length; i++) {
        const candidate = inputs[i];
        if (candidate.type === "checkbox" && !candidate.disabled) {
          candidate.checked = candidate.dataset.compatWarning === "false";
        }
      }
      const ev = new CustomEvent("updateIcon", {
        bubbles: true,
      });
      compatibleCheckbox.dispatchEvent(ev);
    });
  }

  const updateButton = document.querySelector("#button-update");
  if (updateButton) {
    // Enable/disable the 'Update' button depending on if any updates are checked
    const anyCheckboxesSelected = () => {
      return (
        document.querySelectorAll(
          "input[type='checkbox']:checked:not(:disabled)",
        ).length > 0
      );
    };
    const checkboxes = document.querySelectorAll(
      "input[type='checkbox'], [data-select], .jenkins-table__checkbox",
    );
    checkboxes.forEach((checkbox) => {
      checkbox.addEventListener("click", () => {
        setTimeout(() => {
          updateButton.disabled = !anyCheckboxesSelected();
        });
      });
    });
  }

  // Show update center error if element exists
  const updateCenterError = document.querySelector("#update-center-error");
  if (updateCenterError) {
    notificationBar.show(
      updateCenterError.content.textContent,
      notificationBar.ERROR,
    );
  }
});

function i18n(messageId) {
  return document.querySelector("#i18n").getAttribute("data-" + messageId);
}
