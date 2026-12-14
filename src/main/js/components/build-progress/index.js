import behaviorShim from "@/util/behavior-shim";

const SVG_NAMESPACE = "http://www.w3.org/2000/svg";
const RING_ATTRIBUTE = "data-build-progress-ring";
const STROKE_WIDTH = 50;
const CENTER = 256;
const POLL_INTERVAL = 5000;

const lastProgress = new Map();

function parseProgress(progress) {
  const percentage = Number.parseFloat(progress);
  if (!Number.isFinite(percentage) || percentage < 0) {
    return undefined;
  }

  return Math.min(100, percentage);
}

function getIconColor(icon) {
  return (
    icon.querySelector(".app-status-icon-running")?.getAttribute("fill") ||
    icon.querySelector("circle[stroke]")?.getAttribute("stroke") ||
    "currentColor"
  );
}

function getIconRadius(icon) {
  const borderRadius = Number.parseFloat(
    icon.querySelector("circle[stroke]")?.getAttribute("r"),
  );
  if (Number.isFinite(borderRadius)) {
    return borderRadius;
  }

  const radii = Array.from(icon.querySelectorAll("circle"))
    .map((circle) => Number.parseFloat(circle.getAttribute("r")))
    .filter(Number.isFinite);

  return Math.max.apply(null, radii.concat(250));
}

function setRingProgress(ring, radius, percentage) {
  const circumference = 2 * Math.PI * radius;
  const offset = circumference - (percentage / 100) * circumference;
  ring.style.strokeDasharray = circumference;
  ring.style.strokeDashoffset = offset;
}

function renderRing(icon, percentage) {
  const radius = getIconRadius(icon);
  const ring = document.createElementNS(SVG_NAMESPACE, "circle");
  ring.setAttribute(RING_ATTRIBUTE, "true");
  ring.setAttribute("cx", CENTER);
  ring.setAttribute("cy", CENTER);
  ring.setAttribute("r", radius);
  ring.setAttribute("fill", "none");
  ring.setAttribute("stroke", getIconColor(icon));
  ring.setAttribute("stroke-width", STROKE_WIDTH);
  ring.setAttribute("stroke-linecap", "round");
  ring.style.transform = "rotate(-90deg)";
  ring.style.transformOrigin = "50% 50%";
  ring.style.transition = "var(--standard-transition)";
  setRingProgress(ring, radius, percentage);

  icon.style.overflow = "visible";
  const runningIndicator = icon.querySelector(".app-status-icon-running");
  if (runningIndicator) {
    icon.insertBefore(ring, runningIndicator);
  } else {
    icon.append(ring);
  }

  return { ring, radius };
}

function applyProgress(element) {
  const icon = element.querySelector("svg");
  const percentage = parseProgress(element.dataset.buildProgress);
  if (!icon || percentage === undefined) {
    return;
  }

  const key = element.dataset.buildProgressKey;
  const previous = key ? lastProgress.get(key) : undefined;
  if (key) {
    lastProgress.set(key, percentage);
  }

  const { ring, radius } = renderRing(icon, previous ?? percentage);
  if (previous === undefined || previous === percentage) {
    return;
  }

  requestAnimationFrame(() => {
    requestAnimationFrame(() => setRingProgress(ring, radius, percentage));
  });
}

function replaceIcon(element, responseText) {
  const template = document.createElement("template");
  template.innerHTML = responseText.trim();
  const nextIcon = template.content.querySelector("svg");
  const currentIcon = element.querySelector("svg");
  if (!nextIcon || !currentIcon) {
    return;
  }

  currentIcon.replaceWith(nextIcon);
  behaviorShim.applySubtree(nextIcon, true);
}

function pollProgress(element) {
  const url = element.dataset.buildProgressUrl;

  function poll() {
    if (!element.isConnected) {
      return;
    }

    if (document.hidden) {
      setTimeout(poll, POLL_INTERVAL);
      return;
    }

    fetch(url).then((rsp) => {
      if (!rsp.ok) {
        return;
      }

      if (rsp.headers.get("X-Building") !== "true") {
        delete element.dataset.buildProgress;
        delete element.dataset.buildProgressUrl;
        rsp.text().then((responseText) => replaceIcon(element, responseText));
        return;
      }

      const icon = element.querySelector("svg");
      const ring = icon?.querySelector(`[${RING_ATTRIBUTE}]`);
      const percentage = parseProgress(rsp.headers.get("X-Progress"));
      if (ring && percentage !== undefined) {
        setRingProgress(ring, getIconRadius(icon), percentage);
      }

      setTimeout(poll, POLL_INTERVAL);
    });
  }

  setTimeout(poll, POLL_INTERVAL);
}

function init() {
  behaviorShim.specify(
    "[data-build-progress]",
    "build-progress",
    0,
    (element) => {
      applyProgress(element);
      if (element.dataset.buildProgressUrl) {
        pollProgress(element);
      }
    },
  );
}

export default { init };
