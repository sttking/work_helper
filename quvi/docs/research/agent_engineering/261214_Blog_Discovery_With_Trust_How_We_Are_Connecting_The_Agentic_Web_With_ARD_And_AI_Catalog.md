# Discovery with trust: How we are connecting the agentic web with ARD and AI Catalog

**Source** Google Developers · 2026-12-14 · [original](https://developers.googleblog.com/connecting-the-agentic-web-with-ard-and-ai-catalog/) · Junjie Bu (Senior Staff Software Engineer), Alan Blount (Technical Product Manager) — Google Cloud AI
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: the post was read in full; its four-layer stack table and Figure 2 are images and were not transcribed, and the companion paper "A Global Switchboard for the Agentic Web" (SSRN) was not read.

## Summary
- AI Catalog publishes a domain's AI resources at /.well-known/ai-catalog.json; ARD adds search manifests, POST /search and federated referrals over MCP servers, A2A agents, skills and plugins.
- Discovery is not separable from trust: namespace ownership (DNS, SPIFFE, DIDs, ANS), JWS-signed trust manifests, metadata readable apart from execution authorization, and a gateway enforcing policy.
- Publishers without a writable domain, such as SMBs on split hosting or individuals with a DID, are resolved through a switchboard of pointer records in the existing AI Catalog schema.

## Progression
[「Announcing the Agentic Resource Discovery Specification」(260617)](260617_Blog_Announcing_The_Agentic_Resource_Discovery_Specification.md) made domain ownership the root of trust for a cross-protocol catalog. This follow-up widens the anchor beyond a writable domain (SPIFFE, DIDs, ANS, and switchboard pointer records for publishers without one), authorizes reading discovery metadata separately from execution, and puts a gateway in front of every cross-domain query.

- **prev** [Announcing the Agentic Resource Discovery Specification](260617_Blog_Announcing_The_Agentic_Resource_Discovery_Specification.md) · 260617 — domain ownership as the only trust anchor; widened to SPIFFE/DID/ANS and switchboard pointer records, with discovery authorized apart from execution
- **see also** [Agent Plugins Specification 1.0.0](260806_Blog_Agent_Plugins_Specification_1_0_0.md) · 260806
