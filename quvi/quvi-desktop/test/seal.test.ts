import { createPrivateKey, sign } from "node:crypto";
import { armor, Decrypter, generateX25519Identity, identityToRecipient } from "age-encryption";
import { describe, expect, it } from "vitest";
import type { SealRecipient } from "@contracts/remote";
import { KITE_CA_PEM, parseSealRequest, seal, sealResult, sealValueRefusal, signedMessage, vouched } from "../src/core/seal";

// A throwaway CA made for this test only (openssl, P-256) — it vouches for nothing outside it.
const TEST_CA = `-----BEGIN CERTIFICATE-----
MIIBejCCASGgAwIBAgIURyJbCBSC6kQQOA1QW0wcF4sgncEwCgYIKoZIzj0EAwIw
EjEQMA4GA1UEAwwHdGVzdC1jYTAgFw0yNjExMzAwMDE3MjVaGA8yMTI2MTEwNjAw
MTcyNVowEjEQMA4GA1UEAwwHdGVzdC1jYTBZMBMGByqGSM49AgEGCCqGSM49AwEH
A0IABB85wAzfr2g9K0jTJZEBAt7oC9svEywYTm7DHq1ozRPK1thBGRMD9dLbsKHm
PfS7oWpGOtWa9yhedrv98RxiLWCjUzBRMB0GA1UdDgQWBBRi4bcDt11vhwNvJum7
h0frNCfRAzAfBgNVHSMEGDAWgBRi4bcDt11vhwNvJum7h0frNCfRAzAPBgNVHRMB
Af8EBTADAQH/MAoGCCqGSM49BAMCA0cAMEQCIEdfllo7NfX289V2x7PcAAlbkTfu
su2V3VXZseNaZ0LAAiAFDOHqlxvLnIcxTDX30bEKqp9yLxKIP6EjIiOmvUfOMg==
-----END CERTIFICATE-----
`;
const TEST_CA_KEY = createPrivateKey(`-----BEGIN PRIVATE KEY-----
MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgVeA7RFJjSOf8Rg24
bMKtjYxpfWDhulo1/HBuErp6fVChRANCAAQfOcAM369oPStI0yWRAQLe6AvbLxMs
GE5uwx6taM0TytbYQRkTA/XS27Ch5j30u6FqRjrVmvcoXna7/fEcYi1g
-----END PRIVATE KEY-----
`);

async function node(name: string): Promise<{ identity: string; r: SealRecipient }> {
  const identity = await generateX25519Identity();
  const recipient = await identityToRecipient(identity);
  const unsigned = { node: name, recipient, issued_at: "2026-11-30T03:00:00Z" };
  const signature = sign("sha256", signedMessage(unsigned), { key: TEST_CA_KEY, dsaEncoding: "der" }).toString("base64");
  return { identity, r: { ...unsigned, signature } };
}

const pinned = { kite: TEST_CA };
const request = (recipients: SealRecipient[]) => ({ issuer: "kite", writeId: "a".repeat(32), key: "DB_PASSWORD", target: "quvi", recipients });

describe("parseSealRequest", () => {
  it("takes recipients the pinned key vouched for", async () => {
    const a = await node("demo");
    const b = await node("quvi-test");
    const req = parseSealRequest(request([a.r, b.r]), pinned);
    expect(req.recipients.map((r) => r.node)).toEqual(["demo", "quvi-test"]);
    expect(req.key).toBe("DB_PASSWORD");
  });

  it("refuses a recipient swapped after signing", async () => {
    const a = await node("demo");
    const other = await node("demo");
    expect(() => parseSealRequest(request([{ ...a.r, recipient: other.r.recipient }]), pinned)).toThrow(/보증하지 않아요/);
  });

  it("refuses a signature moved to another node", async () => {
    const a = await node("demo");
    expect(() => parseSealRequest(request([{ ...a.r, node: "quring" }]), pinned)).toThrow(/보증하지 않아요/);
  });

  it("refuses a recipient signed by another CA — the production pin does not take the test CA's", async () => {
    const a = await node("demo");
    expect(vouched(a.r, KITE_CA_PEM)).toBe(false);
    expect(() => parseSealRequest(request([a.r]))).toThrow(/보증하지 않아요/);
  });

  it("refuses an issuer the app does not pin", async () => {
    const a = await node("demo");
    expect(() => parseSealRequest({ ...request([a.r]), issuer: "quring" }, pinned)).toThrow(/모르는 곳/);
  });

  it("refuses no recipients, a bad key name and a node twice", async () => {
    const a = await node("demo");
    expect(() => parseSealRequest(request([]), pinned)).toThrow(/노드가 없어요/);
    expect(() => parseSealRequest({ ...request([a.r]), key: "A B" }, pinned)).toThrow(/키 이름/);
    expect(() => parseSealRequest(request([a.r, a.r]), pinned)).toThrow(/두 번/);
  });
});

describe("seal", () => {
  it("every recipient can open it, and the result carries no plaintext", async () => {
    const a = await node("demo");
    const b = await node("quvi-test");
    const out = await sealResult("s3cr3t-한글", [a.r, b.r]);
    expect(out.length).toBe(9);
    expect(out.sealed).toMatch(/^-----BEGIN AGE ENCRYPTED FILE-----/);
    expect(out.sealed).not.toContain("s3cr3t");
    for (const id of [a.identity, b.identity]) {
      const d = new Decrypter();
      d.addIdentity(id);
      expect(await d.decrypt(armor.decode(out.sealed!), "text")).toBe("s3cr3t-한글");
    }
  });

  it("someone else's key cannot open it", async () => {
    const a = await node("demo");
    const stranger = await generateX25519Identity();
    const d = new Decrypter();
    d.addIdentity(stranger);
    await expect(d.decrypt(armor.decode(await seal("v", [a.r])), "text")).rejects.toThrow();
  });

  it("refuses an empty value and one with a line break", () => {
    expect(sealValueRefusal("")).not.toBeNull();
    expect(sealValueRefusal("a\nb")).not.toBeNull();
    expect(sealValueRefusal("ok")).toBeNull();
  });
});
