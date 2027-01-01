// A page of the app's own starts with the bridge its own preload gives it and no other. When its script stops on the way, the page
// stands there unfilled — and with the title bar's, the window's buttons stay in the colours the window was opened with.
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { TITLE_BAR } from "../src/core/frame";
import type { TitleBarState } from "../src/shared/titlebar";

const DARK = "rgb(30, 30, 30)";
const LIGHT = "rgb(255, 255, 255)";
const DARK_BUTTONS = { color: "#1e1e1e", symbolColor: "#f3f4f6", height: TITLE_BAR };
const LIGHT_BUTTONS = { color: "#ffffff", symbolColor: "#1f2937", height: TITLE_BAR };

type Listener = (...args: unknown[]) => void;
const electron = vi.hoisted(() => ({ ipc: new Map<string, (...args: unknown[]) => void>(), windows: [] as unknown[], dark: false }));

vi.mock("electron", () => {
  const contents = () => ({
    on: () => undefined,
    once: () => undefined,
    send: vi.fn(),
    loadFile: async () => undefined,
    setWindowOpenHandler: () => undefined,
    isDestroyed: () => false,
    isFocused: () => false,
    focus: () => undefined,
  });
  class BrowserWindow {
    webContents = contents();
    contentView = { addChildView: () => undefined, on: () => undefined };
    buttons: unknown;
    constructor(o: { titleBarOverlay: unknown }) {
      this.buttons = o.titleBarOverlay;
      electron.windows.push(this);
    }
    setTitleBarOverlay(o: unknown) {
      this.buttons = o;
    }
    setBackgroundColor() {}
    getContentSize() {
      return [1200, 800];
    }
    isDestroyed() {
      return false;
    }
    isFocused() {
      return true;
    }
    isFullScreen() {
      return false;
    }
    on() {}
    once() {}
  }
  return {
    app: { on: () => undefined },
    BrowserWindow,
    ipcMain: { on: (channel: string, cb: Listener) => electron.ipc.set(channel, cb) },
    Menu: {},
    nativeTheme: {
      get shouldUseDarkColors() {
        return electron.dark;
      },
    },
    session: { fromPartition: () => ({}) },
    systemPreferences: {},
    WebContentsView: class {
      webContents = contents();
      setBounds() {}
    },
  };
});
vi.mock("../src/main/config", () => ({ LOCAL_PARTITION: "local" }));
vi.mock("../src/core/product", () => ({ productName: () => "Acme", setServerName: () => false }));

/** As much of a page as the scripts touch while they start. Its ground is the theme's, as tokens.css has it. */
function page(bridge: Record<string, unknown>) {
  const root = { dataset: {} as Record<string, string>, style: { setProperty: () => undefined, removeProperty: () => undefined } };
  const element = () => ({ textContent: "", style: {}, hidden: false, addEventListener: () => undefined, setAttribute: () => undefined });
  const elements = new Map<string, ReturnType<typeof element>>();
  vi.stubGlobal("window", bridge);
  vi.stubGlobal("location", { search: "?product=Acme&lang=ko" });
  vi.stubGlobal("NodeFilter", { SHOW_TEXT: 4 });
  vi.stubGlobal("matchMedia", () => ({ addEventListener: () => undefined }));
  vi.stubGlobal("getComputedStyle", () => ({ backgroundColor: root.dataset["theme"] === "dark" ? DARK : LIGHT }));
  vi.stubGlobal("document", {
    documentElement: root,
    body: { classList: { toggle: () => undefined } },
    addEventListener: () => undefined,
    querySelectorAll: () => [],
    createTreeWalker: () => ({ nextNode: () => null }),
    getElementById: (id: string) => {
      if (!elements.has(id)) elements.set(id, element());
      return elements.get(id);
    },
  });
  return elements;
}

// The first import of the app's code is compiled while the test runs, which on a busy runner takes longer than a test is given.
vi.setConfig({ testTimeout: 30_000 });

beforeEach(() => {
  vi.resetModules();
  electron.ipc.clear();
  electron.windows.length = 0;
  electron.dark = false;
});
afterEach(() => vi.unstubAllGlobals());

/** The app started anew on a console in `scheme`: the window, its title bar's own script, and what goes between the two. */
async function started(scheme: "light" | "dark") {
  const { framed, paintFrame } = await import("../src/main/frame");
  const { page: console_, win } = framed({});
  const bar = win.webContents as unknown as { send: ReturnType<typeof vi.fn> };
  let told: (s: TitleBarState) => void = () => undefined;
  bar.send.mockImplementation((_channel: string, s: TitleBarState) => told(s));
  const elements = page({
    quringTitleBar: {
      ground: (colour: string) => electron.ipc.get("quring:titlebar-ground")!({ sender: bar, senderFrame: { parent: null, url: "file:///titlebar.html" } }, colour),
      onState: (cb: typeof told) => (told = cb),
      onToUpdate: () => undefined,
      onLanguage: () => undefined,
    },
  });
  await import("../src/renderer/titlebar");
  const theme = (to: "light" | "dark") => paintFrame(console_, { scheme: to, tokens: {} });
  theme(scheme);
  return { win: win as unknown as { buttons: unknown }, theme, name: () => elements.get("name")!.textContent };
}

// Rule: SHL-C23
it("colours the window's buttons after a dark console when the app starts on a light PC, and names the window", async () => {
  const { win, name } = await started("dark");
  expect(win.buttons).toEqual(DARK_BUTTONS);
  expect(name()).toBe("Acme");
});

it("colours them again whenever the console's theme changes", async () => {
  const { win, theme } = await started("light");
  expect(win.buttons).toEqual(LIGHT_BUTTONS);
  theme("dark");
  expect(win.buttons).toEqual(DARK_BUTTONS);
  theme("light");
  expect(win.buttons).toEqual(LIGHT_BUTTONS);
});

it("lets the voice read a page that asks the person something", async () => {
  const onEye = vi.fn();
  page({ quringLocal: { onEye } });
  await import("../src/renderer/dom");
  expect(onEye).toHaveBeenCalledOnce();
});
