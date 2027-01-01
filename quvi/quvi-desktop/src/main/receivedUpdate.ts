// The version received, in userData (core/receivedUpdate.ts), and its installer run at the app's start.
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { app } from "electron";
import { atStart, parseReceived, type Received } from "../core/receivedUpdate";

const file = () => path.join(app.getPath("userData"), "update-received.json");

export function readReceived(): Received | null {
  try {
    return parseReceived(fs.readFileSync(file(), "utf8"));
  } catch {
    return null;
  }
}

/** False when it could not be written. */
export function writeReceived(r: Received): boolean {
  try {
    fs.writeFileSync(file(), JSON.stringify(r), { mode: 0o600 });
    return true;
  } catch (e) {
    console.warn("[updates] what was received is not written down:", e instanceof Error ? e.message : e);
    return false;
  }
}

/** `installing`: the installer runs, and the app must quit for it. `failed`: the version an earlier start did not get in. */
export async function installAtStart(busy: boolean): Promise<{ installing: boolean; failed: string | null }> {
  if (process.platform !== "win32" || !app.isPackaged) return { installing: false, failed: null };
  const r = readReceived();
  const what = atStart(r, app.getVersion(), Date.now(), busy);
  if (r === null || what === "none") return { installing: false, failed: null };
  if (what === "failed") {
    console.warn(`[updates] ${r.version} did not go in at the last start`);
    return { installing: false, failed: r.version };
  }
  if (!(await isWhole(r))) {
    console.warn(`[updates] the installer of ${r.version} is gone or not what was received: it is received again`);
    return { installing: false, failed: null };
  }
  // Written first, and not run without it: an installer this PC refuses would otherwise run at every start.
  if (!writeReceived({ ...r, tried: true })) return { installing: false, failed: null };
  console.log(`[updates] ${r.version} was waiting: installing it before the app opens`);
  const installing = await run(r.file);
  return { installing, failed: installing ? null : r.version };
}

async function isWhole(r: Received): Promise<boolean> {
  try {
    if ((await fs.promises.stat(r.file)).size !== r.size) return false;
    const hash = createHash("sha512");
    for await (const part of fs.createReadStream(r.file)) hash.update(part as Buffer);
    return hash.digest("base64") === r.sha512;
  } catch {
    return false;
  }
}

/** Not silent: the person has just opened the app, and the installer's own small window says why it is not there yet. */
function run(installer: string): Promise<boolean> {
  return new Promise((done) => {
    try {
      const p = spawn(installer, ["--updated", "--force-run"], { detached: true, stdio: "ignore" });
      p.once("error", (e) => {
        console.warn("[updates] the installer did not start:", e.message);
        done(false);
      });
      p.once("spawn", () => {
        p.unref();
        done(true);
      });
    } catch (e) {
      console.warn("[updates] the installer did not start:", e instanceof Error ? e.message : e);
      done(false);
    }
  });
}
