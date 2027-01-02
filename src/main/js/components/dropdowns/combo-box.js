import behaviorShim from "@/util/behavior-shim";
import Utils from "@/components/dropdowns/utils";

/**
 * An item from a ComboBoxModel: a plain string, or an object with a value
 * and, optionally, a display name and a description.
 *
 * @returns {{value: string, displayName?: string, description?: string} | null}
 */
export function toSuggestion(item) {
  if (typeof item === "string") {
    return { value: item };
  }
  if (item && typeof item.value === "string") {
    return item;
  }
  return null;
}

/**
 * The suggestions whose value or display name contains the typed text,
 * ignoring case, with those that start with it first. Every suggestion
 * matches when nothing is typed.
 */
export function matchSuggestions(items, value) {
  const suggestions = items.map(toSuggestion).filter(Boolean);
  const text = value.trim().toLowerCase();
  if (!text) {
    return suggestions;
  }
  const starts = [];
  const contains = [];
  for (const suggestion of suggestions) {
    const indexes = [suggestion.value, suggestion.displayName]
      .filter((t) => typeof t === "string")
      .map((t) => t.toLowerCase().indexOf(text))
      .filter((i) => i >= 0);
    if (indexes.includes(0)) {
      starts.push(suggestion);
    } else if (indexes.length > 0) {
      contains.push(suggestion);
    }
  }
  return starts.concat(contains);
}

function init() {
  function convertSuggestionToItem(suggestion, e) {
    const confirm = () => {
      e.value = suggestion.value;
      Utils.validateDropdown(e);
      e.focus();
    };
    return {
      displayName: suggestion.displayName || suggestion.value,
      description: suggestion.description,
      onClick: confirm,
      onKeyPress: (evt) => {
        if (evt.key === "Tab") {
          confirm();
          e.dropdown.hide();
          evt.preventDefault();
        }
      },
    };
  }

  function createAndShowDropdown(e, suggestions) {
    const items = suggestions
      .splice(0, Utils.getMaxSuggestionCount(e, 20))
      .map((s) => convertSuggestionToItem(s, e));
    if (!e.dropdown) {
      Utils.generateDropdown(
        e,
        (instance) => {
          e.dropdown = instance;
        },
        true,
        {
          trigger: "manual",
          hideOnClick: false,
          appendTo: (ref) => ref.closest("dialog") || document.body,
        },
      );
    }
    e.dropdown.setContent(Utils.generateDropdownItems(items, true));
    e.dropdown.show();
  }

  function updateSuggestions(e, items) {
    createAndShowDropdown(e, matchSuggestions(items, e.value));
  }

  behaviorShim.specify("INPUT.combobox2", "combobox", 100, function (e) {
    // form field with auto-completion support
    // insert the auto-completion container
    refillOnChange(e, function (params) {
      e.style.position = "relative";

      const url = e.getAttribute("fillUrl");
      fetch(url, {
        headers: crumb.wrap({
          "Content-Type": "application/x-www-form-urlencoded",
        }),
        method: "post",
        body: new URLSearchParams(params),
      })
        .then((rsp) => (rsp.ok ? rsp.json() : []))
        .then((items) => {
          // Keep the latest suggestions on the element. refillOnChange runs
          // this callback once on initial load and again on every change of a
          // fillDependsOn dependency, so the listeners below read from here
          // rather than capturing a stale `items` in their closures. Coerce to
          // an array so a failed request (resolved to [] above) or an
          // unexpected response shape can never make updateSuggestions throw.
          e.suggestions = Array.isArray(items) ? items : [];

          // Register the focus/focusout/input listeners exactly once. Without
          // this guard every refill would attach another set of handlers,
          // stacking duplicates that fire repeatedly (and over stale data) as
          // dependencies change.
          if (e.comboboxListenersAttached) {
            return;
          }
          e.comboboxListenersAttached = true;

          e.addEventListener("focus", () =>
            updateSuggestions(e, e.suggestions),
          );

          // otherwise menu won't hide on tab with nothing selected
          // needs delay as without that it blocks click selection of an item
          e.addEventListener("focusout", (event) => {
            if (
              event.relatedTarget &&
              e.dropdown &&
              e.dropdown.popper.contains(event.relatedTarget)
            ) {
              return;
            }
            setTimeout(() => e.dropdown && e.dropdown.hide(), 200);
          });

          e.addEventListener(
            "input",
            Utils.debounce(() => {
              updateSuggestions(e, e.suggestions);
            }),
          );
        });
    });
  });
}

export default { init };
