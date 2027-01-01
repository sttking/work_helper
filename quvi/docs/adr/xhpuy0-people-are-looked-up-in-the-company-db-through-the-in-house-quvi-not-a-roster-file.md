# xhpuy0. People are looked up in the company DB through the in-house quvi, not a roster file — Decision Record

> Date: 2026-11-26
> Affects: `../spec/claude_agent_harness.md` · `orchestrator/CLAUDE.md` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/quvi/InternalQuviTurnService.ts`

## 0. Summary / TL;DR

The app no longer writes `daquv-members.md` into a conversation's workspace. A conversation asks the in-house quvi — the
company DB — who someone is, what their GitHub handle is and which team they are on. Without the person's consent to
the in-house quvi it tells them to consent, as it does for any other company data.

## 1. Context

- Since #506 every turn rewrote `daquv-members.md` (name, GitHub, email, team, title) from `chat_user`, the app's synced
  copy of the roster, joined with the GitHub logins it keeps. The company DB is the roster's source, so the file was a
  copy of a copy, and a sync that lagged or missed a
  change made it disagree with what the company DB shows.
- The in-house quvi already answers questions about the company DB as the speaker, under its access rules, and its turn
  hint names the roster among what it holds.
- quvi is the company's product. Sending people's own questions about the company to it is the use it is built for.

## 2. Decision

- No roster file is written. The workspace's rules send questions about people to the in-house quvi, and a handle that
  cannot be looked up is left as it is.
- The consent hint names people among company data, so a conversation without the in-house quvi attached asks the
  person to consent instead of guessing from a stale table.
- A `daquv-members.md` an earlier turn left in a workspace is not removed — the put only adds files — and the rules say
  it is stale and not to be read.

## 3. Alternatives

- **Keep the file and sync it more often.** A second copy still drifts, and it gives a conversation a reason never to
  ask quvi.
- **A gateway tool that answers the five roster columns to anyone, without consent.** It works without the in-house
  quvi, but it is another surface over the same table beside the product that already reads it.
- **Remove a leftover file from every workspace each turn.** One more command into the sandbox on every turn for files
  that age out with their conversations.

## 4. Consequences

- A conversation whose speaker has not consented to the in-house quvi cannot turn a GitHub handle into a name or a
  team until they do; it says so and asks them to.
- What a person sees about colleagues is what quvi's access rules let them see, not a table every conversation got.
- The shared memory and shared skills that point at `daquv-members.md` (the common memory seeded by migration `0034`,
  `issue-assign`) are data, edited in the app, not in this repository; they need the same change there.
- `gateway/scripts/staff_sheet_to_registry.py --roster` takes a roster file by path for a one-off load and is not
  affected.
