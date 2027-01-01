# k9vpt8. A person's GitHub connection is their own OAuth App token, kept sealed on the server — Decision Record

⚠️ **Superseded by ADR [r5dm9c](r5dm9c-quring-carries-no-company-tool-the-github-connection-and-relay-are-removed.md)** (2026-12-19) — whole body; nothing of it remains in quring (the GitHub relay is an independent service of quring-toolbox).

> Date: 2026-12-19
> Decision: quring moves q-play's "Connect GitHub" as it is: each person authorizes the OAuth App for themself, the access token (8 hours) and refresh token (rotating) are kept sealed per person, refreshed once per person under a lock and across instances by a revision check, and revoked at GitHub when the connection ends. The return from GitHub is tied to the starting browser by a cookie.
> Rejected: an App installation token or a deployment token as a fallback — a conversation would act on GitHub as someone who did not ask for it (q-play's rule: no fallback); the token inside the sandbox — one escaped container would reach every person's GitHub; OAuth App token expiration switched off — a leaked token would stay valid until revoked; reporting the login to a member registry — quring has none.
> 영향 도메인: `github_relay`

## 1. Context

Issue #11303 asks quring to carry q-play's GitHub relay so that `gh` and `git` in a conversation's sandbox act as the person. q-play settled the design in ADR 0041 (the sandbox holds no credential, a relay outside attaches the person's token), wq7h3n (the login is what OAuth proved), tlh81c (the token expires after 8 hours and is refreshed) and 72iwq4 (the scope includes `admin:org`). This record moves the first half — the connection and its token — and leaves the relay to the next part of the work.

## 2. Decision

| Decision | Value |
|---|---|
| (1) Whose token | The person's own, from the OAuth App (not a GitHub App installation), scope `repo read:org workflow admin:org`, as in q-play. |
| (2) Where kept | One row per person (`user_id`), both tokens sealed with the deployment's at-rest key (the same envelope as every other stored secret in quring), so a database copy holds no usable token. The OAuth App's id and secret are deployment settings. |
| (3) Refresh | Within 5 minutes of expiry and on a 401 for the token held. A refresh is made once per person at a time (in-process lock) and across instances by writing only when the row's revision is still the one read; a loser uses the winner's row. Only GitHub refusing the refresh token, a missing refresh token or a refresh token past its expiry ends the connection. |
| (4) Return from GitHub | The start is a row spent by the first try; the return must carry a cookie derived from the state that only the starting browser holds. The browser-facing paths sit under one prefix so quring-web forwards only that cookie there. |
| (5) No fallback | With no connection the answer is "connect first"; nothing else is used instead. |
| (6) Ending | Disconnecting, replacing a connection and deleting an account revoke the token at GitHub after deleting the row. |

## 3. Why

- OAuth is GitHub's own proof that the account is the person's, so no copy of a member list can add to it; quring has no such registry, so q-play's report of the login to one is not moved (GHR-A1).
- A refresh token is spent on use. With several instances the one that loses the race holds a spent token, so the row is written only against the revision that was read and the loser takes the winner's row (GHR-I3) — q-play's two blue-green slots needed the same.
- The cookie binding is the same shape quring already uses for an MCP server's consent: the return address of an authorization can be handed to someone else.

## 4. Consequences

- **`github_relay.md`** — GHR-I1 to GHR-I6 and GHR-A1.
- Deployments set `QUVI_AGENT_GITHUB_CLIENT_ID` and `QUVI_AGENT_GITHUB_CLIENT_SECRET`, and register `<public address>/api/github/connect/callback` as the OAuth App's callback. Without them the settings row says the connection is not set up.
- A person who connected under a narrower scope keeps it until they connect again.
- Only github.com is reached; GitHub Enterprise Server is not.
