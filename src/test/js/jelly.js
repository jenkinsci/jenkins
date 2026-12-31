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

/**
 * Renders the few Jelly constructs that the templates of the setup wizard use, to test its scripts with them.
 *
 * @param {string} view the source of the view
 * @param {Object} options
 * @param {Object<string, string>} options.tags sources of the tags of the wizard, by name
 * @param {Object<string, string>} options.texts localized texts, by key
 */
export default function renderJelly(view, { tags, texts }) {
  const parse = (source) => {
    const page = new DOMParser().parseFromString(source, "text/xml");
    const error = page.querySelector("parsererror");
    if (error) {
      throw new Error(error.textContent);
    }
    return page.documentElement;
  };

  const escape = (value) => {
    const element = document.createElement("div");
    element.textContent = value;
    return element.innerHTML.replaceAll('"', "&quot;");
  };

  function evaluate(expression, attrs) {
    if (expression.startsWith("%")) {
      const key = expression.slice(1);
      // MessageFormat removes single apostrophes
      return (texts[key] ?? key).replace(/'(')?/g, "$1");
    }
    if (expression.startsWith("attrs.")) {
      return attrs[expression.slice("attrs.".length)] ?? "";
    }
    const values = {
      rootURL: "/jenkins",
      imagesURL: "/jenkins/images",
      "h.version": "2.600",
    };
    if (!(expression in values)) {
      throw new Error("Unsupported expression: " + expression);
    }
    return values[expression];
  }

  const interpolate = (text, attrs) =>
    text.replace(/\$\{(.+?)}/g, (match, expression) =>
      evaluate(expression, attrs),
    );

  function render(node, attrs, body) {
    if (node.nodeType === Node.TEXT_NODE) {
      // Jelly drops the whitespace around elements
      const text = node.data.replace(/^[ \n]+|[ \n]+$/g, "");
      // localized texts aren't escaped
      return interpolate(text, attrs);
    }
    if (node.nodeType !== Node.ELEMENT_NODE) {
      return "";
    }
    const children = () =>
      Array.from(node.childNodes, (child) => render(child, attrs, body)).join(
        "",
      );
    const values = Object.fromEntries(
      Array.from(node.attributes, ({ name, value }) => [
        name,
        interpolate(value, attrs),
      ]),
    );
    switch (node.nodeName) {
      case "j:jelly":
        return children();
      case "j:out":
        return values.value;
      case "j:if":
        if (node.getAttribute("test") !== "${attrs.closeable == 'true'}") {
          throw new Error("Unsupported test: " + node.getAttribute("test"));
        }
        return attrs.closeable === "true" ? children() : "";
      case "l:icon":
        return "<svg></svg>";
      case "l:branding":
        return "";
      case "st:documentation":
        return "";
      case "d:invokeBody":
        return body();
    }
    if (node.prefix === "wizard") {
      return render(parse(tags[node.localName]), values, children);
    }
    if (node.prefix) {
      throw new Error("Unsupported tag: " + node.nodeName);
    }
    const attributes = Object.entries(values)
      .filter(([name]) => !name.startsWith("xmlns"))
      .map(([name, value]) => ` ${name}="${escape(value)}"`)
      .join("");
    // Stapler leaves out the end tags of paragraphs too, so inline elements after a paragraph end up in it
    const end = ["br", "img", "input", "p"].includes(node.nodeName)
      ? ""
      : `</${node.nodeName}>`;
    return `<${node.nodeName}${attributes}>${children()}${end}`;
  }

  return render(parse(view), {}, () => "");
}
