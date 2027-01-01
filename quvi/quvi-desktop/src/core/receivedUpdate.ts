// What the app writes down of a version it received, so that a start finds it: Windows ends an app at a shutdown without letting
// it quit, and the installer that waited for the quit then never ran (ADR vk3t9e). Pure: main/receivedUpdate.ts reads the disk.
import { isNewer } from "./version";

export interface Received {
  version: string;
  /** The installer, as the updater checked it against the server's index. */
  file: string;
  size: number;
  /** base64, as in latest.yml. */
  sha512: string;
  /** Since when a version waits - of the first one, when a newer one took its place meanwhile. */
  since: number;
  /** A start ran the installer already. */
  tried: boolean;
  /** The app quit and left the installer running at this time. */
  quitAt: number | null;
  /** The person was told that it waits. */
  told: boolean;
}

/** The installer an ordinary quit left running needs this long; a start meanwhile leaves it alone. */
const QUIT_INSTALLS_MS = 3 * 60 * 1000;

export function parseReceived(raw: string | null): Received | null {
  if (raw === null) return null;
  try {
    const r = JSON.parse(raw) as Partial<Received> | null;
    if (!r || typeof r.version !== "string" || typeof r.file !== "string" || typeof r.sha512 !== "string" || r.sha512 === "") return null;
    if (typeof r.size !== "number" || !(r.size > 0) || typeof r.since !== "number") return null;
    return {
      version: r.version, file: r.file, size: r.size, sha512: r.sha512, since: r.since,
      tried: r.tried === true, quitAt: typeof r.quitAt === "number" ? r.quitAt : null, told: r.told === true,
    };
  } catch {
    return null;
  }
}

/**
 * What a start does with it. `install`: before any window. `failed`: a start ran the installer and the version is still not
 * running - it is not tried by itself again. `none`: nothing to do, or something of the person's or of the app's own is under way.
 */
export function atStart(r: Received | null, running: string, now: number, busy: boolean): "install" | "failed" | "none" {
  if (r === null || !isNewer(r.version, running)) return "none";
  if (r.tried) return "failed";
  if (busy || (r.quitAt !== null && now - r.quitAt >= 0 && now - r.quitAt < QUIT_INSTALLS_MS)) return "none";
  return "install";
}
