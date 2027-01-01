# 52lqr9. An admin writes what each UI check account is for, and q-play keeps it — Decision Record

> Date: 2026-11-29
> Affects: [`../spec/quvi_link.md`](../spec/quvi_link.md) (I38, I40) · `server/src/db/schema/quvi_link_ui_account_purpose.ts` · `server/src/modules/quvi/QuviUiSessionService.ts` · `server/src/controllers/quvi-link-console.controller.ts` · `server/src/controllers/quvi-ui-session-mcp.controller.ts` · `web/src/quvilink/` · `sandbox/ui-browser/server.mjs`

## 0. Summary / TL;DR

Decided 2026-11-29. [ADR rjvhrm](rjvhrm-the-key-holder-lists-the-accounts-the-door-allows-and-the-session-server-is-quvi-session.md)
let an agent list the accounts a quvi's door allows, so it could choose one "by purpose". The list says only the user id, the
mode, the Universe and the role names, and those do not say what an account is for: three Universes called `BIRD`, `BIRD 2`
and `BIRD 3` look alike, and nothing says which account has a database connection that answers or which one is meant for
reading only. One more field closes that:

- **A description per allowed account, written by an admin and kept by q-play.** On the quvi connection screen, under the
  UI check key, an admin loads the accounts the quvi allows and writes a short text for each. `quvi_ui_accounts` returns it
  as `purpose`, `null` when nothing was written.
- **An account with no description is not chosen by its name.** The tool description tells the agent to ask the person.

## 1. Context

- **The choice matters.** Each account has its own Universe (DB Sources), roles and LLM setup, and a FULL session writes to a
  server people share. Choosing wrongly means a test that cannot reach what it needs, or a write into a Universe that belongs
  to someone else's work.
- **What is known about an account is not what it is for.** Whether its database answers, whether it exists to test the
  editing screens, whether it holds a proof-of-concept's data and should only be read — a person knows these; quvi does not
  keep them and the door cannot tell them.
- **The key is already q-play's.** The UI check key, the connection it belongs to and the screen that sets it are q-play's,
  and the admin who sets the key is the one who knows the accounts.

## 2. Decision

1. **Where it is kept.** A table in q-play's own database, one row per (shared link, quvi user id): the text, who wrote it and
   when. It goes with its link. quvi is not changed and carries no new column.
2. **Who writes it.** An admin, on the quvi connection screen, with the same rights as setting the key. The screen reads the
   allowed accounts from the quvi itself with the sealed key — the list the agents read — so what can be described is exactly
   what can be entered. A row for an account the door no longer lists is kept and never shown.
3. **What the agent reads.** `purpose` on each account of `quvi_ui_accounts`, a text of at most 500 characters or `null`. The
   tool descriptions say: read it before choosing; with `null`, do not choose by the name — ask the person.
4. **The limit.** 500 characters is arbitrary: room for a few sentences, short enough to ride in every list.

## 3. Alternatives

- **A column on quvi's user table, set on its Users screen.** It sits next to the mode, which is natural. It was rejected
  because the note is for the agent that picks an account, not something quvi acts on; the column and its screen ship in every
  customer's build for a question about one test server; and a change needs a quvi release. The mode and the allowance, which
  quvi enforces, stay quvi's.
- **Deriving the purpose from the Universe's name and roles.** The names do not carry it, and a derived sentence would read as
  authoritative when it is a guess.
- **Facts quvi measures instead of text** (does its database connect, is its LLM overridden). Better than a sentence where it
  can be had, and not decided here: it needs quvi to answer more in the listing.

## 4. Consequences

- **Two stores.** The accounts are quvi's and the descriptions q-play's, so an account changed on quvi can keep a description
  that no longer fits. A person writing it has to keep it true; an account the door drops disappears from the list at once.
- **The text reaches everyone's agent.** An admin must not write a password or a customer's details in it; the screen says so.
- **A description is a claim, not a check.** An account described as "read only" is read only because its mode says so, not
  because the text does.
