// Where an extension adds members to `window.quringNative` (core/bridgeExtension.ts). Empty in the shell: with no extension
// the console's bridge is the shell's members only. An extension is built into the preload by replacing this module (the
// internal build's bundler alias, scripts/build.mjs) — the shell never imports an extension by name.
import type { BridgeExtension } from "../core/bridgeExtension";

export const BRIDGE_EXTENSIONS: readonly BridgeExtension[] = [];
