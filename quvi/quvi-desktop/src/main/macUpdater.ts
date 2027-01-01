// The macOS app's own update, the Electron side of core/macUpdate.ts (ADR m4cq8u): the index and the zip come from quring
// through the window's session (the feed is behind the login), the checks run the system's own tools (execFile, no
// shell), and the install is a detached `/bin/sh` script that replaces the bundle after the app has quit.
import { execFile, spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { promisify } from "node:util";
import {
  type AfterInstall,
  appBundleOf,
  INSTALL_SCRIPT,
  installArgs,
  installBlock,
  isExpectedBundle,
  MAC_INDEX,
  type InstallBlock,
  type MacRelease,
  onlyApp,
  parseLatestMac,
  saveVerified,
} from "../core/macUpdate";
import type { QuringApi } from "./api";

const run = promisify(execFile);

/** The release, or the bundle made from it, is not what its index says: the app falls back to the notice. */
export class Refused extends Error {}

/** A new version downloaded, unpacked and checked, waiting in its own temp dir to be installed. */
export interface Staged {
  version: string;
  /** The running bundle it replaces. */
  bundle: string;
  /** The checked new bundle, inside `work`. */
  fresh: string;
  work: string;
  sameVolume: boolean;
}

export class MacUpdater {
  constructor(private readonly api: QuringApi) {}

  /** The running bundle, or null when the app does not run from one it can replace (with why). */
  installable(): { bundle: string } | { block: InstallBlock } {
    const bundle = appBundleOf(process.execPath);
    if (bundle === null) return { block: "read-only" };
    const block = installBlock(bundle, writable);
    return block === null ? { bundle } : { block };
  }

  /** The release the feed names; null when this server has no macOS feed (404). A malformed index is {@link Refused}. */
  async latest(): Promise<MacRelease | null> {
    const res = await this.api.fetch(`/native/update/mac/${MAC_INDEX}`, { headers: { Accept: "text/yaml" } });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`${MAC_INDEX}: HTTP ${res.status}`);
    const release = parseLatestMac(await res.text());
    if (release === null) throw new Refused(`${MAC_INDEX} is not electron-builder's index of one zip`);
    return release;
  }

  /**
   * Downloads the release's zip into a fresh temp dir and checks it — its size and sha512, then the one `.app` in it, its
   * bundle id and version, and its seal. A check that fails is {@link Refused}; a download that breaks off is an
   * ordinary error (the next check tries again). Either way nothing is left behind.
   */
  async stage(release: MacRelease, bundle: string): Promise<Staged> {
    const work = await fs.promises.mkdtemp(path.join(os.tmpdir(), "quring-update-"));
    try {
      const zip = path.join(work, "update.zip");
      const res = await this.api.fetch(`/native/update/mac/${encodeURIComponent(release.zip.url)}`, {
        headers: { Accept: "application/octet-stream" },
      });
      if (!res.ok || !res.body) throw new Error(`${release.zip.url}: HTTP ${res.status}`);
      const saved = await saveVerified(res.body as unknown as AsyncIterable<Uint8Array>, zip, release.zip);
      if (saved !== "ok") throw new Refused(`${release.zip.url}: its ${saved} is not the one ${MAC_INDEX} names`);

      const unpacked = path.join(work, "unpacked");
      await fs.promises.mkdir(unpacked);
      await checked("ditto", ["/usr/bin/ditto", "-x", "-k", zip, unpacked]);
      await fs.promises.rm(zip, { force: true });
      const name = onlyApp(await fs.promises.readdir(unpacked));
      if (name === null) throw new Refused(`${release.zip.url} does not hold exactly one .app`);
      const fresh = path.join(unpacked, name);
      const plist = path.join(fresh, "Contents", "Info.plist");
      const info = { id: await plistString(plist, "CFBundleIdentifier"), version: await plistString(plist, "CFBundleShortVersionString") };
      if (!isExpectedBundle(info, release.version)) {
        throw new Refused(`${name} is ${info.id} ${info.version}, not the app at ${release.version}`);
      }
      await checked("codesign", ["/usr/bin/codesign", "--verify", "--deep", "--strict", fresh]);

      const [here, there] = await Promise.all([fs.promises.stat(path.dirname(bundle)), fs.promises.stat(work)]);
      return { version: release.version, bundle, fresh, work, sameVolume: here.dev === there.dev };
    } catch (e) {
      await discard(work);
      throw e;
    }
  }

  /**
   * Starts the install script, detached — it waits for this process to end, so it is started just before the app quits.
   * `after` says whether it opens the app again when it is done.
   */
  install(staged: Staged, after: AfterInstall): void {
    const script = path.join(staged.work, "install.sh");
    fs.writeFileSync(script, INSTALL_SCRIPT, { mode: 0o600 });
    const args = installArgs({ script, pid: process.pid, ...staged, after });
    const child = spawn("/bin/sh", args, {
      detached: true,
      stdio: "ignore",
      // The system's tools only (mv, ditto, xattr, open), whatever PATH the app was started with.
      env: { PATH: "/usr/bin:/bin:/usr/sbin:/sbin" },
    });
    child.on("error", (e) => console.warn("[updates] install script:", e.message));
    child.unref();
  }

  /** Deletes a staged version that will not be installed (a newer one replaced it). */
  discard(staged: Staged): Promise<void> {
    return discard(staged.work);
  }
}

function writable(p: string): boolean {
  try {
    fs.accessSync(p, fs.constants.W_OK);
    return true;
  } catch {
    return false;
  }
}

async function discard(work: string): Promise<void> {
  await fs.promises.rm(work, { recursive: true, force: true }).catch((e: Error) => console.warn("[updates] cleanup:", e.message));
}

/** Runs one of the system's tools; its failure is a failed check. */
async function checked(label: string, [file, ...args]: string[]): Promise<string> {
  try {
    return (await run(file!, args, { encoding: "utf8", timeout: 120_000 })).stdout;
  } catch (e) {
    const detail = (e as { stderr?: string }).stderr?.trim() || (e instanceof Error ? e.message : String(e));
    throw new Refused(`${label}: ${detail.slice(0, 300)}`);
  }
}

async function plistString(plist: string, key: string): Promise<string> {
  return (await checked("plutil", ["/usr/bin/plutil", "-extract", key, "raw", "-o", "-", plist])).trim();
}
