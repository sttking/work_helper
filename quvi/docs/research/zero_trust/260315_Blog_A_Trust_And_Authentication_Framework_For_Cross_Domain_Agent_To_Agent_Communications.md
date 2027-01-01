# A Trust and Authentication Framework for Cross-Domain Agent-to-Agent Communications

**Source** IETF (individual Internet-Draft draft-kiliram-agent-trust-auth-framework-00) · 2026-03-15 · [original](https://www.ietf.org/archive/id/draft-kiliram-agent-trust-auth-framework-00.html) · D. King (Lancaster University), R. Ramdhany (BBC), C. Liu (Huawei Technologies)
**Difficulty** L2 · **Verdict** KEEP
⚠️ Internet-Draft, work in progress: per its own boilerplate valid for at most six months and may be updated, replaced or obsoleted at any time; intended status Informational, stated expiry 2026-09-16. **Source access** Read through a page-to-markdown fetch (not the raw HTML); the inspection and discovery sentences were re-fetched and quoted verbatim, the remaining sections rest on that fetch's rendering.

## Summary
- Proposes a protocol-agnostic cross-domain trust baseline: agent identity distinct from the on-behalf-of principal, short-lived proof-of-possession credentials, mutual authentication at gateways.
- Call-chain context (original principal, each intermediary, delegation-depth limits) MUST be preserved and verifiable; cross-domain access uses RFC 8693 token exchange for least-privilege tokens.
- Revocation MUST allow query-based status checks; relying parties SHOULD fail safe if status is unavailable (reject in high assurance); a re-signing intermediary MUST keep original-signature evidence.

## Progression
- **peer** [Agent Identity Protocol (AIP): Decentralized Identity and Delegation for AI Agents](260610_Blog_Agent_Identity_Protocol_AIP_Decentralized_Identity_and_Delegation_for_AI_Agents.md) · 260610
- **see also** [Revocation Is Not Complete at Receipt: An Executable Outcome Contract for Distributed Agent-Tool Gateways](261011_Paper_Revocation_Is_Not_Complete_At_Receipt_An_Executable_Outcome_Contract_For_Distributed_Agent_Tool_Gateways.md) · 261011
