# Authorization (2026-07-28 Specification)

**Source** Model Context Protocol · 2026-07-28 · [original](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) · spec editors
**Difficulty** L3 · **Verdict** CORE
**Source access** Revision 2026-07-28 (the latest dated one listed). Read the core authorization page, client-registration page, changelog and the oauth-client-credentials extension doc page; the discovery and security-considerations pages and the normative ext-auth extension text were not read.

## Summary
- Authorization is OPTIONAL; the MCP server is an OAuth 2.1 resource server that MUST validate the token audience (RFC 8707 `resource`) and MUST NOT accept or transit other tokens.
- The interactive flow is browser-based authorization code with PKCE; clients SHOULD use Client ID Metadata Documents, and Dynamic Client Registration is deprecated as of this revision.
- Unattended clients are outside the core flow: optional extension io.modelcontextprotocol/oauth-client-credentials adds client_credentials via client secret or RFC 7523 JWT assertion (recommended).

## Progression
- **see also** [Agent Authenticator: Passkey-Grade, Hardware-Bound Authentication for AI Agents](261114_Paper_Agent_Authenticator_Passkey_Grade_Hardware_Bound_Authentication_for_AI_Agents.md) · 261114 · [AI Identity: Standards, Gaps, and Research Directions for AI Agents](260425_Paper_AI_Identity_Standards_Gaps_And_Research_Directions_For_AI_Agents.md) · 260425
