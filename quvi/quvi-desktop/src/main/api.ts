// Calls from the main process to quring, through the window's own session partition so they carry the sign-in cookie
// the login set. Writes add `Origin: <server origin>` — the server's same-origin check for cookie writes (ADR 0062).
import type { Session } from "electron";
import { readCapped } from "../core/capped";
import { cookieHeader, SESSION_COOKIE, SESSION_COOKIE_PATH, SESSION_REDEEM_PATH } from "../core/session";
import { SERVER_ORIGIN } from "./config";

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

export class QuringApi {
  constructor(private readonly ses: Session) {}

  url(path: string): string {
    return new URL(path, SERVER_ORIGIN + "/").href;
  }

  async fetch(path: string, init: RequestInit = {}): Promise<Response> {
    const headers = new Headers(init.headers);
    // The sign-in cookie is the jar's for `/api` only; anywhere else it is put on the request by hand.
    // Such a request goes without the jar: with any cookie of its own for the path (a `Path=/` one the console keeps), the
    // network stack sends the jar's `Cookie` header in place of the one set here. Without the jar no `Set-Cookie` is kept
    // either, so the sign-in redemption goes with it.
    const byHand = !path.startsWith(SESSION_COOKIE_PATH) && path !== SESSION_REDEEM_PATH;
    if (byHand) {
      const cookie = await this.sessionCookie();
      if (cookie !== null) headers.set("Cookie", cookieHeader(cookie));
    }
    const method = (init.method ?? "GET").toUpperCase();
    if (method !== "GET" && method !== "HEAD") headers.set("Origin", SERVER_ORIGIN);
    if (!headers.has("Accept")) headers.set("Accept", "application/json");
    return this.ses.fetch(this.url(path), { ...init, headers, credentials: byHand ? "omit" : "include" });
  }

  async getJson<T>(path: string, headers?: Record<string, string>): Promise<T> {
    return this.read<T>(await this.fetch(path, headers ? { headers } : {}), path);
  }

  /** Raw bytes, read up to `max` (core/capped.ts `TooLarge` past it). */
  async getBytes(path: string, max: number): Promise<Buffer> {
    const res = await this.fetch(path, { headers: { Accept: "application/octet-stream" } });
    if (!res.ok) {
      const text = await res.text().catch(() => "");
      throw new ApiError(res.status, `${path}: HTTP ${res.status}${text ? ` ${text.slice(0, 200)}` : ""}`);
    }
    if (!res.body) return Buffer.alloc(0);
    return readCapped(res.body as unknown as AsyncIterable<Uint8Array>, max);
  }

  async postJson<T>(path: string, body: unknown): Promise<T> {
    const res = await this.fetch(path, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    return this.read<T>(res, path);
  }

  /** The sign-in cookie's value in the window's partition, or null when not logged in. */
  async sessionCookie(): Promise<string | null> {
    const list = await this.ses.cookies.get({ url: SERVER_ORIGIN + SESSION_COOKIE_PATH, name: SESSION_COOKIE });
    return list[0]?.value ?? null;
  }

  /**
   * Puts back the sign-in the app held when it last ran: the jar forgets the cookie, which has no lifetime, when the app ends.
   * One the jar has already is newer and stays. The server still decides whether it is live.
   */
  async restoreSession(value: string): Promise<void> {
    if ((await this.sessionCookie()) !== null) return;
    await this.ses.cookies.set({
      url: SERVER_ORIGIN + SESSION_COOKIE_PATH,
      name: SESSION_COOKIE,
      value,
      path: SESSION_COOKIE_PATH.replace(/\/$/, ""),
      httpOnly: true,
      secure: SERVER_ORIGIN.startsWith("https:"),
      sameSite: "lax",
    });
  }

  /**
   * Whether the person is signed in, by the sign-in cookie alone; null when the server gave no answer to that (unreachable, or an
   * error of its own while it restarts). Asked of a door that takes the cookie and does not count as the person's activity — the
   * console's own reads (`/api/me`) take an access token and answer 401 to the cookie of a person who is signed in.
   */
  async signedIn(): Promise<boolean | null> {
    try {
      await this.getJson("/native/command-rules");
      return true;
    } catch (e) {
      return e instanceof ApiError && e.status === 401 ? false : null;
    }
  }

  /** A short access token for the doors that take one and not the cookie (`GET /native/versions`); null when not logged in. */
  async accessToken(): Promise<string | null> {
    const res = await this.fetch("/api/auth/token", { method: "POST" });
    if (!res.ok) return null;
    const body = (await res.json()) as { accessToken?: unknown };
    return typeof body.accessToken === "string" ? body.accessToken : null;
  }

  private async read<T>(res: Response, path: string): Promise<T> {
    const text = await res.text();
    if (!res.ok) throw new ApiError(res.status, `${path}: HTTP ${res.status}${text ? ` ${text.slice(0, 200)}` : ""}`);
    return (text ? JSON.parse(text) : null) as T;
  }
}

/** Whether an error means quring could not be reached at all (no answer), as opposed to an answer refusing. */
export function isUnreachable(e: unknown): boolean {
  return !(e instanceof ApiError);
}
