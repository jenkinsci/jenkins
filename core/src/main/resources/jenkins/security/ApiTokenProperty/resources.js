/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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
// like classList.toggle(className, on), whose force argument HtmlUnit does not apply
function setClass(element, className, on) {
  if (on) {
    element.classList.add(className);
  } else {
    element.classList.remove(className);
  }
}

Behaviour.specify(
  ".api-token-property-token-revoke",
  "api-token-property-token-revoke",
  0,
  function (button) {
    button.onclick = function () {
      revokeToken(button);
    };
  },
);

// eslint-disable-next-line no-unused-vars
function changeTokenCallback(newValue) {
  document.getElementById("apiToken").value = newValue;
}

function revokeToken(anchorRevoke) {
  const tokenRow = anchorRevoke.closest(".token-card");
  const confirmMessage = anchorRevoke.getAttribute("data-confirm");
  const confirmTitle = anchorRevoke.getAttribute("data-confirm-title");
  const targetUrl = anchorRevoke.getAttribute("data-target-url");
  const tokenUuid = tokenRow.id;

  dialog
    .confirm(confirmTitle, {
      message: confirmMessage,
      type: "destructive",
      okText: anchorRevoke.dataset.buttonText,
    })
    .then(
      () => {
        fetch(targetUrl, {
          body: new URLSearchParams({ tokenUuid: tokenUuid }),
          method: "post",
          headers: crumb.wrap({
            "Content-Type": "application/x-www-form-urlencoded",
          }),
        }).then((rsp) => {
          if (rsp.ok) {
            if (tokenRow.classList.contains("legacy-token")) {
              // we are revoking the legacy token
              const messageIfLegacyRevoked = anchorRevoke.getAttribute(
                "data-message-if-legacy-revoked",
              );

              const legacyInput = document.getElementById("apiToken");
              legacyInput.value = messageIfLegacyRevoked;
            }
            tokenRow.remove();
            adjustTokenEmptyListMessage();
          }
        });
      },
      () => {},
    );
}

Behaviour.specify(
  ".api-token-property-add",
  "api-token-property-add",
  0,
  function (button) {
    button.onclick = function () {
      addToken(button);
    };
  },
);

function appendTokenToTable(data) {
  const rowTemplate = document.getElementById("api-token-row-template");
  const apiTokenRow = rowTemplate.firstElementChild.cloneNode(true);
  const tokenList = document.getElementById("api-token-list");
  const tokenShowButton = apiTokenRow.querySelector(
    ".api-token-property-token-show",
  );
  const tokenExpirationSpan = apiTokenRow.querySelector(
    ".api-token-new-expiration",
  );
  if (data.expirationDate === "never") {
    tokenExpirationSpan.innerText = tokenExpirationSpan.dataset.never;
    tokenExpirationSpan.classList.add("warning");
  } else {
    tokenExpirationSpan.innerText =
      tokenExpirationSpan.dataset.expiresOn.replace(
        "__DATA__",
        data.expirationDate,
      );
    if (data.aboutToExpire) {
      tokenExpirationSpan.classList.add("warning");
    }
  }

  apiTokenRow.id = data.tokenUuid;
  apiTokenRow.querySelector(".token-name").innerText = data.tokenName;
  const scopeBadge = apiTokenRow.querySelector(".token-scope-badge");
  scopeBadge.innerText = data.scope;
  scopeBadge.dataset.scope = data.scopeJson;
  scopeBadge.dataset.created = data.creationDate;
  setClass(scopeBadge, "token-scope-badge--full", data.fullControl);
  setClass(scopeBadge, "jenkins-!-warning-color", data.fullControl);
  tokenShowButton.dataset.tokenValue = data.tokenValue;
  tokenShowButton.dataset.title = data.tokenName;
  tokenShowButton.dataset.expirationDate = data.expirationDate;
  tokenShowButton.dataset.aboutToExpire = data.aboutToExpire;
  tokenShowButton.classList.remove("jenkins-hidden");
  tokenList.appendChild(apiTokenRow);
  adjustTokenEmptyListMessage();
  Behaviour.applySubtree(apiTokenRow);
}

function addFormChangesHandling(form) {
  const expirationSelect = form.querySelector(
    'select[name="expirationDuration"]',
  );
  const customDateInput = form.querySelector('input[name="tokenExpiration"]');
  const warningDiv = form.querySelector(".token-warning");

  expirationSelect.addEventListener("change", () => {
    if (expirationSelect.value === "custom") {
      customDateInput.classList.remove("jenkins-hidden");
      const submitButton = form.querySelector('button[data-id="ok"]');
      if (customDateInput.value !== "") {
        submitButton.disabled = false;
      } else {
        submitButton.disabled = true;
      }
    } else {
      const submitButton = form.querySelector('button[data-id="ok"]');
      submitButton.disabled = false;
      customDateInput.classList.add("jenkins-hidden");
    }
    if (expirationSelect.value === "never") {
      warningDiv.classList.remove("jenkins-hidden");
    } else {
      warningDiv.classList.add("jenkins-hidden");
    }
  });

  customDateInput.addEventListener("change", () => {
    const submitButton = form.querySelector('button[data-id="ok"]');
    if (customDateInput.value !== "") {
      submitButton.disabled = false;
    } else {
      submitButton.disabled = true;
    }
  });
}

// filters the permissions by name, description and group as the user types; hidden boxes keep their state
function addScopeSearch(form) {
  const search = form.querySelector(".token-scope-search__input");
  search.classList.add("jenkins-search__input");
  const noMatch = form.querySelector(".token-scope-no-match");
  const groups = Array.from(form.querySelectorAll(".token-scope-group"));
  const normalize = (text) => text.replace(/\s+/g, " ").trim().toLowerCase();

  groups.forEach((group) => {
    const groupTitle = group.querySelector(".token-scope-group__title");
    group.querySelectorAll(".token-scope-permission").forEach((permission) => {
      const label = permission.querySelector("label").cloneNode(true);
      label
        .querySelectorAll(".token-scope-permission__required")
        .forEach((required) => required.remove());
      const description = permission.querySelector(
        ".jenkins-checkbox__description",
      );
      permission.dataset.search = normalize(
        [
          groupTitle.textContent,
          label.textContent,
          description ? description.textContent : "",
        ].join(" "),
      );
    });
  });

  function filter() {
    const terms = normalize(search.value)
      .split(" ")
      .filter((term) => term);
    let anyMatch = false;
    groups.forEach((group) => {
      let groupMatches = false;
      group
        .querySelectorAll(".token-scope-permission")
        .forEach((permission) => {
          const matches = terms.every((term) =>
            permission.dataset.search.includes(term),
          );
          setClass(permission, "jenkins-hidden", !matches);
          if (matches) {
            groupMatches = true;
          }
        });
      setClass(group, "jenkins-hidden", !groupMatches);
      if (groupMatches) {
        anyMatch = true;
      }
    });
    setClass(noMatch, "jenkins-hidden", anyMatch);
  }

  search.addEventListener("input", filter);
  search.addEventListener("keydown", (e) => {
    // Enter would generate the token and Escape would close the dialog
    if (e.key === "Enter" || (e.key === "Escape" && search.value !== "")) {
      e.preventDefault();
      e.stopPropagation();
      if (e.key === "Escape") {
        search.value = "";
        filter();
      }
    }
  });
}

function addScopeHandling(form) {
  const choices = form.querySelectorAll(".token-scope-choice");
  const error = form.querySelector(".token-scope-error");
  const boxes = Array.from(
    form.querySelectorAll(".token-scope-permission__input"),
  );
  // ticks and locks the permissions the ticked ones need to be of use,
  // and shows under each ticked permission what else it covers
  function updateRequired() {
    const required = new Set();
    boxes
      .filter((box) => box.checked)
      .forEach((box) => {
        (box.dataset.required || "")
          .split(" ")
          .filter((id) => id)
          .forEach((id) => required.add(id));
      });
    boxes.forEach((box) => {
      const isRequired = required.has(box.dataset.permissionId);
      if (isRequired) {
        box.checked = true;
      }
      box.disabled = isRequired;
      setClass(
        box.parentElement.querySelector(".token-scope-permission__required"),
        "jenkins-hidden",
        !isRequired,
      );
      const covers = box
        .closest(".token-scope-permission")
        .querySelector(".token-scope-permission__covers");
      if (covers) {
        setClass(covers, "jenkins-hidden", !box.checked);
      }
    });
  }

  function updateError() {
    if (isScopeValid(form)) {
      error.classList.add("jenkins-hidden");
    }
  }

  boxes.forEach((box) => {
    box.addEventListener("change", () => {
      updateRequired();
      updateError();
    });
  });

  form.querySelectorAll(".token-scope-shortcut").forEach((shortcut) => {
    // Enter activates the button; the dialog would otherwise take it as Generate
    shortcut.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.stopPropagation();
      }
    });
    shortcut.addEventListener("click", () => {
      const ids = new Set(
        shortcut.dataset.permissions.split(" ").filter((id) => id),
      );
      boxes.forEach((box) => {
        box.checked = ids.has(box.dataset.permissionId);
      });
      updateRequired();
      updateError();
    });
  });

  choices.forEach((choice) => {
    choice.addEventListener("change", updateError);
  });
}

function selectedScope(form) {
  const choice = form.querySelector(".token-scope-choice:checked");
  return choice ? choice.value : null;
}

function selectedPermissions(form) {
  return Array.from(
    form.querySelectorAll(".token-scope-permission__input:checked"),
  ).map((box) => box.dataset.permissionId);
}

function isScopeValid(form) {
  const scope = selectedScope(form);
  return (
    scope === "full" ||
    (scope === "selected" && selectedPermissions(form).length > 0)
  );
}

// blocks the dialog's button while no scope is chosen, before the dialog's own click handler runs
function addScopeValidation(form) {
  const dialogElement = form.closest("dialog");
  dialogElement.addEventListener(
    "click",
    (e) => {
      if (e.target.dataset.id === "ok" && !isScopeValid(form)) {
        e.preventDefault();
        e.stopPropagation();
        const error = form.querySelector(".token-scope-error");
        error.classList.remove("jenkins-hidden");
        error.scrollIntoView({ block: "nearest" });
      }
    },
    true,
  );
}

function addToken(button) {
  const targetUrl = button.dataset.targetUrl;
  const promptMessage = button.dataset.promptMessage;
  const formTemplate = document
    .getElementById("api-token-add-template")
    .firstElementChild.cloneNode(true);
  const form = document.createElement("form");
  const dateInput = formTemplate.querySelector('input[name="tokenExpiration"]');
  const now = new Date();
  const nextYear = new Date();
  const presetDate = new Date();
  presetDate.setDate(now.getDate() + 30);
  nextYear.setDate(now.getDate() + 365);
  dateInput.min = now.toISOString().split("T")[0];
  dateInput.max = nextYear.toISOString().split("T")[0];
  dateInput.value = presetDate.toISOString().split("T")[0];
  form.appendChild(formTemplate);
  addFormChangesHandling(form);
  addScopeHandling(form);
  addScopeSearch(form);
  const tokenDialog = dialog.form(form, {
    title: promptMessage,
    okText: button.dataset.generate,
    cancelText: button.dataset.cancel,
    submitButton: false,
    maxWidth: "550px",
    minWidth: "550px",
  });
  addScopeValidation(form);
  tokenDialog.then(
    (formData) => {
      const body = new URLSearchParams({
        newTokenName: formData.get("tokenName"),
        tokenExpiration: formData.get("tokenExpiration"),
        expirationDuration: formData.get("expirationDuration"),
        scope: selectedScope(form),
      });
      if (selectedScope(form) === "selected") {
        selectedPermissions(form).forEach((id) =>
          body.append("permission", id),
        );
      }
      fetch(targetUrl, {
        body: body,
        method: "post",
        headers: crumb.wrap({
          "Content-Type": "application/x-www-form-urlencoded",
        }),
      }).then((rsp) => {
        if (rsp.ok) {
          rsp.json().then((json) => {
            if (json.status === "error") {
              dialog.alert(button.dataset.notAdded, {
                message: json.message,
                type: "destructive",
              });
            } else {
              appendTokenToTable(json.data);
              showToken(
                json.data.tokenName,
                json.data.tokenValue,
                json.data.expirationDate,
                json.data.aboutToExpire,
                button.dataset.buttonDone,
              );
            }
          });
        }
      });
    },
    () => {},
  );
}

function showToken(
  tokenName,
  tokenValue,
  expirationDate,
  aboutToExpire,
  doneText,
) {
  const tokenTemplate = document.getElementById("api-token-template");
  const apiTokenMessage = tokenTemplate.firstElementChild.cloneNode(true);

  const tokenValueSpan = apiTokenMessage.querySelector(".api-token-new-value");
  tokenValueSpan.innerText = tokenValue;
  const tokenExpirationSpan = apiTokenMessage.querySelector(
    ".api-token-new-expiration",
  );
  if (expirationDate === "never") {
    tokenExpirationSpan.innerText = tokenExpirationSpan.dataset.never;
    tokenExpirationSpan.classList.add("warning");
  } else {
    tokenExpirationSpan.innerText =
      tokenExpirationSpan.dataset.expiresOn.replace("__DATA__", expirationDate);
    if (aboutToExpire) {
      tokenExpirationSpan.classList.add("warning");
    }
  }

  if (isSecureContext) {
    const tokenCopyButton = apiTokenMessage.querySelector(
      ".jenkins-copy-button",
    );
    tokenCopyButton.setAttribute("text", tokenValue);
    tokenCopyButton.classList.remove("jenkins-hidden");
  }
  Behaviour.applySubtree(apiTokenMessage);

  dialog.alert(tokenName, {
    content: apiTokenMessage,
    okText: doneText,
    maxWidth: "600px",
  });
}

Behaviour.specify(
  ".api-token-property-token-rename",
  "api-token-property-token-rename",
  0,
  function (button) {
    button.onclick = function () {
      renameToken(button);
    };
  },
);

function renameToken(button) {
  const targetUrl = button.dataset.targetUrl;
  const tokenRow = button.closest(".token-card");
  const promptValue = tokenRow.querySelector(".token-name").innerText;
  dialog
    .prompt(button.dataset.renameTitle, {
      message: button.dataset.renameMessage,
      okText: button.dataset.buttonText,
      promptValue: promptValue,
      maxWidth: "400px",
      minWidth: "400px",
    })
    .then(
      (newName) => {
        fetch(targetUrl, {
          body: new URLSearchParams({
            newName: newName,
            tokenUuid: tokenRow.id,
          }),
          method: "post",
          headers: crumb.wrap({
            "Content-Type": "application/x-www-form-urlencoded",
          }),
        }).then((rsp) => {
          if (rsp.ok) {
            rsp.json().then((json) => {
              if (json.status === "error") {
                dialog.alert(json.message, {
                  type: "destructive",
                });
              } else {
                const tokenField = tokenRow.querySelector(".token-name");
                const tokenShowButton = tokenRow.querySelector(
                  ".api-token-property-token-show",
                );
                tokenShowButton.dataset.title = newName;
                tokenField.innerText = newName;
              }
            });
          }
        });
      },
      () => {},
    );
}

function adjustTokenEmptyListMessage() {
  const tokenList = document.querySelector(".token-list");
  const emptyListMessage = tokenList.querySelector(".token-list-empty-item");
  const apiTokenList = document.getElementById("api-token-list");
  const apiTokenContainer = document.getElementById("api-tokens");

  // number of token that are already existing or freshly created
  const numOfToken = apiTokenList.childElementCount;
  if (numOfToken >= 1) {
    emptyListMessage.classList.toggle("jenkins-hidden", true);
    apiTokenContainer.classList.toggle("jenkins-hidden", false);
  } else {
    emptyListMessage.classList.toggle("jenkins-hidden", false);
    apiTokenContainer.classList.toggle("jenkins-hidden", true);
  }
}

Behaviour.specify(
  ".api-token-property-token-show",
  "api-token-property-token-show",
  0,
  function (button) {
    button.onclick = function () {
      showToken(
        button.dataset.title,
        button.dataset.tokenValue,
        button.dataset.expirationDate,
        button.dataset.aboutToExpire === "true",
        button.dataset.buttonDone,
      );
    };
  },
);

Behaviour.specify(
  ".token-scope-badge",
  "api-token-property-token-scope",
  0,
  function (button) {
    button.onclick = function () {
      showTokenDetails(button);
    };
  },
);

// shows the dates and permissions of a token, built with textContent from the JSON of ApiTokenScope#toJson
function showTokenDetails(button) {
  const scope = JSON.parse(button.dataset.scope);
  const details = document
    .getElementById("api-token-details-template")
    .firstElementChild.cloneNode(true);
  details.querySelector(".token-details__created").textContent =
    button.dataset.created;
  details.querySelector(".token-details__last-used").textContent =
    button.dataset.lastUsed;
  setClass(
    details.querySelector(".token-details__full"),
    "jenkins-hidden",
    !scope.full,
  );
  setClass(
    details.querySelector(".token-details__scoped"),
    "jenkins-hidden",
    scope.full,
  );

  const groups = details.querySelector(".token-details__groups");
  (scope.groups || []).forEach((group) => {
    const section = document.createElement("section");
    section.className = "token-details__group";
    const title = document.createElement("h3");
    title.className = "token-details__group-title";
    title.textContent = group.title;
    const list = document.createElement("ul");
    list.className = "token-details__permissions";
    group.permissions.forEach((permission) => {
      const item = document.createElement("li");
      const name = document.createElement("div");
      name.className = "token-details__permission-name";
      name.textContent = permission.name;
      item.appendChild(name);
      if (permission.description) {
        const description = document.createElement("div");
        description.className = "token-details__permission-description";
        description.textContent = permission.description;
        item.appendChild(description);
      }
      list.appendChild(item);
    });
    section.appendChild(title);
    section.appendChild(list);
    groups.appendChild(section);
  });

  dialog.modal(details, {
    title: button.closest(".token-card").querySelector(".token-name")
      .textContent,
    maxWidth: "550px",
    minWidth: "450px",
  });
}
