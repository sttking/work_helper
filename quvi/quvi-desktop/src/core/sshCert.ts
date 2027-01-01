// An OpenSSH user certificate for the one-off key (ADR d0aw9x), as the issuer answers it: the
// `ssh-ed25519-cert-v01@openssh.com AAAA…` line, read field by field (PROTOCOL.certkeys) so the app can check, before it
// uses one, that it is for this connection's key, valid now, and names the signed-in person. The app does not judge the CA —
// the server's sshd does (`TrustedUserCAKeys`, or a `cert-authority` line on a customer account).
import { say } from "./i18n";

export const CERT_TYPE = "ssh-ed25519-cert-v01@openssh.com";
export const BASE_TYPE = "ssh-ed25519";
/** `SSH2_CERT_TYPE_USER`. */
const USER_CERT = 1;

export interface Certificate {
  /** The certificate blob — what goes on the wire as the public key. */
  blob: Buffer;
  /** The certified ed25519 public key (32 bytes). */
  key: Buffer;
  serial: bigint;
  keyId: string;
  principals: string[];
  /** Seconds since the epoch. */
  validAfter: bigint;
  validBefore: bigint;
  /** The signing CA's public key blob. */
  caKey: Buffer;
  /** Everything the CA signed (the blob up to its signature). */
  signed: Buffer;
  /** The CA's signature blob (`string alg, string sig`). */
  signature: Buffer;
}

class Reader {
  private at = 0;
  constructor(private readonly b: Buffer) {}
  pos(): number {
    return this.at;
  }
  done(): boolean {
    return this.at === this.b.length;
  }
  string(): Buffer {
    if (this.at + 4 > this.b.length) throw new Error(say("cert.cut"));
    const n = this.b.readUInt32BE(this.at);
    if (this.at + 4 + n > this.b.length) throw new Error(say("cert.cut"));
    const v = this.b.subarray(this.at + 4, this.at + 4 + n);
    this.at += 4 + n;
    return v;
  }
  u32(): number {
    if (this.at + 4 > this.b.length) throw new Error(say("cert.cut"));
    const v = this.b.readUInt32BE(this.at);
    this.at += 4;
    return v;
  }
  u64(): bigint {
    if (this.at + 8 > this.b.length) throw new Error(say("cert.cut"));
    const v = this.b.readBigUInt64BE(this.at);
    this.at += 8;
    return v;
  }
}

/** One certificate line as the issuer answered it; throws when it is not an ed25519 user certificate. */
export function parseCertificate(line: string): Certificate {
  const parts = String(line ?? "").trim().split(/\s+/);
  if (parts[0] !== CERT_TYPE || !parts[1] || !/^[A-Za-z0-9+/]+={0,2}$/.test(parts[1])) {
    throw new Error(say("cert.notEd25519"));
  }
  const blob = Buffer.from(parts[1], "base64");
  const r = new Reader(blob);
  if (r.string().toString("latin1") !== CERT_TYPE) throw new Error(say("cert.kind"));
  r.string(); // nonce
  const key = r.string();
  if (key.length !== 32) throw new Error(say("cert.keyKind"));
  const serial = r.u64();
  if (r.u32() !== USER_CERT) throw new Error(say("cert.notUser"));
  const keyId = r.string().toString("utf8");
  const pr = new Reader(r.string());
  const principals: string[] = [];
  while (!pr.done()) principals.push(pr.string().toString("utf8"));
  const validAfter = r.u64();
  const validBefore = r.u64();
  r.string(); // critical options
  r.string(); // extensions
  r.string(); // reserved
  const caKey = r.string();
  const signedEnd = r.pos();
  const signature = r.string();
  if (!r.done()) throw new Error(say("cert.trailing"));
  return { blob, key: Buffer.from(key), serial, keyId, principals, validAfter, validBefore, caKey, signed: blob.subarray(0, signedEnd), signature };
}

/**
 * Why this certificate must not be used for this connection — null when it may: it certifies `key` (the one-off key's
 * 32 bytes), is valid at `now` (ms), and its key ID is `person` — the signed-in person's address (control-plane
 * adr/mj902e: the certificate names the person, and each box's root-owned principals file says which account that person
 * may log in as, so the app does not look for the account among the principals).
 */
export function certificateProblem(c: Certificate, key: Buffer, person: string, now = Date.now()): string | null {
  if (!c.key.equals(key)) return say("cert.issuedOtherKey");
  const t = BigInt(Math.floor(now / 1000));
  if (t < c.validAfter) return say("cert.notYet");
  if (t >= c.validBefore) return say("cert.expired");
  if (c.keyId.trim().toLowerCase() !== person.trim().toLowerCase()) {
    return say("cert.otherPerson", { person, keyId: c.keyId.replace(/[^\x20-\x7e]/g, "?").slice(0, 120) });
  }
  return null;
}
