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

Behaviour.specify(
  ".unarchivable-artifacts-toggle",
  "unarchivable-artifacts",
  0,
  function (checkbox) {
    const formItem = checkbox.closest(".jenkins-form-item");
    if (formItem == null) {
      return;
    }
    const update = function () {
      const enabled = checkbox.checked && !checkbox.disabled;
      let suboption = formItem.nextElementSibling;
      while (
        suboption != null &&
        suboption.classList.contains("unarchivable-artifacts-suboption")
      ) {
        suboption.classList.toggle("jenkins-hidden", !checkbox.checked);
        suboption
          .querySelectorAll("input[type=checkbox]")
          .forEach(function (input) {
            input.disabled = !enabled;
          });
        suboption = suboption.nextElementSibling;
      }
    };
    checkbox.addEventListener("change", update);
    update();
  },
);
