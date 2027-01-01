# xp2ggy. A grant's refresh waits its turn, within a process and across processes — Decision Record

> Date: 2026-12-25
> Decision: calls that meet the expiry of one server grant take turns: one sends the refresh token, the others wait and use what it
>   stored. The turn is a lock inside a process and a named lease in the shared DB between processes, in quring-agent and quvi-data alike.
> Rejected: let the losing call use the winner's token (what we did) — an authorization server that detects reuse has already revoked
>   that token too; a grace period for a reused refresh token at the authorization server — it opens a window for a stolen token, and
>   other parties' authorization servers would not have it; a database row lock held through the refresh — a stalled authorization
>   server would hold one DB connection per waiting call; a lock inside the process only — several instances share the grants.
> 영향 도메인: quring_identity · mcp_client

## 1. Context

A person's grant at an MCP server holds one refresh token. An authorization server that rotates refresh tokens takes each one once,
and OAuth 2.1 has it revoke the whole grant when a used one comes back, because the second sender may be a thief.

Two Conversation Triggers of one person read the same MCP server in the same moment. When the access token had expired, both read the
same grant and both sent its refresh token. The server answered the first with new tokens, took the second for a theft and revoked the
grant, the new tokens included. The losing call then returned the winner's stored token, already dead; the next call was refused,
its refresh too, and the person had to connect again. With a one-hour access token and triggers that read every minute, this came back
about every hour (2026-12-25).

## 2. Decision

1. **One refresh at a time per grant** (person and MCP server). A call that finds the token expired, or refused by the server, takes
   the turn, **reads the stored grant again**, and sends only when that still needs a refresh.
2. **The turn is a lock in the process, then a lease in the shared DB** (`LeaseService`). No new table, and no DB connection is held
   while waiting or while the authorization server answers. Where quring's instance coordination is off there is one process, and the
   lock alone does.
3. **A turn that does not come is a passing failure.** The wait covers one refresh request at its time limit; past it the call fails, sends
   nothing and leaves the grant.
4. **The lease outlives the request's time limit**, so it does not expire under a refresh still on its way.
5. **Authorization servers keep their reuse detection as it is.**

## 3. Why

Reuse detection cannot tell a thief from our own second call, so the only sound place to fix it is where the second call is made. It
then holds for every authorization server a person connects, not only the one we run. The lease already decides one holder in one
statement on every supported DB and is swept when its holder dies, which a new device would have to prove again.

## 4. Consequences

- **`quring_identity.md`** — PID-I5 row 2 and its Also: one refresh at a time per grant, and what a waiting call does.
- **`mcp_client.md`** — MC-C5: the same for quvi-data's per-user refresh.

## 5. Intended asymmetries / exceptions

- **An answer lost on the way still costs the grant.** When the authorization server took the refresh token but its answer never
  arrived (a timeout, a process killed in between), the next refresh sends a used token and the grant is revoked. No client can tell
  this from an unanswered request; the person connects again.
- During a rolling deployment, a process of the earlier version does not take turns.
