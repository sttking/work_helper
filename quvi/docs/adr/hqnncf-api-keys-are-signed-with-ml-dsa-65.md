# hqnncf. New API Keys are signed with ML-DSA-65; Ed25519 keys stay accepted until a deployment turns them off — Decision Record

> Date: 2026-12-03
> Decision: New API Keys use a V3 key format signed with ML-DSA-65, carrying an algorithm tag and always an expiry. Existing Ed25519 (V2) keys stay accepted by default; a deployment setting refuses them once its keys are re-issued, and a later release turns that default to refuse.
> Rejected: refusing V2 keys from this release — a forged signature alone admits nobody, while refusing V2 at upgrade cuts every deployment's keys at once, the web_quvi→quvi key included; Ed25519 + ML-DSA hybrid signature — doubles key length for a boundary whose attacker is an insider who still needs a stored row; ML-DSA-87 (CNSA 2.0) — about 6,200 characters, close to the 8 KB header line limit; adding a signature library — Java 17 has ML-DSA from 17.0.21.
> 영향 도메인: auth_and_roles.md

## 1. Context

The 2026-12 post-quantum advisories (daquv-core/quvi#8867) put 256-bit elliptic curves in doubt, quantum or not. The API Key signature is Ed25519, with the public key in the image and keys that may never expire (`exp = 0`). It is the supplier boundary (AR-I3): it stops a customer insider from minting keys, since every check also needs the key's hash as an ACTIVE row (AR-C17 row 1). An outside attacker who forges a signature still needs a key the store holds.

Customers can be required to run Java 17 but not a newer major. ML-DSA (JEP 497) is backported to OpenJDK 17.0.21 (2026-10-20). The Python signing library (`cryptography` 51) signs ML-DSA-65.

## 2. Decision

- **V3 key format** `{uuid}.{exp}.v3.{alg}.{sig}`, payload `v3:{alg}:{uuid}:{exp}`, `alg = mldsa65`. The tag lets a later algorithm join without breaking issued keys. exp 0 is refused: V3 keys always expire.
- **Issuance** defaults to V3; V2 is issued only to a deployment whose quvi cannot verify V3.
- **Acceptance**: V2 stays accepted by default. `QUVI_API_KEY_ACCEPT_ED25519=false` refuses V2 once a deployment's keys, the web_quvi→quvi key included, are re-issued in V3. Turning it off where V3 cannot be verified refuses startup. If Ed25519 is shown broken, turning the setting off cuts V2 at once.
- **Next release**: the default turns to refuse, announced ahead.

## 3. Why

What a broken Ed25519 exposes is the supplier boundary, not data: the attacker must already write the store or the deployment settings. That threat does not justify cutting every key at upgrade, but new keys should not extend Ed25519's life, and no-expiry keys are what would keep it alive longest. ML-DSA-65 is the standard signature at NIST category 3, available in the Java 17 runtime customers already run, at the cost of a 4,471-character key.

## 4. Consequences

- **`auth_and_roles.md`** — V3 key format and Ed25519 acceptance in the vocabulary; AR-C17 rows 2–4 (V2 refused when acceptance is off, V3 without expiry refused, per-format signature); AR-I3, AR-I4, AR-A1 speak of the signature, not V2; out of scope gains the per-deployment switch-off schedule.

## 5. Intended asymmetries / exceptions

- V2 keys may still be issued without expiry; V3 keys may not. V2 issuance only serves deployments that cannot verify V3.
- The ML-DSA-65 public key ships in the image like the Ed25519 one; until the supplier generates and commits it, every V3 key is refused.

## Appendix

### Changelog
- **2026-12-03** — Written.
