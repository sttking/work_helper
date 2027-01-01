import { describe, expect, it } from "vitest";
import { compareVersions, isNewer } from "../src/core/version";

describe("version compare", () => {
  it("orders by major, minor, patch", () => {
    expect(isNewer("1.2.4", "1.2.3")).toBe(true);
    expect(isNewer("1.10.0", "1.9.9")).toBe(true);
    expect(isNewer("2.0.0", "10.0.0")).toBe(false);
    expect(compareVersions("1.2.3", "1.2.3")).toBe(0);
  });
  it("accepts the release tag's v and ignores build metadata", () => {
    expect(compareVersions("v1.2.3", "1.2.3")).toBe(0);
    expect(compareVersions("1.2.3+abc", "1.2.3")).toBe(0);
  });
  it("puts a pre-release before its release", () => {
    expect(isNewer("1.2.3", "1.2.3-rc.1")).toBe(true);
    expect(isNewer("1.2.3-rc.2", "1.2.3-rc.1")).toBe(true);
    expect(isNewer("1.2.3-rc.10", "1.2.3-rc.9")).toBe(true);
    expect(isNewer("1.2.3-rc.1", "1.2.3")).toBe(false);
  });
  it("never calls garbage newer", () => {
    expect(isNewer("latest", "1.0.0")).toBe(false);
    expect(compareVersions("1.2", "1.2.0")).toBeNull();
  });
});
