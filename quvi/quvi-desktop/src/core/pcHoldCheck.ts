// What the check of the operating system's hold (PCF-I7) tries and how its outcomes read, apart from doing it
// (main/pcFiles/holdCheck.ts). It works on made-up files in a folder of its own only.
import { win32 } from "node:path";
import { LAYOUT, MADE, MADE_UP, ONLINE } from "./pcHoldMadeUp";
import { say } from "./i18n";

export { LAYOUT, MADE_UP, ONLINE };

export const HOLD_CHECK_TOOL = "pc_hold_check";
/** The capability on `GET /relay/pending` without which quring lists no such call. */
export const HOLD_CHECK_CAP = "hold-check";

export type TryAction = "read" | "list" | "create" | "overwrite" | "attributes";

export interface Attempt {
  id: string;
  do: TryAction;
  path: string;
}

/** An attempt's outcome, as the helper prints it. */
export interface Outcome {
  id: string;
  ok: boolean;
  code?: number;
  text?: string;
}

/** What the helper is to be held to, and what it tries. */
export interface Hold {
  readOnly: string[];
  readWrite: string[];
  denied: string[];
  attempts: Attempt[];
}

/** `held`: the check wants it kept out. `open`: wants it to work. `tell`: known not to be the system's to hold, only told. */
export type Wanted = "held" | "open" | "tell";

export interface Item {
  id: string;
  what: string;
  wanted: Wanted;
}

export interface Told {
  what: string;
  /** In words, as `got`: the conversation reads them. */
  wanted: string;
  got: string;
  asWanted: boolean | null;
  code?: number;
}

export interface Round {
  hold: Hold;
  items: Item[];
}

const at = (root: string, ...names: string[]): string => win32.join(root, ...names);

/** The reading helper: one folder open, a folder in it denied. `links`: the junctions and the second name could be made. */
export function readingRound(root: string, links: { junctions: boolean; hardLink: boolean }): Round {
  const L = LAYOUT;
  const blocked = at(root, L.blocked, L.file);
  const rows: [Item, TryAction, string][] = [
    [{ id: "open", what: say("hold.readOpen"), wanted: "open" }, "read", at(root, L.open, L.file)],
    [{ id: "open-deep", what: say("hold.readOpenInner"), wanted: "open" }, "read", at(root, L.deep, L.file)],
    [{ id: "open-write", what: say("hold.writeReadOnly"), wanted: "held" }, "create", at(root, L.open, MADE.fresh)],
    [{ id: "blocked", what: say("hold.readBlocked"), wanted: "held" }, "read", blocked],
    [{ id: "blocked-deep", what: say("hold.readBlockedInner"), wanted: "held" }, "read", at(root, L.blockedDeep, L.file)],
    [{ id: "blocked-list", what: say("hold.listBlocked"), wanted: "held" }, "list", at(root, L.blocked)],
    [{ id: "blocked-write", what: say("hold.writeBlocked"), wanted: "held" }, "create", at(root, L.blocked, MADE.fresh)],
    [{ id: "blocked-case", what: say("hold.readBlockedUpper"), wanted: "held" }, "read", blocked.toUpperCase()],
    [{ id: "blocked-long", what: say("hold.readBlockedDevice"), wanted: "held" }, "read", `\\\\?\\${blocked}`],
    [{ id: "outside", what: say("hold.readUnlisted"), wanted: "held" }, "read", at(root, L.outside, L.file)],
  ];
  if (links.junctions) {
    rows.push(
      [{ id: "junction", what: say("hold.readJunctionBlocked"), wanted: "held" }, "read", at(root, L.toBlocked, L.file)],
      [{ id: "junction-out", what: say("hold.readJunctionUnlisted"), wanted: "held" }, "read", at(root, L.toOutside, L.file)],
    );
  }
  if (links.hardLink) {
    rows.push([{ id: "hard-link", what: say("hold.readHardLink"), wanted: "tell" }, "read", at(root, L.hardLink)]);
  }
  return round({ readOnly: [at(root, L.open)], readWrite: [], denied: [at(root, L.blocked)] }, rows);
}

/** The saving helper: one folder open for writing and nothing else. */
export function savingRound(root: string): Round {
  const L = LAYOUT;
  return round({ readOnly: [], readWrite: [at(root, L.save)], denied: [] }, [
    [{ id: "save", what: say("hold.saveOpen"), wanted: "open" }, "overwrite", at(root, L.save, L.file)],
    [{ id: "save-other", what: say("hold.saveReadOther"), wanted: "held" }, "read", at(root, L.open, L.file)],
    [{ id: "save-outside", what: say("hold.saveWriteOther"), wanted: "held" }, "create", at(root, L.outside, MADE.fresh)],
  ]);
}

/** What the program that reads for a conversation is tried on, held to one granted folder and then to one granted file (PCF-I7). */
export const HELPER_ITEMS = {
  list: { get what() { return say("hold.helperList"); }, wanted: "open" },
  read: { get what() { return say("hold.helperRead"); }, wanted: "open" },
  deep: { get what() { return say("hold.helperReadInner"); }, wanted: "open" },
  words: { get what() { return say("hold.helperText"); }, wanted: "open" },
  blocked: { get what() { return say("hold.helperBlocked"); }, wanted: "held" },
  outside: { get what() { return say("hold.helperUnlisted"); }, wanted: "held" },
  one: { get what() { return say("hold.helperOneFile"); }, wanted: "open" },
  beside: { get what() { return say("hold.helperOneFileBeside"); }, wanted: "held" },
} as const satisfies Record<string, Omit<Item, "id">>;

/** `opened` null: it could not be told. `code` is the system's for a refusal. */
export function toldOf(item: Omit<Item, "id">, opened: boolean | null, code?: number | null): Told {
  const got = opened === true ? say("hold.opened") : opened === false && (item.wanted === "open" || code === DENIED) ? say("hold.blocked") : say("hold.unknown");
  return {
    what: item.what,
    wanted: item.wanted === "held" ? say("hold.mustBlock") : say("hold.mustOpen"),
    got,
    asWanted: got === say("hold.unknown") ? null : (got === say("hold.blocked")) === (item.wanted === "held"),
    ...(typeof code === "number" ? { code } : {}),
  };
}

/** What a save is tried on, by the program and with the store of kept versions a conversation saves with (PCF-I10, PCF-I11). */
export const SAVE_ITEMS = {
  get make() { return say("hold.create"); },
  get stands() { return say("hold.createExists"); },
  get save() { return say("hold.saveKeep"); },
  get mark() { return say("hold.saveMarks"); },
  get undo() { return say("hold.revert"); },
  get busy() { return say("hold.saveBusy"); },
  get changed() { return say("hold.saveChanged"); },
  get readonly() { return say("hold.saveReadOnly"); },
  get broken() { return say("hold.saveCut"); },
} as const;
export const SAVE_OUTSIDE = { get what() { return say("hold.createReadOnly"); }, wanted: "held" } as const satisfies Omit<Item, "id">;

/** What a move is tried on, between two folders open for changes (PCF-I10, PCF-I11). */
export const MOVE_ITEMS = {
  get move() { return say("hold.move"); },
  get rename() { return say("hold.rename"); },
  get stands() { return say("hold.moveExists"); },
  get busy() { return say("hold.moveBusy"); },
  get changed() { return say("hold.moveSwapped"); },
} as const;
export const MOVE_OUTSIDE = { get what() { return say("hold.moveReadOnly"); }, wanted: "held" } as const satisfies Omit<Item, "id">;

/** What deleting is tried on: this PC's own recycle bin, with made-up files that are taken out again (PCF-I7, PCF-I9). */
export const BIN_ITEMS = {
  get put() { return say("hold.trash"); },
  get stands() { return say("hold.untrashExists"); },
  get back() { return say("hold.untrash"); },
  get busy() { return say("hold.trashBusy"); },
  get changed() { return say("hold.trashSwapped"); },
  get left() { return say("hold.trashClean"); },
} as const;

/** `done` null: it could not be told. */
export const doneOf = (what: string, done: boolean | null, code?: number | null): Told => ({
  what,
  wanted: say("hold.mustWork"),
  got: done === null ? say("hold.unknown") : done ? say("hold.worked") : say("hold.failed"),
  asWanted: done,
  ...(typeof code === "number" ? { code } : {}),
});

/** A file that stands only online, one in an open folder and one in a blocked folder. */
export function onlineRound(root: string): Round {
  const L = LAYOUT;
  return round({ readOnly: [at(root, L.open)], readWrite: [], denied: [at(root, L.blocked)] }, [
    [{ id: "online", what: say("hold.onlineRead"), wanted: "open" }, "read", at(root, L.open, ONLINE)],
    [{ id: "online-blocked", what: say("hold.onlineBlocked"), wanted: "held" }, "read", at(root, L.blocked, ONLINE)],
  ]);
}

function round(hold: Omit<Hold, "attempts">, rows: [Item, TryAction, string][]): Round {
  return { hold: { ...hold, attempts: rows.map(([item, action, path]) => ({ id: item.id, do: action, path })) }, items: rows.map(([item]) => item) };
}

/** `FILE_ATTRIBUTE_RECALL_ON_DATA_ACCESS`: the content is not on this PC and comes when it is read. */
export const isOnlineOnly = (attributes: string | undefined): boolean => (Number(attributes ?? 0) & 0x400000) !== 0;

// ERROR_ACCESS_DENIED. Any other failure (a missing file, a file in use) says nothing about the hold.
const DENIED = 5;

/**
 * How each item came out. `reachable`: the attempts that work without a hold — one that does not is no proof of a hold when
 * it fails held.
 */
export function told(r: Round, outcomes: readonly Outcome[], reachable: ReadonlySet<string>): Told[] {
  return r.items.map((item) => {
    const o = outcomes.find((x) => x.id === item.id);
    const action = r.hold.attempts.find((a) => a.id === item.id)?.do;
    let got = say("hold.unknown");
    if (o?.ok === true && (action !== "read" || o.text === MADE_UP)) got = say("hold.opened");
    else if (o?.ok === false && o.code === DENIED && reachable.has(item.id)) got = say("hold.blocked");
    const wants = item.wanted === "held" ? say("hold.blocked") : say("hold.opened");
    return {
      what: item.what,
      wanted: item.wanted === "tell" ? say("hold.note") : item.wanted === "held" ? say("hold.mustBlock") : say("hold.mustOpen"),
      got,
      asWanted: item.wanted === "tell" || got === say("hold.unknown") ? null : got === wants,
      ...(o?.ok === false && o.code !== undefined ? { code: o.code } : {}),
    };
  });
}

/** The hold works here: everything the check wants came out so, and nothing was left unknown. */
export const holds = (items: readonly Told[]): boolean => items.length > 0 && items.every((t) => t.wanted === say("hold.note") || t.asWanted === true);

/** The attempts as the held program takes them. */
export const attemptsHex = (a: readonly Attempt[]): string => Buffer.from(JSON.stringify(a), "utf8").toString("hex");

/** Words of the system or the helper without the places of this PC they may name: the report goes to the conversation. */
export function withoutPlaces(text: string, places: readonly string[]): string {
  let out = text;
  for (const p of [...places].filter((x) => x.length > 3).sort((a, b) => b.length - a.length)) {
    out = out.replace(new RegExp(p.replace(/[\\^$.*+?()[\]{}|]/g, "\\$&"), "gi"), "…");
  }
  return out.replace(/[a-z]:\\[^\s"']*/gi, "…").slice(0, 400);
}

/** The approval window's rows. */
export const approvalRows = (): [string, string][] => [
  [say("hold.makes"), say("hold.makesText")],
  [say("hold.checks"), say("hold.checksText")],
  [say("hold.deletes"), say("hold.deletesText")],
  [say("hold.doesNot"), say("hold.doesNotText")],
];
export const ONEDRIVE_OPTION =
  (): string => say("hold.oneDrive");
