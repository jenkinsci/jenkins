import confirmSource from "../../../core/src/main/resources/lib/form/confirm.js?raw";
import { beforeEach, describe, expect, it } from "vitest";

/**
 * confirm.js is a classic script, so evaluate it in the global scope once the form is on the page.
 * jsdom marks every event that a test dispatches as untrusted, like an event that a script dispatches in a browser.
 */
function loadForm() {
  document.body.innerHTML = `
    <form name="config">
      <input name="text" type="text">
      <input name="checkbox" type="checkbox">
      <select name="select"><option value="a">a</option><option value="b">b</option></select>
      <button type="button" class="repeatable-delete">Delete</button>
      <button type="button" class="ignore-dirty">Verify</button>
      <button type="submit" name="Submit">Save</button>
    </form>`;
  // indirect eval, so that the script runs in the global scope
  (0, eval)(confirmSource);
}

function hasUnsavedChanges() {
  return window.onbeforeunload() !== undefined;
}

describe("confirm", () => {
  beforeEach(loadForm);

  it("does not count a select that a script changes", () => {
    const select = document.forms.config.elements.select;
    select.value = "b";
    select.dispatchEvent(new Event("change"));

    expect(hasUnsavedChanges()).toBe(false);
  });

  it("counts typing in a text field", () => {
    document.forms.config.elements.text.dispatchEvent(new Event("input"));

    expect(hasUnsavedChanges()).toBe(true);
  });

  it("counts a click on a checkbox, which clicking its label also sends", () => {
    document.forms.config.elements.checkbox.click();

    expect(hasUnsavedChanges()).toBe(true);
  });

  it("counts a click on a button that edits the form", () => {
    document.querySelector(".repeatable-delete").click();

    expect(hasUnsavedChanges()).toBe(true);
  });

  it("does not count a click on a button that ignores changes", () => {
    document.querySelector(".ignore-dirty").click();

    expect(hasUnsavedChanges()).toBe(false);
  });
});
