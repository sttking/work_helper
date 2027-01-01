# Agent Identity Protocol (AIP): Decentralized Identity and Delegation for AI Agents

**Source** IETF (individual Internet-Draft draft-singla-agent-identity-protocol-03) · 2026-06-10 · [original](https://datatracker.ietf.org/doc/html/draft-singla-agent-identity-protocol-03) · P. Singla (Independent)
**Difficulty** L4 · **Verdict** CORE
Work in progress, not a standard: the draft itself says it is inappropriate to cite other than as "work in progress" (expires 12 December 2026; intended status Standards Track).

## Summary
- Credential Token (EdDSA JWT) carries aip_scope and aip_chain, up to 11 root-to-leaf Principal Tokens; a child's scopes must stay within its parent's (Rule D-1).
- Validation is a 12-step deterministic algorithm: Tier 1 checks a CRL (15-minute SLA); Tier 2 does a live Registry lookup per request plus DPoP, denying if unreachable; Tier 3 adds mTLS and OCSP.
- Revocation types full_revoke, scope_revoke, delegation_revoke, principal_revoke; with propagate_to_children the Registry revokes descendants within 15 s, replicas sync in 45 s, total under 60 s.

## Progression
- **rival** [Delegated Agent Authorization Protocol (DAAP)](260227_Blog_Delegated_Agent_Authorization_Protocol_DAAP.md) · 260227 — delegation as flat claims resolved by an authorization server (DAAP) versus a signed delegation chain carried in the presented token (AIP)
- **rival** [Self-Certifying Identity and Capability-Based Delegation for Autonomous AI Agents](260626_Blog_Self_Certifying_Identity_and_Capability_Based_Delegation_for_Autonomous_AI_Agents.md) · 260626 — agent identity anchored in a Registry and DID methods (AIP) versus self-certifying identifiers published through DNSSEC or IPNS (draft-duda)
- **peer** [A Trust and Authentication Framework for Cross-Domain Agent-to-Agent Communications](260315_Blog_A_Trust_And_Authentication_Framework_For_Cross_Domain_Agent_To_Agent_Communications.md) · 260315
- **see also** [Authorization Propagation in Agent2Agent Systems: An Experimental Security Evaluation of Multi-Hop Delegation](261104_Paper_Authorization_Propagation_In_Agent2Agent_Systems_An_Experimental_Security_Evaluation_Of_Multi_Hop_Delegation.md) · 261104 · [AI Identity: Standards, Gaps, and Research Directions for AI Agents](260425_Paper_AI_Identity_Standards_Gaps_And_Research_Directions_For_AI_Agents.md) · 260425 · [LDP: An Identity-Aware Protocol for Multi-Agent LLM Systems](../agent_engineering/260309_LDP_Identity_Aware_Protocol_Multi_Agent_LLM.md) · 260309 · [Revocation Is Not Complete at Receipt: An Executable Outcome Contract for Distributed Agent-Tool Gateways](261011_Paper_Revocation_Is_Not_Complete_At_Receipt_An_Executable_Outcome_Contract_For_Distributed_Agent_Tool_Gateways.md) · 261011
