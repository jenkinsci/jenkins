import { beforeEach, describe, expect, it, vi } from "vitest";
import pluginManager from "@/api/pluginManager";
import { applyFilter, init } from "@/plugin-manager-ui";

vi.mock("@/api/pluginManager", () => ({
  default: {
    availablePluginsSearch: vi.fn(),
  },
}));

vi.mock("@/templates/plugin-manager/available.hbs", () => ({
  default: ({ plugins, admin }) =>
    plugins
      .map(
        (plugin) => `
          <tr data-plugin-id="${plugin.name}">
            ${
              admin
                ? `<td><input type="checkbox" name="plugin.${plugin.name}.default" id="plugin.${plugin.name}.default"></td>`
                : ""
            }
            <td>${plugin.displayName}</td>
          </tr>
        `,
      )
      .join(""),
}));

function renderAvailablePluginsPage({ admin }) {
  const buttons = admin
    ? `
      <button id="button-install" type="submit">Install</button>
      <button id="button-install-after-restart" type="button">Install after restart</button>
    `
    : "";

  document.body.innerHTML = `
    <div>
      <input id="filter-box" value="" />
    </div>
    ${buttons}
    <table id="plugins" data-hasadmin="${admin}" data-health="false">
      <tbody></tbody>
    </table>
    <div id="plugins-no-results" class="jenkins-hidden"></div>
  `;
}

describe("plugin-manager-ui", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.useFakeTimers();
    globalThis.layoutUpdateCallback = { call: vi.fn() };
    pluginManager.availablePluginsSearch.mockImplementation(
      (query, limit, callback) => {
        callback([
          { name: "git", displayName: "Git" },
          { name: "junit", displayName: "JUnit" },
        ]);
      },
    );
  });

  it("does not throw when install buttons are absent for non-admins", () => {
    renderAvailablePluginsPage({ admin: false });

    expect(() => init()).not.toThrow();
    expect(() => applyFilter("git")).not.toThrow();
    expect(document.querySelectorAll("#plugins tbody tr")).toHaveLength(2);
  });

  it("updates install buttons when checkboxes are toggled", () => {
    renderAvailablePluginsPage({ admin: true });
    init();

    const installButton = document.getElementById("button-install");
    const installAfterRestartButton = document.getElementById(
      "button-install-after-restart",
    );
    expect(installButton.disabled).toBe(true);
    expect(installAfterRestartButton.disabled).toBe(true);

    const gitCheckbox = document.querySelector(
      "input[name='plugin.git.default']",
    );
    gitCheckbox.click();
    expect(installButton.disabled).toBe(false);
    expect(installAfterRestartButton.disabled).toBe(false);

    gitCheckbox.click();
    expect(installButton.disabled).toBe(true);
    expect(installAfterRestartButton.disabled).toBe(true);
  });

  it("does not attach per-checkbox listeners across filter runs", () => {
    renderAvailablePluginsPage({ admin: true });
    init();

    const gitCheckbox = document.querySelector(
      "input[name='plugin.git.default']",
    );
    gitCheckbox.click();

    const addEventListenerSpy = vi.spyOn(
      HTMLInputElement.prototype,
      "addEventListener",
    );

    applyFilter("git");
    applyFilter("junit");

    expect(addEventListenerSpy).not.toHaveBeenCalled();

    gitCheckbox.click();
    expect(document.getElementById("button-install").disabled).toBe(true);
    expect(
      document.getElementById("button-install-after-restart").disabled,
    ).toBe(true);

    addEventListenerSpy.mockRestore();
  });
});
