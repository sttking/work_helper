# q3k8vd. Post-quantum readiness without a JDK upgrade — Decision Record

> Date: 2026-12-03
> Decision: Keep the runtime on JDK 17. Browser TLS ends at a terminator that offers hybrid `X25519MLKEM768` (OpenSSL 3.5 or later), never in the JVM. The at-rest envelope carries a key id, so a master key rotates by keeping the old keys readable instead of rewriting every row at once. The API key signature is ML-DSA-65 (ADR hqnncf). The JVM's own outbound TLS stays on the JDK's groups; an opt-in provider for it is an evaluated option, not adopted.
> Rejected: raising the runtime JDK to 27 — 27 is not an LTS, and the same feature is backported to LTS lines (below); uniform at-rest re-encryption to a post-quantum scheme — AES-256 is already adequate against a quantum attacker.
> 영향 도메인: secret_at_rest.md, egress_transport.md, auth_and_roles.md, deployment.md

## 1. Context

On 2026-12-03 a public statement urged encrypted systems to move to post-quantum standards, with no details. Issue #8867 inventoried what QUVI relies on (its comment of that date has the full table). What matters for a decision:

- **Key exchange (record now, decrypt later) is the urgent class.** QUVI does none itself: every TLS connection (database, LLM provider, SQL Proxy, MCP, webhook, mail, web_quvi to quvi) is negotiated by the JDK or a driver. The runtime is `eclipse-temurin:17-jre`, and JDK 17 offers no hybrid post-quantum group. Hybrid `X25519MLKEM768` is default from JDK 27 (JEP 527, not an LTS) and is backported, default on, to OpenJDK 25.0.5 (2026-10-20) and 21.0.14 (2027-01-19); for 17 the tracker shows only the Oracle JDK build 17.0.22 (2027-01-19), no OpenJDK 17u backport (JDK-8314323 backports, CSR JDK-8384361).
- **Signatures are the second class.** API key signing is Ed25519 with the public key packaged in the jar; keys may carry `exp = 0` (no expiry). External IdP token verification accepts RS256, ES256, EdDSA from an allow-list (default RS256). Forging either needs a quantum attacker at attack time, not before; a forged API key must also match an ACTIVE hash row.
- **At-rest and MAC/hash uses are already adequate**: AES-256-GCM, HMAC-SHA256, SHA-256, PBKDF2-HMAC-SHA256 are not broken by a quantum attacker at these sizes.
- **The JDK cannot be raised** (decision recorded on #8867): a customer WAS runs the customer's JDK. A move within LTS lines (17 → 21.0.14 or 25.0.5) is a smaller step than 27 and is left to that decision.

What is not known yet: the real TLS group each deployment negotiates in front and outbound, the JDK minor actually deployed, and the signature algorithm the shared IdP uses.

## 2. Decision

Each step is independent:

1. **Inbound TLS (browser to the terminator)** — adopted. The browser's TLS ends at the terminator in front of web_quvi, which already listens in plain HTTP behind it; Tomcat never terminates it. The terminator is built on OpenSSL 3.5 or later, which prefers `X25519MLKEM768` by default, and pins no group list that leaves it out. The reference conf sets no `ssl_ecdh_curve`, and the compose `nginx` image (Debian trixie, OpenSSL 3.5) already qualifies. Each deployment confirms it with a probe.
2. **Outbound TLS from the JVM** — evaluated, not adopted. No change until a compatible provider is shown to work with the JDK 17 HTTP client and the database drivers. Bouncy Castle 1.87's TLS provider (it announces hybrid `X25519MLKEM768` first by default) is the candidate, as an opt-in per deployment behind the single egress TLS policy point.
3. **At-rest envelope** — adopted. The envelope becomes `QVS2:` and carries the sealing key's id (the first 4 bytes of its SHA-256). The new key seals; old keys in a separate setting only open; a value written again moves to the new key. `QVS1:` values stay readable. This is for rotation, not for post-quantum strength.
4. **API key signature** — decided in ADR hqnncf: new keys are ML-DSA-65 in a tagged V3 format with a mandatory expiry; Ed25519 keys stay accepted until each deployment turns them off.
5. **External IdP** — nothing to change in QUVI; the allow-list already selects the algorithm. The IdP's own choice is the IdP owner's.

## 3. Why

JDK 17 cannot be changed, so the only sound place to get hybrid key exchange for the traffic that leaves a person's browser is the terminator, which QUVI deployments already put in front. The JVM's own outbound TLS is the hard part and is left as an evaluated option, not promised. Steps 3 and 4 cost little and buy agility whatever the advisory says; neither is a reaction to a confirmed break.

## 4. Consequences

- **`deployment.md`** — DEP-D18: the terminator offers `X25519MLKEM768`, and the browser's TLS never ends in a JVM (step 1).
- **`secret_at_rest.md`** — SEC-I6 becomes a rolling rotation (`QUVI_AT_REST_PREVIOUS_KEYS`, the key id, re-sealing moves values); SEC-I4 no longer says values under two keys cannot coexist (step 3).
- **`egress_transport.md`** — unchanged: step 2 is not adopted.
- **`auth_and_roles.md`** — settled by ADR hqnncf (step 4); `docs/adr/0013` stays the model.
- **Rollback**: a release before `QVS2:` cannot open values written since; rolling back across it fails loudly on them.
- **ADR 0024**: its "keep the same key once encrypted" consequence no longer holds; a key can now rotate.

## Appendix

### Changelog
- **2026-12-03** — Drafted from #8867.
- **2026-12-06** — Decided (CTO): steps 1 and 3 adopted, step 2 kept as an evaluated option; spec and code in the same change.
