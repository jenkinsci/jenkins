import { expect, it, vi } from "vitest";

it("selects the clicked section and makes the final sections reachable by scrolling", async () => {
  const titles = [
    "General",
    "Source Code Management",
    "Triggers",
    "Environment",
    "Build Steps",
    "Post-build Actions",
  ];
  const positions = [0, 200, 400, 1000, 1450, 1650];
  const heights = [100, 150, 500, 400, 140, 100];
  let scrollY = 0;
  const scrollDescriptor = Object.getOwnPropertyDescriptor(window, "scrollY");
  const heightDescriptor = Object.getOwnPropertyDescriptor(
    window,
    "innerHeight",
  );
  const pageDescriptor = Object.getOwnPropertyDescriptor(
    document.documentElement,
    "scrollHeight",
  );
  const windowListeners = vi.spyOn(window, "addEventListener");
  const documentListeners = vi.spyOn(document, "addEventListener");

  try {
    document.body.innerHTML = `<div id="tasks"></div><div class="config-table">
      <div class="jenkins-app-bar" data-index="0"><h2>${titles[0]}</h2></div>
      ${titles
        .slice(1)
        .map(
          (title, i) =>
            `<section class="jenkins-section" data-index="${i + 1}"><h2 class="jenkins-section__title">${title}</h2></section>`,
        )
        .join("")}
      </div>`;
    Object.defineProperty(window, "scrollY", {
      configurable: true,
      get: () => scrollY,
    });
    Object.defineProperty(window, "innerHeight", {
      configurable: true,
      value: 800,
    });
    Object.defineProperty(document.documentElement, "scrollHeight", {
      configurable: true,
      value: 2000,
    });
    document.querySelectorAll("[data-index]").forEach((element) => {
      Object.defineProperty(element, "offsetHeight", {
        value: heights[Number(element.dataset.index)],
      });
    });
    vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(
      function () {
        const index = Number(this.closest("[data-index]").dataset.index);
        return { top: positions[index] - scrollY };
      },
    );
    const scrollToSpy = vi
      .spyOn(window, "scrollTo")
      .mockImplementation(({ top }) => {
        scrollY = Math.max(0, Math.min(1200, top));
        document.dispatchEvent(new Event("scroll"));
      });

    await import("@/section-to-sidebar-items");
    window.dispatchEvent(new Event("load"));
    const buttons = document.querySelectorAll(".task-link");
    const active = () =>
      document
        .querySelector(".task-link--active .task-link-text")
        .textContent.trim();
    expect(active()).toBe("General");
    buttons[4].click();
    expect(active()).toBe("Build Steps");
    // Unrelated key presses, editable-field scroll keys, or pointer clicks do not cancel the clicked selection.
    document.dispatchEvent(new KeyboardEvent("keydown", { key: "a" }));
    document.dispatchEvent(new Event("pointerdown"));
    const input = document.createElement("input");
    document.body.appendChild(input);
    input.dispatchEvent(
      new KeyboardEvent("keydown", { key: "ArrowDown", bubbles: true }),
    );
    input.remove();
    expect(active()).toBe("Build Steps");
    // Scrolling at the page boundary immediately updates the highlight.
    document.dispatchEvent(new Event("wheel"));
    expect(active()).toBe("Post-build Actions");
    // Interrupting an in-progress smooth scroll before reaching the target clears the override.
    scrollToSpy.mockImplementation(({ top }) => {
      scrollY = Math.max(0, Math.min(1200, top));
    });
    scrollY = 0;
    document.dispatchEvent(new Event("scroll"));
    expect(active()).toBe("General");
    buttons[4].click();
    expect(active()).toBe("Build Steps");
    scrollY = 500;
    document.dispatchEvent(new Event("scroll"));
    expect(active()).toBe("Build Steps");
    scrollY = 0;
    document.dispatchEvent(new Event("scroll"));
    expect(active()).toBe("General");
    // Finishing a smooth scroll away from its target via scrollend also clears the override.
    buttons[4].click();
    expect(active()).toBe("Build Steps");
    scrollY = 0;
    document.dispatchEvent(new Event("scrollend"));
    expect(active()).toBe("General");
    // Reaching the target and then scrolling away resumes normal selection.
    buttons[5].click();
    expect(active()).toBe("Post-build Actions");
    scrollY = 1200;
    document.dispatchEvent(new Event("scroll"));
    scrollY = 1100;
    document.dispatchEvent(new Event("scroll"));
    expect(active()).toBe("Build Steps");
    document.dispatchEvent(new Event("wheel"));
    scrollY = 1200;
    document.dispatchEvent(new Event("scroll"));
    expect(active()).toBe("Post-build Actions");
  } finally {
    for (const [type, listener, options] of windowListeners.mock.calls) {
      window.removeEventListener(type, listener, options);
    }
    for (const [type, listener, options] of documentListeners.mock.calls) {
      document.removeEventListener(type, listener, options);
    }
    for (const [object, key, descriptor] of [
      [window, "scrollY", scrollDescriptor],
      [window, "innerHeight", heightDescriptor],
      [document.documentElement, "scrollHeight", pageDescriptor],
    ]) {
      if (descriptor) {
        Object.defineProperty(object, key, descriptor);
      } else {
        delete object[key];
      }
    }
    vi.restoreAllMocks();
    document.body.innerHTML = "";
  }
});
