import {
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";
import commandPalette from "@/components/command-palette";
import { JenkinsSearchSource } from "@/components/command-palette/datasources";
import { LinkResult } from "@/components/command-palette/models";

beforeAll(() => {
  Element.prototype.scrollIntoView = () => {};
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function () {
      this.open = true;
    };
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function () {
      this.open = false;
    };
  }
});

function setupCommandPaletteDom() {
  document.head.dataset.rooturl = "";
  document.body.dataset.searchHelpUrl = "/search-help";
  document.body.innerHTML = `
    <button id="root-action-SearchAction" type="button">Search</button>
    <div id="command-palette-i18n" class="i18n"
         data-no-results-for="No results for"
         data-help="Help"
         data-get-help="Get help using Jenkins search">
    </div>
    <dialog id="command-palette" class="jenkins-command-palette__dialog" data-scopes="[]">
      <div class="jenkins-command-palette__wrapper">
        <div class="jenkins-command-palette">
          <div class="jenkins-search-container">
            <div class="jenkins-search jenkins-command-palette__search">
              <input id="command-bar"
                     class="jenkins-input jenkins-search__input"
                     placeholder="Search"
                     aria-label="Search"
                     type="search" />
            </div>
          </div>
          <div id="search-results-container" class="jenkins-command-palette__results-container">
            <div id="search-results" class="jenkins-command-palette__results"></div>
          </div>
        </div>
      </div>
    </dialog>
  `;
}

describe("command palette accessible name", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    setupCommandPaletteDom();
    vi.spyOn(JenkinsSearchSource, "execute").mockImplementation(
      async (query) => {
        if (query === "system") {
          return [
            LinkResult({
              icon: "",
              type: "link",
              label: "System",
              description: "",
              url: "/manage/configure",
              group: "Manage Jenkins",
            }),
            LinkResult({
              icon: "",
              type: "link",
              label: "System Information",
              description: "",
              url: "/manage/systemInfo",
              group: "Manage Jenkins",
            }),
          ];
        }
        return [];
      },
    );
    commandPalette.init();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    document.body.innerHTML = "";
  });

  it("keeps aria-label as Search while placeholder changes during search and navigation", async () => {
    const trigger = document.getElementById("root-action-SearchAction");
    const input = document.getElementById("command-bar");

    // Open command palette
    trigger.click();
    expect(input.getAttribute("aria-label")).toBe("Search");
    expect(input.placeholder).toBe("Search");

    // Enter 'system'
    input.value = "system";
    input.dispatchEvent(new Event("input", { bubbles: true }));
    await vi.runAllTimersAsync();

    // First result is highlighted and placeholder updates to it
    expect(input.placeholder).toBe("System");
    expect(input.getAttribute("aria-label")).toBe("Search");

    // Press ArrowDown to highlight second result
    window.dispatchEvent(new KeyboardEvent("keydown", { key: "ArrowDown" }));
    expect(input.placeholder).toBe("System Information");
    expect(input.getAttribute("aria-label")).toBe("Search");

    // Press ArrowUp to return to first result
    window.dispatchEvent(new KeyboardEvent("keydown", { key: "ArrowUp" }));
    expect(input.placeholder).toBe("System");
    expect(input.getAttribute("aria-label")).toBe("Search");

    // Enter query with no matching results
    input.value = "nonexistent";
    input.dispatchEvent(new Event("input", { bubbles: true }));
    await vi.runAllTimersAsync();
    expect(input.placeholder).toBe("Search");
    expect(input.getAttribute("aria-label")).toBe("Search");

    // Clear query
    input.value = "";
    input.dispatchEvent(new Event("input", { bubbles: true }));
    await vi.runAllTimersAsync();
    expect(input.placeholder).toBe("Get help using Jenkins search");
    expect(input.getAttribute("aria-label")).toBe("Search");
  });
});
