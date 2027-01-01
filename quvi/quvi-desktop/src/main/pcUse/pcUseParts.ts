// What conversations use of this PC besides its files, put together for the app. A new kind of thing adds its
// call handler here, and its stop to `stops`. The grants stand in the window of the
// folders too (main/pcFiles/pcFilesUse.ts), which is where a person takes any of them back.
import { createHash } from "node:crypto";
import { hostname, networkInterfaces } from "node:os";
import { join } from "node:path";
import { app } from "electron";
import { errorText } from "../../core/format";
import { NO_POLICY } from "../../core/pcFileArgs";
import type { AskWay } from "../../core/pcShell";
import { oneNamed, type Thing, THINGS, type UseGrant } from "../../core/pcUse";
import { judgeBash } from "../../core/bashRules";
import { judgePowershell, readsMore } from "../../core/powershellRules";
import type { RunningSet } from "../../core/running";
import type { QuringApi } from "../api";
import { SERVER_ORIGIN } from "../config";
import { openLocal } from "../localWindow";
import { pcControlParts } from "../pcControl/pcControlParts";
import type { CallHandler } from "../relay/callKinds";
import { pcCameraCalls } from "../relay/pcCameraCalls";
import { pcUseCalls } from "../relay/pcUseCalls";
import { pcShellCalls } from "../relay/pcShellCalls";
import { fileHelperIn, helperPrograms, keepPrograms } from "../pcFiles/fileHelper";
import { PcLists } from "../pcFiles/pcLists";
import { PcRecord } from "../pcFiles/pcRecord";
import { PcTold } from "../pcFiles/pcTold";
import { disk } from "../pcFiles/thisPc";
import { Camera } from "./camera";
import { CommandKeep } from "./commandKeep";
import { readParts, Shell } from "./shell";
import { UseAsk } from "./useAsk";
import { UseGrants } from "./useGrants";

export interface PcUseParts {
  handlers: CallHandler[];
  grants: UseGrants;
  /** What was done on this PC, for the person; the files' too. */
  record: PcRecord;
  /** Tells the server of grants, their ends and blocks; the files' too. */
  told: PcTold;
  /** The places the person blocked, for the files and the commands alike. */
  lists: PcLists;
  /** Keeps commands out of them; `holds` tells whether a path leads into one, for the windows on the screen too. */
  keep: CommandKeep;
  /** One was blocked just now: closed at once where commands may be running. */
  blocked(): void;
  /** Whether commands are run on this system: then there is something to take back in the window. */
  shell: boolean;
  /** What this PC can be used for and no grant for all conversations stands for yet. */
  allowable(): Thing[];
  /** Which ones of it there are; null for what a PC has one of. */
  names(thing: Thing): Promise<string[] | null>;
  /** The person allowed it for all conversations in the app's window (PCU-I14). */
  allow(p: { thing: Thing; name: string | null; ask?: AskWay }): void;
  /** Asks the server what is over and ends it here. */
  hearEnded(): Promise<void>;
  stop(): void;
  account(user: string): void;
  signedOut(): void;
  /** The console's colours, for what stands on the screen meanwhile. */
  style(style: unknown): void;
  close(): void;
  /** The app ends now: stops the commands. Settles when they are stopped; null when there is nothing to wait for. */
  endCommands(): Promise<void> | null;
}

/** How often it is asked whether the grant of a running command still stands. */
const HEAR_MS = 30_000;

/** As the server makes it of the device's name (PcShellTool): a call for one of a person's PCs is taken by that one. */
export const atCap = (device: string): string => `pc-at-${createHash("sha256").update(device).digest("hex").slice(0, 12)}`;

export function pcUseParts(api: QuringApi, device: string, running: RunningSet, waits: (call: string) => Promise<boolean>): PcUseParts {
  let user: string | null = null;
  const post = <T>(path: string, body: unknown): Promise<T | null> =>
    api.postJson<T>(path, body).catch((e: unknown) => {
      console.warn("[pc-use] the server was not asked:", path, errorText(e));
      return null;
    });
  const told = new PcTold(join(app.getPath("userData"), "pc-told.json"), api);
  const tell = (act: "grant" | "end", g: UseGrant, conversation: string | null, why: string | null): void =>
    told.tell("/relay/pc-files/grant-changed", { act, id: g.id, scope: g.scope, changes: false, conversation, why, device });
  const camera = new Camera();
  const shell = new Shell();
  // Not measured on a Mac, whose system asks for the camera in the app's own words.
  const cameraAble = process.platform !== "darwin";
  const holdDir = join(process.resourcesPath, "hold");
  const data = app.getPath("userData");
  const lists = new PcLists(join(data, "pc-files.json"));
  // Of a Mac or a Linux PC no place can be blocked yet (PCF-I2).
  const kept = process.platform === "win32" && fileHelperIn(holdDir);
  const keep = new CommandKeep({
    programs: kept ? keepPrograms(holdDir) : null,
    blocked: () => lists.blocked(),
    needed: async () => {
      const f = await helperPrograms(holdDir).facts();
      return [f.home, f.homes, ...f.appData, ...f.system, data, process.resourcesPath].filter((p): p is string => !!p);
    },
    real: (p) => disk.real(p),
    file: join(data, "pc-closed.json"),
  });
  const record = new PcRecord(join(app.getPath("userData"), "pc-files-record.jsonl"));
  /** What stands still at once when its grant ends, the person signs out or everything is stopped. */
  const stops: Partial<Record<Thing, (grant?: string) => void>> = {
    camera: () => camera.stop(),
    shell: (grant) => shell.stop(grant),
    screen: () => hands.check(),
    mouse: () => hands.check(),
    keyboard: () => hands.check(),
  };
  const stop = (): void => {
    camera.stop();
    shell.stop();
    hands.stop();
  };
  const grants: UseGrants = new UseGrants({
    file: join(app.getPath("userData"), "pc-use-grants.json"),
    who: () => (user === null ? null : `${SERVER_ORIGIN} ${user}`),
    ended: (g, why) => {
      stops[g.thing]?.(g.id);
      // A conversation that is gone has no one to tell it to.
      if (why !== "gone") tell("end", g, g.conversation, why);
    },
  });
  const ask = new UseAsk({
    grants,
    blocks: kept,
    open: (input, opts) => openLocal("pc-use-grant", input, opts),
    waits: (c) => waits(c.id),
    granted: (c, g) => tell("grant", g, String(c.conversation.id), null),
  });
  const hearEnded = async (): Promise<void> => {
    if (grants.all().length === 0) return;
    const r = await post<{ gone?: unknown; withdrawn?: unknown }>("/relay/pc-files/gone", { conversations: grants.conversations().slice(0, 200) });
    const ids = (v: unknown): string[] => (Array.isArray(v) ? v.map(String) : []);
    grants.over(ids(r?.gone), ids(r?.withdrawn));
  };
  /** One withdrawn in a conversation must be asked for again, and not refused by the server once it was used. */
  const heard = (): Promise<unknown> => Promise.race([hearEnded(), new Promise((go) => setTimeout(go, 5_000))]);
  const hands = pcControlParts({
    grants: async (c, w) => {
      await heard();
      return ask.ask(c, w.things.map((thing) => ({ thing, names: null, name: null })), w);
    },
    holds: (id) => grants.holds(id),
    anyBlocked: () => lists.blocked().length > 0,
    blocked: (paths) => Promise.all(paths.map((p) => keep.holds(p))),
  });
  return {
    handlers: [
      hands.handler,
      pcCameraCalls({
        able: cameraAble,
        names: () => camera.names(),
        photo: (name, conversation, move, mayStart) => camera.photo(name, conversation, move, mayStart),
        stop: () => camera.stop(),
        grant: async (c, a, cameras, wanted) => {
          await heard();
          return (await ask.ask(c, [{ thing: "camera", names: cameras, name: wanted }], a))[0]!;
        },
        grants: (c, policy) => grants.of("camera", String(c.conversation.id), policy.grant),
        holds: (id) => grants.holds(id),
      }),
      pcShellCalls({
        shell: process.platform === "win32" ? "powershell" : "bash",
        at: atCap(device),
        waits,
        keep: {
          ready: (on) => keep.ready(on),
          holds: (at) => keep.holds(at),
          check: (at, file, on) => keep.check(at, file, on),
        },
        pcNames: () => [hostname(), ...Object.values(networkInterfaces()).flatMap((i) => (i ?? []).map((a) => a.address))],
        where: () => shell.where(),
        risks: async (h, script, dir) =>
          (h.name === "bash" ? judgeBash(script, dir, h.home) : judgePowershell(script, readsMore(script) ? null : await readParts(h, script))).reasons,
        grant: async (c, a) => {
          // One withdrawn in a conversation runs nothing more, though this app has not heard of it yet.
          await Promise.race([hearEnded(), new Promise((go) => setTimeout(go, 5_000))]);
          return (await ask.ask(c, [{ thing: "shell", names: null, name: null }], a))[0]!;
        },
        holds: (id) => grants.one(id),
        stopAsking: (id) => grants.askBy(id, "never"),
        start: async (p) => {
          const job = await shell.start(p);
          // Its grant may run out, or be withdrawn where this app does not hear of it by itself.
          const look = setInterval(() => void hearEnded().then(() => grants.holds(job.grant) || job.stop()), HEAR_MS);
          void job.done.then(() => clearInterval(look));
          return job;
        },
        job: (id, conversation) => shell.job(id, conversation),
        goesOn: (job, label) => {
          const id = `job-${job.id}`;
          running.add(id, "pc", label, () => job.stop(), job.startedAt);
          void job.done.then(() => running.remove(id));
        },
        record: (line) => record.add(line),
      }),
      pcUseCalls({
        withdraw: (c, thing, said) => {
          const names = grants.all().flatMap((g) => (g.thing === thing && g.name !== null ? [g.name] : []));
          const name = said === null ? null : oneNamed([...new Set(names)], said);
          return said !== null && name === null ? 0 : grants.withdrawIn(thing, String(c.conversation.id), name).length;
        },
      }),
    ],
    grants,
    record,
    told,
    lists,
    keep,
    blocked: () => {
      if (grants.all().some((g) => g.thing === "shell")) void keep.blockedNow().catch((e: unknown) => console.warn("[pc-shell]", errorText(e)));
    },
    shell: true,
    allowable: () => {
      const able: Partial<Record<Thing, boolean>> = { camera: cameraAble, screen: hands.able, mouse: hands.able, keyboard: hands.able, shell: true };
      const standing = new Set(grants.all().flatMap((g) => (g.scope === "standing" ? [g.thing] : [])));
      return user === null ? [] : THINGS.filter((t) => able[t] === true && !standing.has(t));
    },
    names: async (thing) => (thing === "camera" ? camera.names() : null),
    // What the deployment sets comes with each call, and ends there what it does not let stand.
    allow: (p) => tell("grant", grants.add({ ...p, scope: "standing", conversation: "", title: "" }, NO_POLICY.grant), null, null),
    hearEnded,
    stop,
    account: (now) => {
      if (user !== now) stop();
      user = now;
      told.account(now);
      void hearEnded();
    },
    signedOut: () => {
      user = null;
      stop();
      hands.signedOut();
    },
    style: (s) => hands.style(s),
    close: () => hands.close(),
    endCommands: () => shell.end(),
  };
}
