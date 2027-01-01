// Logging in with a one-off key and its OpenSSH user certificate through `ssh2` (ADR d0aw9x).
//
// ssh2 1.17 reads no user certificate of its own: it would put a certificate's blob behind the plain `ssh-ed25519` name
// (sshd refuses the mismatch) or sign under the certificate's name (sshd wants the base name inside the signature). So
// the app hands ssh2 a key object that is the one-off key for signing but shows the certificate as its public half, and
// for that key alone sends the signed `publickey` request itself, the way OpenSSH does:
//   string "ssh-ed25519-cert-v01@openssh.com", string <certificate blob>,
//   string ( string "ssh-ed25519", string <ed25519 signature> )
// The probe without a signature is ssh2's own. This reaches into ssh2's protocol object (`_kex`, `_packetRW`,
// `_authsQueue`, `_cipher`), which is why ssh2 is pinned to an exact version; test/certAuth.test.ts holds it to a real
// ssh2 server that checks the certificate the way `TrustedUserCAKeys` does.
import { utils, type Client, type ConnectConfig, type ParsedKey } from "ssh2";
import { BASE_TYPE, CERT_TYPE, parseCertificate } from "./sshCert";
import type { OneOffKey } from "./sshKey";
import { say } from "./i18n";

const USERAUTH_REQUEST = 50;
const CERT = Symbol("quring certificate key");

type CertKey = ParsedKey & { [CERT]: true };

function sshString(b: Buffer | string): Buffer {
  const data = typeof b === "string" ? Buffer.from(b) : b;
  const len = Buffer.allocUnsafe(4);
  len.writeUInt32BE(data.length, 0);
  return Buffer.concat([len, data]);
}

/** The one-off key as ssh2 holds a key — signing with the key, presenting the certificate. */
export function certificateKey(key: OneOffKey, certLine: string): CertKey {
  const parsed = utils.parseKey(key.privateKey);
  if (parsed instanceof Error) throw parsed;
  const base = Array.isArray(parsed) ? parsed[0]! : parsed;
  const cert = parseCertificate(certLine);
  if (!cert.key.equals(key.raw)) throw new Error(say("cert.otherKey"));
  // The prototype keeps ssh2's private-key fields (its own symbols) and `sign`; only the public face is the certificate.
  return Object.create(base, {
    type: { value: CERT_TYPE, enumerable: true },
    getPublicSSH: { value: () => cert.blob },
    [CERT]: { value: true },
  }) as CertKey;
}

function isCertKey(k: unknown): k is CertKey {
  return !!k && typeof k === "object" && (k as CertKey)[CERT] === true;
}

/** ssh2's protocol object — the internals this module relies on (ssh2 1.17.0). */
interface Proto {
  authPK(username: string, key: unknown, keyAlgo?: unknown, cbSign?: unknown): void;
  _kex: { sessionID: Buffer };
  _packetRW: { write: { allocStart: number; alloc(n: number): Buffer; finalize(p: Buffer): Buffer } };
  _authsQueue: string[];
  _kexinit: unknown;
  _queue?: Buffer[];
  _cipher: { encrypt(p: Buffer): void };
  [CERT]?: true;
}

/** Makes `proto.authPK` send a certificate key's signed request in OpenSSH's form; every other key is ssh2's. */
function patch(proto: Proto): void {
  if (proto[CERT]) return;
  proto[CERT] = true;
  const original = proto.authPK.bind(proto);
  proto.authPK = (username: string, key: unknown, keyAlgo?: unknown, cbSign?: unknown) => {
    if (typeof keyAlgo === "function") {
      cbSign = keyAlgo;
      keyAlgo = undefined;
    }
    if (typeof cbSign !== "function" || !isCertKey(key)) return original(username, key, keyAlgo, cbSign);
    const blob = key.getPublicSSH();
    const request = Buffer.concat([
      Buffer.from([USERAUTH_REQUEST]),
      sshString(username),
      sshString("ssh-connection"),
      sshString("publickey"),
      Buffer.from([1]),
      sshString(CERT_TYPE),
      sshString(blob),
    ]);
    const signed = Buffer.concat([sshString(proto._kex.sessionID), request]);
    (cbSign as (data: Buffer, done: (sig: Buffer) => void) => void)(signed, (signature) => {
      const body = Buffer.concat([request, sshString(Buffer.concat([sshString(BASE_TYPE), sshString(signature)]))]);
      const w = proto._packetRW.write;
      const packet = w.alloc(body.length);
      body.copy(packet, w.allocStart);
      proto._authsQueue.push("publickey");
      const out = w.finalize(packet);
      // ssh2's sendPacket: held back while a key exchange is running.
      if (proto._kexinit !== undefined) (proto._queue ??= []).push(out);
      else proto._cipher.encrypt(out);
    });
  };
}

/**
 * The `authHandler` that logs `username` in with the certificate key — once, and nothing else (no password, no agent, no
 * keyboard-interactive): a refused certificate is a refused login.
 */
export function certificateAuth(client: Client, username: string, key: CertKey): ConnectConfig["authHandler"] {
  let tried = false;
  return ((_methods: unknown, _partial: unknown, next: (m: unknown) => void) => {
    if (tried) return next(false);
    tried = true;
    const proto = (client as unknown as { _protocol?: Proto })._protocol;
    if (!proto || typeof proto.authPK !== "function") return next(false);
    patch(proto);
    next({ type: "publickey", username, key });
  }) as unknown as ConnectConfig["authHandler"];
}
