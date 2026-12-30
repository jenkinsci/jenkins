Behaviour.specify(
  ".progressiveText-holder",
  "progressive-text",
  0,
  function (holder) {
    let href = holder.getAttribute("data-href");
    let idref = holder.getAttribute("data-idref");
    let spinner = holder.getAttribute("data-spinner");
    let startOffset = holder.getAttribute("data-start-offset");
    let onFinishEvent = holder.getAttribute("data-on-finish-event");
    let errorMessage = holder.getAttribute("data-error-message");
    let maxLinesAttr = holder.getAttribute("data-max-lines");
    let maxLines =
      maxLinesAttr !== null && maxLinesAttr !== ""
        ? Number(maxLinesAttr)
        : 10000;
    let showEarlierText =
      holder.getAttribute("data-show-earlier-text") || "Load earlier output";
    let hiddenLinesMessage =
      holder.getAttribute("data-hidden-lines-message") ||
      "Earlier output hidden to prevent browser lag ({0} line(s)).";

    var scroller = new AutoScroller(
      holder.closest(".progressive-text-container") || document.body,
    );

    // Each chunk is one response from the server. Its markup is kept as it was
    // received, because behaviours modify the elements created from it.
    let activeChunks = [];
    let activeLines = 0;
    let prunedChunks = [];
    let prunedLines = 0;
    let banner = null;
    let userRestored = false;

    function countLines(text) {
      const newlines = text.split("\n").length - 1;
      return text.endsWith("\n") ? newlines : newlines + 1;
    }

    function shouldPrune() {
      return maxLines > 0 && !userRestored;
    }

    function updateBanner(e) {
      if (prunedChunks.length === 0) {
        if (banner) {
          banner.style.display = "none";
        }
        return;
      }
      if (!banner) {
        banner = document.createElement("button");
        banner.type = "button";
        banner.className =
          "jenkins-button jenkins-!-accent-color jenkins-!-padding-2 jenkins-!-margin-bottom-2 progressive-text-expand-button";
        banner.style.width = "100%";
        banner.style.justifyContent = "start";
        banner.addEventListener("click", () => {
          restoreEarlierChunks(e);
        });
        if (e.parentNode) {
          e.parentNode.insertBefore(banner, e);
        }
      }
      banner.style.display = "";
      banner.textContent =
        hiddenLinesMessage.replace("{0}", prunedLines) + " " + showEarlierText;
    }

    // Hides the oldest chunks for as long as at least maxLines lines remain. A
    // chunk is never split, so up to one more response can stay on the page.
    function pruneIfSticking(e) {
      if (shouldPrune() && scroller.isSticking()) {
        let count = 0;
        while (
          count < activeChunks.length &&
          activeLines - activeChunks[count].lines >= maxLines
        ) {
          activeLines -= activeChunks[count].lines;
          prunedLines += activeChunks[count].lines;
          count++;
        }
        const oldest = activeChunks.splice(0, count);
        // innerText needs the layout, so read all of it before removing anything.
        const texts = oldest.map((chunk) => chunk.element.innerText);
        oldest.forEach((chunk, i) => {
          chunk.element.remove();
          prunedChunks.push({ html: chunk.html, text: texts[i] });
        });
        updateBanner(e);
      }
    }

    // The text that the copy button would have read from the hidden chunks.
    function getHiddenText() {
      return prunedChunks.map((chunk) => chunk.text).join("");
    }

    function restoreEarlierChunks(e) {
      if (prunedChunks.length === 0) {
        return;
      }
      userRestored = true;
      const frag = document.createDocumentFragment();
      prunedChunks.forEach(({ html }) => {
        const p = document.createElement("DIV");
        p.innerHTML = html;
        Behaviour.applySubtree(p);
        frag.appendChild(p);
      });
      // Nothing is hidden again after this, so stop keeping track.
      prunedChunks = [];
      prunedLines = 0;
      activeChunks = [];
      activeLines = 0;

      const scrollContainer =
        holder.closest(".progressive-text-container") ||
        document.scrollingElement ||
        document.documentElement;
      const prevScrollHeight = scrollContainer
        ? scrollContainer.scrollHeight
        : 0;
      const prevScrollTop = scrollContainer ? scrollContainer.scrollTop : 0;

      e.insertBefore(frag, e.firstChild);

      if (scrollContainer && prevScrollTop > 0) {
        const heightDiff = scrollContainer.scrollHeight - prevScrollHeight;
        if (heightDiff > 0) {
          scrollContainer.scrollTop = prevScrollTop + heightDiff;
        }
      }

      updateBanner(e);
    }

    /*
  fetches the latest update from the server
  @param e
      DOM node that gets the text appended to
  @param href
      Where to retrieve additional text from
  */
    function fetchNext(e, href, onFinishEvent) {
      const start = e.fetchedBytes;
      var headers = crumb.wrap({
        "Content-Type": "application/x-www-form-urlencoded",
        Accept: "multipart/form-data, */*",
      });
      if (e.consoleAnnotator !== undefined) {
        headers["X-ConsoleAnnotator"] = e.consoleAnnotator;
      }

      fetch(href, {
        method: "post",
        headers,
        body: new URLSearchParams({
          start,
        }),
      }).then((rsp) => {
        if (rsp.status >= 500 || rsp.status === 0) {
          setTimeout(function () {
            fetchNext(e, href, onFinishEvent);
          }, 1000);
          return;
        }
        if (rsp.status === 403) {
          // likely an expired crumb
          location.reload();
          return;
        }
        var stickToBottom = scroller.isSticking();
        if (rsp.status >= 400) {
          var p = document.createElement("DIV");
          e.appendChild(p);
          p.innerHTML = '<br/><div class="error">' + errorMessage + "</div>";
          if (stickToBottom) {
            scroller.scrollToBottom();
          }
          if (spinner !== "") {
            document.getElementById(spinner).style.display = "none";
          }
          return;
        }
        let parse;
        if (
          rsp.headers.get("Content-Type")?.startsWith("multipart/form-data")
        ) {
          parse = rsp.formData().then((data) => {
            const text = data.get("text");
            const meta = JSON.parse(data.get("meta"));
            return { text, ...meta };
          });
        } else {
          parse = rsp.text().then((text) => {
            return {
              text,
              end: rsp.headers.get("X-Text-Size"),
              consoleAnnotator: rsp.headers.get("X-ConsoleAnnotator"),
              completed: rsp.headers.get("X-More-Data") !== "true",
            };
          });
        }
        /* append text and do autoscroll if applicable */
        parse.then(({ text, end, consoleAnnotator, completed }) => {
          // An empty chunk carries no annotator state; keep the current one.
          if (start !== end) {
            e.consoleAnnotator = consoleAnnotator;
          }
          e.fetchedBytes = end;
          if (text !== "") {
            var p = document.createElement("DIV");
            e.appendChild(p); // Needs to be first for IE
            p.innerHTML = text;
            // Count the text, as the markup of an annotation can end after the newline.
            const lines = shouldPrune() ? countLines(p.textContent) : 0;
            Behaviour.applySubtree(p);
            if (shouldPrune()) {
              activeChunks.push({ element: p, html: text, lines });
              activeLines += lines;
            }

            pruneIfSticking(e);

            if (stickToBottom) {
              scroller.scrollToBottom();
            }
          }
          if (!completed) {
            setTimeout(function () {
              fetchNext(e, href, onFinishEvent);
            }, 1000);
          } else {
            pruneIfSticking(e);
            if (spinner !== "") {
              document.getElementById(spinner).style.display = "none";
            }
            if (onFinishEvent) {
              window.dispatchEvent(new Event(onFinishEvent));
            }
          }
        });
      });
    }
    const targetElement = document.getElementById(idref);
    if (targetElement) {
      const scrollElement =
        holder.closest(".progressive-text-container") || window;
      scrollElement.addEventListener("scroll", function () {
        pruneIfSticking(targetElement);
      });
      targetElement.fetchedBytes = startOffset !== "" ? Number(startOffset) : 0;
      // Lets the copy button include the output that is not on the page.
      targetElement.getHiddenText = getHiddenText;
      fetchNext(targetElement, href, onFinishEvent);
    }
  },
);
