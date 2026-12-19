import { afterEach, expect, it, vi } from "vitest";

vi.mock("@/util/behavior-shim", () => ({
  default: { specify: vi.fn(), applySubtree: vi.fn() },
}));

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it("starts a new search from the first page after paging to older builds", async () => {
  vi.useFakeTimers();
  document.body.innerHTML = `
    <div id="buildHistoryPage" page-ajax="/buildHistory/ajax"
         data-page-has-up="false" data-page-entry-oldest="3">
      <div class="jenkins-search"><input></div>
      <div id="jenkins-builds">
        <div class="app-builds-container">
          <div id="jenkins-build-history"></div>
          <div id="loading-builds"></div>
          <div id="no-builds"></div>
        </div>
      </div>
      <div id="controls"><button id="up"></button><button id="down"></button></div>
    </div>`;

  const fetch = vi.fn(async (url) => {
    const older = new URL(url, "http://localhost").searchParams.has(
      "older-than",
    );
    return {
      ok: true,
      text: async () =>
        `<div data-page-has-up="${older}" data-page-has-down="${!older}"
              data-page-entry-newest="${older ? 2 : 32}"
              data-page-entry-oldest="${older ? 1 : 3}"></div>`,
    };
  });
  vi.stubGlobal("fetch", fetch);
  vi.stubGlobal("toQueryString", (params) => "?" + new URLSearchParams(params));

  await import("@/pages/project/builds-card");
  document.dispatchEvent(new Event("DOMContentLoaded"));
  await vi.advanceTimersByTimeAsync(0);

  document.querySelector("#down").click();
  await vi.advanceTimersByTimeAsync(0);
  expect(fetch).toHaveBeenLastCalledWith(
    expect.stringContaining("older-than=3"),
  );

  fetch.mockClear();
  await vi.advanceTimersByTimeAsync(5000);
  expect(fetch).toHaveBeenLastCalledWith(
    expect.stringContaining("older-than=3"),
  );

  const input = document.querySelector(".jenkins-search input");
  input.value = "release";
  input.dispatchEvent(new Event("input"));
  await vi.advanceTimersByTimeAsync(150);

  const { searchParams } = new URL(fetch.mock.lastCall[0], "http://localhost");
  expect(Object.fromEntries(searchParams)).toEqual({ search: "release" });
});
