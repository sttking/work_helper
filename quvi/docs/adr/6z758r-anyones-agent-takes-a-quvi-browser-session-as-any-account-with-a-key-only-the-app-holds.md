# 6z758r. Anyone's agent takes a quvi browser session as any account, with a key only the app holds — Decision Record

> ⚠️ **Partially superseded by ADR [rjvhrm](./rjvhrm-the-key-holder-lists-the-accounts-the-door-allows-and-the-session-server-is-quvi-session.md)** (2026-11-28) — the MCP server this record calls `quvi-ui` is now `quvi-session` (the tools keep their names), and an agent chooses the account from `quvi_ui_accounts`, which lists only the accounts the door allows — so §2 (4)'s "any account" and §3's "no account excluded" hold for q-play, which keeps no list of its own, while the door's own allow-list is quvi's.

> ⚠️ **Partially superseded by ADR [yovfbw](yovfbw-the-quvi-ui-tools-go-to-conversations-that-picked-the-quvi-repository.md)** (2026-12-07) — §2 (4): the tool attaches to a conversation whose setup picked the quvi repository (or has none), not to every turn of every person.

> Date: 2026-11-27
> Affects: [`../spec/quvi_link.md`](../spec/quvi_link.md) (I34–I37) · `server/src/modules/quvi/` · `server/src/controllers/quvi-ui-session-mcp.controller.ts` · `server/src/controllers/quvi-link-console.controller.ts` · `server/src/db/schema/quvi_link.ts` · `web/src/quvilink/` · quvi #8289

## 0. Summary / TL;DR

Decided 2026-11-27. A quvi link may hold a **UI 점검 열쇠** (UI check key) — the value of `QUVI_UI_PROBE_TOKEN` on that
quvi's server. An admin sets, replaces or clears it on 공용 컨텍스트 관리; it is kept sealed with the same
`QPLAY_QUVI_TOKEN_KEY` cipher as the quvi grants and is never shown again. While a link a person may see has one, every
conversation turn of that person carries one app-answered MCP tool, `quvi_ui_session(link, user)`: the app server calls
the link's `/ui-probe-entry?user=<user>` with the key in `X-UI-Probe-Token`, does not follow the redirect, and hands the
agent only the session cookies the door set, the base address and where the door landed. **Anyone** may call it, from any
of their conversations (triggered ones included), and **no quvi account is excluded**.

## 1. Context

- **quvi is tried on its shared staging server** (`test.daquv.com`, ADR [ep1qb9](ep1qb9-the-preview-serves-plain-stacks-only-quvi-is-tried-on-its-staging-server.md)).
  An agent testing a quvi change there through the UI has to be signed in, and the account matters: each quvi account has
  its own Universe (DB Sources), roles and LLM setup, so a test of one screen needs the account whose setup that screen
  reads.
- **quvi opened a door for it** (quvi #8289, live on `test.daquv.com`): `GET /ui-probe-entry?user=<quvi user id>` with
  `X-UI-Probe-Token: <key>` signs the browser in as that account with its own roles — any account, admins included — and
  redirects to its landing page, setting web_quvi's session cookie. A wrong or missing key, or an unknown account, is a
  302 to `/login`; quvi does not say which. Measured 2026-11-27: `/ui-probe-entry` answers 302 `/login` without a key.
  The key is set on that server only.
- **Both the app server and the sandbox reach web_quvi directly.** The q-play sandbox's address and the fleet NAT are
  trusted sources of `test.daquv.com`'s login door (control-plane `test_web_trusted_sources`), so a cookie the app server
  obtained works from the sandbox's own browser (Playwright and Chromium are baked in).

## 2. Decision

1. **Custody.** The key is an optional value on a quvi link, set only by whoever may edit quvi links today — an admin, on
   a shared link. It is sealed at rest with the `QPLAY_QUVI_TOKEN_KEY` cipher (the quvi grants' and the server-held SSH
   accounts' key, `quvi_link.md` I28) and is write-only: the screen shows set / not set and offers replace and clear; no
   API returns it, sealed or not; the audit log keeps a marker for it. Without the sealing key it cannot be set.
2. **The key never leaves the app server.** It is opened for the one request to the door. It is not in a turn's MCP
   config, the sandbox, a prompt, a hint line, a tool result, an error text or a log.
3. **Only a cookie enters the sandbox.** The tool's answer is the session cookies set on the door's response (name, value,
   domain, path, secure, httpOnly), the base address and the landing path. A redirect to `/login` is answered as "the key
   or the account was refused", with no cookie. Redirects are not followed.
4. **Anyone, any account.** The tool attaches to every turn of every person while at least one quvi link they may see has
   a key — setup or not, triggered conversations included — and takes any quvi user id. q-play keeps no list of allowed
   people or accounts.
5. **Every call is logged** as one line — person, conversation, link name, quvi user id, outcome — never the key or a
   cookie value.
6. **The door call's limit is 10 seconds** — arbitrary, the same value as the app's other remote lookups (`quvi_link.md`
   I16). A timeout or a network error is said plainly.

## 3. Alternatives

- **A password per account written into the nightly request text.** Every account to be tested would need its password
  kept somewhere a model reads, in plain text, and rotated by hand. Dropped.
- **Per-account OAuth consent grants.** A consent is a person's yes for themselves (`quvi_link.md` I27); a grant per quvi
  account would need someone to sign in as each account and consent, and an OAuth token is not a browser session for the
  screens. Dropped.
- **Putting the key in the sandbox.** Simplest, but the key opens every account on the server: anything in a sandbox (a
  model, a dependency, a copied log) would hold it for good, and it would outlive the conversation. The cookie is one
  account's session and expires with it. Dropped.
- **Limiting who may call it, or excluding admin accounts.** Not done, by decision: the tests that need it are anyone's,
  and the screens most often under test are the admin ones.

## 4. Consequences

- A session cookie in a conversation acts with that account's full roles on a server people share. A write made through
  it is real and visible to others; the tool's description says so, and nothing in q-play prevents it.
- The cookie is in the agent session's transcript in the sandbox like any tool result — it is one account's session on a
  staging server, and it ends when web_quvi ends the session.
- Rotating the key on the quvi server breaks the tool until an admin enters the new one; the agent hears "refused".
- Changing the sealing key makes a stored key unopenable; the tool says an admin has to enter it again.
