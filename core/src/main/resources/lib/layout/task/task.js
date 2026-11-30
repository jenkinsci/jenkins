(function () {
  // Whether DOMContentLoaded has fired. By then the scripts later in the page and
  // deferred scripts such as app.js, which defines notificationBar, have run.
  // task.jelly includes this script in the page, so it runs while the page is
  // parsed, or after the page has loaded when content is added later.
  let contentLoaded = document.readyState !== "loading";
  // Work waiting for DOMContentLoaded. The listener below is added before any
  // click can happen, so it also runs work added while DOMContentLoaded is
  // being dispatched, by listeners that run before it.
  const waitingForContent = [];
  if (!contentLoaded) {
    document.addEventListener(
      "DOMContentLoaded",
      () => {
        contentLoaded = true;
        for (const callback of waitingForContent.splice(0)) {
          try {
            callback();
          } catch (e) {
            console.error(e);
          }
        }
      },
      { once: true },
    );
  }

  function whenContentLoaded(callback) {
    if (contentLoaded) {
      callback();
    } else {
      waitingForContent.push(callback);
    }
  }

  function post(el) {
    let success = el.dataset.taskSuccess;
    let failure = el.dataset.taskFailure;
    fetch(el.href, {
      method: "post",
      headers: crumb.wrap({}),
    }).then((rsp) => {
      whenContentLoaded(() => {
        if (rsp.ok) {
          notificationBar.show(success, notificationBar.SUCCESS);
        } else {
          notificationBar.show(failure, notificationBar.ERROR);
        }
      });
    });
  }

  function callbackHandler(el, callback) {
    return function (ev) {
      window[callback](el, ev);
    };
  }

  Behaviour.specify("a.task-link-no-confirm", "task-link", 0, function (el) {
    if (el.onclick !== null) {
      return;
    }

    let callback = el.dataset.callback;
    if (callback !== undefined) {
      el.onclick = callbackHandler(el, callback);
      return;
    }

    if (el.dataset.taskPost === "true") {
      el.onclick = function (ev) {
        post(el);
        ev.preventDefault();
      };
    }
  });

  // Behaviour.apply() only runs once the whole page has loaded. Until then, a
  // listener on the document handles the clicks, so that a link clicked early
  // still sends a POST instead of following its href with a GET. This script is
  // included before the task links, so the listener is in place before them. It
  // also handles links that Behaviour.apply() never reaches.
  // Do not add the listener twice when the script is loaded again.
  const listenerAdded = Symbol.for("jenkins.lib.layout.task.clickListener");
  if (window[listenerAdded]) {
    return;
  }
  window[listenerAdded] = true;

  // Links whose click waits for DOMContentLoaded
  const waiting = new WeakSet();

  document.addEventListener("click", function (ev) {
    if (ev.defaultPrevented || !(ev.target instanceof Element)) {
      return;
    }
    const el = ev.target.closest("a.task-link-no-confirm");
    // Links that Behaviour.apply() has reached, or that have an onclick attribute, handle their own clicks
    if (el === null || el.onclick !== null) {
      return;
    }

    let callback = el.dataset.callback;
    if (callback !== undefined) {
      // Give the link the handler that Behaviour.apply() would give it and click it
      // again, so that the callback gets the click on the link, and the browser
      // follows the link unless the callback cancels it. Before DOMContentLoaded,
      // wait, because the callback may be defined later in the page and may use
      // notificationBar.
      ev.preventDefault();
      if (!waiting.has(el)) {
        waiting.add(el);
        whenContentLoaded(() => {
          waiting.delete(el);
          if (el.onclick === null) {
            el.onclick = callbackHandler(el, callback);
          }
          el.click();
        });
      }
      return;
    }

    if (el.dataset.taskPost === "true") {
      post(el);
      ev.preventDefault();
    }
  });
})();
