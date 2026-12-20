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
  ".app-annotations__details",
  "annotations",
  0,
  function (details) {
    // One request at a time, so the state of the last toggle is the one remembered
    let saved = Promise.resolve();
    details.addEventListener("toggle", function () {
      const collapsed = !details.open;
      if (String(collapsed) === details.dataset.collapsed) {
        // The initial state, rendered by the server
        return;
      }
      details.dataset.collapsed = String(collapsed);
      saved = saved
        .then(function () {
          return fetch(details.dataset.toggleUrl + "&collapsed=" + collapsed, {
            method: "post",
            headers: crumb.wrap({}),
            redirect: "manual",
          });
        })
        .catch(function () {
          // Not remembered; the next toggle tries again
        });
    });
  },
);
