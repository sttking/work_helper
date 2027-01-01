// The main window: the remote quring console in the persistent session partition, behind the narrow preload bridge.
// The window is a resident: closing it hides it (the page stays alive for notifications and badges); the tray's 종료
// quits. Its title bar is the app's own (frame.ts): `win` is the window, `webContents` the console under the bar.
import path from "node:path";
import { app, BrowserWindow, screen, type Session, shell, type WebContents } from "electron";
import { httpOrigin, isLoginPage, isMcpConsentStart, resolveSameOrigin } from "../core/origin";
import { type Bounds, onScreen, type View } from "../core/idleUpdate";
import { SERVER_ORIGIN } from "./config";
import { productName } from "../core/product";
import { appIcon } from "./branding";
import { offerEditMenu } from "./contextMenu";
import { framed } from "./frame";

export interface MainWindowHooks {
  /** A navigation reached the server's login page (`url`): the app's own sign-in screen instead. */
  onLoginPage(url: string): void;
  /** The window was shown again after being hidden. */
  onShown(): void;
}

let quitting = false;
app.on("before-quit", () => {
  quitting = true;
});

let leavingForUpdate = false;
/** The app quits to restart into a new version: the installer is already waiting, so no page may keep a window open. */
export function leaveForUpdate(leaving: boolean): void {
  leavingForUpdate = leaving;
}

/** The size of a console window besides the main one. */
const SECOND_WINDOW = { width: 1100, height: 800 } as const;

export function webPreferences(ses: Session): Electron.WebPreferences {
  return {
    session: ses,
    preload: path.join(__dirname, "preload", "web.js"),
    contextIsolation: true,
    sandbox: true,
    nodeIntegration: false,
    nodeIntegrationInSubFrames: false,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    spellcheck: false,
  };
}

export class MainWindow {
  readonly win: BrowserWindow;
  private readonly page: WebContents;

  constructor(
    ses: Session,
    private readonly hooks: MainWindowHooks,
    /** How it looked before the app restarted into this version; `asked`: the person is there and wants it in front. */
    before: { view: Pick<View, "state" | "maximized" | "bounds">; asked: boolean } | null = null,
  ) {
    const frame = framed({
      width: 1280,
      height: 860,
      ...(before ? placed(before.view.bounds) : {}),
      show: false,
      title: productName(),
      icon: appIcon(),
      webPreferences: webPreferences(ses),
      stays: () => {
        if (!quitting) this.win.hide();
        return !quitting;
      },
      leaving: () => leavingForUpdate,
    });
    this.win = frame.win;
    this.page = frame.page;
    frame.onceDrawn(() => {
      const state = before?.view.state ?? "shown";
      if (state === "hidden") return;
      if (state === "minimized") return this.win.minimize();
      if (before?.view.maximized) this.win.maximize();
      if (before && !before.asked) this.win.showInactive();
      else this.win.show();
    });
    this.win.on("focus", () => this.win.flashFrame(false));
    this.win.on("show", () => this.hooks.onShown());
    guardServerContents(this.page, hooks);
  }

  load(pathOrUrl: string): void {
    const url = resolveSameOrigin(pathOrUrl, SERVER_ORIGIN) ?? SERVER_ORIGIN + "/";
    void this.page.loadURL(url).catch(() => {
      // A failed load (offline, a blocked redirect) leaves the error page; the next show or login loads again.
    });
  }

  /** How it looks now, for the next start (core/idleUpdate.ts). */
  look(): Pick<View, "state" | "maximized" | "bounds" | "url"> {
    return {
      state: this.win.isMinimized() ? "minimized" : this.win.isVisible() ? "shown" : "hidden",
      maximized: this.win.isMaximized(),
      bounds: this.win.getNormalBounds(),
      url: this.page.getURL(),
    };
  }

  show(): void {
    if (this.win.isMinimized()) this.win.restore();
    this.win.show();
    this.win.focus();
  }

  /** Shows the window on `url` (same-origin only), navigating only when it is elsewhere. */
  showAt(url: string): void {
    const target = resolveSameOrigin(url, SERVER_ORIGIN);
    this.show();
    if (target && this.page.getURL() !== target) this.load(target);
  }

  /** The console's page. `win.webContents` is the title bar. */
  get webContents(): WebContents {
    return this.page;
  }
}

/**
 * A console window besides the main one (Ctrl+Shift+N): the same session and navigation rules as the main window's, on
 * the console's root or `path`, a little down and right of `from`. It closes for real — only the main window is a resident — and its bridge is
 * the secondary one (core/bridgeScope.ts).
 */
export function openConsoleWindow(
  ses: Session,
  hooks: Pick<MainWindowHooks, "onLoginPage">,
  from: BrowserWindow | null,
  /** One open before the app restarted into this version: where it was, on what, and behind what the person has up. */
  before: { url: string; bounds: Bounds } | null = null,
  /** The path it opens on; the console's root without one. */
  path = "/",
): BrowserWindow {
  const at = from && !from.isDestroyed() ? from.getBounds() : null;
  const { win, page, onceDrawn } = framed({
    ...SECOND_WINDOW,
    ...(at ? { x: at.x + 32, y: at.y + 32 } : {}),
    ...(before ? { ...placed(before.bounds), show: false } : {}),
    title: productName(),
    icon: appIcon(),
    webPreferences: webPreferences(ses),
    leaving: () => leavingForUpdate,
  });
  guardServerContents(page, hooks);
  if (before) onceDrawn(() => win.showInactive());
  void page.loadURL((before && resolveSameOrigin(before.url, SERVER_ORIGIN)) ?? resolveSameOrigin(path, SERVER_ORIGIN) ?? SERVER_ORIGIN + "/").catch(() => {
    // A failed load (offline, a blocked redirect) leaves the error page; closing the window is the way out.
  });
  return win;
}

/** `b` as a window's place — its size alone when the screen it was on is gone. */
function placed(b: Bounds): Partial<Bounds> {
  const { width, height } = b;
  return onScreen(b, screen.getAllDisplays().map((d) => d.workArea)) ? { x: b.x, y: b.y, width, height } : { width, height };
}

/**
 * The navigation rules of every page on the server's session — the main window and same-origin windows it opens.
 * The top frame stays on the server's origin: the login page becomes the app's sign-in screen, any other address opens
 * in the system browser, and so does an MCP server's consent, which starts on the server but must finish in the browser it
 * started in. window.open is allowed only on the server's origin, with the same locked-down preferences.
 */
export function guardServerContents(contents: WebContents, hooks: Pick<MainWindowHooks, "onLoginPage">): void {
  const steer = (e: Electron.Event, url: string, isMainFrame: boolean) => {
    if (!isMainFrame) return;
    if (isLoginPage(url, SERVER_ORIGIN)) {
      e.preventDefault();
      hooks.onLoginPage(url);
      return;
    }
    if (httpOrigin(url) === SERVER_ORIGIN && !isMcpConsentStart(url, SERVER_ORIGIN)) return;
    e.preventDefault();
    openExternally(url);
  };
  contents.on("will-navigate", (e) => steer(e, e.url, e.isMainFrame));
  contents.on("will-redirect", (e) => steer(e, e.url, e.isMainFrame));
  contents.setWindowOpenHandler(({ url }) => {
    if (httpOrigin(url) === SERVER_ORIGIN && !isLoginPage(url, SERVER_ORIGIN) && !isMcpConsentStart(url, SERVER_ORIGIN)) {
      return {
        action: "allow",
        overrideBrowserWindowOptions: { ...SECOND_WINDOW, webPreferences: webPreferences(contents.session) },
        createWindow: (options) => {
          const { page } = framed({
            ...SECOND_WINDOW,
            title: productName(),
            icon: appIcon(),
            contents: (options as { webContents?: WebContents }).webContents,
            webPreferences: webPreferences(contents.session),
            leaving: () => leavingForUpdate,
          });
          guardServerContents(page, hooks);
          return page;
        },
      };
    }
    openExternally(url);
    return { action: "deny" };
  });
  contents.on("will-prevent-unload", (e) => leavingForUpdate && e.preventDefault());
  offerEditMenu(contents);
}

/** An http(s) address in the system browser; anything else (file:, javascript:, custom schemes) is dropped. */
export function openExternally(url: string): void {
  if (httpOrigin(url) !== null) void shell.openExternal(url);
}
