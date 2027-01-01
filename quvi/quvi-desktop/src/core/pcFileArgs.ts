// The arguments of the calls on this PC's files, read strictly: the server made them, and an agent wrote some of the words.
import { ASK_ABOVE } from "./pcAsks";
import type { FindQuery } from "./pcFind";
import type { GrantRules } from "./pcGrants";
import { say } from "./i18n";

/** An app that says this knows grants: what is not granted is neither found nor read (PCF-C2). */
export const GRANTS_CAP = "pc-grants";
export const ASK_TOOL = "pc_place_ask";
export const CHECK_TOOL = "pc_file_check";
export const WITHDRAW_TOOL = "pc_grant_withdraw";
export const FIND_TOOL = "pc_file_find";
export const READ_TOOL = "pc_file_read";
/** An app that says this saves, creates, undoes and opens. */
export const CHANGES_CAP = "pc-changes";
export const SAVE_TOOL = "pc_file_save";
export const CREATE_TOOL = "pc_file_create";
export const UNDO_TOOL = "pc_file_undo";
export const OPEN_TOOL = "pc_file_open";
/** An app that says this moves a file, and moves it back. */
export const MOVE_CAP = "pc-move";
export const MOVE_TOOL = "pc_file_move";
/** An app that says this puts a file in the recycle bin, and takes it back. */
export const DELETE_CAP = "pc-delete";
export const DELETE_TOOL = "pc_file_delete";
export const UNDELETE_TOOL = "pc_file_undelete";
export const BLOCK_CAP = "pc-block";
export const BLOCK_TOOL = "pc_file_block";
export const LISTS_TOOL = "pc_file_lists";

/** Where what is read goes, as the server says it now (PCF-I8), and who else sees the conversation (PCF-I12). */
export interface About {
  server: string;
  model: string;
  /** One opaque text for each other person, a different one in each conversation. */
  viewers: string[];
}

/** What the deployment sets (PCF-C5). */
export interface PolicyArgs {
  blocked: string[];
  heldOnly: boolean;
  maxBytes: number | null;
  grant: GrantRules;
  look: LookRules;
  change: ChangeRules;
}

/** What the deployment sets for changes (PCF-C5). */
export interface ChangeRules {
  readingOnly: boolean;
  /** How many files a turn changes before the person is asked (PCF-I9). */
  askAbove: number;
  /** Of one file; null: all. */
  keepCount: number | null;
  /** Null: for ever. */
  keepDays: number | null;
}

/** What the deployment adds to the look through a file (PCF-I6). */
export interface LookRules {
  words: string[];
  labels: string[];
  /** Numbers by their form: `#` is one digit, anything else itself. */
  forms: string[];
  unreadable: "ask" | "run";
}

/** With nothing the deployment sets: its first values (PCF-C5). */
export const NO_POLICY: PolicyArgs = {
  blocked: [],
  heldOnly: false,
  maxBytes: null,
  grant: { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null },
  look: { words: [], labels: [], forms: [], unreadable: "ask" },
  change: { readingOnly: false, askAbove: ASK_ABOVE, keepCount: null, keepDays: null },
};

export interface AskArgs {
  look: string;
  why: string;
  /** What the person typed in this turn; null when the turn is not of their own words. */
  said: string | null;
  want: "folder" | "file" | null;
  changes: boolean;
  about: About;
  policy: PolicyArgs;
}

export interface CheckArgs {
  paths: string[];
  about: About;
  policy: PolicyArgs;
}

export interface FindArgs {
  query: FindQuery;
  in: string | null;
  about: About;
  policy: PolicyArgs;
}

export interface ReadArgs {
  path: string;
  about: About;
  policy: PolicyArgs;
}

const MAX_LIMIT = 200;
const DEFAULT_LIMIT = 50;

export const bad = (what: string): never => {
  throw new Error(say("pc.badRequest", { what }));
};
export const text = (v: unknown, what: string): string => (typeof v === "string" && v !== "" ? v : bad(what));
export const maybe = (v: unknown, what: string): string | null => (v === null || v === undefined || v === "" ? null : text(v, what));
const texts = (v: unknown, what: string): string[] => (Array.isArray(v) && v.every((x) => typeof x === "string") ? (v as string[]) : bad(what));
const record = (v: unknown, what: string): Record<string, unknown> =>
  v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : bad(what);

function time(v: unknown, what: string): number | null {
  const s = maybe(v, what);
  if (s === null) return null;
  const at = Date.parse(s);
  return Number.isNaN(at) ? bad(what) : at;
}

export function aboutOf(raw: unknown): About {
  const a = record(raw, "about");
  return { server: text(a["server"], "about.server"), model: text(a["model"], "about.model"), viewers: texts(a["viewers"], "about.viewers") };
}

/** A policy that cannot be read whole is no policy: what it was to close would stay open. */
export function policyOf(raw: unknown): PolicyArgs {
  const p = record(raw, "policy");
  const max = p["maxBytes"] ?? null;
  if (max !== null && !(typeof max === "number" && max > 0)) bad("policy.maxBytes");
  if (typeof p["heldOnly"] !== "boolean") bad("policy.heldOnly");
  return {
    blocked: texts(p["blocked"], "policy.blocked"),
    heldOnly: p["heldOnly"] === true,
    maxBytes: max as number | null,
    grant: grantOf(p["grant"]),
    look: lookOf(p["look"]),
    change: changeOf(p["change"]),
  };
}

const flag = (v: unknown, first: boolean, what: string): boolean => (v === undefined ? first : typeof v === "boolean" ? v : bad(what));
const oneOf = <T extends string>(v: unknown, all: readonly T[], first: T, what: string): T => (v === undefined ? first : all.includes(v as T) ? (v as T) : bad(what));

function grantOf(raw: unknown): GrantRules {
  const first = NO_POLICY.grant;
  if (raw === undefined) return first;
  const g = record(raw, "policy.grant");
  const days = g["standingDays"] ?? null;
  if (days !== null && !(typeof days === "number" && days > 0)) bad("policy.grant.standingDays");
  const standingAllowed = flag(g["standingAllowed"], first.standingAllowed, "policy.grant.standingAllowed");
  const scope = oneOf(g["scope"], ["conversation", "standing"], first.scope, "policy.grant.scope");
  return {
    scope: standingAllowed ? scope : "conversation",
    subfolders: flag(g["subfolders"], first.subfolders, "policy.grant.subfolders"),
    standingAllowed,
    standingDays: days as number | null,
  };
}

function lookOf(raw: unknown): LookRules {
  const first = NO_POLICY.look;
  if (raw === undefined) return first;
  const l = record(raw, "policy.look");
  const list = (k: "words" | "labels" | "forms"): string[] => (l[k] === undefined ? [] : texts(l[k], `policy.look.${k}`));
  return { words: list("words"), labels: list("labels"), forms: list("forms"), unreadable: oneOf(l["unreadable"], ["ask", "run"], first.unreadable, "policy.look.unreadable") };
}

function changeOf(raw: unknown): ChangeRules {
  const first = NO_POLICY.change;
  if (raw === undefined) return first;
  const c = record(raw, "policy.change");
  const whole = (k: "keepCount" | "keepDays"): number | null => {
    const v = c[k] ?? null;
    return v === null || (typeof v === "number" && v > 0) ? v : bad(`policy.change.${k}`);
  };
  const askAbove = c["askAbove"] ?? first.askAbove;
  return {
    readingOnly: flag(c["readingOnly"], first.readingOnly, "policy.change.readingOnly"),
    askAbove: typeof askAbove === "number" && askAbove >= 0 ? askAbove : bad("policy.change.askAbove"),
    keepCount: whole("keepCount"),
    keepDays: whole("keepDays"),
  };
}

export function findArgs(a: Record<string, unknown>): FindArgs {
  const limit = a["limit"] ?? DEFAULT_LIMIT;
  if (typeof limit !== "number" || !Number.isInteger(limit) || limit < 1) bad("limit");
  return {
    query: {
      name: maybe(a["name"], "name"),
      after: time(a["modifiedAfter"], "modifiedAfter"),
      before: time(a["modifiedBefore"], "modifiedBefore"),
      limit: Math.min(limit as number, MAX_LIMIT),
    },
    in: maybe(a["in"], "in"),
    about: aboutOf(a["about"]),
    policy: policyOf(a["policy"]),
  };
}

export const readArgs = (a: Record<string, unknown>): ReadArgs => ({
  path: text(a["path"], "path"),
  about: aboutOf(a["about"]),
  policy: policyOf(a["policy"]),
});

interface ChangeArgs {
  /** One text for each turn of a conversation. */
  turn: string;
  why: string;
  about: About;
  policy: PolicyArgs;
}

/** The content waits on the server, and is this large and has this fingerprint. */
export interface CreateArgs extends ChangeArgs {
  path: string;
  size: number;
  sha256: string;
}

export interface SaveArgs extends CreateArgs {
  /** The fingerprint of what the change was made on. */
  readAs: string;
  /** The person changed the same part: the new content goes beside the file. */
  samePart: boolean;
}

export interface UndoArgs extends ChangeArgs {
  /** The kept version's id. */
  version: string;
  /** The fingerprint of what the change left. */
  readAs: string;
}

export interface MoveArgs extends ChangeArgs {
  path: string;
  /** Its new path, its name included. */
  to: string;
  /** It goes back to where it was moved from: where another file stands there now, beside it. */
  undo: boolean;
}

const print = (v: unknown, what: string): string => (typeof v === "string" && /^[0-9a-f]{64}$/.test(v) ? v : bad(what));
const changeArgs = (a: Record<string, unknown>): ChangeArgs => ({
  turn: text(a["turn"], "turn"),
  why: text(a["why"], "why").slice(0, 200),
  about: aboutOf(a["about"]),
  policy: policyOf(a["policy"]),
});

export function createArgs(a: Record<string, unknown>): CreateArgs {
  const size = a["size"];
  if (typeof size !== "number" || !Number.isSafeInteger(size) || size < 0) return bad("size");
  return { ...changeArgs(a), path: text(a["path"], "path"), size, sha256: print(a["sha256"], "sha256") };
}

export const saveArgs = (a: Record<string, unknown>): SaveArgs => ({
  ...createArgs(a),
  readAs: print(a["readAs"], "readAs"),
  samePart: flag(a["samePart"], false, "samePart"),
});

export const undoArgs = (a: Record<string, unknown>): UndoArgs => ({ ...changeArgs(a), version: text(a["version"], "version"), readAs: print(a["readAs"], "readAs") });

export const deleteArgs = (a: Record<string, unknown>): ChangeArgs & { path: string } => ({ ...changeArgs(a), path: text(a["path"], "path") });

/** `deleted`: what the delete was told by. */
export const undeleteArgs = (a: Record<string, unknown>): ChangeArgs & { deleted: string } => ({ ...changeArgs(a), deleted: text(a["deleted"], "deleted") });

export const moveArgs = (a: Record<string, unknown>): MoveArgs => ({ ...changeArgs(a), path: text(a["path"], "path"), to: text(a["to"], "to"), undo: flag(a["undo"], false, "undo") });

const CHECK_MAX = 50;

export function askArgs(a: Record<string, unknown>): AskArgs {
  return {
    look: text(a["look"], "look").slice(0, 200),
    why: text(a["why"], "why").slice(0, 200),
    said: maybe(a["said"], "said")?.slice(0, 500) ?? null,
    want: a["want"] === null || a["want"] === undefined ? null : oneOf(a["want"], ["folder", "file"] as const, "folder", "want"),
    changes: flag(a["changes"], false, "changes"),
    about: aboutOf(a["about"]),
    policy: policyOf(a["policy"]),
  };
}

export function checkArgs(a: Record<string, unknown>): CheckArgs {
  const paths = texts(a["paths"], "paths");
  if (paths.length === 0 || paths.length > CHECK_MAX || paths.includes("")) bad("paths");
  return { paths, about: aboutOf(a["about"]), policy: policyOf(a["policy"]) };
}

export function withdrawArgs(a: Record<string, unknown>): { id: string } | { path: string } {
  const id = maybe(a["id"], "id");
  const path = maybe(a["path"], "path");
  if ((id === null) === (path === null)) bad("id");
  return id !== null ? { id } : { path: path! };
}

/** A server that sends no policy with it closes nothing itself. */
export const blockArgs = (a: Record<string, unknown>): { path: string; policy: PolicyArgs } => ({
  path: text(a["path"], "path"),
  policy: a["policy"] === undefined ? NO_POLICY : policyOf(a["policy"]),
});
