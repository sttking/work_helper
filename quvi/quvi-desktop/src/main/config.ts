// Build-time settings. The server address is fixed when the app is built (QUVI_SERVER_URL, scripts/build.mjs);
// a development run (`npm start`, not packaged) may point elsewhere with the same variable at run time.
import { app } from "electron";

declare const __QUVI_SERVER_URL__: string;

export const APP_ID = "com.daquv.quring";
export const PARTITION = "persist:quring";
/** The local windows' session: no server cookies, nothing persisted. */
export const LOCAL_PARTITION = "quring-local";

function serverUrl(): string {
  const runtime = !app.isPackaged ? process.env["QUVI_SERVER_URL"] : undefined;
  const raw = runtime || __QUVI_SERVER_URL__;
  const u = new URL(raw);
  if (u.protocol !== "https:" && u.protocol !== "http:") throw new Error(`QUVI_SERVER_URL must be http(s): ${raw}`);
  return u.origin;
}

/** The quring server's origin, e.g. `https://quring.example` (no trailing slash). */
export const SERVER_ORIGIN = serverUrl();
