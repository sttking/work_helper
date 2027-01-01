# Self-Certifying Identity and Capability-Based Delegation for Autonomous AI Agents

**Source** IETF (individual Internet-Draft draft-duda-agent-id-framework-00) · 2026-06-26 · [original](https://datatracker.ietf.org/doc/html/draft-duda-agent-id-framework-00) · Andrzej Duda, Maciej Korczynski, Olivier Hureau, Simon Fernandez, Jun Zhang, Houda Labiod
**Difficulty** L4 · **Verdict** KEEP
**Source access** Revision -00 read through a page summarizer plus targeted verbatim-quote queries (Sections 12.2, 12.4-12.7, 12.10); the protocol message formats are summarized, not read line by line.

## Summary
- Self-certifying identifiers SID = Context || CI with CI = base32(ripemd160(sha256(P))), published as DNSSEC-signed TXT records under `_agents` or as IPNS-based IIDs in a Trustful Mutable Store.
- A Capability CAP = [sp, cp, ca, sa, authority, control] is negotiated by the two providers via DAP, jointly signed (Sig-CAP), encrypted to the Service Agent (Enc-CAP); IDAP authenticates agents.
- Capabilities SHOULD be key-bound with proof of possession; each delegation step MUST be verified, depth limits and loop detection only SHOULD; human approval is not addressed.

## Progression
- **rival** [Agent Identity Protocol (AIP): Decentralized Identity and Delegation for AI Agents](260610_Blog_Agent_Identity_Protocol_AIP_Decentralized_Identity_and_Delegation_for_AI_Agents.md) · 260610 — agent identity anchored in a Registry and DID methods (AIP) versus self-certifying identifiers published through DNSSEC or IPNS (draft-duda)
