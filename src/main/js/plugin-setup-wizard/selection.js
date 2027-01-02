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

const SHOW_SELECTED = "show:selected";

// different categories can have the same name once it is made into an ID, such as C++ and C#
const categoryId = (index) => `plugin-category-${index}`;

const selectionPanel = {
  template: "setup-wizard-selection",

  fill(container, { categories, plugins }) {
    const links = container.querySelector(".categories");
    const list = container.querySelector(".plugin-list");
    categories.forEach(({ category, plugins: listed }, index) => {
      const link = cloneElement("setup-wizard-category-link");
      link.querySelector("a").href = `#${categoryId(index)}`;
      link.querySelector("a").textContent = category;
      links.append(link);

      const heading = document.createElement("h2");
      heading.id = categoryId(index);
      const group = document.createElement("div");
      group.className = "plugins-for-category";
      listed.forEach((plugin) => group.append(createRow(plugin, plugins)));
      list.append(heading, group);
    });
  },

  update(container, { categories, plugins, expanded }) {
    categories.forEach(({ category, plugins: listed }, index) => {
      container.querySelector(`#${categoryId(index)}`).textContent =
        `${category} ${count(listed, plugins)}`;
    });
    container.querySelector("#plugin-selected-info").textContent = count(
      categories.flatMap((category) => category.plugins),
      plugins,
    );
    container.querySelectorAll(".plugin").forEach((row) => {
      const { name } = row.dataset;
      const selected = plugins.isSelected(name);
      row.classList.toggle("selected", selected);
      row.querySelector("input").checked = selected;
      row.classList.toggle("show-dependencies", expanded.has(name));
      row
        .querySelector(".toggle-dependency-list")
        ?.setAttribute("aria-expanded", expanded.has(name));
    });
  },
};

/** How many of the given plugins are selected, such as (5/44). */
function count(listed, plugins) {
  const selected = listed.filter(({ name }) => plugins.isSelected(name));
  return `(${selected.length}/${listed.length})`;
}

function createRow({ name, title, website, excerpt }, plugins) {
  const row = cloneElement("setup-wizard-plugin");
  row.id = `row-${name}`;
  row.dataset.name = name;
  row.classList.add(toElementId(name));

  const checkbox = row.querySelector("input");
  checkbox.id = `chk-${name}`;
  checkbox.name = name;
  row.querySelectorAll("label").forEach((label) => {
    label.htmlFor = checkbox.id;
  });
  row.querySelector(".title").textContent = title;
  // the update center provides HTML
  row.querySelector(".description").innerHTML = excerpt || "";

  const link = row.querySelector(".website-link");
  link.href = website || "";
  link.title = `${title} ${link.title}`;

  const toggle = row.querySelector(".toggle-dependency-list");
  const list = row.querySelector(".dep-list");
  const dependencies = plugins.dependenciesOf(name);
  if (dependencies.length === 0) {
    toggle.remove();
    list.remove();
    return row;
  }
  toggle.title = `${title} ${toggle.title}`;
  toggle.setAttribute("aria-label", `${toggle.title} (${dependencies.length})`);
  toggle.querySelector("span").textContent = dependencies.length;
  dependencies
    .map(plugins.get)
    .filter(Boolean)
    .forEach((dependency) => {
      const badge = cloneElement("setup-wizard-dependency");
      badge.href = dependency.website || "";
      badge.textContent = dependency.title;
      list.append(badge);
    });
  return row;
}

/**
 * The step to choose which plugins to install.
 */
export default function createSelection({
  wizard,
  plugins,
  pluginManager,
  panels,
}) {
  // names of the plugins that show their dependencies
  const expanded = new Set();
  let lastSearch = "";
  // while the list scrolls to a category that was clicked, the other categories it passes aren't highlighted
  let scrollingToCategory = false;
  let scrollTimeout;

  const list = () => wizard.querySelector(".plugin-list");
  const searchBox = () => wizard.querySelector("input[name=searchbox]");
  const panelData = () => ({
    categories: plugins.categories(),
    plugins,
    expanded,
  });

  function show() {
    lastSearch = "";
    panels.setPanel(selectionPanel, panelData(), () => {
      list().addEventListener("scroll", () => {
        if (!scrollingToCategory) {
          highlightVisibleCategory();
        }
      });
      list().addEventListener("scrollend", endScrollToCategory);
    });
  }

  function select(names) {
    plugins.select(names);
    refresh();
  }

  function refresh() {
    panels.refresh(panelData());
    search(lastSearch);
  }

  function search(text) {
    const pluginList = list();
    const searching = text.length > 1;
    pluginList.classList.toggle("searching", searching);
    let firstMatch;
    pluginList.querySelectorAll(".plugins-for-category").forEach((category) => {
      let categoryMatches = false;
      category.querySelectorAll(".plugin").forEach((plugin) => {
        const match = searching && matches(plugin, text);
        plugin.classList.toggle("match", match);
        if (match) {
          categoryMatches = true;
          firstMatch ??= plugin;
        }
      });
      category.previousElementSibling.classList.toggle(
        "match",
        categoryMatches,
      );
    });
    if (firstMatch && text !== lastSearch && text !== SHOW_SELECTED) {
      pluginList.scrollTop = firstMatch.offsetTop;
    }
    lastSearch = text;
  }

  function matches(plugin, text) {
    if (text === SHOW_SELECTED) {
      return plugin.classList.contains("selected");
    }
    return Array.from(plugin.querySelectorAll(".title, .description")).some(
      (element) =>
        element.textContent.toLowerCase().includes(text.toLowerCase()),
    );
  }

  function setSearch(text) {
    searchBox().value = text;
    search(text);
  }

  function highlightVisibleCategory() {
    const { scrollTop, scrollHeight, clientHeight } = list();
    const headings = Array.from(list().querySelectorAll("h2"));
    let current = headings
      .filter((heading) => heading.offsetTop <= scrollTop + 10)
      .pop();
    if (scrollTop + clientHeight >= scrollHeight - 1) {
      current = headings[headings.length - 1];
    }
    if (!list().classList.contains("searching")) {
      highlightCategory(current?.id);
    }
  }

  function highlightCategory(id) {
    wizard.querySelectorAll(".select-category").forEach((link) => {
      const current = link.getAttribute("href") === "#" + id;
      link.classList.toggle("task-link--active", current);
      link.setAttribute("aria-current", current);
    });
  }

  function selectCategory(link) {
    setSearch("");
    const id = link.getAttribute("href").slice(1);
    highlightCategory(id);
    const target = document.getElementById(id).offsetTop;
    const { scrollTop, scrollHeight, clientHeight } = list();
    // there is no scrollend event if the list is already there
    scrollingToCategory =
      Math.abs(Math.min(target, scrollHeight - clientHeight) - scrollTop) >= 1;
    list().scrollTop = target;
    // for browsers without the scrollend event
    clearTimeout(scrollTimeout);
    scrollTimeout = setTimeout(endScrollToCategory, 1000);
  }

  function endScrollToCategory() {
    scrollingToCategory = false;
  }

  function toggleDependencies(button) {
    const { name } = button.closest(".plugin").dataset;
    if (!expanded.delete(name)) {
      expanded.add(name);
    }
    refresh();
  }

  wizard.addEventListener("change", (event) => {
    if (event.target.matches(".plugin-list input[type=checkbox]")) {
      plugins.toggle(event.target.name, event.target.checked);
      refresh();
    }
  });

  const onSearch = (event) => {
    if (event.target === searchBox() && event.target.value !== lastSearch) {
      search(event.target.value);
    }
  };
  wizard.addEventListener("keyup", onSearch);
  wizard.addEventListener("input", onSearch);

  // move between the plugins with the arrow keys
  wizard.addEventListener("keydown", (event) => {
    const step = { ArrowUp: -1, ArrowDown: 1 }[event.key];
    const plugin = event.target.closest(".plugin-list .plugin");
    if (!step || !plugin) {
      return;
    }
    const visible = Array.from(
      list().querySelectorAll(
        list().classList.contains("searching") ? ".plugin.match" : ".plugin",
      ),
    );
    const next = visible[visible.indexOf(plugin) + step];
    if (next) {
      event.preventDefault();
      next.querySelector("input[type=checkbox]").focus();
    }
  });

  return {
    show,
    panelData,
    actions: {
      ".toggle-dependency-list": toggleDependencies,
      ".plugin-select-all": () => select(pluginManager.pluginNames()),
      ".plugin-select-none": () => select([]),
      ".plugin-select-recommended": () =>
        select(pluginManager.recommendedPluginNames()),
      ".plugin-show-selected": () =>
        setSearch(searchBox().value === SHOW_SELECTED ? "" : SHOW_SELECTED),
      ".select-category": selectCategory,
    },
  };
}
