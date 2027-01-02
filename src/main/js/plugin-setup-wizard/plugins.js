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

import pluginManager from "@/api/pluginManager";

/**
 * Holds the plugins that the wizard offers, and which of them are selected.
 */
export default function createPlugins() {
  // details of plugins by name, including plugins that the wizard doesn't list
  const available = {};
  let selected = [];

  /** Gets a plugin's dependencies, direct or not. */
  function dependenciesOf(name) {
    const found = new Set();
    const visit = (current) => {
      if (found.has(current)) {
        return;
      }
      found.add(current);
      const plugin = available[current];
      // { "some-plugin": "1.2.99", ... }
      Object.keys(plugin?.dependencies || {}).forEach(visit);
      // [ { name: "some-plugin", ... }, ... ]
      (plugin?.neededDependencies || []).forEach(({ name }) => visit(name));
    };
    visit(name);
    found.delete(name);
    return [...found];
  }

  return {
    get: (name) => available[name],
    dependenciesOf,

    get selected() {
      return selected;
    },
    select(names) {
      selected = [...names];
    },
    toggle(name, enabled) {
      selected = selected.filter((other) => other !== name);
      if (enabled) {
        selected.push(name);
      }
    },
    isSelected: (name) => selected.includes(name),

    /** Loads the details of the plugins; `guard` wraps the callback to handle errors. */
    load(guard, onComplete) {
      pluginManager.availablePlugins(
        guard((plugins) => {
          plugins.forEach((plugin) => (available[plugin.name] = plugin));
          onComplete();
        }),
      );
    },

    /** Gets the listed plugins as `{ category, plugins }`, with their details. */
    categories() {
      return pluginManager.plugins().map(({ category, plugins }) => ({
        category,
        plugins: plugins.map((listed) => {
          const plugin = available[listed.name] || {
            name: listed.name,
            title: listed.name,
          };
          return {
            ...plugin,
            title: listed.title || plugin.title,
            excerpt: listed.excerpt || plugin.excerpt,
          };
        }),
      }));
    },
  };
}
