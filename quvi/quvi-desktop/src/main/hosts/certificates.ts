// The credentials of every certificate connection (ADR d0aw9x, ADR yd4q8m): for each connection a one-off key held in
// memory, and a short certificate per account it logs in as, asked of the issuer directly — below Tier-1 with the person's
// Google ID token (kept in memory until it expires, core/idToken.ts), for a Tier-1 host's own leg after the issuer's
// step-up page (core/stepUp.ts), never kept for another connection. Where the issuer is, and who is signed in, come from
// quring each time (`GET /native/ssh-issuer`); nothing stands in for the certificate.
import type { Client, ConnectConfig } from "ssh2";
import { certificateAuth, certificateKey } from "../../core/certAuth";
import { IdTokens } from "../../core/idToken";
import { certify, type CertIssuer, HttpIssuer, IssueFailed, parseIssuerAnswer } from "../../core/issuer";
import { generateOneOffKey, type OneOffKey } from "../../core/sshKey";
import type { StepUpLogin } from "../../core/stepUp";
import type { QuringApi } from "../api";
import type { StepUps } from "./stepUp";
import { say } from "../../core/i18n";

/** One connection's key, and the certificates it asks for as it logs in. Dropped with the connection. */
export class CertSession {
  private readonly key: OneOffKey;

  constructor(
    private readonly issuer: CertIssuer,
    /** control-plane's host name (a customer's domain name) the connection is for — the issuer is told it. */
    readonly host: string,
    /** The signed-in person: every certificate's key ID must be this address. */
    private readonly person: string,
    private readonly stepUpLogin: StepUpLogin,
  ) {
    this.key = generateOneOffKey(`quring ${host}`);
  }

  /**
   * The `authHandler` logging `client` in as `principal` with a certificate issued for it now. `stepUp` (a Tier-1 host's
   * own leg): the issuer's step-up page first. `host`: control-plane's name for the leg's host when it is not the
   * connection's — the jump VM's leg (`jump`), which the issuer declares on its own. The certificate is used for this
   * login only.
   */
  async auth(client: Client, principal: string, stepUp = false, host = this.host): Promise<ConnectConfig["authHandler"]> {
    const cert = await certify(this.issuer, this.key, principal, host, this.person, stepUp ? this.stepUpLogin : undefined);
    return certificateAuth(client, principal, certificateKey(this.key, cert));
  }
}

export class Certificates {
  /** The below-Tier-1 ID token, in memory only. */
  private readonly tokens: IdTokens;

  constructor(
    private readonly api: QuringApi,
    /** The issuer's pages in the system browser, shown in the app's own window (main/hosts/stepUp.ts). */
    private readonly pages: Pick<StepUps, "stepUp" | "signIn">,
  ) {
    this.tokens = new IdTokens(pages.signIn);
  }

  /** A new connection to `host`: its one-off key, and the issuer it asks as the signed-in person. */
  async session(host: string): Promise<CertSession> {
    const { url, email } = await this.where();
    return new CertSession(new HttpIssuer(url, this.tokens.for(url, email)), host, email, this.pages.stepUp);
  }

  /** Where the issuer is and who is signed in, as quring says now. */
  private async where(): Promise<{ url: string; email: string }> {
    let body: unknown;
    try {
      body = await this.api.getJson<unknown>("/native/ssh-issuer");
    } catch (e) {
      throw new IssueFailed(say("cert.noServer", { error: e instanceof Error ? e.message : String(e) }));
    }
    return parseIssuerAnswer(body);
  }
}
