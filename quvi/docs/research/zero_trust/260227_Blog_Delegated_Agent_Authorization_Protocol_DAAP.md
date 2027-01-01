# Delegated Agent Authorization Protocol (DAAP)

**Source** IETF (individual Internet-Draft draft-mishra-oauth-agent-grants-00) · 2026-02-27 · [original](https://www.ietf.org/archive/id/draft-mishra-oauth-agent-grants-00.html) · S. Kumar (Grantex)
**Difficulty** L3 · **Verdict** KEEP
Work in progress, not a standard: the draft itself says it is inappropriate to cite other than as "work in progress" (expires 31 August 2026; intended status Informational).

## Summary
- Grant Token (RS256 JWT) carries agt, dev, grnt, scp, jti after a human-consent flow; high-stakes scopes SHOULD be verified online per use, and cached revocation state MUST NOT exceed 300 seconds.
- Delegation adds parentAgt, parentGrnt, delegationDepth: scopes must be a strict subset of the parent's, expiry at most min(parent exp, now + requested), default depth limit 3, hard cap 10.
- Revoking a Grant atomically revokes all descendants; audit entries are hash-chained (hash = SHA-256(canonical_json(entry_without_hash) || prevHash)) and append-only at the API level.

## Progression
- **next** [AuTHENA: Verifiable Identity, Delegation, and Mandates for Autonomous AI Agents](261212_Paper_AuTHENA_Verifiable_Identity_Delegation_And_Mandates_For_Autonomous_AI_Agents.md) · 261212 — an OAuth grant whose delegation the authorization server resolves; AuTHENA has the user sign the ceiling and task scopes themselves
- **rival** [Agent Identity Protocol (AIP): Decentralized Identity and Delegation for AI Agents](260610_Blog_Agent_Identity_Protocol_AIP_Decentralized_Identity_and_Delegation_for_AI_Agents.md) · 260610 — delegation as flat claims resolved by an authorization server (DAAP) versus a signed delegation chain carried in the presented token (AIP)
- **see also** [Authorization for Self-Modifying AI Agent Populations: Conserving Authority across Replacement, Forking, and Rollback](260929_Paper_Authorization_For_Self_Modifying_AI_Agent_Populations_Conserving_Authority_Across_Replacement_Forking_And_Rollback.md) · 260929
