// New app versions. Windows: electron-updater against quring's generic feed (`/native/update/win`, relayed from the
// GitHub Release), carrying the sign-in cookie; it checks the file's sha512 from latest.yml before installing.
// macOS: the app is ad-hoc signed only, which Squirrel.Mac refuses, so it updates itself (main/macUpdater.ts, ADR m4cq8u)
// from `/native/update/mac` — the zip checked against latest-mac.yml, the bundle's id, version and seal checked, and the
// bundle replaced after the app quits. Where it cannot replace its own bundle, or the release fails a check, it tells
// the person a new version exists and points to the download page `/native`, as before.
// Checked when the app starts, when a window of it comes to the front, after a wake, and every few minutes while it runs.
// A version received goes in by itself once nothing is open and nobody looks at the app (not on macOS; core/idleUpdate.ts, ADR vk3t9e), when
// the person presses [업데이트] on a window's title bar or [업데이트하고 다시 시작] in the tray or the console, when they quit the app, or as it next starts when Windows ended it
// without a quit (main/receivedUpdate.ts) — never with a question of its own.
import { app, BrowserWindow, powerMonitor } from "electron";
import { autoUpdater, type UpdateDownloadedEvent } from "electron-updater";
import type { AppVersions, UpdateWaiting } from "@contracts/native";
import { changesIn } from "../core/changes";
import type { UpdateButton } from "../core/updateButton";
import { chance, HOLD_AGAIN_MS, HOLD_MS, IdleClock, LATE_MS, LOOK_EVERY_MS, restartsByItself, UNSENT_WITH_DRAFTS } from "../core/idleUpdate";
import type { InstallBlock } from "../core/macUpdate";
import { isNewer } from "../core/version";
import type { QuringApi } from "./api";
import { cookieHeader } from "../core/session";
import { SERVER_ORIGIN } from "./config";
import { MacUpdater, Refused, type Staged } from "./macUpdater";
import { readReceived, writeReceived } from "./receivedUpdate";
import type { MainWindow } from "./window";
import { showMessage } from "./message";
import { productName } from "../core/product";
import { say } from "../core/i18n";

/** Minutes between two checks of a running app, besides at its start and when its window is shown again, until a server names its own. */
export const CHECK_EVERY_MIN = 5;

/** A minute: an app that is still here after it was told to quit did not restart. */
const GAVE_UP_MS = 60 * 1000;

/** How often running calls are looked at while new ones are held. */
const HOLD_LOOK_MS = 1000;
/** The log says at most this often what holds a version back: it changes by the minute while agents work. */
const SAY_EVERY_MS = 30 * 60 * 1000;
/** A person going back and forth between two programs asks the server no more often than this. */
const FRONT_AGAIN_MS = 60 * 1000;
/** After a wake the network needs a moment. */
const AFTER_WAKE_MS = 15 * 1000;

/** What {@link Updates} needs of the rest of the app. */
export interface UpdateHost {
  signedIn(): boolean;
  /**
   * What a restart would end now, in words; empty when nothing (core/idleUpdate.ts `endsWithRestart`). `but` leaves out the calls
   * running here, or the connections a call used just now.
   */
  open(but?: { calls?: boolean; kept?: boolean }): Promise<string[]>;
  /** PC calls taken up here and not over. */
  calls(): number;
  /** Leaves new PC calls waiting with the server, or takes them up again. */
  hold(on: boolean): void;
  /** Tells the person's agent that a version waits too long, and for what. False when it could not be told now. */
  overdue(version: string, since: number, why: string): boolean;
  /** A server being replaced has a turn that used this PC just now and could not reach it again after a restart. */
  waits(): boolean;
  /** Keeps how the app looks and the sign-in for the next start. False when it cannot. */
  keep(version: string, asked: boolean): Promise<boolean>;
  /** The restart did not happen: what was kept goes, and the app is as before. */
  forget(): void;
  /** Just before the app quits for the restart: a page may not hold it back. */
  leaving(): void;
  /** The version waiting changed, or what holds it back, in the person's words: the tray and the console say it. */
  changed(waiting: UpdateWaiting | null): void;
  /** What the windows' title bars offer; null: nothing. */
  button(b: UpdateButton | null): void;
}

/** What of a look keeps the version out: for the log, and for the person. Several things open are several `say`. */
interface Why {
  log: string;
  say: readonly string[];
}

const SIGNED_OUT: Why = { log: "nobody is signed in", get say() { return [say("updates.signedOut")]; } };
const NOT_IN_BEFORE: Why = { log: "an earlier try did not install it", get say() { return [say("updates.failedBefore")]; } };
const REPLACED: Why = { log: "a turn on the server being replaced uses this PC", get say() { return [say("updates.moving")]; } };
const USED: Why = { log: "the person is using the app", get say() { return [say("updates.windowUsed")]; } };
const CALLS: Why = { log: "agent calls are running", get say() { return [say("updates.running")]; } };
const opened = (open: readonly string[]): Why => ({ log: open.join(", "), say: open });

/** A version received and checked, waiting to go in. */
interface Ready {
  version: string;
  /** What it brings, newest first; empty when its index does not say. */
  readonly changes: readonly string[];
  /** Installs it and quits; the app comes back by itself. */
  restart(asked: boolean): void;
}

export class Updates {
  private checking = false;
  private ready: Ready | null = null;
  /**
   * A newer version on its way in the place of the one received, whose installer is gone by then: the button stays, and a press
   * (`pressed`) waits for this one.
   */
  private coming: { version: string; readonly changes: readonly string[]; pressed: boolean } | null = null;
  private checkedAt = -Infinity;
  private restarting = false;
  private asking = false;
  private readonly idle = new IdleClock(() => powerMonitor.getSystemIdleTime());
  private lookTimer: NodeJS.Timeout | null = null;
  private announced: string | null = null;
  private winReady = false;
  private newest = false;
  /** What the log last said is in the way, and when. */
  private heldBy = "";
  /** What the person is told is in the way. */
  private holds: readonly string[] = [];
  private saidAt = -Infinity;
  /** Since when a version waits, a newer one having taken its place or not. */
  private since = 0;
  private told = false;
  private looking = false;
  private holdNotBefore = -Infinity;
  private timer: NodeJS.Timeout | null = null;
  private everyMin = CHECK_EVERY_MIN;
  private readonly mac: MacUpdater;
  /** macOS: the version downloaded and checked, installed when the app quits unless the person restarts it now. */
  private staged: Staged | null = null;
  /** macOS: versions this run found broken (a check failed); not downloaded again, the notice was given instead. */
  private readonly refused = new Set<string>();

  constructor(
    private readonly api: QuringApi,
    private readonly window: MainWindow,
    private readonly host: UpdateHost,
    /** A version an earlier restart was to install and did not: only the person's press tries it again. */
    private notByItself: string | null,
  ) {
    this.mac = new MacUpdater(api);
  }

  /** The version waiting to go in, for the tray and the console. */
  waiting(): UpdateWaiting | null {
    return this.ready === null ? null : { version: this.ready.version, holds: this.holds };
  }

  /** One button however many versions came: it is the newest's. */
  button(): UpdateButton | null {
    if (this.ready !== null) return { version: this.ready.version, changes: this.ready.changes, phase: this.restarting ? "restarting" : "ready" };
    return this.coming && { version: this.coming.version, changes: this.coming.changes, phase: this.coming.pressed ? "coming" : "ready" };
  }

  /** What the server says of how often it is asked. Not a number of minutes within a day: as before. */
  checkEvery(minutes: number): void {
    if (!Number.isInteger(minutes) || minutes < 1 || minutes > 24 * 60 || minutes === this.everyMin) return;
    this.everyMin = minutes;
    if (this.timer === null) return;
    clearInterval(this.timer);
    this.tick();
  }

  /** A timer that never keeps the app from quitting. */
  private tick(): void {
    this.timer = setInterval(() => void this.check(), this.everyMin * 60_000);
    this.timer.unref();
  }

  start(): void {
    if (!app.isPackaged || this.timer !== null) return;
    this.tick();
    app.on("browser-window-focus", () => {
      if (Date.now() - this.checkedAt >= FRONT_AGAIN_MS) void this.check();
    });
    if (restartsByItself(process.platform)) {
      powerMonitor.on("resume", () => {
        this.idle.woke();
        // The timer slept too, and the lid may close again before it comes round.
        setTimeout(() => void this.check(), AFTER_WAKE_MS).unref();
      });
      powerMonitor.on("lock-screen", () => this.idle.locks(true));
      powerMonitor.on("unlock-screen", () => this.idle.locks(false));
      app.on("browser-window-focus", () => this.idle.front(true));
      this.lookTimer = setInterval(() => void this.look(), LOOK_EVERY_MS);
      this.lookTimer.unref();
    }
    app.once("will-quit", () => {
      const left = readReceived();
      if (this.winReady && this.ready !== null && left?.version === this.ready.version) writeReceived({ ...left, quitAt: Date.now() });
      if (this.timer !== null) clearInterval(this.timer);
      if (this.lookTimer !== null) clearInterval(this.lookTimer);
      this.timer = this.lookTimer = null;
    });
  }

  private setReady(r: Ready | null): void {
    const before = this.ready?.version;
    this.ready = r;
    this.host.button(this.button());
    if (r?.version === before) return;
    this.holds = [];
    if (r !== null) console.log(`[updates] ${r.version} received, waiting to go in`);
    this.heldBy = "";
    this.saidAt = -Infinity;
    this.host.changed(this.waiting());
  }

  /** Nobody looks at the app and nothing is open: the version waiting goes in. */
  private async look(): Promise<void> {
    this.idle.look();
    this.idle.front(BrowserWindow.getFocusedWindow() !== null);
    if (this.looking) return;
    this.looking = true;
    try {
      await this.tryIn();
    } catch (e) {
      console.warn("[updates] look:", e instanceof Error ? e.message : e);
    } finally {
      this.looking = false;
    }
  }

  private async tryIn(): Promise<void> {
    const r = this.ready;
    if (r === null || this.restarting || this.asking) return;
    if (r.version === this.notByItself) return this.held(r, NOT_IN_BEFORE);
    if (!this.host.signedIn()) return this.held(r, SIGNED_OUT);
    if (this.host.waits()) return this.held(r, REPLACED);
    const now = () => chance(this.idle.presence(), Date.now() - this.since);
    const may = now();
    if (may === null) {
      // Whoever reads the reason has the app in front: what will hold the version back once they turn away is said with it.
      return this.held(r, { log: USED.log, say: [...(await this.host.open({ kept: true })), ...USED.say] });
    }
    // The connections of calls that run are the calls' own: they are looked at again once those ended.
    const open = await this.host.open({ calls: true, kept: !may.minds });
    if (open.length > 0) return this.held(r, opened(open), true);

    if (this.host.calls() > 0 && Date.now() < this.holdNotBefore) return this.held(r, CALLS, true);
    // From here to the restart no new call is taken up: it waits with the server, for this app or the one that comes back.
    this.host.hold(true);
    try {
      if (!(await this.callsEnd(HOLD_MS))) {
        this.holdNotBefore = Date.now() + HOLD_AGAIN_MS;
        return this.held(r, CALLS, true);
      }
      const left = await this.host.open({ kept: !may.minds });
      if (left.length > 0) return this.held(r, opened(left), true);
      // That took a moment; the person may be back.
      if (now() === null || this.ready !== r || this.asking) return;
      await this.restart(r, false);
    } finally {
      if (!this.restarting) this.host.hold(false);
    }
  }

  private async callsEnd(within: number): Promise<boolean> {
    for (const until = Date.now() + within; this.host.calls() > 0; ) {
      if (Date.now() >= until) return false;
      await new Promise((r) => setTimeout(r, HOLD_LOOK_MS));
    }
    return true;
  }

  /** `open`: something the person can end is in the way. Only that is told, for it is told once: that they are at the PC passes by itself. */
  private held(r: Ready, { log: why, say }: Why, open = false): void {
    if (this.ready === r && say.join() !== this.holds.join()) {
      this.holds = say;
      this.host.changed(this.waiting());
    }
    const waited = Date.now() - this.since;
    if (open && waited >= LATE_MS && !this.told && this.host.overdue(r.version, this.since, why)) {
      this.told = true;
      const kept = readReceived();
      if (kept !== null) writeReceived({ ...kept, told: true });
    }
    if (why === this.heldBy || Date.now() - this.saidAt < SAY_EVERY_MS) return;
    this.heldBy = why;
    this.saidAt = Date.now();
    console.log(`[updates] ${app.getVersion()} runs, ${r.version} has waited ${(waited / 3_600_000).toFixed(1)}h and does not go in by itself now: ${why}`);
  }

  /** The version that was on its way did not come: a later check finds it again, and the button with it. */
  private notCome(): void {
    const c = this.coming;
    if (c === null) return;
    this.coming = null;
    this.host.button(this.button());
    if (!c.pressed) return;
    void showMessage({
      kind: "warning",
      title: say("update.update"),
      message: say("updates.notReceived"),
      detail: say("updates.retry"),
      buttons: [say("common.ok")],
    });
  }

  /** The person's press. Asks first only when something open would end with it. */
  async restartNow(): Promise<void> {
    if (this.coming !== null && this.ready === null) {
      this.coming.pressed = true;
      this.host.button(this.button());
      return;
    }
    if (this.ready === null || this.restarting || this.asking) return;
    this.asking = true;
    try {
      const open = await this.host.open();
      if (open.length > 0) {
        const written = open.length === 1 && open[0] === UNSENT_WITH_DRAFTS();
        const answer = await showMessage({
          kind: "warning",
          title: say("updates.updateRestart"),
          message: written ? say("updates.draftHeading") : say("updates.endsHeading"),
          detail: written
            ? say("updates.draftNote")
            : open.map((o) => `· ${o}`).join("\n"),
          buttons: [say("updates.restart"), say("common.cancel")],
          defaultId: 1,
          cancelId: 1,
        });
        if (answer !== 0) return;
      }
    } finally {
      this.asking = false;
    }
    if (this.ready !== null) await this.restart(this.ready, true);
  }

  private async restart(r: Ready, asked: boolean): Promise<void> {
    if (this.restarting) return;
    this.restarting = true;
    this.host.button(this.button());
    console.log(`[updates] restarting into ${r.version}, ${asked ? "asked by the person" : "by itself"}`);
    // Not kept, the person would come back signed out to a window they had put away: only their own press goes on.
    if (!(await this.host.keep(r.version, asked)) && !asked) {
      console.warn(`[updates] ${r.version} does not go in by itself: this PC cannot keep the sign-in over a restart`);
      this.gaveUp(r.version);
      return;
    }
    setTimeout(() => this.gaveUp(r.version), GAVE_UP_MS).unref();
    this.host.leaving();
    r.restart(asked);
  }

  private gaveUp(version: string): void {
    if (!this.restarting) return;
    this.restarting = false;
    this.host.button(this.button());
    this.notByItself = version;
    this.host.hold(false);
    this.host.forget();
  }

  async check(): Promise<void> {
    if (!app.isPackaged || this.checking) return;
    this.checking = true;
    this.checkedAt = Date.now();
    try {
      if (process.platform === "win32") await this.checkWindows();
      else if (process.platform === "darwin") await this.checkMac();
    } catch (e) {
      console.warn("[updates]", e instanceof Error ? e.message : e);
    } finally {
      this.checking = false;
    }
  }

  /** Written down for the next start, which finds it when Windows ends the app without a quit. */
  private received(info: UpdateDownloadedEvent): void {
    const before = readReceived();
    // One that is not newer than this app has gone in: its wait is over.
    const waiting = before !== null && isNewer(before.version, app.getVersion()) ? before : null;
    this.since = waiting?.since ?? Date.now();
    this.told = waiting?.told ?? false;
    const f = info.files?.find((x) => x.url.toLowerCase().endsWith(".exe"));
    if (!f?.size || !info.downloadedFile) return;
    const tried = waiting?.version === info.version && waiting.tried;
    writeReceived({ version: info.version, file: info.downloadedFile, size: f.size, sha512: f.sha512, since: this.since, tried, quitAt: null, told: this.told });
  }

  private async checkWindows(): Promise<void> {
    const cookie = await this.api.sessionCookie();
    if (cookie === null) return; // the feed is session-gated; after login the next show checks
    if (!this.winReady) {
      this.winReady = true;
      autoUpdater.setFeedURL({ provider: "generic", url: `${SERVER_ORIGIN}/native/update/win` });
      autoUpdater.autoDownload = true;
      autoUpdater.autoInstallOnAppQuit = true;
      autoUpdater.on("update-available", (info) => {
        // A newer one is on its way and replaces the installer received before it.
        const waits = this.ready ?? this.coming;
        if (waits === null || waits.version === info.version) return;
        this.coming = { version: info.version, get changes() { return changesIn(info.releaseNotes); }, pressed: this.coming?.pressed ?? false };
        this.setReady(null);
      });
      autoUpdater.on("update-not-available", () => {
        if (this.newest) return;
        this.newest = true;
        console.log(`[updates] ${app.getVersion()} is the newest the server has`);
      });
      autoUpdater.on("update-downloaded", (info) => {
        this.newest = false;
        if (this.ready?.version === info.version) return;
        const pressed = this.coming?.pressed === true;
        this.coming = null;
        this.received(info);
        // Silent, and started again by the installer: nobody is there to press its buttons.
        this.setReady({ version: info.version, get changes() { return changesIn(info.releaseNotes); }, restart: () => autoUpdater.quitAndInstall(true, true) });
        if (pressed) void this.restartNow();
      });
      autoUpdater.on("error", (e) => {
        console.warn("[updates] updater:", e.message);
        if (this.restarting && this.ready !== null) this.gaveUp(this.ready.version);
        this.notCome();
      });
    }
    autoUpdater.requestHeaders = { Cookie: cookieHeader(cookie) };
    await autoUpdater.checkForUpdates();
  }

  private async checkMac(): Promise<void> {
    if ((await this.api.sessionCookie()) === null) return; // the feed is session-gated, as Windows'
    const where = this.mac.installable();
    if ("block" in where) return this.noticeMac(where.block);

    let release;
    try {
      release = await this.mac.latest();
    } catch (e) {
      if (!(e instanceof Refused)) throw e;
      console.warn("[updates]", e.message);
      return this.noticeMac(null);
    }
    if (release === null) return this.noticeMac(null); // a quring without the macOS feed
    if (!isNewer(release.version, app.getVersion())) return;
    if (this.staged?.version === release.version) return; // received already
    if (this.refused.has(release.version)) return;

    let staged: Staged;
    try {
      staged = await this.mac.stage(release, where.bundle);
    } catch (e) {
      if (!(e instanceof Refused)) throw e; // a broken download: the next check tries again
      console.warn("[updates]", e.message);
      this.refused.add(release.version);
      return this.noticeMac(null);
    }
    if (this.staged === null) {
      // Installed when the app quits, whichever version is staged by then (none, after a restart of its own).
      app.once("will-quit", () => {
        if (this.staged !== null) this.mac.install(this.staged, "stay");
      });
    } else {
      void this.mac.discard(this.staged);
    }
    this.staged = staged;

    this.setReady({
      version: staged.version,
      get changes() { return changesIn(release.notes); },
      restart: (asked) => {
        this.staged = null; // the quit below installs it with a restart, not the quit handler above without one
        this.mac.install(staged, asked ? "restart" : "background");
        app.quit();
      },
    });
  }

  /**
   * The notice of a version the app does not install itself — it cannot replace its own bundle (`block`), the release
   * failed a check, or quring has no macOS feed — with the download page. Once per version per run.
   */
  private async noticeMac(block: InstallBlock | null): Promise<void> {
    const token = await this.api.accessToken();
    if (token === null) return;
    const v = await this.api.getJson<AppVersions>("/native/versions", { Authorization: `Bearer ${token}` });
    const latest = v?.desktop;
    if (!latest?.mac || !isNewer(latest.version, app.getVersion())) return;
    if (this.announced === latest.version) return; // once per version per run
    this.announced = latest.version;
    const lines = [say("updates.byHand")];
    if (block !== null) lines.push(say("updates.moveToApplications"));
    const r = await showMessage({
      kind: "info",
      title: productName(),
      message: say("updates.available", { version: latest.version, current: app.getVersion() }),
      detail: lines.join("\n"),
      buttons: [say("updates.openPage"), say("updates.later")],
      defaultId: 0,
      cancelId: 1,
    });
    if (r === 0) this.window.showAt("/native");
  }
}
