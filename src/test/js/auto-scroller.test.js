import hudsonBehaviorSource from "../../../war/src/main/webapp/scripts/hudson-behavior.js?raw";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

/** jsdom has no layout, so give the element the sizes a browser would report. */
function setLayout(element, { scrollHeight, clientHeight, scrollTop }) {
  Object.entries({ scrollHeight, clientHeight, scrollTop }).forEach(
    ([name, value]) => {
      Object.defineProperty(element, name, { value, configurable: true });
    },
  );
}

describe("AutoScroller.isSticking", () => {
  const originalInnerHeight = window.innerHeight;

  beforeEach(() => {
    globalThis.Behaviour = {
      register: () => {},
      specify: () => {},
      applySubtree: () => {},
    };
    // indirect eval, so that the functions of the script become globals
    (0, eval)(hudsonBehaviorSource);
    window.innerHeight = 800;
  });

  afterEach(() => {
    window.innerHeight = originalInnerHeight;
    delete document.body.scrollHeight;
    delete document.body.clientHeight;
    delete document.body.scrollTop;
    delete document.documentElement.scrollTop;
  });

  describe("in a container that is smaller than the window", () => {
    function isSticking(scrollTop) {
      const container = document.createElement("div");
      setLayout(container, {
        scrollHeight: 1000,
        clientHeight: 300,
        scrollTop,
      });
      return new AutoScroller(container).isSticking();
    }

    it("sticks at the bottom of the container", () => {
      expect(isSticking(700)).toBe(true);
    });

    it("does not stick when scrolled up in the container", () => {
      // 500px of output is below the visible part, less than the window height
      expect(isSticking(200)).toBe(false);
    });

    it("ignores how far the page itself is scrolled", () => {
      Object.defineProperty(document.documentElement, "scrollTop", {
        value: 700,
        configurable: true,
      });

      expect(isSticking(200)).toBe(false);
    });
  });

  describe("on the page itself", () => {
    function isSticking(scrollTop) {
      setLayout(document.body, {
        scrollHeight: 3000,
        clientHeight: 3000,
        scrollTop: 0,
      });
      Object.defineProperty(document.documentElement, "scrollTop", {
        value: scrollTop,
        configurable: true,
      });
      return new AutoScroller(document.body).isSticking();
    }

    it("sticks at the bottom of the page", () => {
      expect(isSticking(2200)).toBe(true);
    });

    it("does not stick when scrolled up", () => {
      expect(isSticking(1000)).toBe(false);
    });
  });
});
