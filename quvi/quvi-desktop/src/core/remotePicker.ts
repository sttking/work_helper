// The app's own 원격 서버 picker (ADR rd7pcn, ADR o4wn7s, contracts/src/native.ts `remoteDirs.pick`): the console
// page names a conversation (a new one not yet sent too) and nothing else; the app lists the servers the person may attach
// (`GET /api/remote-candidates`) with the account each logs in as and its tier, browses the chosen one's directories
// through the work space's own session, and adds the choice to the conversation's setup itself
// (`POST /api/sessions/:id/remote-dirs`, `{alias, host, dir}` — there is no mode: every command is judged). What is decided
// here is pure: the conversation id the page may pass, quring's answers checked, how a candidate is described, the alias
// offered first, the breadcrumbs and the parent of a directory, and whether a choice may be posted. It imports nothing of
// Node: the picker's page uses it.
import { say } from "./i18n";

/** `customer`: a customer domain. `fleet`: an internal box the person's reach rows declare. */
export type RemoteKind = "customer" | "fleet";

/** An alias is what the agent types: `ssh <alias>`. The server refuses any other (its own copy of this rule). */
export const REMOTE_ALIAS = /^[a-z0-9][a-z0-9-]{0,31}$/;

/** A server the person may attach, or why not — one of `GET /api/remote-candidates`'s `candidates`, checked. */
export interface RemoteCandidate {
  host: string;
  kind: RemoteKind;
  tier: number | null;
  route: string;
  usable: boolean;
  /** Why it cannot be attached now, in the person's words; null when it can. */
  reason: string | null;
  /** The account commands would log in as; null when not known here. */
  account: string | null;
  /** The domain's target directory for a customer server; null for an internal box. */
  defaultDir: string | null;
}

/** `POST /api/sessions/:id/remote-dirs`. */
export interface RemoteDirInput {
  alias: string;
  host: string;
  dir: string;
}

/** A conversation id as the page passes it: a short string of letters, digits and `._:-` (quring's are `c-<uuid>`). */
export const SESSION_ID = /^[A-Za-z0-9._:-]{1,128}$/;

export function isSessionId(v: unknown): v is string {
  return typeof v === "string" && SESSION_ID.test(v);
}

/** What the picker read of quring: the candidates, and the conversation's own state. */
export interface PickerData {
  /** The speaker's app is linked now; null when the conversation's state could not be read. */
  linked: boolean | null;
  candidates: RemoteCandidate[];
  /** The aliases the conversation has already — a new one must differ. */
  aliases: string[];
}

const KINDS: readonly RemoteKind[] = ["customer", "fleet"];
const strOrNull = (v: unknown): string | null => (typeof v === "string" ? v : null);
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {});

/** `GET /api/remote-candidates` (`{candidates}`), checked: a candidate without a host name or a known kind is left out; anything malformed is none. */
export function parseCandidates(raw: unknown): RemoteCandidate[] {
  const list = obj(raw)["candidates"];
  const candidates: RemoteCandidate[] = [];
  for (const c of Array.isArray(list) ? list : []) {
    const x = obj(c);
    const host = x["host"];
    if (typeof host !== "string" || host === "" || host.length > 255 || !KINDS.includes(x["kind"] as RemoteKind)) continue;
    const account = x["account"];
    candidates.push({
      host,
      kind: x["kind"] as RemoteKind,
      tier: typeof x["tier"] === "number" && Number.isSafeInteger(x["tier"]) ? x["tier"] : null,
      route: typeof x["route"] === "string" ? x["route"] : "",
      usable: x["usable"] === true,
      reason: strOrNull(x["reason"]),
      account: typeof account === "string" && account !== "" && account.length <= 128 ? account : null,
      defaultDir: strOrNull(x["defaultDir"]),
    });
  }
  return candidates;
}

/** `GET /api/sessions/:id/remote-dirs`, as the picker uses it: whether the app is linked, and the aliases taken. */
export function parseDirsState(raw: unknown): { linked: boolean; aliases: string[] } {
  const o = obj(raw);
  const aliases: string[] = [];
  for (const d of Array.isArray(o["dirs"]) ? o["dirs"] : []) {
    const a = obj(d)["alias"];
    if (typeof a === "string") aliases.push(a);
  }
  return { linked: o["linked"] === true, aliases };
}

/**
 * How the picker describes a candidate: the account commands log in as, and its tier. An internal box with no tier
 * stated is read as Tier-1 (as the app connects to it); a Tier-1 box asks the issuer's step-up when the conversation
 * first connects to it.
 */
export function describeCandidate(c: Pick<RemoteCandidate, "kind" | "tier" | "account">): { account: string; tier: string | null } {
  const account =
    c.account !== null ? (c.kind === "fleet" ? say("picker.myAccount", { account: c.account }) : say("picker.account", { account: c.account })) : c.kind === "fleet" ? say("picker.myAccountUndeclared") : say("picker.accountLater");
  if (c.kind === "customer") return { account, tier: c.tier !== null ? `Tier-${c.tier}` : null };
  const tier = c.tier !== null && c.tier >= 2 ? `Tier-${c.tier}` : say("picker.tier1", { undeclared: c.tier === null ? say("picker.tierUndeclared") : "" });
  return { account, tier };
}

/**
 * The alias offered first for `host`: its name lower-cased, every run of other characters a `-`, cut to the alias's
 * length — and, when that is taken, the same with `-2`, `-3`, …. Empty when nothing of the name is usable.
 */
export function defaultAlias(host: string, taken: readonly string[] = []): string {
  const base = host
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 32)
    .replace(/-+$/, "");
  if (!REMOTE_ALIAS.test(base)) return "";
  if (!taken.includes(base)) return base;
  for (let i = 2; i < 100; i++) {
    const s = `-${i}`;
    const a = base.slice(0, 32 - s.length).replace(/-+$/, "") + s;
    if (!taken.includes(a)) return a;
  }
  return "";
}

/** The parts of an absolute path, `.` dropped and `..` taken back. */
function parts(path: string): string[] {
  const out: string[] = [];
  for (const p of path.split("/")) {
    if (p === "" || p === ".") continue;
    if (p === "..") out.pop();
    else out.push(p);
  }
  return out;
}

/** The breadcrumbs of an absolute directory: `/`, then each part with the path up to it. */
export function crumbs(path: string): { name: string; path: string }[] {
  const out = [{ name: "/", path: "/" }];
  let at = "";
  for (const part of parts(path)) {
    at = `${at}/${part}`;
    out.push({ name: part, path: at });
  }
  return out;
}

/** The directory above an absolute one; null at `/`. */
export function parentDir(path: string): string | null {
  const p = parts(path);
  if (p.length === 0) return null;
  return "/" + p.slice(0, -1).join("/");
}

/** A child directory of `path`; throws on a name that is not one plain name. */
export function childDir(path: string, name: string): string {
  if (name === "" || name === "." || name === ".." || name.includes("/") || /[\u0000-\u001f\u007f]/.test(name)) {
    throw new Error(say("picker.badDir", { name: JSON.stringify(name) }));
  }
  return "/" + [...parts(path), name].join("/");
}

/** Why the choice may not be posted — null when it may. */
export function attachRefusal(input: RemoteDirInput, candidate: RemoteCandidate | undefined, aliases: readonly string[]): string | null {
  if (!candidate) return say("picker.notAttachable");
  if (!candidate.usable) return candidate.reason ?? say("picker.notNow", { host: candidate.host });
  if (!REMOTE_ALIAS.test(input.alias)) return say("picker.badAlias");
  if (aliases.includes(input.alias)) return say("picker.aliasTaken", { alias: input.alias });
  if (typeof input.dir !== "string" || !input.dir.startsWith("/")) return say("picker.pickDir");
  return null;
}

/** The person's words from quring's refusal (`{ok:false, reason}` or `{ok:false, refused}`), or a line from the status. */
export function refusalOf(body: unknown, status: number): string {
  const o = obj(body);
  for (const k of ["reason", "refused", "error", "message"]) {
    const v = o[k];
    if (typeof v === "string" && v.trim() !== "") return v.slice(0, 500);
  }
  return say("picker.refused", { status });
}
