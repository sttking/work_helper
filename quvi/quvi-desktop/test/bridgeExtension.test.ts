import { describe, expect, it } from "vitest";
import type { QuringNative } from "@contracts/native";
import { type BridgeExtension, extendBridge, isExtensionChannel } from "../src/core/bridgeExtension";

// An extension adds members to `window.quringNative`, but the console's bridge stays what the shell built: the shell's
// members are never replaced, only `ext:` channels reach the main process, and one extension failing leaves the rest.

const shell = (): QuringNative => ({ platform: "desktop", version: "1.0.0", notify() {}, attention() {} });
const run = (extensions: BridgeExtension[], info: Record<string, unknown> = {}) => {
  const bridge = shell();
  const sent: [string, unknown[]][] = [];
  const reports: string[] = [];
  extendBridge(bridge, extensions, info, (c, a) => sent.push([c, a]), (m) => reports.push(m));
  return { bridge: bridge as unknown as Record<string, unknown>, sent, reports };
};

describe("an extension's bridge members", () => {
  it("are added beside the shell's, and only where the extension's own info lets them be", () => {
    const ext: BridgeExtension = (ctx) => {
      if (ctx.info.relay === true) ctx.add("relay" as keyof QuringNative, { available: true } as never);
    };
    expect(run([ext], { relay: true }).bridge.relay).toEqual({ available: true });
    expect(run([ext], { relay: false }).bridge).not.toHaveProperty("relay");
    expect(run([ext]).bridge.platform).toBe("desktop");
  });

  it("never replace a member the shell built", () => {
    const { bridge, reports } = run([(ctx) => ctx.add("notify", (() => {}) as never)]);
    expect(String(bridge.notify)).toBe(String(shell().notify));
    expect(reports).toHaveLength(1);
  });

  it("reach the main process on ext: channels only", () => {
    const { sent, reports } = run([
      (ctx) => {
        ctx.send("ext:remote-dirs-pick", "s1");
        ctx.send("quring:notify", { title: "x" });
        ctx.send("ext:", "empty");
        ctx.send("ext:" + "a".repeat(200));
      },
    ]);
    expect(sent).toEqual([["ext:remote-dirs-pick", ["s1"]]]);
    expect(reports).toHaveLength(3);
    expect(isExtensionChannel("ext:x")).toBe(true);
    expect(isExtensionChannel("quring:info")).toBe(false);
    expect(isExtensionChannel(undefined)).toBe(false);
  });

  it("lose only their own when one throws", () => {
    const { bridge, reports } = run([
      () => {
        throw new Error("boom");
      },
      (ctx) => ctx.add("ssh" as keyof QuringNative, {} as never),
    ]);
    expect(bridge).toHaveProperty("ssh");
    expect(reports).toEqual(["bridge extension failed: boom"]);
  });
});
