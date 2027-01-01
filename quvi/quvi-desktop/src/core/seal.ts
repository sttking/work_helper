// Sealing a value where it is typed (ADR cymb1p, kite ADR qoceox): a write card's [값 넣기] asks this app for a value that
// only its recipients may open — for kite, the kitelet of every node the service runs on. The app takes the value in its
// own window, encrypts it here to each recipient (age, X25519) and sends only the ciphertext; the value never leaves the PC.
// ⚠ A recipient counts only with its owner's signature checked against a key pinned in this app — never because quring
// handed it over: whoever supplies the recipient could supply their own, and then read the value.
// What is decided here is pure: the request, the signatures, the encryption.
import { X509Certificate, verify } from "node:crypto";
import { armor, Encrypter } from "age-encryption";
import type { SealRecipient, SealRequestArgs, SealRequestResult } from "@contracts/remote";
import { SEALED_MAX } from "@contracts/remote";
import { say } from "./i18n";
export { sealValueRefusal } from "./sealRules";

export const SEAL_TOOL = "seal_request";

/**
 * kite's CA certificate (control-plane `group_vars/kite_core.yml` `kite_core_ca_cert`, valid to 2036-06-14) — the key that
 * vouches for a node's recipient. Pinned in the app, so replacing kite's CA needs an app release (ADR cymb1p §4).
 */
export const KITE_CA_PEM = `-----BEGIN CERTIFICATE-----
MIIBVDCB+6ADAgECAgEBMAoGCCqGSM49BAMCMBIxEDAOBgNVBAMTB2tpdGUtY2Ew
HhcNMjYwNjE0MTIxOTIyWhcNMzYwNjE0MTIyMDIyWjASMRAwDgYDVQQDEwdraXRl
LWNhMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwTQTPgvkhyVjmDZ3AtRJcvPI
52ZsDSLRuM7CKvQZ413E6MRFzHe0f/kj5reDEM/jVqhQuKGX+oI1N9+H4MYxaaNC
MEAwDgYDVR0PAQH/BAQDAgEGMA8GA1UdEwEB/wQFMAMBAf8wHQYDVR0OBBYEFGz5
P60lTCfPGM4oK0GmkYIbQB/ZMAoGCCqGSM49BAMCA0gAMEUCIBAAPmA6H5LXFzKv
N30Hwi2rM1jI5KHMi8zr5yqc6hcgAiEAo6FtVWnHymeRLpKKjJeWyr27LPEcc9NM
1w46OFtZqY4=
-----END CERTIFICATE-----
`;

/** The pinned certificate of each issuer a request may name. */
export const PINNED: Record<SealRequestArgs["issuer"], string> = { kite: KITE_CA_PEM };

/** An age X25519 recipient: `age1` and 58 bech32 characters. */
const RECIPIENT = /^age1[02-9ac-hj-np-z]{58}$/;
const NODE = /^[a-z0-9][a-z0-9._-]{0,62}$/;
const KEY = /^[A-Za-z_][A-Za-z0-9_]{0,127}$/;
const WRITE_ID = /^[0-9a-f]{32}$/;
const MAX_RECIPIENTS = 64;

/** The exact bytes kite core signs for one recipient (kite ADR qoceox §2). */
export function signedMessage(r: Pick<SealRecipient, "node" | "recipient" | "issued_at">): Buffer {
  return Buffer.from(`kite-seal-recipient/v1\n${r.node}\n${r.recipient}\n${r.issued_at}`, "utf8");
}

/** Whether the pinned certificate's key signed this recipient. Never throws. */
export function vouched(r: SealRecipient, pem: string): boolean {
  try {
    const key = new X509Certificate(pem).publicKey;
    return verify("sha256", signedMessage(r), { key, dsaEncoding: "der" }, Buffer.from(r.signature, "base64"));
  } catch {
    return false;
  }
}

/** A `seal_request`'s arguments, every recipient vouched for — or throws, in the person's words. */
export function parseSealRequest(raw: unknown, pinned: Record<string, string> = PINNED): SealRequestArgs {
  const a = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const issuer = a["issuer"];
  if (typeof issuer !== "string" || !Object.hasOwn(pinned, issuer)) throw new Error(say("seal.unknownPlace"));
  const writeId = a["writeId"];
  const key = a["key"];
  const target = a["target"];
  if (typeof writeId !== "string" || !WRITE_ID.test(writeId)) throw new Error(say("seal.badCard"));
  if (typeof key !== "string" || !KEY.test(key)) throw new Error(say("seal.badKey"));
  if (typeof target !== "string" || target.trim() === "" || target.length > 200) throw new Error(say("seal.badTarget"));
  const list = a["recipients"];
  if (!Array.isArray(list) || list.length === 0 || list.length > MAX_RECIPIENTS) throw new Error(say("seal.noNode"));
  const recipients: SealRecipient[] = [];
  for (const x of list as unknown[]) {
    const r = (x && typeof x === "object" ? x : {}) as Record<string, unknown>;
    const node = r["node"];
    const recipient = r["recipient"];
    const issuedAt = r["issued_at"];
    const signature = r["signature"];
    if (typeof node !== "string" || !NODE.test(node)) throw new Error(say("seal.badNode"));
    if (typeof recipient !== "string" || !RECIPIENT.test(recipient) || typeof issuedAt !== "string" || typeof signature !== "string") {
      throw new Error(say("seal.badNodeKey", { node }));
    }
    const one: SealRecipient = { node, recipient, issued_at: issuedAt, signature };
    if (!vouched(one, pinned[issuer]!)) throw new Error(say("seal.notVouched", { node, issuer }));
    if (recipients.some((p) => p.node === node)) throw new Error(say("seal.twice", { node }));
    recipients.push(one);
  }
  return { issuer: issuer as SealRequestArgs["issuer"], writeId, key, target: target.trim(), recipients };
}

/** The value encrypted to every recipient, ASCII-armored — the only thing that leaves the PC. */
export async function seal(value: string, recipients: readonly SealRecipient[]): Promise<string> {
  const e = new Encrypter();
  for (const r of recipients) e.addRecipient(r.recipient);
  const out = armor.encode(await e.encrypt(value));
  if (out.length > SEALED_MAX) throw new Error(say("seal.tooBig"));
  return out;
}

/** What goes back to quring: the ciphertext and the value's length — nothing else of the value. */
export async function sealResult(value: string, recipients: readonly SealRecipient[]): Promise<SealRequestResult> {
  return { ok: true, sealed: await seal(value, recipients), length: [...value].length };
}
