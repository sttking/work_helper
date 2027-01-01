// Logging in: the app shows a sign-in screen of its own, and a button there opens the system browser — Google refuses embedded
// webviews, and a password is not the app's to see — at
// `/native/login?client=desktop&state=<state>`; the browser, already or newly logged in, comes back on
// `quring://auth?code=…&state=…`; the app checks the state is its own, redeems the code with its PKCE verifier
// (`POST /native/session {code, verifier}`) through the window's partition, which stores the sign-in cookie, and loads
// the console (q-play #1555).
import { shell } from "electron";
import { HandoffStates, loginUrl, parseAuthUrl } from "../core/handoff";
import { isSignInWay, parseSignInOptions, type SignInOptions, type SignInWay } from "../core/signIn";
import type { QuringApi } from "./api";
import { readLogos } from "./branding";
import { SERVER_ORIGIN } from "./config";
import { type LocalWindowHandle, openLocal } from "./localWindow";
import type { LoginInput, LoginRequest } from "../shared/local";
import { showMessage } from "./message";
import { productName } from "../core/product";
import { say } from "../core/i18n";

/** The screen's buttons wait for the server's answer no longer than this. */
const OPTIONS_MS = 5_000;
/** A second press within this is the same one: a double click opens one tab. */
const SAME_PRESS_MS = 1_000;

export class Login {
  private readonly states = new HandoffStates();
  private waiting: LocalWindowHandle<never> | null = null;
  private pressedAt = -Infinity;

  constructor(
    private readonly api: QuringApi,
    private readonly onLoggedIn: () => void,
    private readonly show: () => void,
  ) {}

  /** The window reached the login page: the app's sign-in screen over it. The browser opens only when a button there is pressed. */
  start(signedOut = false): void {
    // The window can reach the login page more than once for one sign-in (a redirect, then a reload).
    if (this.waiting?.isOpen()) {
      this.waiting.focus();
      return;
    }
    const input: LoginInput = { server: SERVER_ORIGIN, signedOut };
    this.waiting = openLocal<never>("login", input, {
      title: say("login.title"),
      width: 420,
      height: 480,
      // The window's own screen while signed out, as any desktop app's sign-in: drawn over the whole main window, which
      // closes, hides and reopens as always — never a card over the last console page.
      over: "main",
      escapable: false,
      onAction: (name) => {
        if (isSignInWay(name)) this.openBrowser(name);
      },
      onRequest: async (name) => {
        const asked = name as LoginRequest;
        return asked === "options" ? this.options() : asked === "logos" ? readLogos(this.api) : null;
      },
    });
    void this.waiting.result.then(() => {
      this.waiting = null;
    });
  }

  /** The sign-in screen is up: the person has to sign in before the window shows anything. */
  isOpen(): boolean {
    return this.waiting?.isOpen() === true;
  }

  private async options(): Promise<SignInOptions | null> {
    try {
      const res = await this.api.fetch("/api/auth/options", { signal: AbortSignal.timeout(OPTIONS_MS) });
      return res.ok ? parseSignInOptions(await res.json()) : null;
    } catch {
      return null;
    }
  }

  private openBrowser(way: SignInWay): void {
    const now = performance.now();
    if (now - this.pressedAt < SAME_PRESS_MS) return;
    this.pressedAt = now;
    void shell.openExternal(loginUrl(SERVER_ORIGIN, this.states.issue(), way));
  }

  /** A `quring://` address the OS handed over. Anything but a login callback with one of this run's states is ignored. */
  async handleUrl(raw: string): Promise<void> {
    const cb = parseAuthUrl(raw);
    if (!cb) return;
    const verifier = this.states.consume(cb.state);
    if (verifier === null && this.states.wasRetired(cb.state)) {
      // The same sign-in handed back again: nothing to redeem, and nothing foreign either.
      this.show();
      return;
    }
    if (verifier === null) {
      void showMessage({
        kind: "warning",
        title: productName(),
        message: say("login.notOurs"),
        detail: say("login.notOursBody"),
      });
      return;
    }
    try {
      const r = await this.api.postJson<{ ok: boolean; email?: string }>("/native/session", { code: cb.code, verifier });
      if (!r?.ok) throw new Error("code refused");
      if ((await this.api.sessionCookie()) === null) throw new Error("no session cookie was stored");
    } catch (e) {
      void showMessage({
        kind: "error",
        title: productName(),
        message: say("login.failed"),
        detail: say("login.failedBody"),
        error: e instanceof Error ? e.message : String(e),
      });
      return;
    }
    this.states.clear();
    this.waiting?.close();
    this.waiting = null;
    this.onLoggedIn();
  }
}
