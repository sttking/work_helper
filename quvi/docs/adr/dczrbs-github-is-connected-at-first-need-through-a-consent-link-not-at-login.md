# dczrbs. GitHub is connected at first need through a consent link, not at login — Decision Record

⚠️ **Superseded by ADR [r5dm9c](r5dm9c-quring-carries-no-company-tool-the-github-connection-and-relay-are-removed.md)** (2026-12-19) — whole body; nothing of it remains in quring (the GitHub relay is an independent service of quring-toolbox).

> Date: 2026-12-19
> Decision: quring's sign-in is the company IdP alone. A person connects GitHub the first time a conversation's `gh` or `git` needs it: the relay's refusal carries a single-use consent link (15 minutes) that sends the person's browser to GitHub and keeps the grant sealed. The connection keeps its own table and client instead of riding the MCP server grant code.
> Rejected: q-play's connect-at-login (every person must pass GitHub OAuth after sign-in or can do nothing — a company with an SSO would gate all of quring on a vendor it uses for one feature); a fixed pre-registered client inside the MCP grant flow (the flow assumes discovery, dynamic registration, public clients and resource indicators — GitHub's OAuth App has none and needs its secret on every token request, so the shared path would grow GitHub-shaped exceptions that every MCP server also runs through); a GitHub tool in the relay beside `gh` (no tool exists, and the relay already is the one surface that carries git's smart HTTP).
> 영향 도메인: `github_relay`

## 1. Context

q-play's web auth makes GitHub OAuth a step of login (q-play `web_auth.md` I17), so GitHub is connected for everyone. Direction on #11303 (2026-12-19): quring does not move that. Sign-in ends at the IdP, and GitHub is consented to when a conversation first needs it, as an MCP server's consent already works in quring (AGH-I29: a server the person has not consented to gives a consent link).

## 2. Decision

- The consent link is made by the relay when it refuses a person with no connection, signed with the deployment's key, backed by a row that the first opening deletes; opening it names the person from the row and redirects to GitHub with the same browser-binding cookie the settings screen's start uses.
- The settings row stays: it starts the same flow for a person who connects ahead of need.
- The grant is stored and renewed as ADR k9vpt8 says (8-hour access token, rotating refresh token, one refresh per person at a time).
- Whether the existing MCP grant code could carry it: read and answered no (`github_relay.md` GHR-A4) — discovery needs protected-resource and authorization-server metadata, registration needs CIMD or DCR, the token client is a public client sending `resource` and no secret, and error classes follow HTTP statuses where GitHub answers 200; a GitHub grant also needs the owner's login and a revoke. What is shared is the shape: link, waiting line, cookie binding, sealed storage, deletion with the account.

## 3. Consequences

- **`github_relay.md`** — GHR-I1 (start), GHR-I4 (the refusal carries the link), GHR-I10, GHR-A4.
- The link is in the conversation's record; its first opening decides whose browser connects (residual risk, as for the MCP consent link).
- A GitHub tool beside `gh` is not built; if one is needed it takes the same person's grant through `current`.
