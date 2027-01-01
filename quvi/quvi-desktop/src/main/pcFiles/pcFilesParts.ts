// The use of this PC's files put together for the app: the call kinds, the tray's row and what ends it all. On a system other
// than Windows, or without the helper in the app, there is none of it: no call is listed and nothing is drawn.
import { readdir, stat } from "node:fs/promises";
import { join } from "node:path";
import { app, dialog, type MenuItemConstructorOptions, Notification, shell } from "electron";
import { errorText } from "../../core/format";
import { type Grant, inGranted } from "../../core/pcGrants";
import { nameMarked } from "../../core/pcLook";
import type { Hit } from "../../core/pcOffer";
import { productName } from "../../core/product";
import { askedOf, canOf } from "../../core/pcUseWords";
import { visible } from "../../core/visible";
import type { QuringApi } from "../api";
import { appIcon } from "../branding";
import type { PcUseParts } from "../pcUse/pcUseParts";
import { SERVER_ORIGIN } from "../config";
import { openLocal } from "../localWindow";
import type { CallHandler } from "../relay/callKinds";
import { pcBlockCalls } from "../relay/pcBlockCalls";
import { pcChangeCalls } from "../relay/pcChangeCalls";
import { pcFileCalls, Withheld } from "../relay/pcFileCalls";
import { fileHelperIn, helperPrograms } from "./fileHelper";
import { KeptVersions } from "./keptVersions";
import { LookAnswers } from "./lookAsk";
import { lookThrough } from "./lookThrough";
import { PcFiles } from "./pcFiles";
import { PcFilesUse, untilNote, whereNote } from "./pcFilesUse";
import { PcGrantAsk } from "./pcGrantAsk";
import { PcGrants } from "./pcGrants";
import { PcBin } from "./pcBin";
import { disk } from "./thisPc";
import { say } from "../../core/i18n";

export interface PcFilesParts {
  handlers: CallHandler[];
  tray(): MenuItemConstructorOptions[];
  /** Ends the helper and every read under way. */
  stop(): void;
  /** Who is signed in, as the link's server says. */
  account(user: string): void;
  /** Signed out: the next person's conversations are others'. */
  signedOut(): void;
}

const RECENT = 60;
const useNote = (g: ReturnType<PcUseParts["grants"]["all"]>[number]): string => [...askedOf(g), untilNote(g)].join(" · ");

/** Windows' own list of recent documents: where each leads, by the names and dates of its shortcuts. None of the documents is opened. */
async function recentDocuments(): Promise<Hit[]> {
  const at = app.getPath("recent");
  const links = (await readdir(at)).filter((n) => /\.lnk$/i.test(n));
  const dated = await Promise.all(links.map(async (n) => ({ n, modified: (await stat(join(at, n)).catch(() => null))?.mtimeMs ?? 0 })));
  return dated
    .sort((a, b) => b.modified - a.modified)
    .slice(0, RECENT)
    .flatMap(({ n, modified }) => {
      try {
        const path = shell.readShortcutLink(join(at, n)).target;
        // A folder's shortcut is not told from a file's here; the place is opened and judged before it is shown.
        return /^[a-z]:\\/i.test(path) ? [{ path, folder: !/\.[^.\\]{1,5}$/.test(path), modified }] : [];
      } catch {
        return [];
      }
    });
}

export function pcFilesParts(api: QuringApi, device: string, others: PcUseParts): PcFilesParts {
  const dir = join(process.resourcesPath, "hold");
  const able = process.platform === "win32" && fileHelperIn(dir);
  const data = app.getPath("userData");
  let user: string | null = null;
  const post = <T>(path: string, body: unknown): Promise<T | null> =>
    api.postJson<T>(path, body).catch((e: unknown) => {
      console.warn("[pc-files] the server was not asked:", path, errorText(e));
      return null;
    });
  const lists = others.lists;
  const record = others.record;
  const told = others.told;
  const withheld = new Withheld();
  const answers = new LookAnswers();
  const tellEnd = (g: Grant, why: string): void =>
    told.tell("/relay/pc-files/grant-changed", { act: "end", id: g.id, scope: g.scope, changes: g.changes, conversation: g.conversation, why, device });
  const grants: PcGrants = new PcGrants({
    file: join(data, "pc-grants.json"),
    who: () => (user === null ? null : `${SERVER_ORIGIN} ${user}`),
    ended: (g, why) => {
      files.stopGrant(g.id);
      // The way back from an answer to leave a file out: withdraw the place and open it again.
      if (g.conversation !== null) answers.forget(g.conversation);
      record.add({ act: "end", path: g.place.path, note: why });
      // A conversation that is gone has no one to tell it to.
      if (why !== "gone") tellEnd(g, why);
    },
    replaced: (g) => tellEnd(g, "person"),
  });
  const files = new PcFiles({
    programs: helperPrograms(dir),
    disk,
    personal: () => lists.blocked(),
    deployment: { seen: (paths) => lists.deploymentSeen(paths), saw: (places) => lists.sawDeployment(places) },
    own: [data],
    holds: (id) => grants.holds(id),
    env: process.env,
    refused: (path, why) => record.add({ act: "refused", path, note: why }),
  });
  const pick = async (title: string, buttonLabel: string, kind: "folder" | "file"): Promise<string[]> =>
    (await dialog.showOpenDialog({ title, buttonLabel, properties: [kind === "folder" ? "openDirectory" : "openFile", "multiSelections", "dontAddToRecent"] })).filePaths;
  /** Asks the server what is over and ends it here. A server not reached ends nothing. */
  const hearEnded = async (): Promise<void> => {
    if (grants.all().length === 0) return;
    const r = await post<{ gone?: unknown; withdrawn?: unknown }>("/relay/pc-files/gone", { conversations: grants.conversations().slice(0, 200) });
    if (Array.isArray(r?.gone)) grants.gone(r.gone.map(String));
    if (Array.isArray(r?.withdrawn)) grants.withdrawn(r.withdrawn.map(String));
  };
  const use = new PcFilesUse({
    files,
    lists,
    grants,
    record,
    open: (opts) => openLocal("pc-files", null, opts),
    choose: () => pick(say("pcFiles.pickBlock"), say("pcFiles.block"), "folder"),
    known: () => (["desktop", "documents", "downloads", "home"] as const).map((n) => app.getPath(n)),
    tell: (act, count) => told.tell("/relay/pc-files/list-changed", { act, count, device }),
    hearEnded: async () => void (await Promise.all([hearEnded(), others.hearEnded()])),
    folders: able,
    commands: {
      blocked: () => others.blocked(),
      unblocked: async (p) => {
        await others.keep.unblocked(p);
        // It may stand in another one that is still blocked.
        others.blocked();
      },
    },
    others: {
      list: () => others.grants.all().map((g) => ({ id: g.id, name: canOf(g), brief: [whereNote(g), ...askedOf(g)].join(" · "), note: useNote(g) })),
      withdraw: (id) => others.grants.withdraw(id),
      allowable: () => others.allowable(),
      names: (thing) => others.names(thing),
      allow: (p) => others.allow(p),
    },
  });
  const ask = new PcGrantAsk({
    files,
    grants,
    open: (input, opts) => openLocal("pc-grant", input, opts),
    choose: (kind) => pick(kind === "folder" ? say("pcFiles.pickFolder") : say("pcFiles.pickFile"), say("pcFiles.pick"), kind),
    recent: recentDocuments,
    hearEnded,
    granted: (c, a, g) => {
      use.approved(c, a.about);
      record.add({ act: "grant", path: g.place.path, note: g.scope === "standing" ? say("pcFiles.standing") : say("pcFiles.thisConversation") });
      told.tell("/relay/pc-files/grant-changed", { act: "grant", id: g.id, scope: g.scope, changes: g.changes, conversation: String(c.conversation.id), why: null, device });
    },
  });
  return {
    handlers: [
      pcFileCalls(
        {
          files,
          able,
          ask: (c, a) => ask.ask(c, a),
          grants: (c, policy) => grants.of(String(c.conversation.id), policy.grant),
          withdraw: (by) => grants.withdraw(by, "asked").length,
          viewers: (c, about) => use.viewers(c, about),
          approved: (c, about) => use.approved(c, about),
          marked: (name, policy) => nameMarked(name, policy.look.words),
          look: (c, all, about, policy) => lookThrough(c, all, about, policy, answers, (input, opts) => openLocal("pc-look", input, opts)),
          found: (count) => record.add({ act: "find", path: null, note: say("pcFiles.count", { n: count }) }),
          readOut: (r) => record.add({ act: "read", path: r.path, sha256: r.sha256 }),
          left: (r) => record.add({ act: "left", path: r.path, sha256: r.sha256 }),
        },
        withheld,
      ),
      pcChangeCalls({
        files,
        kept: new KeptVersions(join(data, "pc-kept")),
        bin: new PcBin(join(data, "pc-bin.json")),
        able,
        ask: (c, a, reading) => ask.forChanges(c, a, reading),
        grants: (c, policy) => grants.of(String(c.conversation.id), policy.grant),
        path: (conversation, sent) => withheld.path(conversation, sent),
        fetch: (path) => api.fetch(path),
        openFile: (path) => shell.openPath(path),
        waits: (name) => new Notification({ title: productName(), body: say("pcFiles.heldOpen", { name: visible(name) }), icon: appIcon() }).show(),
        hear: hearEnded,
        record: (line) => record.add(line),
      }),
      pcBlockCalls({
        able,
        block: (path, policy) => use.block(path, policy),
        granted: (c, path, policy) => inGranted(path, grants.of(String(c.conversation.id), policy.grant)),
        show: () => use.show(),
      }),
    ],
    tray: () => (able || others.shell ? [{ id: "pc-folder", label: say("pcFiles.menu"), click: () => use.show() }] : []),
    stop: () => files.stop(),
    account: (now) => {
      if (user !== now) files.stop();
      user = now;
      void use.hearEnded();
    },
    signedOut: () => {
      user = null;
      files.stop();
      use.forgetViewers();
      withheld.clear();
      answers.forget();
    },
  };
}
