// How an extension adds members to `window.quringNative`. The preload that holds the bridge is sandboxed — one bundled file
// with nothing but `contextBridge` and `ipcRenderer` — so an extension joins it when the app is built (preload/extension.ts),
// and gets only what is below: a way to add a member, a way to tell the main process something, and what its main-process
// half chose to say about this person (`ShellExtension.bridgeInfo`).
import type { QuringNative } from "@contracts/native";

/** The channels an extension's bridge members use start with this; the shell's own start with `quring:`. */
export const EXTENSION_CHANNEL_PREFIX = "ext:";

export function isExtensionChannel(channel: unknown): channel is string {
  return typeof channel === "string" && channel.length <= 128 && channel.startsWith(EXTENSION_CHANNEL_PREFIX) && channel.length > EXTENSION_CHANNEL_PREFIX.length;
}

export interface BridgeExtensionContext {
  /** What the extension's main-process half said for this page load (`ShellExtension.bridgeInfo`) — e.g. whether this person has the relay. */
  info: Readonly<Record<string, unknown>>;
  /**
   * Adds one member. The shell's own members are never replaced: a name already on the bridge is refused. Add a member only
   * when `info` says this person may use it — a console tells whether the app has one by its being there.
   */
  add<K extends keyof QuringNative>(name: K, member: NonNullable<QuringNative[K]>): void;
  /** Tells the main process something (`ExtensionContext.onBridge` receives it). Only `ext:` channels go; the page gets nothing back. */
  send(channel: string, ...args: unknown[]): void;
}

export type BridgeExtension = (ctx: BridgeExtensionContext) => void;

/** Runs the extensions on the bridge the shell built. One that throws loses its own members only. */
export function extendBridge(
  bridge: QuringNative,
  extensions: readonly BridgeExtension[],
  info: Readonly<Record<string, unknown>>,
  send: (channel: string, args: unknown[]) => void,
  report: (message: string) => void = () => {},
): void {
  const target = bridge as unknown as Record<string, unknown>;
  const ctx: BridgeExtensionContext = {
    info,
    add(name, member) {
      if (Object.prototype.hasOwnProperty.call(target, name)) {
        report(`bridge member ${String(name)} already exists`);
        return;
      }
      target[name as string] = member;
    },
    send(channel, ...args) {
      if (!isExtensionChannel(channel)) {
        report(`channel ${String(channel)} is not an extension channel`);
        return;
      }
      send(channel, args);
    },
  };
  for (const extend of extensions) {
    try {
      extend(ctx);
    } catch (e) {
      report(`bridge extension failed: ${e instanceof Error ? e.message : String(e)}`);
    }
  }
}
