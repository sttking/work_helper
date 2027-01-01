// The preload of the window that shows the remote quring console. It exposes `window.quringNative`
// (contracts/src/native.ts) and nothing else: no shell, no files, no credentials — `workspace.style` only passes the
// console's colours to the app's own panels, `downloads` which download link was just clicked and which file the page reads to save,
// `asks` what the app's own windows ask now, in words, `serverSpace` where to draw 서버's work space and which host's tab to bring forward — the page never reaches the space's sessions — `remoteDirs` which conversation's 원격 서버 picker to open,
// and they return nothing — as do the members an extension adds
// (preload/extension.ts), which may only add names the shell has not, and reach the main process on `ext:` channels. contextIsolation and the sandbox are
// on, so this file runs with nothing but `contextBridge` and `ipcRenderer`, and the page sees only the functions below.
import { contextBridge, ipcRenderer } from "electron";
import type { NativeAskRead, NativeAskWindow, NativeMarked, NativeWritten, NativeAsks, NativeAttention, NativeDictateEvent, NativeNotice, NativeVoiceEvent, QuringNative, UpdateWaiting } from "@contracts/native";
import { extendBridge } from "../core/bridgeExtension";
import { parseDrafts } from "../core/drafts";
import { restartsByItself } from "../core/idleUpdate";
import { type BridgeInfo, WebChannel } from "../shared/web";
import { BRIDGE_EXTENSIONS } from "./extension";
import { watchLanguage } from "./pageLanguage";
import { watchTheme } from "./theme";

const info = ipcRenderer.sendSync(WebChannel.info) as BridgeInfo | null;

// The question the app asks before it restarts into a new version. No answer from the page — an older console, a page that is
// not the console — counts as text held: the app then waits for the person.
let holdsText: (() => boolean) | null = null;
ipcRenderer.on(WebChannel.unsentAsk, (_e, n: number) => {
  let held = true;
  try {
    held = holdsText === null || holdsText() !== false;
  } catch {
    // The page's own failure: held.
  }
  ipcRenderer.send(WebChannel.unsentAnswer, n, held);
});
// The app is about to search the page. The key reaches the console only when it was pressed there — not in a canvas's frame, in the
// find bar or on the menu — so it is told by an event of its own, which it answers before `dispatchEvent` returns.
let field: HTMLElement | null = null;
ipcRenderer.on(WebChannel.findDraw, (_e, n: number) => {
  window.dispatchEvent(new Event("quring:find"));
  // Chromium starts from the caret each time the search comes back to this frame from a canvas's: with one left in the message box
  // it went round the last matches and never reached those above it.
  const at = document.activeElement;
  if (at instanceof HTMLElement && at !== document.body && at.tagName !== "IFRAME") {
    field = at;
    at.blur();
  }
  ipcRenderer.send(WebChannel.findDrawn, n);
});
ipcRenderer.on(WebChannel.findEnd, (_e, stays: boolean) => {
  window.dispatchEvent(new Event("quring:find-end"));
  if (!stays && field?.isConnected) field.focus({ preventScroll: true });
  field = null;
});
// Ctrl+W. The console takes it by `preventDefault`, before `dispatchEvent` returns; one that does not know the event leaves it.
ipcRenderer.on(WebChannel.closeTabAsk, (_e, n: number) => {
  const took = !window.dispatchEvent(new Event("quring:close-tab", { cancelable: true }));
  ipcRenderer.send(WebChannel.closeTabAnswer, n, took);
});
const byItself = restartsByItself(process.platform);
const unsent = (ask: () => boolean) => {
  if (typeof ask === "function") holdsText = ask;
};

// The text of the conversations' inputs, carried over that restart. A page that never gave it has none.
let givesDrafts: (() => unknown) | null = null;
ipcRenderer.on(WebChannel.draftsAsk, (_e, n: number) => {
  let drafts: Record<string, string> = {};
  try {
    drafts = parseDrafts(givesDrafts?.());
  } catch {
    // The page's own failure: nothing to keep.
  }
  ipcRenderer.send(WebChannel.draftsAnswer, n, drafts);
});
const drafts = {
  give: (ask: () => Record<string, string>) => {
    if (typeof ask === "function") givesDrafts = ask;
  },
  take: () => parseDrafts(ipcRenderer.sendSync(WebChannel.draftsTake)),
};

// A file the page reads itself before it saves it. Any console window's: a restart ends it in each of them.
const ownReads = {
  coming(key: string, name: string) {
    if (typeof key === "string" && key.length <= 64) ipcRenderer.send(WebChannel.downloadComing, key, typeof name === "string" ? name.substring(0, 255) : "");
  },
  came(key: string, url: string | null) {
    if (typeof key === "string" && key.length <= 64) ipcRenderer.send(WebChannel.downloadCame, key, typeof url === "string" && url.length <= 4096 ? url : null);
  },
};

// A console window besides the main one is only a page: the platform and the version, the files it reads to save, and a notify and an attention that
// do nothing — the main window's page already rings and counts, and this one's `away` would ring it a second time.
if (info?.secondary && location.origin === info.serverOrigin) {
  const bridge: QuringNative = { platform: "desktop", version: info.version, notify() {}, attention() {}, downloads: { expect() {}, ...ownReads }, update: { byItself, onWaiting() {}, restart() {}, unsent, drafts } };
  extendBridge(bridge, BRIDGE_EXTENSIONS, info.extension, (channel, args) => ipcRenderer.send(channel, ...args), (m) => console.error(`[quringNative] ${m}`));
  contextBridge.exposeInMainWorld("quringNative", bridge);
  watchTheme((style) => ipcRenderer.send(WebChannel.workspaceStyle, style));
  watchLanguage((language) => ipcRenderer.send(WebChannel.language, language));
}
// Only the server's own pages get the bridge (the main process refuses other senders as well).
else if (info && location.origin === info.serverOrigin) {
  const str = (v: unknown) => (typeof v === "string" ? v : "");
  const bridge: QuringNative = {
    platform: "desktop",
    version: info.version,
    notify(n: NativeNotice) {
      ipcRenderer.send(WebChannel.notify, {
        title: str(n?.title),
        body: str(n?.body),
        url: str(n?.url),
        ...(typeof n?.tag === "string" ? { tag: n.tag } : {}),
      });
    },
    attention(a: NativeAttention) {
      ipcRenderer.send(WebChannel.attention, {
        notices: Number(a?.notices) | 0,
        chat: !!a?.chat,
        away: !!a?.away,
        grew: !!a?.grew,
      });
    },
  };
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
  bridge.workspace = {
    style(st) {
      const tokens: Record<string, string> = {};
      for (const [k, v] of Object.entries(st?.tokens ?? {})) if (typeof v === "string") tokens[String(k)] = v;
      ipcRenderer.send(WebChannel.workspaceStyle, { scheme: st?.scheme === "dark" ? "dark" : "light", tokens });
    },
  };
  bridge.downloads = {
    expect(url: string, name: string) {
      // The address and the name only; the app checks the address is the server's and shows it in its own panel.
      if (typeof url === "string" && url.length <= 4096) ipcRenderer.send(WebChannel.downloadExpect, url, str(name).substring(0, 255));
    },
    ...ownReads,
  };
  const hostName = (v: unknown) => (typeof v === "string" && v.length > 0 && v.length <= 255 ? v : null);
  bridge.serverSpace = {
    show(rect) {
      ipcRenderer.send(WebChannel.spaceShow, { x: num(rect?.x), y: num(rect?.y), width: num(rect?.width), height: num(rect?.height) });
    },
    hide() {
      ipcRenderer.send(WebChannel.spaceHide);
    },
    open(host: string) {
      // A host's name only; the app reads the host's row from the server and decides whether and how to connect.
      const h = hostName(host);
      if (h) ipcRenderer.send(WebChannel.spaceOpen, h);
    },
    style(st) {
      const tokens: Record<string, string> = {};
      for (const [k, v] of Object.entries(st?.tokens ?? {})) if (typeof v === "string") tokens[String(k)] = v;
      ipcRenderer.send(WebChannel.spaceStyle, { scheme: st?.scheme === "dark" ? "dark" : "light", tokens });
    },
  };
  let waiting = info.updateWaiting;
  const told: ((version: string | null, holds?: readonly string[]) => void)[] = [];
  ipcRenderer.on(WebChannel.updateWaiting, (_e, now: UpdateWaiting | null) => {
    waiting = now;
    for (const cb of told) cb(now?.version ?? null, now?.holds ?? []);
  });
  bridge.update = {
    byItself,
    onWaiting(cb) {
      if (typeof cb !== "function") return;
      told.push(cb);
      cb(waiting?.version ?? null, waiting?.holds ?? []);
    },
    updated: info.updated,
    restart() {
      ipcRenderer.send(WebChannel.updateRestart);
    },
    unsent,
    drafts,
  };
  bridge.asks = {
    now: () => ipcRenderer.invoke(WebChannel.asksNow) as Promise<NativeAsks>,
    read: (id) => ipcRenderer.invoke(WebChannel.asksRead, id) as Promise<NativeAskWindow[]>,
    readForAgent: () => ipcRenderer.invoke(WebChannel.asksReadForAgent) as Promise<NativeAskRead[]>,
    mark: (id, button) => ipcRenderer.invoke(WebChannel.asksMark, id, str(button)) as Promise<NativeMarked>,
    write: (id, text) => ipcRenderer.invoke(WebChannel.asksWrite, id, str(text)) as Promise<NativeWritten>,
  };
  const heard: ((e: NativeVoiceEvent) => void)[] = [];
  ipcRenderer.on(WebChannel.voiceEvent, (_e, event: NativeVoiceEvent) => {
    for (const cb of heard) cb(event);
  });
  bridge.voice = {
    key(key: string) {
      ipcRenderer.send(WebChannel.voiceKey, str(key).substring(0, 64));
    },
    on(cb) {
      if (typeof cb === "function") heard.push(cb);
    },
    show(shown) {
      // Whole: core/voiceShown.ts checks it, and a second list of its fields here would drop the ones it does not name.
      ipcRenderer.send(WebChannel.voiceShow, shown);
    },
    level(level: number) {
      ipcRenderer.send(WebChannel.voiceLevel, num(level));
    },
  };
  if (info.pcSound) bridge.pcSound = true;
  bridge.windowPicture = true;
  if (process.platform === "win32") {
    const told: ((e: NativeDictateEvent) => void)[] = [];
    ipcRenderer.on(WebChannel.dictateEvent, (_e, event: NativeDictateEvent) => {
      for (const cb of told) cb(event);
    });
    bridge.dictate = {
      key(key: string) {
        ipcRenderer.send(WebChannel.dictateKey, str(key).substring(0, 64));
      },
      on(cb) {
        if (typeof cb === "function") told.push(cb);
      },
      level(level: number) {
        ipcRenderer.send(WebChannel.dictateLevel, num(level));
      },
      text(said) {
        ipcRenderer.send(WebChannel.dictateText, { text: str(said?.text), why: str(said?.why) });
      },
    };
  }
  bridge.remoteDirs = {
    pick(sessionId: string) {
      // The conversation only: the app draws the picker, reads the servers and adds the choice itself.
      if (typeof sessionId === "string" && sessionId.length > 0 && sessionId.length <= 128) ipcRenderer.send(WebChannel.remoteDirsPick, sessionId);
    },
  };
  extendBridge(bridge, BRIDGE_EXTENSIONS, info.extension, (channel, args) => ipcRenderer.send(channel, ...args), (m) => console.error(`[quringNative] ${m}`));
  contextBridge.exposeInMainWorld("quringNative", bridge);
  watchTheme((style) => ipcRenderer.send(WebChannel.workspaceStyle, style));
  watchLanguage((language) => ipcRenderer.send(WebChannel.language, language));
}
