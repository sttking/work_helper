// The one-off SSH key (ed25519) of one connection (ADR d0aw9x): made with Node's crypto when a connection starts, held in
// memory for that connection only, and never written anywhere — only its public half leaves, to the certificate issuer.
// OpenSSH's encodings — the `ssh-ed25519 AAAA… comment` public key line, its `SHA256:` fingerprint, and the unencrypted
// `openssh-key-v1` private key text ssh2 parses (a string in memory, never a file).
import { createHash, generateKeyPairSync, randomBytes } from "node:crypto";

const KEY_TYPE = "ssh-ed25519";

function sshString(b: Buffer | string): Buffer {
  const data = typeof b === "string" ? Buffer.from(b) : b;
  const len = Buffer.allocUnsafe(4);
  len.writeUInt32BE(data.length, 0);
  return Buffer.concat([len, data]);
}

function u32(n: number): Buffer {
  const b = Buffer.allocUnsafe(4);
  b.writeUInt32BE(n >>> 0, 0);
  return b;
}

/** The SSH wire form of an ed25519 public key (what the fingerprint is taken over). */
export function ed25519Blob(publicKey: Buffer): Buffer {
  if (publicKey.length !== 32) throw new Error("ed25519 public key must be 32 bytes");
  return Buffer.concat([sshString(KEY_TYPE), sshString(publicKey)]);
}

/** `ssh-ed25519 <base64> <comment>` — an authorized_keys line. */
export function openSshPublicKey(publicKey: Buffer, comment: string): string {
  const line = `${KEY_TYPE} ${ed25519Blob(publicKey).toString("base64")}`;
  const c = comment.replace(/[\r\n]/g, " ").trim();
  return c ? `${line} ${c}` : line;
}

/** OpenSSH's fingerprint of a public key blob: `SHA256:<base64 without padding>`. */
export function sshFingerprint(blob: Buffer): string {
  return "SHA256:" + createHash("sha256").update(blob).digest("base64").replace(/=+$/, "");
}

/** The unencrypted `-----BEGIN OPENSSH PRIVATE KEY-----` file for an ed25519 seed and public key. */
export function openSshPrivateKey(seed: Buffer, publicKey: Buffer, comment: string, checkInt = randomBytes(4).readUInt32BE(0)): string {
  if (seed.length !== 32) throw new Error("ed25519 seed must be 32 bytes");
  const blob = ed25519Blob(publicKey);
  let priv = Buffer.concat([
    u32(checkInt),
    u32(checkInt),
    sshString(KEY_TYPE),
    sshString(publicKey),
    sshString(Buffer.concat([seed, publicKey])),
    sshString(comment),
  ]);
  const pad: number[] = [];
  for (let i = 1; (priv.length + pad.length) % 8 !== 0; i++) pad.push(i);
  priv = Buffer.concat([priv, Buffer.from(pad)]);
  const body = Buffer.concat([
    Buffer.from("openssh-key-v1\0"),
    sshString("none"),
    sshString("none"),
    sshString(Buffer.alloc(0)),
    u32(1),
    sshString(blob),
    sshString(priv),
  ]);
  const b64 = body.toString("base64").replace(/(.{70})/g, "$1\n").replace(/\n$/, "");
  return `-----BEGIN OPENSSH PRIVATE KEY-----\n${b64}\n-----END OPENSSH PRIVATE KEY-----\n`;
}

export interface OneOffKey {
  /** The OpenSSH private key text ssh2 parses. Lives in memory for one connection; never written to disk. */
  privateKey: string;
  /** The public key line, as sent to the issuer. */
  publicKey: string;
  /** The raw 32-byte public key — what a certificate must carry. */
  raw: Buffer;
  fingerprint: string;
}

/** A new ed25519 key pair for one connection. */
export function generateOneOffKey(comment = "quring one-off"): OneOffKey {
  const { publicKey, privateKey } = generateKeyPairSync("ed25519");
  const pub = Buffer.from(publicKey.export({ format: "jwk" }).x!, "base64url");
  const seed = Buffer.from(privateKey.export({ format: "jwk" }).d!, "base64url");
  return {
    privateKey: openSshPrivateKey(seed, pub, comment),
    publicKey: openSshPublicKey(pub, comment),
    raw: pub,
    fingerprint: sshFingerprint(ed25519Blob(pub)),
  };
}
