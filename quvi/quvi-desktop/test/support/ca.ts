// A test certificate authority: signs OpenSSH ed25519 user certificates (PROTOCOL.certkeys) the way `ssh-keygen -s` does,
// and checks one the way sshd's `TrustedUserCAKeys` does — for the tests only; the app never signs.
import { createPublicKey, generateKeyPairSync, randomBytes, sign, verify, type KeyObject } from "node:crypto";
import { ed25519Blob } from "../../src/core/sshKey";
import { BASE_TYPE, CERT_TYPE, parseCertificate } from "../../src/core/sshCert";

function str(b: Buffer | string): Buffer {
  const d = typeof b === "string" ? Buffer.from(b) : b;
  const l = Buffer.alloc(4);
  l.writeUInt32BE(d.length);
  return Buffer.concat([l, d]);
}
function u64(n: bigint): Buffer {
  const b = Buffer.alloc(8);
  b.writeBigUInt64BE(n);
  return b;
}
function u32(n: number): Buffer {
  const b = Buffer.alloc(4);
  b.writeUInt32BE(n);
  return b;
}

export interface Ca {
  blob: Buffer;
  pub: KeyObject;
  /** A certificate line for the raw ed25519 key. */
  issue(key: Buffer, principals: string[], opts?: { after?: number; before?: number; type?: number; keyId?: string }): string;
}

export function makeCa(): Ca {
  const { publicKey, privateKey } = generateKeyPairSync("ed25519");
  const raw = Buffer.from(publicKey.export({ format: "jwk" }).x!, "base64url");
  const blob = ed25519Blob(raw);
  return {
    blob,
    pub: publicKey,
    issue(key, principals, opts = {}) {
      const now = Math.floor(Date.now() / 1000);
      const signed = Buffer.concat([
        str(CERT_TYPE),
        str(randomBytes(32)),
        str(key),
        u64(7n),
        u32(opts.type ?? 1),
        str(opts.keyId ?? "test-cert"),
        str(Buffer.concat(principals.map((p) => str(p)))),
        u64(BigInt(opts.after ?? now - 60)),
        u64(BigInt(opts.before ?? now + 300)),
        str(""),
        str(Buffer.concat([str("permit-pty"), str("")])),
        str(""),
        str(blob),
      ]);
      const sig = str(Buffer.concat([str(BASE_TYPE), str(sign(null, signed, privateKey))]));
      return `${CERT_TYPE} ${Buffer.concat([signed, sig]).toString("base64")} test`;
    },
  };
}

function readStr(b: Buffer, at: number): [Buffer, number] {
  const n = b.readUInt32BE(at);
  return [b.subarray(at + 4, at + 4 + n), at + 4 + n];
}

/**
 * sshd's check of a certificate login: the algorithm, a certificate this CA signed, one of its principals allowed for the
 * account, valid now, and — on the signed request — a signature named `ssh-ed25519` (OpenSSH refuses the certificate's
 * name there) made by the certified key over the request. Null when it passes, otherwise why not. `allowed` is the
 * account's `AuthorizedPrincipalsFile` (control-plane adr/mj902e: the people who may log in as it); without one, sshd's
 * default — the account's own name.
 */
export function sshdCheck(
  trusted: Ca,
  ctx: { username: string; key: { algo: string; data: Buffer }; signature?: Buffer; blob?: Buffer },
  allowed: (account: string) => string[] = (account) => [account],
): string | null {
  if (ctx.key.algo !== CERT_TYPE) return "not a certificate";
  let cert;
  try {
    cert = parseCertificate(`${CERT_TYPE} ${ctx.key.data.toString("base64")}`);
  } catch (e) {
    return (e as Error).message;
  }
  if (!cert.caKey.equals(trusted.blob)) return "unknown CA";
  const [alg, at] = readStr(cert.signature, 0);
  const [caSig] = readStr(cert.signature, at);
  if (alg.toString() !== BASE_TYPE || !verify(null, cert.signed, trusted.pub, caSig)) return "bad CA signature";
  if (!cert.principals.some((p) => allowed(ctx.username).includes(p))) return "principal not allowed";
  const now = BigInt(Math.floor(Date.now() / 1000));
  if (now < cert.validAfter || now >= cert.validBefore) return "expired";
  if (ctx.signature === undefined) return null; // the probe
  const [name, at2] = readStr(ctx.signature, 0);
  if (name.toString() !== BASE_TYPE) return `signature named ${name.toString()}`;
  const [sig] = readStr(ctx.signature, at2);
  const userKey = createPublicKey({ key: { kty: "OKP", crv: "Ed25519", x: cert.key.toString("base64url") }, format: "jwk" });
  return verify(null, ctx.blob!, userKey, sig) ? null : "bad signature";
}
