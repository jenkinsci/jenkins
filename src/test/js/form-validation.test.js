import behaviorSource from "../../../war/src/main/webapp/scripts/behavior.js?raw";
import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

function loadBehaviorScripts() {
  window.onload = null;
  (0, eval)(behaviorSource);
  (0, eval)(hudsonBehaviorSource);
  FormChecker.maxParallel = 1;
}

function settle() {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

function createForm() {
  const form = document.createElement("form");
  document.body.appendChild(form);
  return form;
}

function createField(
  form,
  {
    name = "_.port",
    value = "",
    className = "jenkins-input",
    type = "number",
    checkUrl = null,
    checkDependsOn = "",
    min = null,
    max = null,
    disabled = false,
    onchange = null,
  } = {},
) {
  const item = document.createElement("div");
  item.className = "jenkins-form-item tr";

  const settingMain = document.createElement("div");
  settingMain.className = "setting-main";

  const input = document.createElement("input");
  input.type = type;
  input.name = name;
  input.value = value;
  input.className = className;
  input.disabled = disabled;
  if (checkUrl !== null) {
    input.setAttribute("checkUrl", checkUrl);
    input.setAttribute("checkDependsOn", checkDependsOn);
  }
  if (min !== null) {
    input.setAttribute("min", String(min));
  }
  if (max !== null) {
    input.setAttribute("max", String(max));
  }
  if (onchange !== null) {
    input.onchange = onchange;
  }

  settingMain.appendChild(input);

  const validationArea = document.createElement("div");
  validationArea.className = "validation-error-area";

  item.appendChild(settingMain);
  item.appendChild(validationArea);
  form.appendChild(item);

  return { input, validationArea };
}

describe("hudson-behavior form validation", () => {
  let requests;

  beforeEach(() => {
    document.body.innerHTML = "";
    loadBehaviorScripts();
    requests = [];
    globalThis.fetch = vi.fn(
      (url, options) =>
        new Promise((resolve) => {
          requests.push({ url, options, resolve });
        }),
    );
  });

  afterEach(() => {
    document.body.innerHTML = "";
    window.onload = null;
  });

  async function respondWith(request, body, status = 200) {
    request.resolve({
      ok: status >= 200 && status < 300,
      status,
      text: () => Promise.resolve(body),
    });
    await settle();
  }

  it("triggers a single validation request on init for INPUT.validated.number", async () => {
    const form = createForm();
    const { validationArea } = createField(form, {
      name: "_.port",
      value: "8080",
      className: "jenkins-input validated number",
      checkUrl: "/descriptorByName/ProxyConfiguration/checkPort",
      min: 0,
      max: 65535,
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(1);
    expect(requests[0].url).toBe(
      "/descriptorByName/ProxyConfiguration/checkPort",
    );
    expect(requests[0].options.body).toBe("value=8080");

    await respondWith(
      requests[0],
      '<div class="warning">Port check warning</div>',
    );
    expect(validationArea.textContent).toBe("Port check warning");
    expect(requests).toHaveLength(1);
  });

  it("triggers a single validation request on init for INPUT.validated.positive-number-required", async () => {
    const form = createForm();
    createField(form, {
      name: "_.numExecutors",
      value: "1",
      className: "jenkins-input validated positive-number-required",
      checkUrl: "/descriptorByName/DumbSlave/checkNumExecutors",
      min: 1,
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(1);
    expect(requests[0].options.body).toBe("value=1");
  });

  it("triggers a single validation request on init for INPUT.validated.required", () => {
    const form = createForm();
    createField(form, {
      name: "_.name",
      type: "text",
      value: "agent-1",
      className: "jenkins-input validated required",
      checkUrl: "/checkName",
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(1);
    expect(requests[0].options.body).toBe("value=agent-1");
  });

  it("triggers a single validation request on init for INPUT.validated.required.number", () => {
    const form = createForm();
    createField(form, {
      name: "_.idleDelay",
      value: "5",
      className: "jenkins-input validated required number",
      checkUrl: "/checkIdleDelay",
      min: 0,
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(1);
    expect(requests[0].options.body).toBe("value=5");
  });

  it("triggers one validation request when a validated number input changes", async () => {
    const form = createForm();
    const { input, validationArea } = createField(form, {
      name: "_.port",
      value: "8080",
      className: "jenkins-input validated number",
      checkUrl: "/checkPort",
      min: 0,
      max: 65535,
    });

    Behaviour.applySubtree(form);
    expect(requests).toHaveLength(1);

    await respondWith(requests[0], "<div/>");

    input.value = "9090";
    input.dispatchEvent(new Event("change", { bubbles: true }));

    expect(requests).toHaveLength(2);
    expect(requests[1].options.body).toBe("value=9090");

    await respondWith(requests[1], '<div class="ok">OK</div>');
    expect(validationArea.textContent).toBe("OK");
  });

  it("runs local min/max and regexp validation on init without validated class", () => {
    const form = createForm();
    const belowMin = createField(form, {
      name: "belowMin",
      value: "3",
      className: "jenkins-input number",
      min: 5,
    });
    const nonInt = createField(form, {
      name: "nonInt",
      type: "text",
      value: "abc",
      className: "jenkins-input number",
    });
    const emptyRequired = createField(form, {
      name: "emptyRequired",
      type: "text",
      value: "",
      className: "jenkins-input required",
    });
    const emptyRequiredNumber = createField(form, {
      name: "emptyRequiredNumber",
      value: "",
      className: "jenkins-input required number",
      min: 5,
    });
    const validInRange = createField(form, {
      name: "validInRange",
      value: "7",
      className: "jenkins-input number",
      min: 5,
      max: 10,
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(0);
    expect(belowMin.validationArea.textContent).toBe(
      "This value should be larger than 5",
    );
    expect(nonInt.validationArea.textContent).toBe("Not an integer");
    expect(emptyRequired.validationArea.textContent).toBe("Field is required");
    expect(emptyRequiredNumber.validationArea.textContent).toBe(
      "Field is required",
    );
    expect(validInRange.validationArea.textContent).toBe("");
    expect(
      validInRange.validationArea.classList.contains(
        "validation-error-area--visible",
      ),
    ).toBe(false);
  });

  it("updates local validation errors on change for non-validated inputs", () => {
    const form = createForm();
    const { input, validationArea } = createField(form, {
      name: "num",
      type: "text",
      value: "abc",
      className: "jenkins-input required number",
      min: 5,
    });

    Behaviour.applySubtree(form);
    expect(validationArea.textContent).toBe("Not an integer");

    input.value = "5";
    input.dispatchEvent(new Event("change", { bubbles: true }));
    expect(validationArea.textContent).toBe("");

    input.value = "3";
    input.dispatchEvent(new Event("change", { bubbles: true }));
    expect(validationArea.textContent).toBe(
      "This value should be larger than 5",
    );

    input.value = "";
    input.dispatchEvent(new Event("change", { bubbles: true }));
    expect(validationArea.textContent).toBe("Field is required");
  });

  it("does not invoke pre-existing onchange handler on init, but calls it on change", () => {
    const form = createForm();
    const customOnchange = vi.fn();
    const { input } = createField(form, {
      name: "num",
      value: "10",
      className: "jenkins-input number",
      onchange: customOnchange,
    });

    Behaviour.applySubtree(form);
    expect(customOnchange).not.toHaveBeenCalled();

    input.value = "12";
    input.dispatchEvent(new Event("change", { bubbles: true }));
    expect(customOnchange).toHaveBeenCalledTimes(1);
  });

  it("does not send requests on init or change when validated number input is disabled", () => {
    const form = createForm();
    const { input, validationArea } = createField(form, {
      name: "port",
      value: "0",
      className: "jenkins-input validated positive-number-required",
      checkUrl: "/checkPort",
      min: 1,
      disabled: true,
    });

    Behaviour.applySubtree(form);
    expect(requests).toHaveLength(0);
    expect(validationArea.textContent).toBe("Not a positive integer");

    input.value = "5";
    input.dispatchEvent(new Event("change", { bubbles: true }));
    expect(requests).toHaveLength(0);
    expect(validationArea.textContent).toBe("");
  });

  it("triggers a single validation request on init when checkDependsOn references another field", () => {
    const form = createForm();
    createField(form, {
      name: "_.host",
      type: "text",
      value: "proxy.example.com",
      className: "jenkins-input",
    });
    createField(form, {
      name: "_.port",
      value: "8080",
      className: "jenkins-input validated number",
      checkUrl: "/checkPort",
      checkDependsOn: "host",
      min: 0,
      max: 65535,
    });

    Behaviour.applySubtree(form);

    expect(requests).toHaveLength(1);
    expect(requests[0].options.body).toBe("value=8080&host=proxy.example.com");
  });
});
