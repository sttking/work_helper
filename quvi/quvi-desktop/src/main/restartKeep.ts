// What the app keeps over its own restart into a new version (core/idleUpdate.ts): how it looked and the sign-in, in one file in
// userData encrypted by the OS keychain (safeStorage), written just before the restart and deleted as the next start reads
// it. Without encryption nothing is written — the sign-in cookie is never on disk in plain text.
import fs from "node:fs";
import path from "node:path";
import { app, safeStorage } from "electron";
import { type Kept, readKept } from "../core/idleUpdate";

const file = () => path.join(app.getPath("userData"), "update-restart.bin");

/** False when it could not be kept: the app then does not restart by itself. */
export function keep(k: Kept): boolean {
  try {
    if (!safeStorage.isEncryptionAvailable()) return false;
    fs.writeFileSync(file(), safeStorage.encryptString(JSON.stringify(k)), { mode: 0o600 });
    return true;
  } catch (e) {
    console.warn("[updates] not kept over the restart:", e instanceof Error ? e.message : e);
    return false;
  }
}

/** Reads and deletes it. */
export function takeKept(): { kept: Kept | null; failed: string | null } {
  // Before the read: on macOS the keychain may ask, and the wait for the answer is not the file's age.
  const startedAt = Date.now();
  let raw: string | null = null;
  try {
    if (fs.existsSync(file())) raw = safeStorage.decryptString(fs.readFileSync(file()));
  } catch (e) {
    console.warn("[updates] what the last run kept cannot be read:", e instanceof Error ? e.message : e);
  }
  forgetKept();
  return readKept(raw, app.getVersion(), startedAt);
}

/** The restart did not happen: nothing of the sign-in stays on disk. */
export function forgetKept(): void {
  fs.rmSync(file(), { force: true });
}
