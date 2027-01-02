import behaviorShim from "@/util/behavior-shim";

function registerScriptEditor(element) {
  const mode = element.getAttribute("script-mode") || "text/x-groovy";
  const isMac = navigator.userAgent.indexOf("Mac") > -1;
  let commandKeyDown = false;

  CodeMirror.fromTextArea(element, {
    mode,
    lineNumbers: true,
    matchBrackets: true,
    onKeyEvent: function (editor, event) {
      if (isMac && event.key === "Meta") {
        commandKeyDown = event.type === "keydown";
      }

      const modifierDown = isMac ? commandKeyDown : event.ctrlKey;
      if (modifierDown && event.type === "keydown" && event.key === "Enter") {
        editor.save();
        element.closest("form").submit();
        event.stop();
        return true;
      }
    },
  });
}

function registerResizer(codemirror) {
  const minHeight = Math.min(200, codemirror.clientHeight);

  const resizer = document.createElement("div");
  resizer.className = "jenkins-codemirror-resizer";

  let startY;
  let startHeight;

  function onDrag(e) {
    codemirror.CodeMirror.setSize(
      null,
      Math.max(minHeight, startHeight + e.y - startY) + "px",
    );
  }

  function onRelease() {
    document.body.removeEventListener("mousemove", onDrag);
    window.removeEventListener("mouseup", onRelease);
  }

  resizer.addEventListener("mousedown", function (e) {
    startY = e.y;
    startHeight = parseInt(window.getComputedStyle(codemirror).height);

    document.body.addEventListener("mousemove", onDrag);
    window.addEventListener("mouseup", onRelease);
  });

  codemirror.after(resizer);
}

function init() {
  behaviorShim.specify(
    "TEXTAREA.script",
    "textarea-script",
    35,
    registerScriptEditor,
  );
  behaviorShim.specify(".CodeMirror", "codemirror", 37, registerResizer);
}

export default { init };
