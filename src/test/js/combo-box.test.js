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

import { describe, expect, it } from "vitest";
import { matchSuggestions } from "@/components/dropdowns/combo-box";

const values = (items, text) =>
  matchSuggestions(items, text).map((s) => s.value);

const MODELS = [
  "claude-sonnet-5-6",
  "claude-opus-5-6",
  "claude-haiku-5-5",
  "claude-opus-5-5",
];

describe("matchSuggestions", () => {
  it("offers every item when nothing is typed", () => {
    expect(values(MODELS, "  ")).toEqual(MODELS);
  });

  it("matches text anywhere in an item", () => {
    expect(values(MODELS, "opus")).toEqual([
      "claude-opus-5-6",
      "claude-opus-5-5",
    ]);
  });

  it("ignores case", () => {
    expect(values(["Release", "Debug"], "rel")).toEqual(["Release"]);
    expect(values(["release"], "REL")).toEqual(["release"]);
  });

  it("lists items that start with the text first", () => {
    expect(values(["linux-arm64", "arm64", "windows-arm64"], "arm")).toEqual([
      "arm64",
      "linux-arm64",
      "windows-arm64",
    ]);
  });

  it("returns nothing when no item contains the text", () => {
    expect(values(MODELS, "gpt")).toEqual([]);
  });

  it("does not change the items it was given", () => {
    const items = ["b", "ab"];
    matchSuggestions(items, "b");
    expect(items).toEqual(["b", "ab"]);
  });

  describe("items with display names", () => {
    const NAMED = [
      {
        value: "claude-opus-5-6",
        displayName: "Claude Opus 5.6",
        description: "claude-opus-5-6 · 1M context",
      },
      { value: "claude-haiku-5-5", displayName: "Claude Haiku 5.5" },
      "legacy-model",
    ];

    it("matches the display name", () => {
      expect(values(NAMED, "opus 5.6")).toEqual(["claude-opus-5-6"]);
    });

    it("matches the value", () => {
      expect(values(NAMED, "haiku-5")).toEqual(["claude-haiku-5-5"]);
    });

    it("keeps the display name and description", () => {
      expect(matchSuggestions(NAMED, "opus")).toEqual([NAMED[0]]);
    });

    it("mixes plain strings with named items", () => {
      expect(values(NAMED, "")).toEqual([
        "claude-opus-5-6",
        "claude-haiku-5-5",
        "legacy-model",
      ]);
    });

    it("ranks a display name that starts with the text first", () => {
      const items = [
        { value: "b", displayName: "Something Claude" },
        { value: "a", displayName: "Claude Something" },
      ];
      expect(values(items, "claude")).toEqual(["a", "b"]);
    });

    it("skips items it cannot read", () => {
      expect(values([null, 42, { displayName: "no value" }, "ok"], "")).toEqual(
        ["ok"],
      );
    });
  });
});
