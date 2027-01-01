// quring desktop — a thin shell around the remote quring console (q-play #1555). The shell does only what the web
// cannot: a tray resident with native notifications, the taskbar flash and badge; downloads straight to the downloads
// folder, shown in the app's own download panel (downloads.ts); the system-browser login handoff; updates;
// the relay of the agent's calls to this PC — approved in the app's own windows, judged
// again here, with the conversations' secret slots and sealed values — the network through the PC (relay/netRoute.ts),
// a conversation's remote servers and a package's delivery to a customer domain over ssh (remoteDirs.ts), ADR rd7pcn,
// ADR o4wn7s, and the person's own 서버 work space — a terminal and files per server (workspace/). The relay link runs for every signed-in person. An extension (extensions.ts) may register more call kinds and its own part of the link.
import os from "node:os";
import path from "node:path";
import { app, BrowserWindow, ipcMain, type IpcMainEvent, type IpcMainInvokeEvent, session } from "electron";
import type { NativeAttention, NativeNotice } from "@contracts/native";
import type { RemoteStopAllAnswer } from "@contracts/remote";
import { findSchemeArg, SCHEME } from "../core/handoff";
import { bridgeScope } from "../core/bridgeScope";
import { isExtensionChannel } from "../core/bridgeExtension";
import { errorText } from "../core/format";
import { endsWithRestart, KEPT_QUIET_MS } from "../core/idleUpdate";
import { isSameOrigin } from "../core/origin";
import { serverMayHave } from "../core/permissions";
import { approvalLabel, type NetApproval } from "../core/pcNet";
import { isSessionId } from "../core/remotePicker";
import type { RememberedApproval } from "../core/ownJudgement";
import { RecentRuns, recentLabel } from "../core/recent";
import { parseStyle } from "../core/viewRect";
import { runningLabel, RunningSet } from "../core/running";
import { SecretSlots } from "../core/secrets";
import { type BridgeInfo, WebChannel } from "../shared/web";
import { Access } from "./access";
import { QuringApi } from "./api";
import { LogUpload, startAppLog } from "./appLog";
import { refreshBranding } from "./branding";
import { PARTITION, SERVER_ORIGIN, APP_ID } from "./config";
import { Downloads } from "./downloads";
import { draftsIn, KeptDrafts } from "./drafts";
import { followScheme, offerUpdate, onUpdatePressed, pageOf, paintFrame, renameFrames } from "./frame";
import { EXTENSIONS, type ExtensionContext, type ShellExtension } from "./extensions";
import { asks, countCallsBehind, lockLocalSession, markInAsk, openLocal, pagesWaiting, readAsks, readAsksForAgent, useMainWindow, writeInAsk } from "./localWindow";
import { Login } from "./login";
import { Notifier } from "./notify";
import { PinStore } from "./pinStore";
import { remoteDirs } from "./remoteDirs";
import { pcFilesParts } from "./pcFiles/pcFilesParts";
import { pcUseParts } from "./pcUse/pcUseParts";
import { askCalls } from "./relay/askCalls";
import { holdCheckCalls } from "./relay/holdCheckCalls";
import { closesKept, type LinkExtension, ServerLink } from "./relay/link";
import { netDialer } from "./relay/netRoute";
import { watchPending } from "./relay/pendingWatch";
import { Relay } from "./relay/relay";
import { TrayUi } from "./tray";
import { isHostName } from "./workspace/workspace";
import { forgetKept, keep, takeKept } from "./restartKeep";
import { followSignIn, keptSignIn } from "./signInKeep";
import { installAtStart } from "./receivedUpdate";
import { unsentIn } from "./unsent";
import { updatedNow } from "./updated";
import { Updates } from "./updates";
import { installAppMenu } from "./appMenu";
import { closeTab } from "./closeTab";
import { Find } from "./find";
import { canHearPc } from "../core/pcSound";
import { offerPcSound } from "./pcSound";
import { Voice } from "./voice";
import { Dictate } from "./dictate";
import { onLanguageChange, pageLanguage, startLanguage } from "./language";
import { type OpenScreen, parseOpenUrl, screenAfterSignIn } from "../core/openScreen";
import { productName } from "../core/product";
import { leaveForUpdate, MainWindow, openConsoleWindow } from "./window";
import { showMessage } from "./message";
import { say } from "../core/i18n";

const NAME_WAIT_MS = 2000;

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  // Registered before `ready`: macOS delivers a cold-start `quring://` address through open-url right away.
  let pendingUrl: string | null = findSchemeArg(process.argv);
  let onSchemeUrl: (url: string) => void = (url) => {
    pendingUrl = url;
  };
  app.on("open-url", (e, url) => {
    e.preventDefault();
    onSchemeUrl(url);
  });
  if (process.defaultApp && process.argv[1]) {
    app.setAsDefaultProtocolClient(SCHEME, process.execPath, [path.resolve(process.argv[1])]);
  } else {
    app.setAsDefaultProtocolClient(SCHEME);
  }
  app.setAppUserModelId(APP_ID);
  let callsUnderWay = () => 0;
  const appLog = startAppLog(os.hostname(), () => ({ pages: pagesWaiting(), calls: callsUnderWay() }));

  void app.whenReady().then(async () => {
    startLanguage();
    // This start may be the end of the app's own restart into a new version: it looks and is signed in as before.
    const { kept: before, failed: notBack } = takeKept();
    // A `quring://` address must reach the app that asked for it, and the app's own restart is not cut by a second one.
    const { installing, failed: notIn } = await installAtStart(before !== null || pendingUrl !== null);
    if (installing) return app.quit();
    const failed = notBack ?? notIn;
    const { updated, first: justUpdated } = updatedNow(before?.to ?? null);
    const ses = session.fromPartition(PARTITION);
    lockServerSession(ses);
    lockLocalSession();

    const api = new QuringApi(ses);
    const device = os.hostname();
    // The host:ports the person approved here for a conversation's network through the PC (core/pcNet.ts). The pins of
    // the retired designs (`net-targets.bin`, `mcp-targets.bin`) are not read.
    const netApprovals = new PinStore<NetApproval>("net-approvals.bin");
    // The commands the person approved here with "다시 묻지 않기", per conversation, server and start directory
    // (core/ownJudgement.ts): the only remembered approvals the app runs unasked — the server's own "remembered" is not trusted.
    const remembered = new PinStore<RememberedApproval>("remembered.bin");
    // The conversations' secret slots (ADR v7sq2k, core/secrets.ts): in memory only, never on disk — emptied when the app
    // quits, when the person is signed out and on [지금 모두 중지].
    const secrets = new SecretSlots();
    const logUpload = new LogUpload(appLog, api, device);
    const extensions: ShellExtension[] = [];
    const bridgeChannels = new Set<string>();
    app.on("before-quit", () => {
      secrets.clear();
      remote.closeAll();
      dictate?.close();
      voice.close();
      pcUse.close();
      for (const x of extensions) x.quit?.();
    });

    // The screen a `quring://open` address asked for, until the sign-in in its way is done.
    let askedScreen: string | null = null;
    const onLoginPage = (url: string) => {
      askedScreen = screenAfterSignIn(url, askedScreen);
      login.start(new URL(url).searchParams.has("logout"));
      // A sign-in the server ended by itself (idle, pushed out) leaves its cookie: only the server says that it is over.
      void access.refresh();
    };
    const window = new MainWindow(ses, {
      onLoginPage,
      onShown: () => {
        void rebrand();
        void updates.check();
        void access.refresh().then((changed) => changed && window.webContents.reload());
      },
    }, before);
    useMainWindow(window.win);
    const keptDrafts = new KeptDrafts();
    keptDrafts.put(window.webContents, before?.view.drafts ?? {});
    const voice = new Voice(window);
    const dictate = Dictate.offered() ? new Dictate(window, voice) : null;
    const find = new Find(ses);
    const menu = {
      newWindow: () => void openConsoleWindow(ses, { onLoginPage }, BrowserWindow.getFocusedWindow()),
      downloads: () => downloads.list(),
      find: () => find.open(BrowserWindow.getFocusedWindow()),
      findNext: () => find.step(BrowserWindow.getFocusedWindow(), "next"),
      findPrevious: () => find.step(BrowserWindow.getFocusedWindow(), "previous"),
      closeTab: () => void closeTab(BrowserWindow.getFocusedWindow(), window.win, ses),
    };
    installAppMenu(menu);
    onLanguageChange(() => {
      installAppMenu(menu);
      tray.refresh();
      tray.retell();
      renameFrames();
      offerUpdate(updates.button());
    });
    const rebrand = async () => {
      if (!(await refreshBranding(api))) return;
      tray.rebrand();
      renameFrames();
      installAppMenu(menu);
    };
    const login = new Login(
      api,
      () => {
        keptDrafts.clear();
        void rebrand();
        // It may be another person, and the sign-in before may have ended with no word to the app.
        access.ended();
        const asked = askedScreen;
        askedScreen = null;
        void access.refresh().then(() => window.load(asked ?? "/"));
        void updates.check();
      },
      () => window.show(),
    );
    const consoleWindows = () =>
      BrowserWindow.getAllWindows().filter((w) => w !== window.win && !w.isDestroyed() && pageOf(w).session === ses && isSameOrigin(pageOf(w).getURL(), SERVER_ORIGIN));
    const callsHere = () => new Set([...relay.inHand(), ...running.list().map((r) => r.id)]).size;
    const updates = new Updates(
      api,
      window,
      {
        signedIn: () => access.signedIn,
        calls: () => callsHere(),
        hold: (on) => relay.hold(on),
        overdue: (version, since, why) => link.tell({ type: "update_waits", version, since: new Date(since).toISOString(), why }),
        open: async (but) => {
          const pages = [window.win, ...consoleWindows()].map(pageOf);
          const unsent = (await Promise.all(pages.map(unsentIn))).some((x) => x);
          // Said only to the person who pressed: what holds a version back is the same with it.
          const drafts = but === undefined && unsent && (await Promise.all(pages.map(draftsIn))).some((d) => Object.keys(d).length > 0);
          const work = remote.space.open();
          return endsWithRestart({
            calls: but?.calls ? 0 : callsHere(),
            terminals: work.terminals,
            transfers: work.transfers,
            kept: but?.kept ? 0 : remote.keptInUse(KEPT_QUIET_MS),
            throughPc: link.connections(),
            downloads: downloads.underWay(),
            secrets: secrets.size,
            windows: pagesWaiting(),
            unsent: unsent || dictate?.holds() === true,
            drafts,
            sound: pages.some((p) => !p.isDestroyed() && p.isCurrentlyAudible()),
            extension: extensions.flatMap((x) => x.open?.() ?? []),
          });
        },
        waits: () => link.isHandingOver(KEPT_QUIET_MS),
        keep: async (to, asked) =>
          keep({
            to,
            at: Date.now(),
            asked,
            session: await api.sessionCookie(),
            view: {
              ...window.look(),
              drafts: await draftsIn(window.webContents),
              windows: await Promise.all(consoleWindows().map(async (w) => ({ url: pageOf(w).getURL(), bounds: w.getNormalBounds(), drafts: await draftsIn(pageOf(w)) }))),
            },
          }),
        forget: () => {
          leaveForUpdate(false);
          forgetKept();
        },
        leaving: () => {
          link.restarting();
          leaveForUpdate(true);
        },
        changed: (waiting) => {
          tray.refresh();
          if (!window.win.isDestroyed()) window.webContents.send(WebChannel.updateWaiting, waiting);
        },
        button: offerUpdate,
      },
      failed,
    );
    onUpdatePressed(() => void updates.restartNow());
    const notifier = new Notifier(window);
    // The console's files save without a dialog (downloads.ts).
    const downloads = new Downloads(window);
    downloads.watch(ses);
    downloads.watchRequests(ses);

    // The calls that ran here without asking, newest first — the tray's [물어봤어야 해요] rows.
    const recent = new RecentRuns(() => tray.refresh());
    // The calls running here now — the tray's list, which [지금 모두 중지] empties.
    const running = new RunningSet(() => tray.refresh());
    // The extensions' part of the link is filled in once they are built: they hold the link, the link holds their part.
    const linkExtensions: LinkExtension[] = [];
    const link = new ServerLink(api, device, app.getVersion(), {
      netDial: netDialer(netApprovals),
      extensions: linkExtensions,
      asks: true,
      // The server says a call is waiting (and the link is ready): read what waits.
      waiting: () => void relay.poll(),
      checkMinutes: (minutes) => updates.checkEvery(minutes),
      account: (user) => {
        logUpload.start(user);
        pcFiles.account(user);
        pcUse.account(user);
      },
      runResult: (m) => {
        recent.ended(m.relayCallId, { ok: m.ok });
        if (m.ok) return;
        void showMessage({ kind: "warning", title: say("main.result"), message: say("main.notRun"), ...(m.error ? { error: m.error } : {}) });
      },
      callOver: (id) => running.cancel(id),
    });
    // What is kept for the person's conversations ends when the app stops the link (signed out), not when its socket drops —
    // a deploy or a network blip (ADR m2kq7v).
    link.onDown((why) => {
      if (!closesKept(why)) return;
      console.log("[link] stopped: signed out");
      logUpload.stop();
      // Signed out: another person may sign in on this PC next, and a conversation's id is only theirs.
      secrets.clear();
      remote.closeAll();
      pcFiles.signedOut();
      pcUse.signedOut();
      for (const x of extensions) x.signedOut?.();
    });
    // A console window besides the main one shares its session and preload but is only a page: every call that draws or
    // rings through the app is the main window's alone (native_apps.md I12).
    const scopeOf = (e: IpcMainEvent | IpcMainInvokeEvent) => {
      const f = e.senderFrame;
      return bridgeScope(
        { topFrame: !!f && f.parent === null, url: f?.url ?? "", sameSession: e.sender.session === ses, isMainWindow: e.sender === window.webContents },
        SERVER_ORIGIN,
      );
    };
    const fromMainPage = (e: IpcMainEvent | IpcMainInvokeEvent) => scopeOf(e) === "main";
    // A conversation's remote servers and a delivery: the shell's own call kinds and their part of the link, ahead of an
    // extension's.
    const remote = remoteDirs({ api, link, window, secrets, device, running, refreshTray: () => tray.refresh() });
    linkExtensions.push(remote.link, askCalls({ read: readAsks, readForAgent: readAsksForAgent, mark: markInAsk, write: writeInAsk }));
    const pcUse = pcUseParts(api, device, running, (call) => relay.waits(call));
    const pcFiles = pcFilesParts(api, device, pcUse);
    // Not at `before-quit`: a page with something unsent may still keep the app open then.
    app.on("will-quit", (e) => {
      const ending = pcUse.endCommands();
      if (ending === null) return;
      e.preventDefault();
      void ending.then(() => app.quit());
    });
    const context: ExtensionContext = {
      api,
      device,
      window,
      link,
      running,
      recent,
      secrets,
      refreshTray: () => tray.refresh(),
      notify: (n) => notifier.notify(n),
      onBridge(channel, handler) {
        if (!isExtensionChannel(channel) || bridgeChannels.has(channel)) throw new Error(`not a free extension channel: ${String(channel)}`);
        bridgeChannels.add(channel);
        ipcMain.on(channel, (e, ...args: unknown[]) => fromMainPage(e) && handler(...args));
      },
      openLocal,
    };
    for (const build of EXTENSIONS) {
      const x = build(context);
      extensions.push(x);
      if (x.link) linkExtensions.push(x.link);
    }
    const access = new Access({
      api,
      link,
      reread: async (signedIn) => {
        await remote.refresh({ relayAvailable: signedIn });
        for (const x of extensions) await x.refresh?.({ relayAvailable: signedIn, linking: signedIn });
      },
      changed: () => tray.refresh(),
    });
    const relay = new Relay({
      api,
      device,
      handlers: [remote.handler, remote.ship, remote.fleet, holdCheckCalls(), ...pcFiles.handlers, ...pcUse.handlers, ...extensions.flatMap((x) => x.callHandlers ?? [])],
      running,
      notify: (id, line) => notifier.notify({ title: say("main.throughPc"), body: line, url: "/native", tag: `auto-${id}` }),
      recent,
      remembered,
      secrets,
      waiting: countCallsBehind,
    });
    watchPending(() => link.isReady(), () => relay.poll());
    callsUnderWay = callsHere;

    const tray = new TrayUi(
      window,
      {
        open: () => window.show(),
        downloads: () => downloads.list(),
        quit: () => app.quit(),
        forgetPin: (key) => void forgetAddress(netApprovals, key),
        stopAll: () => void stopAll(),
        restartToUpdate: () => void updates.restartNow(),
        flagRecent: (id) => void relay.flag(id),
      },
      () => {
        const added = extensions.map((x) => x.tray?.() ?? {});
        return {
          update: updates.waiting()?.version ?? null,
          linking: access.signedIn,
          addressPins: netApprovals.domains().flatMap((k) => {
            const p = netApprovals.get(k);
            return p ? [{ key: k, label: approvalLabel(p) }] : [];
          }),
          running: running.list().map((r) => runningLabel(r.where, r.what)),
          recent: recent.list().map((r) => ({ id: r.id, label: recentLabel(r), flag: r.flag })),
          terminals: remote.terminals(),
          packages: remote.packages(),
          changedKeys: remote.changedKeys(),
          extra: [...pcFiles.tray(), ...added.flatMap((a) => a.extra ?? [])],
          forgettable: [...remote.forgettable(), ...added.flatMap((a) => a.forgettable ?? [])],
        };
      },
    );
    netApprovals.onChange(() => tray.refresh());
    // The first sentence of the app's own (the sign-in window) waits for the name, but not for a server that is away.
    const named = Promise.race([rebrand(), new Promise<void>((done) => setTimeout(done, NAME_WAIT_MS))]);

    /**
     * [지금 모두 중지]: every call running here stops at once, every secret slot is emptied and every kept connection
     * closes, then what an extension keeps for a conversation closes; then the server turns the person's network through
     * the PC off in all of their conversations (`POST /native/remote/stop-all`, `{ok, netOff}`). What the server did not
     * take is said in one dialog.
     */
    async function stopAll(): Promise<void> {
      relay.stopAll(); // the approvals quring has not taken yet
      running.cancelAll(); // the running calls
      secrets.clear(); // every conversation's secret slots: a command naming one asks for a new request
      pcFiles.stop(); // the program that reads this PC's files
      pcUse.stop(); // the camera, the commands on this PC, and what uses the screen, mouse and keyboard
      remote.closeAll(); // the conversations' kept connections: the next call connects again
      const failed: string[] = [];
      for (const x of extensions) {
        try {
          failed.push(...((await x.stopAll?.()) ?? []));
        } catch (e) {
          failed.push(errorText(e));
        }
      }
      try {
        const r = await api.postJson<RemoteStopAllAnswer | null>("/native/remote/stop-all", {});
        if (!r || r.ok !== true) failed.push(say("main.netOffRefused"));
      } catch (e) {
        failed.push(say("main.netOff", { error: errorText(e) }));
      }
      if (failed.length === 0) return;
      void showMessage({
        kind: "warning",
        title: say("main.stopAll"),
        message: say("main.stopUntold"),
        detail: say("main.netOffByHand"),
        error: failed.join("\n"),
      });
    }

    // ---- the web bridge (preload/web.ts) ----
    ipcMain.on(WebChannel.info, (e) => {
      const scope = scopeOf(e);
      const extension: Record<string, unknown> = {};
      if (scope === "main") for (const x of extensions) Object.assign(extension, x.bridgeInfo?.());
      const info: BridgeInfo = { version: app.getVersion(), serverOrigin: SERVER_ORIGIN, secondary: scope === "secondary", pcSound: canHearPc(process.platform, os.release()), updateWaiting: updates.waiting(), updated, extension };
      e.returnValue = scope !== null ? info : null;
    });
    ipcMain.on(WebChannel.notify, (e, n: NativeNotice) => {
      if (fromMainPage(e) && n && typeof n.title === "string" && typeof n.body === "string") notifier.notify(n);
    });
    ipcMain.on(WebChannel.attention, (e, a: NativeAttention) => {
      if (fromMainPage(e) && a) tray.attention(a);
    });
    // The console's theme for the title bar over it, and the main window's for the app's own panels and pages: a scheme and
    // colours only.
    ipcMain.on(WebChannel.workspaceStyle, (e, style: unknown) => {
      const scope = scopeOf(e);
      const theme = parseStyle(style);
      if (scope === null || !theme) return;
      paintFrame(e.sender, theme);
      find.style(e.sender, theme);
      if (scope !== "main") return;
      followScheme(theme.scheme);
      downloads.style(style);
      remote.space.style(style);
      voice.style(theme);
      pcUse.style(theme);
      tray.style(theme);
    });
    ipcMain.on(WebChannel.language, (e, language: unknown) => {
      if (scopeOf(e) !== null) pageLanguage(language);
    });
    // The voice of the console: the key it names, and what it does for the small window.
    ipcMain.on(WebChannel.voiceKey, (e, key: unknown) => {
      if (fromMainPage(e)) voice.setKey(key);
    });
    ipcMain.on(WebChannel.voiceShow, (e, shown: unknown) => {
      if (fromMainPage(e)) voice.show(shown);
    });
    ipcMain.on(WebChannel.voiceLevel, (e, level: unknown) => {
      if (fromMainPage(e)) voice.level(level);
    });
    ipcMain.on(WebChannel.dictateKey, (e, key: unknown) => {
      if (fromMainPage(e)) dictate?.setKey(key);
    });
    ipcMain.on(WebChannel.dictateLevel, (e, level: unknown) => {
      if (fromMainPage(e)) dictate?.level(level);
    });
    ipcMain.on(WebChannel.dictateText, (e, said: unknown) => {
      if (fromMainPage(e)) void dictate?.text(said);
    });
    // 서버's work space: where the console's 서버 screen leaves room for it, its hiding, a host to bring forward and the
    // console's theme for it. The page passes a rectangle, a host name and colours, each checked again here.
    ipcMain.on(WebChannel.spaceShow, (e, rect: unknown) => {
      if (fromMainPage(e)) remote.space.show(rect);
    });
    ipcMain.on(WebChannel.spaceHide, (e) => {
      if (fromMainPage(e)) remote.space.hide();
    });
    ipcMain.on(WebChannel.spaceOpen, (e, host: unknown) => {
      if (fromMainPage(e) && isHostName(host)) remote.space.focusHost(host);
    });
    ipcMain.on(WebChannel.spaceStyle, (e, style: unknown) => {
      if (fromMainPage(e)) remote.space.style(style);
    });
    // A conversation's 원격 서버 picker: the page passes the conversation and gets nothing back.
    ipcMain.on(WebChannel.remoteDirsPick, (e, sessionId: unknown) => {
      if (fromMainPage(e) && isSessionId(sessionId)) remote.pick(sessionId);
    });
    // What the app's own windows ask, for the agent of the console: what each is for, never what it shows.
    ipcMain.handle(WebChannel.asksNow, (e) => (fromMainPage(e) ? asks.list() : null));
    // For the voice, what those windows show, a mark around a button, and spoken words into the field for them (core/askWindow.ts).
    ipcMain.handle(WebChannel.asksRead, (e, id: unknown) => (fromMainPage(e) ? readAsks(id) : []));
    ipcMain.handle(WebChannel.asksReadForAgent, (e) => (fromMainPage(e) ? readAsksForAgent() : []));
    ipcMain.handle(WebChannel.asksMark, (e, id: unknown, button: unknown) => (fromMainPage(e) ? markInAsk(id, button) : "gone"));
    ipcMain.handle(WebChannel.asksWrite, (e, id: unknown, text: unknown) => (fromMainPage(e) ? writeInAsk(id, text) : "gone"));
    // A download link was clicked: the app's download panel shows it preparing until the server answers. Nothing comes back.
    ipcMain.on(WebChannel.downloadExpect, (e, url: unknown, name: unknown) => {
      if (fromMainPage(e)) downloads.expect(url, name);
    });
    // A file a page reads itself before it saves it, in any console window: a restart would end it there too.
    ipcMain.on(WebChannel.downloadComing, (e, key: unknown, name: unknown) => {
      if (scopeOf(e) !== null) downloads.coming(e.sender, key, name);
    });
    ipcMain.on(WebChannel.downloadCame, (e, key: unknown, url: unknown) => {
      if (scopeOf(e) !== null) downloads.came(e.sender, key, url);
    });

    ipcMain.on(WebChannel.draftsTake, (e) => {
      e.returnValue = scopeOf(e) === null ? {} : keptDrafts.take(e.sender);
    });
    ipcMain.on(WebChannel.updateRestart, (e) => {
      if (fromMainPage(e)) void updates.restartNow();
    });

    // ---- second instance and quring:// (a login handoff, the certificate issuer's answer, a screen to open, or an extension's) ----
    let refusing = false;
    const refuseScreen = async (why: Exclude<OpenScreen, { kind: "open" }>) => {
      window.show();
      // Any page can send such addresses one after another: one message at a time.
      if (refusing) return;
      refusing = true;
      const other = why.kind === "otherServer";
      await showMessage({
        kind: "warning",
        title: productName(),
        message: say(other ? "open.otherServer" : "open.refused"),
        detail: other ? say("open.otherServerBody", { theirs: why.server, ours: SERVER_ORIGIN }) : say("open.refusedBody"),
      }).finally(() => {
        refusing = false;
      });
    };
    const openScreen = async (path: string) => {
      askedScreen = path;
      const page = window.webContents;
      // Loading over text not sent, or over the voice, would end it for an address any page can send: a window of its own then.
      // A page still loading holds nothing yet and would not answer; on the sign-in screen the person has to sign in first.
      if (!login.isOpen() && !page.isLoadingMainFrame() && page.getURL() !== SERVER_ORIGIN + path && (await unsentIn(page))) {
        const win = openConsoleWindow(ses, { onLoginPage }, window.win, null, path);
        win.show();
        win.focus();
        return;
      }
      window.showAt(path);
    };
    const handleScheme = (url: string) => {
      if (remote.handleUrl(url)) return;
      const screen = parseOpenUrl(url, SERVER_ORIGIN);
      if (screen !== null) return void (screen.kind === "open" ? openScreen(screen.path) : refuseScreen(screen));
      if (extensions.some((x) => x.handleUrl?.(url) === true)) return;
      void login.handleUrl(url);
    };
    onSchemeUrl = handleScheme;
    app.on("second-instance", (_e, argv) => {
      const url = findSchemeArg(argv);
      if (url) handleScheme(url);
      else window.show();
    });
    app.on("activate", () => window.show());

    followSignIn(ses, () => {
      access.ended();
      void access.refresh();
    });
    const last = before?.session ?? keptSignIn();
    const signedInAgain = last ? api.restoreSession(last).catch((e: unknown) => console.warn("[sign-in] not put back:", errorText(e))) : Promise.resolve();
    void signedInAgain.then(() => access.refresh()).then(() => named).finally(() => {
      // Loaded at once: over the first page, the app would ask a page that is only starting whether it holds text.
      const asked = pendingUrl === null ? null : parseOpenUrl(pendingUrl, SERVER_ORIGIN);
      if (asked?.kind === "open") {
        pendingUrl = null;
        askedScreen = asked.path;
        window.load(asked.path);
        // A restart may have left the window hidden or minimized; a first start shows it once it is drawn.
        if (before !== null) window.show();
      } else window.load(before?.view.url || "/");
      for (const w of before?.view.windows ?? []) {
        const page = pageOf(openConsoleWindow(ses, { onLoginPage }, null, w));
        keptDrafts.put(page, w.drafts ?? {});
      }
      if (justUpdated && updated !== null) {
        notifier.notify({ title: say("main.updated", { version: updated.version }), body: updated.changes.join("\n"), url: "/native", tag: "updated" });
      }
      void updates.check();
      updates.start();
      if (pendingUrl) handleScheme(pendingUrl);
      pendingUrl = null;
    });
  });

  // A resident: closing the last window does not quit (the tray's 종료 does).
  app.on("window-all-closed", () => {});
}

/** The server session: permissions only for the server's own pages, and only those a console uses (core/permissions). */
function lockServerSession(ses: Electron.Session): void {
  offerPcSound(ses, SERVER_ORIGIN);
  ses.setPermissionRequestHandler((wc, permission, cb, details) => {
    const mediaTypes = "mediaTypes" in details ? (details.mediaTypes ?? []) : [];
    cb(serverMayHave(permission, mediaTypes) && isSameOrigin(wc.getURL(), SERVER_ORIGIN));
  });
  ses.setPermissionCheckHandler(
    (_wc, permission, origin, details) =>
      serverMayHave(permission, details.mediaType ? [details.mediaType] : []) && isSameOrigin(origin, SERVER_ORIGIN),
  );
}

/** Forgets an approval of the network through the PC given on this PC. */
async function forgetAddress<T extends { domain: string }>(store: PinStore<T>, key: string): Promise<void> {
  if (!store.get(key)) return;
  const r = await showMessage({
    kind: "warning",
    title: say("main.forgetTarget"),
    message: say("main.forgetNet"),
    detail: say("main.forgetNetBody"),
    buttons: [say("common.delete"), say("common.cancel")],
    defaultId: 1,
    cancelId: 1,
    danger: true,
  });
  if (r === 0 && store.get(key)) store.forget(key);
}
