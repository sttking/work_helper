// The 원격 서버 picker (ADR rd7pcn, ADR o4wn7s, contracts/src/native.ts `remoteDirs.pick`): the console page names a
// conversation (a new conversation not yet sent too) and gets nothing back. The app's own page, drawn inside the main
// window over a dimmed backdrop (localWindow.ts — a view of the app's, not the console page), lists the servers quring says
// the person may attach (`GET /api/remote-candidates`) with the account each logs in as and its tier, browses the chosen
// one's directories through a session opened the way 서버's work space opens it (workspace/sessions.ts — this PC's
// certificate connection as the person's own account, a Tier-1 box after the step-up, or quring's session on the account
// it keeps, over the relay link), and adds the choice to the conversation's remote servers (`POST /api/sessions/:id/remote-dirs`).
// quring's `/api` doors take the person's bearer token, not the cookie alone, so each request carries a fresh one
// (api.ts `accessToken`). Every request of the picker is checked here against what was read from quring; the page's own
// words decide nothing. The session ends with the picker — but on this PC its connection is opened as the conversation's
// kept connection to that server (workspace/sessions.ts `keepFor`, core/keptConnections.ts), keyed by the conversation id
// the page named: a relayed call's `conversation.id` is that same id, so the conversation's first call on the server runs
// over it and a Tier-1 box asks the step-up once. It ends on the kept connections' usual events, not with the picker.
import { errorText } from "../core/format";
import {
  attachRefusal,
  childDir,
  crumbs,
  describeCandidate,
  parentDir,
  parseCandidates,
  parseDirsState,
  type PickerData,
  type RemoteCandidate,
  type RemoteDirInput,
  refusalOf,
} from "../core/remotePicker";
import type { PickerAttach, PickerAttachAnswer, PickerListAnswer, PickerStateAnswer } from "../shared/local";
import type { QuringApi } from "./api";
import { type LocalWindowHandle, openLocal } from "./localWindow";
import type { HostSession, Sessions } from "./workspace/sessions";
import type { RemoteFiles } from "./workspace/remoteFiles";
import { say } from "../core/i18n";

/** How many links of one directory are looked into to tell a directory from a file — a display bound, not a policy. */
const LINKS_LOOKED_INTO = 200;

const notSignedIn = () => say("picker.signIn");

/** The window's request payload, as an object. */
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {});

export class RemotePicker {
  private readonly windows = new Map<string, LocalWindowHandle<null>>();

  constructor(
    private readonly api: QuringApi,
    private readonly sessions: Sessions,
  ) {}

  /** Opens the picker for the conversation, or brings its open one forward. `sessionId` is checked by the caller (`isSessionId`). */
  pick(sessionId: string): void {
    const open = this.windows.get(sessionId);
    if (open?.isOpen()) {
      open.focus();
      return;
    }
    const base = `/api/sessions/${encodeURIComponent(sessionId)}/remote-dirs`;
    let data: PickerData | null = null;
    let current: { host: string; session: HostSession; files: RemoteFiles } | null = null;
    /** Each `browse` takes a number; a session that opens after a later one was asked for is closed at once. */
    let generation = 0;
    let closed = false;
    const end = () => {
      current?.session.close();
      current = null;
    };

    const bearer = async (): Promise<Record<string, string> | null> => {
      const token = await this.api.accessToken();
      return token ? { Authorization: `Bearer ${token}` } : null;
    };

    const candidate = (host: unknown): RemoteCandidate | undefined =>
      typeof host === "string" ? data?.candidates.find((c) => c.host === host) : undefined;

    const listing = async (files: RemoteFiles, host: string, path: string): Promise<PickerListAnswer> => {
      const l = await files.list(path);
      const dirs: string[] = [];
      let looked = 0;
      let partial = false;
      for (const e of l.entries) {
        if (e.kind === "dir") dirs.push(e.name);
        else if (e.kind === "link") {
          if (looked >= LINKS_LOOKED_INTO) {
            partial = true;
            continue;
          }
          looked++;
          const st = await files.stat(childDir(l.path, e.name)).catch(() => null);
          if (st?.kind === "dir") dirs.push(e.name);
        }
      }
      dirs.sort((a, b) => a.localeCompare(b));
      return { ok: true, host, path: l.path, parent: parentDir(l.path), crumbs: crumbs(l.path), dirs, partial };
    };

    const requests: Record<string, (payload: unknown) => Promise<unknown>> = {
      state: async (): Promise<PickerStateAnswer> => {
        let auth: Record<string, string> | null;
        let candidates;
        try {
          auth = await bearer();
          if (!auth) return { ok: false, reason: notSignedIn() };
          candidates = parseCandidates(await this.api.getJson<unknown>("/api/remote-candidates", auth));
        } catch (e) {
          return { ok: false, reason: say("picker.unread", { error: errorText(e) }) };
        }
        // The aliases taken: the conversation's own list. Unreadable, nothing is taken here — quring refuses a duplicate.
        let own: { linked: boolean | null; aliases: string[] } = { linked: null, aliases: [] };
        try {
          own = parseDirsState(await this.api.getJson<unknown>(base, auth));
        } catch (e) {
          console.warn("[picker] the conversation's remote servers:", errorText(e));
        }
        data = { candidates, linked: own.linked, aliases: own.aliases };
        return {
          ok: true,
          linked: data.linked,
          aliases: data.aliases,
          hosts: data.candidates.map((c) => ({ host: c.host, kind: c.kind, usable: c.usable, why: c.reason, ...describeCandidate(c) })),
        };
      },
      browse: async (payload): Promise<PickerListAnswer> => {
        const c = candidate(obj(payload)["host"]);
        if (!c) return { ok: false, reason: say("picker.notAttachable") };
        if (!c.usable) return { ok: false, reason: c.reason ?? say("picker.notNow", { host: c.host }) };
        const mine = ++generation;
        end();
        let session: HostSession;
        try {
          session = await this.sessions.open(c.host, () => undefined, { keepFor: sessionId });
        } catch (e) {
          return { ok: false, reason: errorText(e) };
        }
        if (closed || mine !== generation) {
          session.close();
          return { ok: false, reason: say("picker.otherPicked") };
        }
        try {
          const files = await session.files();
          current = { host: c.host, session, files };
          // The domain's target directory when it is absolute; otherwise where the session's files start.
          const start = c.defaultDir?.startsWith("/") ? c.defaultDir : files.home;
          return await listing(files, c.host, start).catch(() => listing(files, c.host, files.home));
        } catch (e) {
          if (current?.session === session) end();
          else session.close();
          return { ok: false, reason: errorText(e) };
        }
      },
      list: async (payload): Promise<PickerListAnswer> => {
        const path = obj(payload)["path"];
        if (!current) return { ok: false, reason: say("picker.pickServer") };
        if (typeof path !== "string" || !path.startsWith("/") || path.length > 4096) return { ok: false, reason: say("picker.badPath") };
        try {
          return await listing(current.files, current.host, path);
        } catch (e) {
          return { ok: false, reason: errorText(e) };
        }
      },
      attach: async (payload): Promise<PickerAttachAnswer> => {
        const p = obj(payload) as Partial<PickerAttach>;
        const input: RemoteDirInput = {
          alias: typeof p.alias === "string" ? p.alias.trim() : "",
          host: typeof p.host === "string" ? p.host : "",
          dir: typeof p.dir === "string" ? p.dir : "",
        };
        const refused = attachRefusal(input, candidate(input.host), data?.aliases ?? []);
        if (refused) return { ok: false, reason: refused };
        let res: Response;
        let body: unknown = null;
        try {
          const auth = await bearer();
          if (!auth) return { ok: false, reason: notSignedIn() };
          res = await this.api.fetch(base, { method: "POST", headers: { "Content-Type": "application/json", ...auth }, body: JSON.stringify(input) });
          const text = await res.text();
          try {
            body = text ? (JSON.parse(text) as unknown) : null;
          } catch {
            body = null;
          }
        } catch (e) {
          return { ok: false, reason: say("picker.unreachable", { error: errorText(e) }) };
        }
        if (!res.ok || obj(body)["ok"] !== true) return { ok: false, reason: refusalOf(body, res.status) };
        // Added to the setup: the console hears it on its live stream, and the window is done.
        setImmediate(() => h.close());
        return { ok: true };
      },
    };

    const h = openLocal<null>("remote-picker", {}, {
      title: say("picker.title"),
      over: "main",
      width: 760,
      height: 640,
      onRequest: async (name, payload) => {
        const r = Object.hasOwn(requests, name) ? requests[name] : undefined;
        return r ? r(payload) : null;
      },
    });
    this.windows.set(sessionId, h);
    h.onClosed(() => {
      closed = true;
      generation++;
      end();
      if (this.windows.get(sessionId) === h) this.windows.delete(sessionId);
    });
  }
}
