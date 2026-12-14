import behaviorShim from "@/util/behavior-shim";
import { BUILD_SCHEDULED_EVENT } from "@/components/build-scheduled";

const SVG_NAMESPACE = "http://www.w3.org/2000/svg";
const RING_ATTRIBUTE = "data-build-progress-ring";
const STROKE_WIDTH = 50;
const CENTER = 256;
const POLL_INTERVAL = 5000;
const FAST_POLL_INTERVAL = 1000;
const FAST_POLL_DURATION = 10000;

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

  element.lastProgress = percentage;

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

function updateFromStatus(element, responseText, building, progress) {
  if (responseText !== element.lastStatusResponse) {
    element.lastStatusResponse = responseText;
    replaceIcon(element, responseText);
  }

  const icon = element.querySelector("svg");
  const percentage = parseProgress(progress);
  if (!icon || !building || percentage === undefined) {
    icon?.querySelector(`[${RING_ATTRIBUTE}]`)?.remove();
    element.lastProgress = undefined;
    return;
  }

  const previous = element.lastProgress;
  element.lastProgress = percentage;

  const existingRing = icon.querySelector(`[${RING_ATTRIBUTE}]`);
  if (existingRing) {
    setRingProgress(existingRing, getIconRadius(icon), percentage);
    return;
  }

  const { ring, radius } = renderRing(icon, previous ?? percentage);
  requestAnimationFrame(() => {
    requestAnimationFrame(() => setRingProgress(ring, radius, percentage));
  });
}

function pollProgress(element) {
  const url = element.dataset.buildProgressUrl;
  let pollTimeout;
  let fastPollUntil = 0;

  function schedule() {
    clearTimeout(pollTimeout);
    const interval =
      Date.now() < fastPollUntil ? FAST_POLL_INTERVAL : POLL_INTERVAL;
    pollTimeout = setTimeout(poll, interval);
  }

  function poll() {
    if (!element.isConnected) {
      document.removeEventListener(BUILD_SCHEDULED_EVENT, onBuildScheduled);
      return;
    }

    schedule();

    if (document.hidden) {
      return;
    }

    fetch(url).then((rsp) => {
      if (!rsp.ok) {
        return;
      }

      const building = rsp.headers.get("X-Building") === "true";
      const progress = rsp.headers.get("X-Progress");
      rsp
        .text()
        .then((responseText) =>
          updateFromStatus(element, responseText, building, progress),
        );
    });
  }

  function onBuildScheduled() {
    fastPollUntil = Date.now() + FAST_POLL_DURATION;
    poll();
  }

  document.addEventListener(BUILD_SCHEDULED_EVENT, onBuildScheduled);
  schedule();
}

function init() {
  behaviorShim.specify(
    "[data-build-progress], [data-build-progress-url]",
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
