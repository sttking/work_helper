// The sign-in over the end of the app: the server's cookie has no lifetime, so the window's jar forgets it when the app quits. The
// app keeps it in userData, encrypted by the OS keychain (safeStorage) — the jar's own file would hold it in plain text. How long
// it is good for is the server's alone to say, at every request: no time is kept or judged here.
import fs from "node:fs";
import path from "node:path";
import { app, type Cookie, safeStorage, type Session } from "electron";
import { SESSION_COOKIE } from "../core/session";
import { SERVER_ORIGIN } from "./config";

const file = () => path.join(app.getPath("userData"), "sign-in.bin");

/** From here on the file follows the jar: a sign-in is written at once (a crash or a power cut quits nothing), its end deletes it and is told (`ended`). */
export function followSignIn(ses: Session, ended: () => void): void {
  ses.cookies.on("changed", (_e, cookie, cause, removed) => {
    if (!isSignIn(cookie)) return;
    // The new value follows an overwritten one as a change of its own.
    if (!removed) write(cookie.value);
    else if (cause !== "overwrite") {
      forget();
      ended();
    }
  });
}

/** The sign-in the last run had, or null: none, another server's, or one this PC's keychain does not open. */
export function keptSignIn(): string | null {
  try {
    if (!fs.existsSync(file())) return null;
    const kept = JSON.parse(safeStorage.decryptString(fs.readFileSync(file()))) as { server?: unknown; session?: unknown } | null;
    return kept?.server === SERVER_ORIGIN && typeof kept.session === "string" && kept.session !== "" ? kept.session : null;
  } catch (e) {
    console.warn("[sign-in] what the last run kept cannot be read:", e instanceof Error ? e.message : e);
    return null;
  }
}

function isSignIn(c: Cookie): boolean {
  return c.name === SESSION_COOKIE && c.domain === new URL(SERVER_ORIGIN).hostname;
}

function write(session: string): void {
  try {
    if (!safeStorage.isEncryptionAvailable()) throw new Error("no encryption on this PC");
    const tmp = file() + ".tmp";
    fs.writeFileSync(tmp, safeStorage.encryptString(JSON.stringify({ server: SERVER_ORIGIN, session })), { mode: 0o600 });
    fs.renameSync(tmp, file());
  } catch (e) {
    console.warn("[sign-in] not kept for the next start:", e instanceof Error ? e.message : e);
    // The file would bring back the sign-in before this one, which may be another person's.
    forget();
  }
}

function forget(): void {
  try {
    fs.rmSync(file(), { force: true });
  } catch (e) {
    console.warn("[sign-in] not deleted:", e instanceof Error ? e.message : e);
  }
}
