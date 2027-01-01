import { createPublicKey, verify } from "node:crypto";
import { utils } from "ssh2";
import { describe, expect, it } from "vitest";
import { ed25519Blob, generateOneOffKey, openSshPublicKey, sshFingerprint } from "../src/core/sshKey";

// RFC 8032 test 1's public key.
const PUB = Buffer.from("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", "hex");

describe("OpenSSH public key", () => {
  it("encodes the ssh-ed25519 wire form and line", () => {
    const blob = ed25519Blob(PUB);
    expect(blob.subarray(0, 4).readUInt32BE(0)).toBe(11);
    expect(blob.subarray(4, 15).toString()).toBe("ssh-ed25519");
    expect(blob.subarray(15, 19).readUInt32BE(0)).toBe(32);
    expect(blob.subarray(19)).toEqual(PUB);
    const line = openSshPublicKey(PUB, "quring my-pc");
    expect(line).toBe(`ssh-ed25519 ${blob.toString("base64")} quring my-pc`);
    expect(line.startsWith("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI")).toBe(true);
  });
  it("fingerprints like ssh-keygen -lf (SHA256, no padding)", () => {
    const fp = sshFingerprint(ed25519Blob(PUB));
    expect(fp).toMatch(/^SHA256:[A-Za-z0-9+/]{43}$/);
  });
  it("refuses a wrong-sized key", () => {
    expect(() => ed25519Blob(Buffer.alloc(31))).toThrow();
  });
});

describe("a one-off key (ADR d0aw9x)", () => {
  it("is new every time and never the same twice", () => {
    expect(generateOneOffKey().publicKey).not.toBe(generateOneOffKey().publicKey);
  });
  it("is a key pair ssh2 reads, whose public half matches the line and the raw key", () => {
    const k = generateOneOffKey("quring test");
    const parsed = utils.parseKey(k.privateKey);
    if (parsed instanceof Error) throw parsed;
    const key = Array.isArray(parsed) ? parsed[0]! : parsed;
    expect(key.type).toBe("ssh-ed25519");
    expect(key.comment).toBe("quring test");
    const blob = key.getPublicSSH();
    expect(k.publicKey).toBe(`ssh-ed25519 ${blob.toString("base64")} quring test`);
    expect(k.fingerprint).toBe(sshFingerprint(blob));
    // It signs, and the public key in the line verifies the signature.
    const data = Buffer.from("challenge");
    const sig = key.sign(data);
    if (sig instanceof Error) throw sig;
    const raw = blob.subarray(19);
    expect(k.raw.equals(raw)).toBe(true);
    const spki = createPublicKey({ key: { kty: "OKP", crv: "Ed25519", x: raw.toString("base64url") }, format: "jwk" });
    expect(verify(null, data, spki, sig)).toBe(true);
  });
});
