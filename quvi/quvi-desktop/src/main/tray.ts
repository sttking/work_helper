// The tray resident and the attention signs: the tray menu, the badge (macOS dock, Linux launcher, Windows taskbar
// overlay) and the tray tooltip carry the console's 🔔 count; the taskbar flashes when something new arrives while the
// window is behind (console_push.md I30, ADR 0165 — the native half the web could not do). It lists the agent's calls
// running on this PC now with [지금 모두 중지] (ADR icl2br), and the recent calls that ran without asking,
// each with [물어봤어야 해요] (ADR i0qt3s). [지금 모두 중지] is there for everyone the app links for (ADR rd7pcn §2 (11),
// ADR o4wn7s): it also closes what an extension keeps for a conversation and turns the network through the PC off in all of
// the person's conversations. "등록된 대상 지우기" lists the host:ports approved on this PC for a conversation's network
// through the PC, and what an extension adds to it. "터미널" opens a customer domain's tab in 서버's work space, offered
// once there is one to open. "받아 둔 반입 패키지 보내기" sends a package downloaded here with [내려받기만] (a customer
// whose VPN is a full tunnel), offered while there is one. "호스트 키가 바뀐 서버" stands while a server was refused for its key. A company-internal extension's own rows come in `extra` and
// `forgettable`; the shell draws nothing of them itself. On Windows the app draws the menu in its own look (main/trayMenu.ts), elsewhere
// the system does; an item's `id` names its picture there. "업데이트하고 다시 시작" stands while a new version waits to go in.
import path from "node:path";
import { app, Menu, type MenuItemConstructorOptions, nativeImage, Tray } from "electron";
import type { NativeAttention, WorkspaceStyle } from "@contracts/native";
import type { FlagState } from "../core/recent";
import { CHANGED_KEYS_ROW } from "./hosts/changedKeys";
import type { MainWindow } from "./window";
import { productName } from "../core/product";
import { trayIcon } from "./branding";
import { TrayMenu } from "./trayMenu";
import { say } from "../core/i18n";

export interface TrayActions {
  open(): void;
  /** [다운로드]: the downloads of this run of the app. */
  downloads(): void;
  quit(): void;
  /** Forgets an approval of the network through the PC given on this PC, by its key. */
  forgetPin(key: string): void;
  /**
   * [지금 모두 중지] — stops every call running here, closes what an extension keeps for a conversation, and tells the
   * server to turn the person's network through the PC off.
   */
  stopAll(): void;
  /** [업데이트하고 다시 시작]. */
  restartToUpdate(): void;
  /** [물어봤어야 해요] on a recent call — it ran without asking and should have been asked. */
  flagRecent(id: string): void;
}

export interface TrayState {
  /** The version waiting to go in, or null. */
  update: string | null;
  /** The app links to the server for this person (signed in): [지금 모두 중지] is offered. */
  linking: boolean;
  /** The host:ports approved on this PC for a conversation's network through the PC, by key. */
  addressPins: { key: string; label: string }[];
  /** One line per call running now. */
  running: string[];
  /** The most recent calls that ran without asking, newest first (core/recent.ts — a display bound). */
  recent: { id: string; label: string; flag: FlagState }[];
  /** "터미널": a customer domain's tab in 서버's work space (main/remoteDirs.ts). */
  terminals?: MenuItemConstructorOptions[];
  /** "받아 둔 반입 패키지 보내기": the packages downloaded and checked here (main/relay/ship.ts). */
  packages?: MenuItemConstructorOptions[];
  /** "호스트 키가 바뀐 서버": the servers refused for a changed host key (main/hosts/changedKeys.ts). */
  changedKeys?: MenuItemConstructorOptions[];
  /** Rows an extension adds after [열기] (its servers, its packages). */
  extra?: MenuItemConstructorOptions[];
  /** Entries an extension adds to "등록된 대상 지우기". */
  forgettable?: MenuItemConstructorOptions[];
}

const asset = (name: string) => path.join(app.getAppPath(), "assets", name);

export class TrayUi {
  private readonly tray: Tray;
  private readonly overlay = nativeImage.createFromPath(asset("overlay.png"));
  private readonly own: TrayMenu | null;
  private menu: Menu | null = null;
  private count = { notices: 0, chat: false };

  constructor(
    private readonly window: MainWindow,
    private readonly actions: TrayActions,
    private readonly state: () => TrayState,
  ) {
    this.tray = new Tray(trayIcon());
    this.tray.setToolTip(productName());
    this.tray.on("click", () => actions.open());
    this.own = process.platform === "win32" ? new TrayMenu(this.tray) : null;
    this.tray.on("right-click", (_e, bounds) => this.menu && this.own?.open(this.menu, bounds));
    this.refresh();
  }

  /** Rebuilds the menu from the current approvals and downloads. */
  refresh(): void {
    const s = this.state();
    const items: MenuItemConstructorOptions[] = [
      { id: "open", label: say("common.open"), click: () => this.actions.open() },
      { id: "downloads", label: say("common.downloads"), click: () => this.actions.downloads() },
    ];
    if (s.update !== null) items.push({ id: "update", label: say("tray.updateRestart", { update: s.update }), click: () => this.actions.restartToUpdate() });
    const forgettable: MenuItemConstructorOptions[] = [
      ...(s.forgettable ?? []),
      ...s.addressPins.map((p) => ({ label: p.label, click: () => this.actions.forgetPin(p.key) })),
    ];
    if (s.terminals && s.terminals.length > 0) items.push({ type: "separator" }, { id: "terminals", label: say("tray.terminal"), submenu: s.terminals });
    if (s.changedKeys && s.changedKeys.length > 0) items.push({ type: "separator" }, { id: "changed-keys", label: CHANGED_KEYS_ROW(), submenu: s.changedKeys });
    if (s.packages && s.packages.length > 0) items.push({ type: "separator" }, { id: "packages", label: say("tray.sendKept"), submenu: s.packages });
    if (s.extra && s.extra.length > 0) items.push({ type: "separator" }, ...s.extra);
    if (forgettable.length > 0) {
      items.push({ type: "separator" });
      items.push({ id: "forget", label: say("main.forgetTarget"), submenu: forgettable });
    }
    if (s.linking || s.running.length > 0 || s.recent.length > 0) {
      items.push({ type: "separator" });
      items.push({
        id: "running",
        label: say("tray.running", { n: s.running.length }),
        enabled: s.running.length > 0,
        submenu: s.running.length > 0 ? s.running.map((line) => ({ label: line, enabled: false })) : [{ label: say("tray.none"), enabled: false }],
      });
      items.push({
        id: "recent",
        label: say("tray.recent"),
        enabled: s.recent.length > 0,
        submenu: s.recent.length > 0 ? s.recent.map((r) => ({ label: r.label, submenu: [this.flagItem(r)] })) : [{ label: say("tray.none"), enabled: false }],
      });
      // Always offered: what it turns off on the server (the network through the PC) is not known here.
      items.push({ id: "stop", label: say("main.stopAll"), click: () => this.actions.stopAll() });
    }
    items.push({ type: "separator" }, { id: "quit", label: say("tray.quit"), click: () => this.actions.quit() });
    this.menu = Menu.buildFromTemplate(items);
    // A tray with a menu of the system's own does not tell of the press.
    if (!this.own) this.tray.setContextMenu(this.menu);
  }

  /** A recent row's one item: [물어봤어야 해요], or that it was left. */
  private flagItem(r: TrayState["recent"][number]): MenuItemConstructorOptions {
    if (r.flag === "flagged") return { label: say("tray.reported"), enabled: false };
    if (r.flag === "sending") return { label: say("tray.reporting"), enabled: false };
    return { label: say("recent.shouldAsk"), click: () => this.actions.flagRecent(r.id) };
  }

  /** The console's theme, for the menu the app draws. */
  style(theme: WorkspaceStyle): void {
    this.own?.style(theme);
  }

  /** The server's name or picture changed (main/branding.ts). */
  rebrand(): void {
    this.tray.setImage(trayIcon());
    this.setToolTip();
  }

  /** The language changed. */
  retell(): void {
    this.setToolTip();
    if (process.platform === "win32" && this.countLabel() !== "") this.window.win.setOverlayIcon(this.overlay, this.countLabel());
  }

  private countLabel(): string {
    const { notices, chat } = this.count;
    return notices > 0 ? say("tray.notices", { notices }) : chat ? say("tray.newChat") : "";
  }

  private setToolTip(): void {
    const label = this.countLabel();
    this.tray.setToolTip(label ? `${productName()} — ${label}` : productName());
  }

  attention(a: NativeAttention): void {
    this.count = { notices: Math.max(0, a.notices | 0), chat: a.chat };
    const { notices, chat } = this.count;
    const label = this.countLabel();
    this.setToolTip();
    if (process.platform === "darwin") {
      app.dock?.setBadge(notices > 0 ? String(notices) : chat ? "•" : "");
    } else if (process.platform === "win32") {
      this.window.win.setOverlayIcon(notices > 0 || chat ? this.overlay : null, label);
    } else {
      app.setBadgeCount(notices);
    }
    if (a.away && a.grew) this.window.win.flashFrame(true);
  }
}
