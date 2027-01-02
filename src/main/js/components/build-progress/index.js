import behaviorShim from "@/util/behavior-shim";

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

function animateRing(icon, from, to) {
  const { ring, radius } = renderRing(icon, from);
  if (from === to) {
    return;
  }

  requestAnimationFrame(() => {
    requestAnimationFrame(() => setRingProgress(ring, radius, to));
  });
}

function applyProgress(element) {
  const icon = element.querySelector("svg");
  const percentage = parseProgress(element.dataset.buildProgress);
  if (!icon || percentage === undefined) {
    return;
  }

  if (icon.hasAttribute("data-symbol-template")) {
    icon.addEventListener(
      "jenkins:symbol-hydrated",
      () => {
        if (
          element.contains(icon) &&
          element.lastStatusResponse === undefined &&
          !icon.querySelector(`[${RING_ATTRIBUTE}]`)
        ) {
          applyProgress(element);
        }
      },
      { once: true },
    );
    return;
  }

  element.lastProgress = percentage;

  const key = element.dataset.buildProgressKey;
  const previous = key ? lastProgress.get(key) : undefined;
  if (key) {
    lastProgress.set(key, percentage);
  }

  animateRing(icon, previous ?? percentage, percentage);
}

function replaceIcon(element, responseText) {
  if (!responseText.includes("<svg")) {
    return;
  }

  element.innerHTML = responseText.trim();
  behaviorShim.applySubtree(element, false);
}

function updateFromStatus(element, responseText, building, progress) {
  element.dispatchEvent(
    new CustomEvent("jenkins:build-progress", {
      bubbles: true,
      detail: { building, progress },
    }),
  );

  if (building) {
    element.seenBuilding = true;
  } else if (element.seenBuilding && element.dataset.buildProgressJob) {
    element.seenBuilding = false;
    delete element.dataset.buildProgressUrl;
  }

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
    setRingProgress(existingRing, existingRing.getAttribute("r"), percentage);
    return;
  }

  animateRing(icon, previous ?? percentage, percentage);
}

function pollProgress(element, fast) {
  let pollTimeout;
  let inFlight = false;
  let fastPollUntil = fast ? Date.now() + FAST_POLL_DURATION : 0;

  function schedule() {
    clearTimeout(pollTimeout);
    const interval =
      Date.now() < fastPollUntil ? FAST_POLL_INTERVAL : POLL_INTERVAL;
    pollTimeout = setTimeout(poll, interval);
  }

  function poll() {
    const url = element.dataset.buildProgressUrl;
    if (!element.isConnected || !url) {
      document.removeEventListener("jenkins:build-scheduled", onBuildScheduled);
      return;
    }

    schedule();

    if (
      inFlight ||
      (document.hidden && !element.dataset.buildProgressBackground)
    ) {
      return;
    }

    inFlight = true;
    fetch(url)
      .then((rsp) => {
        if (!rsp.ok) {
          return;
        }

        const building = rsp.headers.get("X-Building") === "true";
        const progress = rsp.headers.get("X-Progress");
        return rsp
          .text()
          .then((responseText) =>
            updateFromStatus(element, responseText, building, progress),
          );
      })
      .then(
        () => {
          inFlight = false;
        },
        () => {
          inFlight = false;
        },
      );
  }

  function onBuildScheduled(event) {
    const jobUrl = event.detail?.url;
    const elementJob = element.dataset.buildProgressJob;
    if (jobUrl && elementJob && jobUrl !== elementJob) {
      return;
    }

    fastPollUntil = Date.now() + FAST_POLL_DURATION;
    poll();
  }

  document.addEventListener("jenkins:build-scheduled", onBuildScheduled);
  if (fast) {
    poll();
    return;
  }

  schedule();
}

function startPollingScheduledJob(event) {
  const jobUrl = event.detail?.url;
  if (!jobUrl) {
    return;
  }

  document.querySelectorAll("[data-build-progress-job]").forEach((element) => {
    if (
      element.dataset.buildProgressJob !== jobUrl ||
      element.dataset.buildProgressUrl
    ) {
      return;
    }

    element.dataset.buildProgressUrl = jobUrl + "lastBuild/statusIcon";
    pollProgress(element, true);
  });
}

function init() {
  behaviorShim.specify(
    "[data-build-progress], [data-build-progress-url]",
    "build-progress",
    0,
    (element) => {
      element.seenBuilding = Boolean(element.dataset.buildProgress);
      applyProgress(element);
      if (element.dataset.buildProgressUrl) {
        pollProgress(element);
      }
    },
  );

  document.addEventListener(
    "jenkins:build-scheduled",
    startPollingScheduledJob,
  );
}

export default { init };
