import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import selectSource from "../../../core/src/main/resources/lib/form/select/select.js?raw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

let selectBehavior;

function loadSelectScripts() {
  globalThis.Behaviour = {
    register: () => {},
    specify: (selector, id, priority, behavior) => {
      if (selector === "SELECT.select") {
        selectBehavior = behavior;
      }
    },
    applySubtree: () => {},
  };
  (0, eval)(hudsonBehaviorSource);
  (0, eval)(selectSource);
}

function settle() {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

function createForm() {
  const form = document.createElement("form");
  document.body.appendChild(form);
  return form;
}

function createSelect(
  form,
  {
    name = "_.testSelect",
    initialValue = null,
    fillUrl = "/fillTestSelectItems",
    fillDependsOn = null,
    readOnly = false,
  } = {},
) {
  const item = document.createElement("div");
  item.className = "jenkins-form-item tr";

  const settingMain = document.createElement("div");
  settingMain.className = "setting-main";

  const wrapper = document.createElement("div");
  wrapper.className = "jenkins-select";
  wrapper.dataset.readonly = String(readOnly);

  const select = document.createElement("select");
  select.className = "jenkins-select__input select";
  select.name = name;
  select.setAttribute("fillUrl", fillUrl);
  if (fillDependsOn !== null) {
    select.setAttribute("fillDependsOn", fillDependsOn);
  }
  if (initialValue !== null) {
    select.setAttribute("value", initialValue);
    const option = document.createElement("option");
    option.value = initialValue;
    option.textContent = initialValue;
    select.appendChild(option);
  }

  wrapper.appendChild(select);
  settingMain.appendChild(wrapper);

  const errorArea = document.createElement("div");
  errorArea.className = "validation-error-area";

  item.appendChild(settingMain);
  item.appendChild(errorArea);
  form.appendChild(item);

  return { select, wrapper };
}

function selectOption(select, value) {
  select.value = value;
  select.dispatchEvent(new Event("change", { bubbles: true }));
}

describe("select.js", () => {
  let requests;

  beforeEach(() => {
    document.body.innerHTML = "";
    loadSelectScripts();
    requests = [];
    globalThis.fetch = vi.fn((url, options) => {
      return new Promise((resolve) => {
        requests.push({ url, options, resolve });
      });
    });
  });

  afterEach(() => {
    document.body.innerHTML = "";
  });

  function respondJson(request, values) {
    request.resolve({
      ok: true,
      status: 200,
      json: () => Promise.resolve({ values }),
    });
    return settle();
  }

  it("keeps empty selection when changing from a saved non-empty value on self-dependent select", async () => {
    const form = createForm();
    const { select } = createSelect(form, {
      initialValue: "test3",
      fillDependsOn: "testSelect",
    });

    selectBehavior(select);
    expect(requests).toHaveLength(1);
    expect(requests[0].options.body).toBe("testSelect=test3");

    await respondJson(requests[0], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 2", value: "test2", selected: false },
      { name: "Test 3", value: "test3", selected: true },
    ]);
    expect(select.value).toBe("test3");

    selectOption(select, "");
    expect(requests).toHaveLength(2);
    expect(requests[1].options.body).toBe("testSelect=");

    await respondJson(requests[1], [
      { name: "- none -", value: "", selected: true },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 2", value: "test2", selected: false },
      { name: "Test 3", value: "test3", selected: false },
    ]);

    expect(select.value).toBe("");
    expect(requests).toHaveLength(2);
  });

  it("keeps empty selection after switching between non-empty values without reloading", async () => {
    const form = createForm();
    const { select } = createSelect(form, {
      initialValue: "test2",
      fillDependsOn: "testSelect",
    });

    selectBehavior(select);
    await respondJson(requests[0], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 2", value: "test2", selected: true },
      { name: "Test 3", value: "test3", selected: false },
    ]);
    expect(select.value).toBe("test2");

    selectOption(select, "test3");
    expect(requests).toHaveLength(2);
    await respondJson(requests[1], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 2", value: "test2", selected: false },
      { name: "Test 3", value: "test3", selected: true },
    ]);
    expect(select.value).toBe("test3");

    selectOption(select, "");
    expect(requests).toHaveLength(3);
    await respondJson(requests[2], [
      { name: "- none -", value: "", selected: true },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 2", value: "test2", selected: false },
      { name: "Test 3", value: "test3", selected: false },
    ]);

    expect(select.value).toBe("");
    expect(requests).toHaveLength(3);
  });

  it("preserves empty selection when server does not mark an option selected", async () => {
    const form = createForm();
    const { select } = createSelect(form, {
      initialValue: "test3",
      fillDependsOn: "testSelect",
    });

    selectBehavior(select);
    await respondJson(requests[0], [
      { name: "Test 1", value: "test1", selected: false },
      { name: "- none -", value: "", selected: false },
      { name: "Test 3", value: "test3", selected: false },
    ]);
    expect(select.value).toBe("test3");

    selectOption(select, "");
    expect(requests).toHaveLength(2);
    await respondJson(requests[1], [
      { name: "Test 1", value: "test1", selected: false },
      { name: "- none -", value: "", selected: false },
      { name: "Test 3", value: "test3", selected: false },
    ]);

    expect(select.value).toBe("");
    expect(requests).toHaveLength(2);
  });

  it("does not revert empty selection when a parent dependency refills the select", async () => {
    const form = createForm();
    const { select: parent } = createSelect(form, {
      name: "_.parent",
      initialValue: "a",
      fillUrl: "/fillParentItems",
    });
    const { select: child } = createSelect(form, {
      name: "_.child",
      initialValue: "test3",
      fillUrl: "/fillChildItems",
      fillDependsOn: "parent",
    });

    selectBehavior(parent);
    selectBehavior(child);
    expect(requests).toHaveLength(2);

    await respondJson(requests[0], [
      { name: "A", value: "a", selected: true },
      { name: "B", value: "b", selected: false },
    ]);
    await respondJson(requests[1], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 3", value: "test3", selected: true },
    ]);
    expect(child.value).toBe("test3");

    selectOption(child, "");
    expect(child.value).toBe("");

    selectOption(parent, "b");
    expect(requests).toHaveLength(3);
    expect(requests[2].url).toBe("/fillChildItems");
    expect(requests[2].options.body).toBe("parent=b");

    await respondJson(requests[2], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: false },
      { name: "Test 3", value: "test3", selected: false },
    ]);

    expect(child.value).toBe("");
  });

  it("restores initial value once multi-level dependencies become populated", async () => {
    const form = createForm();
    const { select: country } = createSelect(form, {
      name: "_.country",
      initialValue: null,
      fillUrl: "/fillCountryItems",
    });
    const { select: state } = createSelect(form, {
      name: "_.state",
      initialValue: "CA",
      fillUrl: "/fillStateItems",
      fillDependsOn: "country",
    });

    const stateChanges = [];
    state.addEventListener("change", () => stateChanges.push(state.value));

    selectBehavior(country);
    selectBehavior(state);
    expect(requests).toHaveLength(2);

    // State initially gets no options while country is empty
    await respondJson(requests[1], []);
    expect(state.value).toBe("");

    // Country populates USA (first item) and user or server sets USA
    await respondJson(requests[0], [
      { name: "USA", value: "USA", selected: true },
    ]);
    selectOption(country, "USA");
    expect(requests).toHaveLength(3);

    await respondJson(requests[2], [
      { name: "- none -", value: "", selected: false },
      { name: "AL", value: "AL", selected: false },
      { name: "CA", value: "CA", selected: false },
    ]);

    expect(state.value).toBe("CA");
    expect(state.hasAttribute("value")).toBe(false);
    expect(stateChanges).toEqual(["CA"]);

    // User clears the restored value and dependency updates again: empty selection must stick
    selectOption(state, "");
    expect(state.value).toBe("");
    selectOption(country, "USA");
    expect(requests).toHaveLength(4);
    await respondJson(requests[3], [
      { name: "- none -", value: "", selected: false },
      { name: "AL", value: "AL", selected: false },
      { name: "CA", value: "CA", selected: false },
    ]);
    expect(state.value).toBe("");
  });

  it("does not clear selectedIndex to -1 when saved value is absent from server options", async () => {
    const form = createForm();
    const { select } = createSelect(form, {
      initialValue: "deleted",
      fillDependsOn: "testSelect",
    });

    selectBehavior(select);
    expect(requests).toHaveLength(1);

    await respondJson(requests[0], [
      { name: "- none -", value: "", selected: true },
      { name: "Test 1", value: "test1", selected: false },
    ]);

    // Missing saved value changed selection from "deleted" to "", triggering one refill
    expect(requests).toHaveLength(2);
    expect(select.selectedIndex).toBe(0);
    expect(select.value).toBe("");

    await respondJson(requests[1], [
      { name: "- none -", value: "", selected: true },
      { name: "Test 1", value: "test1", selected: false },
    ]);

    expect(select.selectedIndex).toBe(0);
    expect(select.value).toBe("");
    expect(requests).toHaveLength(2);

    selectOption(select, "test1");
    await respondJson(requests[2], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 1", value: "test1", selected: true },
    ]);
    expect(select.value).toBe("test1");

    selectOption(select, "");
    await respondJson(requests[3], [
      { name: "- none -", value: "", selected: true },
      { name: "Test 1", value: "test1", selected: false },
    ]);
    expect(select.selectedIndex).toBe(0);
    expect(select.value).toBe("");
  });

  it("keeps empty initial value when empty option is not first and removes stale attribute", async () => {
    const form = createForm();
    const { select } = createSelect(form, {
      initialValue: "",
    });
    const changes = [];
    select.addEventListener("change", () => changes.push(select.value));

    selectBehavior(select);
    await respondJson(requests[0], [
      { name: "Test 1", value: "test1", selected: false },
      { name: "- none -", value: "", selected: false },
    ]);

    expect(select.value).toBe("");
    expect(select.selectedIndex).toBe(1);
    expect(select.hasAttribute("value")).toBe(false);
    expect(changes).toHaveLength(0);
  });

  it("renders selected option text in readonly mode", async () => {
    const form = createForm();
    const { select, wrapper } = createSelect(form, {
      initialValue: "test2",
      readOnly: true,
    });

    selectBehavior(select);
    await respondJson(requests[0], [
      { name: "- none -", value: "", selected: false },
      { name: "Test 2", value: "test2", selected: true },
    ]);

    const pre = wrapper.querySelector("pre.jenkins-readonly");
    expect(pre).not.toBeNull();
    expect(pre.innerText).toBe("Test 2");
  });
});
