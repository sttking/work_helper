// The issuer's pages as the person sees them (core/stepUp.ts, core/idToken.ts; ADR d0aw9x, ADR yd4q8m): the app's own
// panel (core/panel.ts) says what is asked and for which connection, and the person's press there — never the app by itself,
// since a browser that comes to the front takes the keyboard from what they are doing — opens the issuer's page in the system
// browser: for a Tier-1 connection its step-up page (Google, then the PC's PIN or biometric through WebAuthn), below Tier-1
// its login page. The answer comes back through `quring://step-up` or `quring://issuer-login`, the scheme the login handoff already uses. Closing the page gives
// up. Nothing of a step-up is kept after the connection has its certificate; a below-Tier-1 ID token is kept in memory by
// core/idToken.ts until it expires.
import { shell } from "electron";
import { issuerLoginUrl, type IssuerLogin, newLoginNonce } from "../../core/idToken";
import { ISSUER_LOGIN_HOST, IssuerPage, parseCallbackUrl, PendingStepUps, STEP_UP_HOST, StepUpCancelled, type StepUpLogin, type StepUpStart } from "../../core/stepUp";
import type { StepUpInput } from "../../shared/local";
import { openLocal } from "../localWindow";
import { showMessage } from "../message";
import { productName } from "../../core/product";
import { say } from "../../core/i18n";

export class StepUps {
  private readonly pending = new PendingStepUps();

  /** One Tier-1 step-up: the panel, the issuer's page (`auth_url`, checked by the issuer client), and its ID token. */
  readonly stepUp: StepUpLogin = (begin, what) => this.wait(begin, { kind: "step-up", host: what.host, principal: what.principal }, () => new StepUpCancelled());

  /** One below-Tier-1 login on the issuer's page, and its ID token. */
  readonly signIn: IssuerLogin = (issuerUrl) => {
    const begin = async () => {
      const nonce = newLoginNonce();
      return { nonce, authUrl: issuerLoginUrl(issuerUrl, nonce) };
    };
    return this.wait(begin, { kind: "login", host: new URL(issuerUrl).host, principal: "" }, () =>
      new StepUpCancelled(say("stepUp.notFinished")));
  };

  private async wait(begin: () => Promise<StepUpStart>, input: StepUpInput, cancelled: () => Error): Promise<string> {
    const page = new IssuerPage(this.pending, begin, (url) => void shell.openExternal(url), cancelled);
    const h = openLocal<never>("stepup", input, {
      title: input.kind === "step-up" ? say("stepUp.title", { host: input.host }) : say("stepUp.browserTitle"),
      over: "panel",
      onRequest: async (name) => {
        if (name !== "browser") return null;
        h.aside?.();
        return page.press();
      },
    });
    void h.result.then(() => page.cancel()); // closed by the person: give up (after an answer it does nothing)
    try {
      return await page.answer;
    } finally {
      h.close();
    }
  }

  /** A `quring://` address the OS handed over: true when it was a step-up's or an issuer login's (taken, or refused). */
  handleUrl(raw: string): boolean {
    const cb = parseCallbackUrl(raw, STEP_UP_HOST) ?? parseCallbackUrl(raw, ISSUER_LOGIN_HOST);
    if (!cb) return false;
    if (!this.pending.deliver(cb)) {
      void showMessage({
        kind: "warning",
        title: productName(),
        message: say("stepUp.notWaited"),
        detail: say("stepUp.startAgain"),
      });
    }
    return true;
  }
}
