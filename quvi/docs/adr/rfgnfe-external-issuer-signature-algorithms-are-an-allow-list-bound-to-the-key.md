# rfgnfe. External issuer signature algorithms are an allow list, and the key decides the algorithm — Decision Record

> Date: 2026-11-26
> Decision: The trusted external issuer's tokens may be signed with `RS256`, `ES256` (P-256) or `EdDSA` (Ed25519). A deployment chooses which with `quvi.oauth.trusted-issuer.algorithms` (default `RS256`). The JWKS key's type decides the algorithm; the header `alg` is accepted only when it names that key's algorithm.
> Rejected: keep `RS256` alone until an issuer asks — a deployment could not leave RSA without a QUVI release; trust the header `alg` within the supported set — the header would pick the algorithm again, which is what the narrow verification removed; drop `RS256` from the code — RFC 9068 requires a resource server to support it.
> 영향 도메인: mcp_server_forward
> 관계: partially supersedes [h8c4rz](h8c4rz-user-surfaces-take-an-external-issuers-access-token.md) §2 decision 2 (the `RS256`-only part) and its open question on algorithms. Issue #8009.

## 1. Context

ADR h8c4rz fixed the algorithm to `RS256` so the header could not choose one, and left "add `ES256` when an issuer needs it" open. In 2026-11 an unconfirmed rumour said an AI lab can factor large integers fast. If RSA falls, anyone can derive the issuer's private key from its public JWKS and forge a token for any person, and a QUVI deployment had no way to follow its issuer onto another algorithm.

The MCP authorization spec does not fix a token format or algorithm. RFC 9068 requires resource servers to include `RS256` among their supported algorithms — a floor, not a ceiling. RFC 8725 asks verifiers to fix in advance which algorithms they accept.

## 2. Decision

1. **Supported**: `RS256`, `ES256` (P-256), `EdDSA` (Ed25519). One per key family, so a deployment that stops trusting RSA has two non-RSA choices.
2. **Allowed** is a per-deployment list, `quvi.oauth.trusted-issuer.algorithms` (env `QUVI_OAUTH_TRUSTED_ISSUER_ALGORITHMS`), default `RS256`, so existing deployments are unchanged. Names are read without case.
3. **The key decides the algorithm.** A JWKS key's type gives its algorithm (`RSA` → `RS256`, `EC`/`P-256` → `ES256`, `OKP`/`Ed25519` → `EdDSA`); a key whose algorithm is not allowed, or whose own `alg` disagrees, is not loaded. A token is verified only when its header `alg` is allowed and equals the algorithm of the key its `kid` names. The header still cannot pick an algorithm, so `none`/`HS256` confusion stays structurally impossible.
4. **An unknown name keeps the external issuer off**, with a warning. Skipping it would leave an operator believing an algorithm is on or off when it is not.
5. RSA keys below 2048 bits are still not used.

## 3. Why

The cost is small and the escape it buys is large: an issuer (Keycloak included) can rotate to an EC or Ed25519 realm key, and the deployment follows with one setting instead of waiting for a release. Binding the algorithm to the key keeps the property h8c4rz chose `RS256`-only for.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-IA10: the signature is checked with an allowed algorithm the key decides, not `RS256` only.
- **Configuration** — `application.yml`, `ConfigSurface`, `docker-compose.yml` [MCP], `.env.example` gain `algorithms`.

## 5. Intended asymmetries / exceptions

- **No ECDSA curve other than P-256, no `PS256`.** `PS256` is still RSA and buys no escape; other curves have no issuer asking.
- **web_quvi SSO is not covered.** Its ID token algorithm follows the IdP and the Spring OAuth2 client.

## Appendix

### Changelog
- **2026-11-26** — Written.
