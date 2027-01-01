// The macOS app's own update (ADR m4cq8u). The app is ad-hoc signed only, so Squirrel.Mac — and electron-updater's
// MacUpdater on top of it — refuses it: it wants a real signature that matches the running app. Instead the app
//   1. reads `latest-mac.yml` — electron-builder's index of the release, relayed by quring (`/native/update/mac/<file>`) —
//      and goes on only for a newer version;
//   2. downloads the zip it names and checks its size and sha512 against the index before anything else;
//   3. unpacks it (`ditto -x -k`), takes the one `.app` in it, and checks its bundle id and version and its seal
//      (`codesign --verify --deep --strict` — an ad-hoc signature still seals the bundle's contents);
//   4. once the app has quit, a detached shell script moves the running bundle aside, the new one into its place, and
//      the old one back on any failure.
// This file is the part with no Electron in it; main/macUpdater.ts runs it.
import { createHash } from "node:crypto";
import { createWriteStream } from "node:fs";
import { once } from "node:events";
import { finished } from "node:stream/promises";
import path from "node:path";
import { compareVersions } from "./version";

/** The app's bundle identifier (electron-builder's `appId`); a bundle that says anything else is not this app. */
export const BUNDLE_ID = "com.daquv.quring";

/** The index's name in the release, as electron-builder writes it. */
export const MAC_INDEX = "latest-mac.yml";

export interface MacRelease {
  version: string;
  /** The release's zip of the app: its name in the release, its sha512 (base64) and size in bytes. */
  zip: { url: string; sha512: string; size: number };
  /** `releaseNotes` as it stands in the index (core/changes.ts reads it). */
  notes?: string;
}

const KEY = /^[A-Za-z][\w-]*$/;

/** A plain or quoted YAML scalar, as electron-builder writes one; null for anything else (a flow, an anchor, a tag…). */
function scalar(raw: string): string | null {
  const v = raw.trim();
  if (v.startsWith("'")) return /^'(?:[^']|'')*'$/.test(v) ? v.slice(1, -1).replace(/''/g, "'") : null;
  if (v.startsWith('"')) return /^"[^"\\]*"$/.test(v) ? v.slice(1, -1) : null;
  if (/^[[\]{}&*!|>%@`#,]/.test(v)) return null;
  return v;
}

function keyValue(text: string): [string, string] | null {
  const i = text.indexOf(":");
  if (i < 1) return null;
  const key = text.slice(0, i);
  const rest = text.slice(i + 1);
  if (!KEY.test(key) || (rest !== "" && !/^\s/.test(rest))) return null;
  return [key, rest];
}

/**
 * `latest-mac.yml`: the top-level `version` and the one `files` entry whose url is a `.zip`, with its sha512 and size.
 * Only the shape electron-builder writes is read — top-level `key: value` lines and a `files:` list of flat mappings —
 * and anything else in the text, a second zip, a version that is not one, a url that is not a plain file name or a sha512
 * that is not 64 bytes makes the whole index null.
 */
export function parseLatestMac(text: string): MacRelease | null {
  const top = new Map<string, string>();
  const files: Map<string, string>[] = [];
  let inFiles = false;
  let item: Map<string, string> | null = null;
  let itemIndent = -1;
  for (const line of text.split(/\r?\n/)) {
    if (/^\s*(#.*)?$/.test(line)) continue;
    if (!/^\s/.test(line) && !line.startsWith("-")) {
      const kv = keyValue(line);
      if (kv === null || top.has(kv[0])) return null;
      const [key, rest] = kv;
      inFiles = key === "files";
      item = null;
      if (inFiles) {
        if (rest.trim() !== "") return null;
        top.set(key, "");
        continue;
      }
      const v = scalar(rest);
      if (v === null) return null;
      top.set(key, v);
      continue;
    }
    if (!inFiles) return null;
    const dash = /^(\s*-\s+)(.*)$/.exec(line);
    if (dash) {
      const kv = keyValue(dash[2]!);
      const v = kv && scalar(kv[1]);
      if (kv === null || v === null) return null;
      item = new Map([[kv[0], v]]);
      itemIndent = dash[1]!.length;
      files.push(item);
      continue;
    }
    const indent = /^\s*/.exec(line)![0].length;
    const kv = keyValue(line.slice(indent));
    const v = kv && scalar(kv[1]);
    if (item === null || indent !== itemIndent || kv === null || v === null || item.has(kv[0])) return null;
    item.set(kv[0], v);
  }

  const version = top.get("version");
  if (version === undefined || compareVersions(version, version) === null) return null;
  const zips = files.filter((f) => (f.get("url") ?? "").toLowerCase().endsWith(".zip"));
  if (zips.length !== 1) return null;
  const url = zips[0]!.get("url")!;
  const sha512 = zips[0]!.get("sha512") ?? "";
  const size = zips[0]!.get("size") ?? "";
  if (!/^[A-Za-z0-9][A-Za-z0-9 ._+-]*\.zip$/i.test(url)) return null;
  if (!/^[A-Za-z0-9+/]{86}==$/.test(sha512) || Buffer.from(sha512, "base64").length !== 64) return null;
  if (!/^[1-9]\d*$/.test(size) || !Number.isSafeInteger(Number(size))) return null;
  const notes = top.get("releaseNotes");
  return { version, zip: { url, sha512, size: Number(size) }, ...(notes === undefined ? {} : { notes }) };
}

/** What a download was found to be: the file the index names, or which of its two checks it failed. */
export type SaveResult = "ok" | "size" | "sha512";

/**
 * Writes `source` to `file` (a new file, readable by the person only) while hashing it, and says whether it is the file
 * the index names: exactly its size — the download stops the moment it passes it — and its sha512. The caller deletes
 * the file on anything but `ok`.
 */
export async function saveVerified(
  source: AsyncIterable<Uint8Array>,
  file: string,
  expect: { size: number; sha512: string },
): Promise<SaveResult> {
  const hash = createHash("sha512");
  const out = createWriteStream(file, { flags: "wx", mode: 0o600 });
  let total = 0;
  let over = false;
  try {
    for await (const chunk of source) {
      total += chunk.byteLength;
      if (total > expect.size) {
        over = true;
        break;
      }
      hash.update(chunk);
      if (!out.write(chunk)) await once(out, "drain");
    }
  } finally {
    out.end();
    await finished(out);
  }
  if (over || total !== expect.size) return "size";
  return hash.digest("base64") === expect.sha512 ? "ok" : "sha512";
}

/** The `.app` bundle the app's executable runs from (`<bundle>.app/Contents/MacOS/<exe>`), or null when it is not one. */
export function appBundleOf(execPath: string): string | null {
  const macos = path.posix.dirname(execPath);
  const contents = path.posix.dirname(macos);
  const bundle = path.posix.dirname(contents);
  if (path.posix.basename(macos) !== "MacOS" || path.posix.basename(contents) !== "Contents") return null;
  if (!bundle.endsWith(".app") || !path.posix.isAbsolute(bundle)) return null;
  return bundle;
}

/**
 * Why the running bundle cannot be replaced by the app itself:
 * - `translocated` — macOS runs an app opened straight from where it was downloaded from a random read-only path
 *   (App Translocation), so the place the person sees cannot be written from inside;
 * - `read-only` — the person cannot write the bundle or the folder it is in (a disk image, another account's folder).
 */
export type InstallBlock = "translocated" | "read-only";

export function installBlock(bundle: string, writable: (dir: string) => boolean): InstallBlock | null {
  if (bundle.includes("/AppTranslocation/")) return "translocated";
  if (!writable(path.posix.dirname(bundle)) || !writable(bundle)) return "read-only";
  return null;
}

/** The one `.app` among the names an unpacked zip holds, or null when there is none or more than one. */
export function onlyApp(names: readonly string[]): string | null {
  const apps = names.filter((n) => n.endsWith(".app"));
  return apps.length === 1 ? apps[0]! : null;
}

/** Whether an unpacked bundle's Info.plist says it is this app, at the version the index named. */
export function isExpectedBundle(info: { id: string; version: string }, version: string): boolean {
  return info.id === BUNDLE_ID && compareVersions(info.version, version) === 0;
}

/**
 * The install script, run as `/bin/sh <script> <pid> <installed bundle> <new bundle> <work dir> <same|copy>
 * <restart|stay>` — every path an argument, quoted wherever it is used, never part of the text. It waits for the app's
 * process to end (60 s at most, else it leaves everything as it is), moves the installed bundle aside into the work
 * dir, moves the new one into its place (`same`: the work dir is on the bundle's volume, a rename; `copy`: `ditto`),
 * clears the download quarantine on it, and on any failure puts the old one back. `restart` opens the app afterwards —
 * the new one, or the old one put back. It deletes the work dir when done; after a failure only its log is left.
 */
export const INSTALL_SCRIPT = `# quring: replace the installed app with a checked new version once the app has quit (ADR m4cq8u).
pid=$1
target=$2
fresh=$3
work=$4
how=$5
after=$6
log="$work/install.log"
old="$work/previous.app"

say() { printf '%s %s\\n' "$(date '+%Y-%m-%dT%H:%M:%S')" "$*" >>"$log"; }

case "$pid" in ''|*[!0-9]*) exit 2 ;; esac
case "$target" in /*.app) ;; *) exit 2 ;; esac
case "$fresh" in /*.app) ;; *) exit 2 ;; esac
case "$how" in same|copy) ;; *) exit 2 ;; esac
[ -d "$work" ] && [ -d "$fresh" ] && [ -d "$target" ] || exit 2

# Leave the installed app as it is; only the log stays behind.
give_up() {
  say "not installed: $*"
  rm -rf "$fresh" "$work/update.zip"
  exit 1
}

relaunch() {
  case "$after" in
    restart) open -n "$target" || say "could not open $target" ;;
    background) open -n -g "$target" || say "could not open $target" ;;
  esac
}

n=0
while kill -0 "$pid" 2>/dev/null; do
  n=$((n + 1))
  [ "$n" -gt 120 ] && give_up "the app did not quit within 60 s"
  sleep 0.5
done

if ! mv "$target" "$old"; then
  relaunch
  give_up "could not move the installed app aside"
fi
if [ "$how" = same ]; then mv "$fresh" "$target"; else ditto "$fresh" "$target"; fi
if [ $? -ne 0 ]; then
  rm -rf "$target"
  if ! mv "$old" "$target"; then
    say "could not put the previous app back; it is at $old"
    exit 1
  fi
  relaunch
  give_up "could not move the new app into place"
fi
xattr -dr com.apple.quarantine "$target" 2>/dev/null
say "installed"
relaunch
rm -rf "$work"
exit 0
`;

/** What follows an install: the app opened again — in front, or behind whatever the person has up — or left closed. */
export type AfterInstall = "restart" | "background" | "stay";

/** The arguments `/bin/sh` runs {@link INSTALL_SCRIPT} with. */
export function installArgs(o: {
  script: string;
  pid: number;
  bundle: string;
  fresh: string;
  work: string;
  sameVolume: boolean;
  after: AfterInstall;
}): string[] {
  return [o.script, String(o.pid), o.bundle, o.fresh, o.work, o.sameVolume ? "same" : "copy", o.after];
}
