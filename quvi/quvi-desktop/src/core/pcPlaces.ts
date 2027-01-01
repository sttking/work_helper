// Where on this PC an agent's file action may go (Windows). Pure: the file helper opens the file, says what it really is
// (`OpenedFile`), and this judges it. The path the agent gave is only checked for forms that are never opened
// (`refusedForm`); it is never what decides that a file may be used.
import { win32 } from "node:path";
import { say } from "./i18n";

/** Why a place is closed. The agent and the server are told one sentence for all of them ({@link TOLD}); this PC's record keeps which. */
export type Closed =
  | "form" // a device, a snapshot, a named stream, or this PC as a network server
  | "always"
  | "person"
  | "deployment"
  | "other-name" // another name of the file on the disk is closed, or its names could not be read
  | "unsure" // on a network share, where it cannot be told from a closed one
  | "holds-closed" // a folder with a closed place in it
  | "not-granted"; // in no place the person opened to this conversation

/** The same words whether the file is not there or is closed: that a place is closed says something about what is in it. */
export const TOLD = (): string => say("pc.absentOrBlocked");

/** A place on the person's or the deployment's list. `id` is the folder's own identity on its disk, so that a rename does not open it. */
export interface Place {
  path: string;
  id?: string;
}

/** This PC, as Windows tells it — known folders are asked of the system, never put together from names. */
export interface ThisPc {
  home: string;
  /** The folder all homes are in. */
  homes: string;
  /** The application data's parent folder (local, roaming and low). */
  appData: string;
  /** Windows, the installed programs' folders and their shared data. */
  system: readonly string[];
  /** Names and addresses this PC answers to on the network, its full DNS name included. */
  ownNames: readonly string[];
}

/** What the helper found by opening a file or a folder. */
export interface OpenedFile {
  /** The path the system gives for the open handle, links and short names resolved. */
  finalPath: string;
  /** Every name the file has on its disk, as full paths — for one name (a link count of one), `finalPath`. Null when it has more and they could not be read. */
  names: readonly string[] | null;
  /** The identities of the folders it is in, and its own; null when the disk gives none. */
  ids: readonly string[] | null;
  /** `ids` stops below the drive: a held helper was not let look at the folders above what is opened to it. */
  aboveUnread?: boolean;
}

export interface Lists {
  person: readonly Place[];
  deployment: readonly Place[];
  /** The deployment's name patterns (`*`, `?`): one with no `\\` closes a file or a folder of that name anywhere, one with them a full path. */
  patterns?: readonly string[];
}

const CERTIFICATE_FOLDER = new Set(["NPKI", "GPKI", "EPKI"]);
const DRIVE_ROOT_CLOSED = new Set(["$RECYCLE.BIN", "RECYCLER", "SYSTEM VOLUME INFORMATION"]);
const WSL_SERVER = /^(wsl\$|wsl\.localhost)$/i;
const LOOPBACK = /^(127\..*|0\.0\.0\.0|\[::1?\])$/;

// NTFS compares names one UTF-16 unit at a time by its own upper-case table; a letter whose upper case is longer stays.
const fold = (s: string): string =>
  s.replace(/[^\0-\x7f]|[a-z]/g, (c) => {
    const u = c.toUpperCase();
    return u.length === c.length ? u : c;
  });

/** A system path without its `\\?\` head: `C:\…` or `\\server\share\…`. */
export function plain(p: string): string {
  const s = p.replaceAll("/", "\\");
  if (/^\\\\\?\\UNC\\/i.test(s)) return "\\\\" + s.slice(8);
  return /^\\\\\?\\[a-z]:(\\|$)/i.test(s) ? s.slice(4) : s;
}

/** The parts of a path as Windows compares them; a share is one part (`\\SERVER\SHARE`). Trailing dots and spaces are not part of a name. */
export function parts(p: string): string[] {
  const s = win32.normalize(plain(p));
  const share = /^\\\\([^\\]+)\\([^\\]+)/.exec(s);
  const root = share ? fold(share[0]) : fold(s.slice(0, 2));
  const rest = s.slice(share ? share[0].length : 2);
  return [root, ...rest.split("\\").map((n) => fold(n.replace(/[. ]+$/, ""))).filter((n) => n !== "")];
}

export const startsWith = (p: readonly string[], head: readonly string[]): boolean =>
  head.length <= p.length && head.every((n, i) => p[i] === n);

const serverOf = (root: string): string | null => (root.startsWith("\\\\") ? (root.slice(2).split("\\")[0] ?? "") : null);

/** A server's name without what does not change which server it is: a WebDAV port (`server@8080`) and trailing dots. */
const serverName = (server: string): string => fold(server.replace(/@.*$/, "").replace(/\.+$/, ""));

/** The one spelling of a server given by its address, or null for a name: `127.1`, `0x7f.1` and `2130706433` are all 127.0.0.1. */
function addressOf(server: string): string | null {
  let s = serverName(server).toLowerCase();
  const literal = /^(.+)\.ipv6-literal\.net$/.exec(s);
  if (literal) s = literal[1]!.replace(/s.*$/, "").replaceAll("-", ":");
  s = s.replace(/^\[|\]$/g, "").replace(/%.*$/, "");
  let host: string;
  try {
    // The URL parser reads the short, octal, hexadecimal and whole-number forms as the system's own does.
    host = new URL(`http://${s.includes(":") ? `[${s}]` : s}`).hostname;
  } catch {
    return null;
  }
  const mapped = /^\[::ffff:([0-9a-f]+):([0-9a-f]+)\]$/.exec(host);
  if (mapped) return mapped.slice(1).flatMap((h) => [parseInt(h, 16) >> 8, parseInt(h, 16) & 255]).join(".");
  return host.startsWith("[") || /^\d+(\.\d+){3}$/.test(host) ? host : null;
}

function thisPcAsServer(server: string, pc: ThisPc): boolean {
  const name = serverName(server);
  if (name === "" || name === "LOCALHOST") return true;
  const address = addressOf(server);
  if (address !== null && LOOPBACK.test(address)) return true;
  return pc.ownNames.some((n) => serverName(n) === name || (address !== null && addressOf(n) === address));
}

/** Whether a path the agent gave is of a form that is never opened: not a plain full path, or one that goes round to this PC. */
export function refusedForm(p: string, pc: ThisPc): boolean {
  if (typeof p !== "string" || p === "" || /[\0-\x1f]/.test(p)) return true;
  const s = p.replaceAll("/", "\\");
  if (/^\\\\[?.]\\/.test(s) || /^\\\?\?\\/.test(s)) return true;
  const share = /^\\\\([^\\]+)\\([^\\]+)(\\|$)/.exec(s);
  if (!share && !/^[a-z]:\\/i.test(s)) return true;
  // A colon after the drive's is a named stream.
  if (s.slice(share ? 0 : 2).includes(":")) return true;
  if (share && (WSL_SERVER.test(serverName(share[1]!)) || thisPcAsServer(share[1]!, pc))) return true;
  // "\\server\C$" and the like reach a whole drive past what a share was made for.
  if (share && /^([a-z]\$|admin\$|ipc\$)$/i.test(share[2]!)) return true;
  return s.split("\\").some((n) => /^@GMT-/i.test(n) || /^(con|prn|aux|nul|com\d|lpt\d|conin\$|conout\$)(\..*)?$/i.test(n.trim()));
}

function alwaysClosed(p: readonly string[], pc: ThisPc): boolean {
  const [root = "", ...rest] = p;
  const server = serverOf(root);
  if (server !== null && (WSL_SERVER.test(serverName(server)) || thisPcAsServer(server, pc))) return true;
  if (rest.length > 0 && DRIVE_ROOT_CLOSED.has(rest[0]!)) return true;
  if (p.some((n, i) => i > 0 && CERTIFICATE_FOLDER.has(n))) return true;
  if ([pc.appData, ...pc.system].some((f) => startsWith(p, parts(f)))) return true;
  const home = parts(pc.home);
  if (startsWith(p, home)) {
    const name = p[home.length];
    return name !== undefined && (name.startsWith(".") || name.startsWith("NTUSER."));
  }
  const homes = parts(pc.homes);
  // The folder of all homes itself may be looked into; the shared "Public" is nobody's home.
  return startsWith(p, homes) && p.length > homes.length && p[homes.length] !== "PUBLIC";
}

function listed(p: readonly string[], ids: readonly string[] | null, list: readonly Place[]): boolean {
  return list.some((b) => startsWith(p, parts(b.path)) || (b.id !== undefined && ids !== null && ids.includes(b.id)));
}

/** A name pattern as Windows reads one, on names already folded. */
const like = (pattern: string): RegExp =>
  new RegExp(`^${pattern.replace(/[.+^${}()|[\]\\]/g, "\\$&").replaceAll("*", ".*").replaceAll("?", ".")}$`, "s");

function patterned(p: readonly string[], patterns: readonly string[] = []): boolean {
  return patterns.some((at) => {
    if (!at.includes("\\")) return p.some((n, i) => i > 0 && like(fold(at)).test(n));
    const head = parts(at).map(like);
    return head.length <= p.length && head.every((re, i) => re.test(p[i]!));
  });
}

const byDeployment = (p: readonly string[], ids: readonly string[] | null, lists: Lists): boolean =>
  listed(p, ids, lists.deployment) || patterned(p, lists.patterns);

// One folder can be shared under several names, by several servers' names. Only two places of the same share can be compared.
function unsure(p: readonly string[], lists: Lists): boolean {
  if (serverOf(p[0] ?? "") === null) return false;
  return [...lists.person, ...lists.deployment].some((b) => {
    const root = parts(b.path)[0] ?? "";
    return serverOf(root) !== null && root !== p[0];
  });
}

/**
 * Why the opened file may not be used, or null when it may. Every name it has is judged: a second name of a closed file on
 * the same disk is not seen by the operating system's own hold.
 */
export function closedWhy(f: OpenedFile, pc: ThisPc, lists: Lists): Closed | null {
  const own = parts(f.finalPath);
  if (/^\\\\[?.]\\/.test(plain(f.finalPath))) return "form";
  if (alwaysClosed(own, pc)) return "always";
  if (byDeployment(own, f.ids, lists)) return "deployment";
  if (listed(own, f.ids, lists.person)) return "person";
  if (f.names === null) return "other-name";
  for (const n of f.names) {
    const p = parts(n);
    if (alwaysClosed(p, pc) || byDeployment(p, null, lists) || listed(p, null, lists.person)) return "other-name";
  }
  return unsure(own, lists) ? "unsure" : null;
}

/**
 * As {@link closedWhy}, for a folder that is moved or deleted whole: one with a closed place in it stays where it is.
 * `inside` is every file and folder under it, at any depth, each opened; null when they could not all be read.
 */
export function closedWhyWhole(folder: OpenedFile, inside: readonly OpenedFile[] | null, pc: ThisPc, lists: Lists): Closed | null {
  const why = closedWhy(folder, pc, lists);
  if (why) return why;
  const own = parts(folder.finalPath);
  const closed = [pc.home, pc.appData, ...pc.system, ...lists.person.map((b) => b.path), ...lists.deployment.map((b) => b.path)];
  if (closed.some((c) => startsWith(parts(c), own))) return "holds-closed";
  // A certificate folder, a closed folder that was renamed and a second name of a closed file show only in what is inside.
  return inside === null || inside.some((f) => closedWhy(f, pc, lists) !== null) ? "holds-closed" : null;
}

/** What the operating system is told when it holds the helper (it opens only what is named, and a name inside a closed place would open it). */
export interface Hold {
  readOnly: string[];
  /** The folder of the one file that is saved, or the two folders of a move. */
  readWrite?: string[];
  denied: string[];
}

/**
 * The same places closed, and open only what the person granted; `granted` are judged places, none of them closed (PCF-I7).
 * `into`: the folder a save writes in, judged as well.
 */
export function holdForGrants(all: Hold, granted: readonly string[], into: readonly string[] = []): Hold {
  const open = [...new Set(granted.map(plain))];
  if (into.length === 0) return { readOnly: open, denied: all.denied };
  const folders = [...new Set(into.map(plain))];
  // The closer path counts to the system: a place named inside such a folder for reading would stay closed to the save.
  return { readOnly: open.filter((p) => !folders.some((f) => startsWith(parts(p), parts(f)))), readWrite: folders, denied: all.denied };
}

/** A folder and the names directly in it. */
export interface Listing {
  root: string;
  names: readonly string[];
}

/**
 * The folders to open for a helper that reads: each folder directly under each drive, less the closed ones — a drive's own
 * root does not open what is under it. `homes` lists the files and folders directly in the folder of all homes and in the
 * person's home: what is closed there is known only by its name. A certificate folder deeper down, and what is made after
 * the listing, have no path to name here; {@link closedWhy} keeps them closed.
 */
export function holdFor(drives: readonly Listing[], homes: readonly Listing[], pc: ThisPc, lists: Lists): Hold {
  const closed = (at: string): boolean => {
    const p = parts(at);
    return alwaysClosed(p, pc) || byDeployment(p, null, lists) || listed(p, null, lists.person);
  };
  const under = (l: readonly Listing[]): string[] => l.flatMap((d) => d.names.map((n) => win32.join(d.root, n)));
  const denied = [
    pc.appData,
    ...pc.system,
    ...under(homes).filter(closed),
    ...lists.deployment.map((b) => b.path),
    ...lists.person.map((b) => b.path),
  ];
  return { readOnly: under(drives).filter((at) => !closed(at)), denied: [...new Set(denied.map(plain))] };
}
