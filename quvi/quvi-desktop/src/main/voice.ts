// The voice of the console in the rest of the PC: its key while the person is in another window, and a small window that shows what
// the voice does there. The console's page holds the microphone and the talk; this only tells it of the key, and draws what it says.
import path from "node:path";
import { BrowserWindow, globalShortcut, ipcMain, type IpcMainEvent, screen, session } from "electron";
import type { NativeVoiceEvent, NativeVoiceShown } from "@contracts/native";
import { KeyElsewhere, KeyElsewhereOnMac, KeyHere, parseVoiceKey, type Phase, type VoiceKey } from "../core/voiceKey";
import { orbOf, parseVoiceShown, type Spoken, viewOf, viewOfSpoken, voicePlace, voiceResized, voiceSize } from "../core/voiceShown";
import { VoiceChannel, type VoiceDrawn } from "../shared/voice";
import { WebChannel } from "../shared/web";
import { LOCAL_PARTITION } from "./config";
import { watchModifiers } from "./macModifiers";
import type { MainWindow } from "./window";
import { keepLanguage, pageWords } from "./language";

export class Voice {
  private key: VoiceKey | null = null;
  private here: KeyHere | null = null;
  private elsewhere: KeyElsewhere | KeyElsewhereOnMac = new KeyElsewhere((what) => this.phase(what, true));
  private registered: string | null = null;
  private taken = false;
  private shown: NativeVoiceShown | null = null;
  /** What is spoken into another window: drawn before the voice, wherever the person is. */
  private spoken: Spoken | null = null;
  private pressed: (what: "end" | "copy") => void = () => {};
  private small: BrowserWindow | null = null;
  /** The small window's logo is held down. */
  private logoHeld = false;
  private drawn = false;
  /** The height it was given last: what a scaled screen gives back can be a pixel off. */
  private height = 0;
  private theme: unknown = null;

  constructor(private readonly window: MainWindow, private readonly platform: NodeJS.Platform = process.platform) {
    const { win, webContents: page } = window;
    // Never stopped here: Chromium then keeps the rest of the stroke too, and its end would not be told. The page stops it.
    page.on("before-input-event", (_e, input) => this.here?.feed(input));
    // The page and not the window: the window also holds the app's own views (서버's terminals, an approval), whose keys the page never
    // sees. There the key is the system's, as in another window, so that it neither types in a terminal nor presses a button.
    page.on("focus", () => this.moved());
    page.on("blur", () => this.moved());
    win.on("focus", () => this.moved());
    win.on("blur", () => this.moved());
    for (const ev of ["minimize", "hide", "show", "restore"] as const) win.on(ev as "show", () => this.place());
    // A page that is loaded anew has no voice, and says its key again. Not at the start of a navigation: one that becomes a download or
    // opens in the system browser leaves the page as it is, and it would not say its key again.
    page.on("did-navigate", () => this.reset());
    page.on("did-fail-load", (_e, code, _desc, _url, isMainFrame) => {
      if (isMainFrame && code !== -3 /* ERR_ABORTED */) this.reset();
    });
    page.on("render-process-gone", () => this.reset());
    ipcMain.on(VoiceChannel.press, (e, what: unknown) => {
      if (!this.fromSmall(e)) return;
      if (this.spoken) {
        if (what === "end" || what === "copy") this.pressed(what);
      } else if (what === "end") this.tell({ what });
      else if (what === "mic") this.tellPressed({ what });
      else if (what === "down") this.phase(what, true);
      else if (what === "held") this.holdLogo();
      else if (what === "up") this.letGoLogo();
      else if (what === "open") window.show();
      else if (what === "waits") {
        window.show();
        this.tell({ what });
      } else this.goTo(what);
    });
  }

  /** The key the page names; empty for none. */
  setKey(raw: unknown): void {
    const key = typeof raw === "string" ? parseVoiceKey(raw) : null;
    this.here?.letGo();
    this.elsewhere.letGo();
    this.unregister();
    this.key = key;
    this.here = key && new KeyHere(key, (what) => this.phase(what, false));
    // F9 alone has no modifier to watch: there it stays a tap.
    if (this.platform === "darwin" && key) {
      const tell = (what: Phase) => this.phase(what, true);
      this.elsewhere = key.ctrl || key.alt || key.meta ? new KeyElsewhereOnMac(tell, (saw) => watchModifiers(key, saw)) : new KeyElsewhere(tell);
    }
    // Tried at once, so that a key another program has is said when it is chosen and not when it is missed.
    const taken = key !== null && !this.register(key);
    if (taken || this.taken) this.tell({ what: "taken", taken });
    this.taken = taken;
    this.listenElsewhere();
  }

  show(raw: unknown): void {
    this.shown = parseVoiceShown(raw);
    const { webContents: page } = this.window;
    // Hidden, a page's timers are slowed down, and the voice's turns with them.
    if (!page.isDestroyed()) page.setBackgroundThrottling(this.shown === null && this.spoken === null);
    this.place();
  }

  /** What is spoken into another window (main/dictate.ts), or null when there is nothing to show of it. */
  dictation(spoken: Spoken | null): void {
    if (spoken) this.letGoLogo();
    this.spoken = spoken;
    this.show(this.shown);
  }

  onDictation(pressed: (what: "end" | "copy") => void): void {
    this.pressed = pressed;
  }

  level(raw: unknown): void {
    if (typeof raw === "number" && this.small?.isVisible()) this.small.webContents.send(VoiceChannel.level, Math.max(0, Math.min(1, raw)));
  }

  /** The console's colours. */
  style(style: unknown): void {
    this.theme = style;
    if (this.drawn) this.small?.webContents.send(VoiceChannel.style, style);
  }

  close(): void {
    this.reset();
    this.small?.destroy();
  }

  private reset(): void {
    // The page that heard of the hold is gone: to the next one its end would be a tap.
    this.logoHeld = false;
    this.setKey("");
    this.show(null);
  }

  private phase(what: Phase, elsewhere: boolean): void {
    const { webContents: page } = this.window;
    if (page.isDestroyed()) return;
    if (!elsewhere || what !== "down") return this.tell({ what });
    this.tellPressed({ what });
  }

  private holdLogo(): void {
    if (!this.small?.isVisible()) return;
    this.logoHeld = true;
    this.phase("held", true);
  }

  /** Told once for each hold: an end without one is a tap to the page. */
  private letGoLogo(): void {
    if (!this.logoHeld) return;
    this.logoHeld = false;
    this.phase("up", true);
  }

  private tellPressed(event: NativeVoiceEvent): void {
    const { webContents: page } = this.window;
    if (page.isDestroyed()) return;
    // A browser starts a sound only for a press in the page. This one was the person's, but the page did not see it.
    void page.executeJavaScript("0", true).catch(() => undefined).then(() => this.tell(event));
  }

  /** To a conversation the window has a line for, and to no other. */
  private goTo(what: unknown): void {
    const work = typeof what === "object" && what !== null ? (what as { work?: unknown }).work : undefined;
    const { running = [], ended = null } = this.shown?.view ?? {};
    const line = [...running, ...(ended ? [ended] : [])].find(({ id }) => id === work);
    if (!line) return;
    this.window.show();
    this.tell({ what: "work", work: line.id });
  }

  private tell(event: NativeVoiceEvent): void {
    const { webContents: page } = this.window;
    if (!page.isDestroyed()) page.send(WebChannel.voiceEvent, event);
  }

  /** The keyboard came to the page or left it. */
  private moved(): void {
    // A key that is down as the person moves: its end belongs to the press that began where they were.
    if (this.onPage()) this.elsewhere.letGo();
    else this.here?.letGo();
    this.listenElsewhere();
    this.place();
  }

  private onPage(): boolean {
    const { win, webContents: page } = this.window;
    return !win.isDestroyed() && !page.isDestroyed() && win.isFocused() && page.isFocused();
  }

  // With the keyboard on the page the key is read there, with its true end.
  private listenElsewhere(): void {
    if (this.window.win.isDestroyed()) return;
    if (this.key === null || this.onPage()) this.unregister();
    else {
      const taken = !this.register(this.key);
      if (taken !== this.taken) this.tell({ what: "taken", taken });
      this.taken = taken;
    }
  }

  private register({ accelerator }: VoiceKey): boolean {
    if (this.registered === accelerator) return true;
    let ok = false;
    try {
      ok = globalShortcut.register(accelerator, () => this.elsewhere.pressed());
    } catch {
      // Not a key this system can give.
    }
    this.registered = ok ? accelerator : null;
    return ok;
  }

  private unregister(): void {
    if (this.registered !== null) globalShortcut.unregister(this.registered);
    this.registered = null;
  }

  private fromSmall(e: IpcMainEvent): boolean {
    const f = e.senderFrame;
    return !!this.small && e.sender === this.small.webContents && !!f && f.parent === null && f.url.startsWith("file:");
  }

  /** Shows the small window while the voice is on and the person is elsewhere, and draws what it shows. */
  private place(): void {
    const { win } = this.window;
    const drawn: VoiceDrawn | null = this.spoken ? { orb: orbOf(this.spoken), view: viewOfSpoken(this.spoken) } : this.shown && { orb: orbOf(this.shown), view: viewOf(this.shown) };
    if (drawn === null || win.isDestroyed() || (this.spoken === null && win.isFocused() && !win.isMinimized() && win.isVisible())) {
      // Hidden, it does not learn that the logo is let go.
      this.letGoLogo();
      this.small?.hide();
      return;
    }
    const size = voiceSize(drawn.view);
    const small = this.ensure(size);
    if (!this.drawn) return;
    // The room first, so that no line is left out for a moment.
    if (small.isVisible()) {
      if (this.height !== size.height) {
        this.height = size.height;
        const at = small.getBounds();
        small.setBounds(voiceResized(at, screen.getDisplayMatching(at).workArea, size));
      }
      small.webContents.send(VoiceChannel.state, drawn);
      return;
    }
    this.height = size.height;
    small.setBounds(voicePlace(screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea, size));
    small.webContents.send(VoiceChannel.state, drawn);
    // Never `show`: that would take the keyboard from what the person writes in.
    small.showInactive();
  }

  private ensure(size: { width: number; height: number }): BrowserWindow {
    if (this.small && !this.small.isDestroyed()) return this.small;
    const small = new BrowserWindow({
      ...size,
      show: false,
      frame: false,
      transparent: true,
      hasShadow: false,
      resizable: false,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: true,
      alwaysOnTop: true,
      // A press on its buttons leaves the keyboard where it is.
      focusable: false,
      ...(this.platform === "darwin" ? { type: "panel" } : {}),
      webPreferences: {
        session: session.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "voice.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
      },
    });
    this.small = small;
    this.drawn = false;
    small.setAlwaysOnTop(true, "screen-saver");
    // ⚠ Without `skipTransformProcessType` Electron takes the whole app out of the Dock for the window to stand over a full-screen
    // program, and nothing puts it back. A panel stands there without it.
    if (this.platform === "darwin") small.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true, skipTransformProcessType: true });
    const wc = small.webContents;
    wc.on("will-navigate", (e) => e.preventDefault());
    wc.setWindowOpenHandler(() => ({ action: "deny" }));
    wc.on("render-process-gone", () => this.letGoLogo());
    wc.on("did-finish-load", () => {
      this.drawn = true;
      if (this.theme) wc.send(VoiceChannel.style, this.theme);
      this.place();
    });
    small.on("closed", () => {
      if (this.small === small) this.small = null;
    });
    keepLanguage(small.webContents);
    void small.loadFile(path.join(__dirname, "static", "voice.html"), { query: pageWords() }).catch(() => undefined);
    return small;
  }
}
