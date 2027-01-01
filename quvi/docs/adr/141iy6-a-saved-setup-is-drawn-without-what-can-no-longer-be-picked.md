# 141iy6. A saved setup is drawn without what can no longer be picked — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — a setup that names a removed *link*: a `quvi:<id>` is no longer a pick at all, and the panel leaves it out like any entry that cannot be picked. The rule for what can no longer be picked stands for every other entry.

> ⚠️ **Partially superseded** (2026-12-06) — (4) a picked link with no account id: a quvi link has no account id. The rest stands.

> Date: 2026-10-02
> Affects: `../spec/console_chat.md` (I45) · `../spec/quvi_link.md` (§5 removal, delete) · `server/src/modules/webchat/ChatSetupService` · `server/src/modules/webchat/ChatContextService` · issue #1015

## 0. Summary / TL;DR

A person whose saved default named a quvi link that had since been removed could not send the first message of any new
conversation — "고를 수 없는 MCP 예요: quvi:4" — and could not get out of it from the screen (2026-10-02, #1015). Now a
saved setup, the default and a conversation's own, **is given to the panel without what the person can no longer pick**:
a quvi link removed or not theirs, a memory gone, a skill no longer here. The check on applying and saving is unchanged;
its refusal now says that a reload draws the setup without the entry.

## 1. Context

- A setup names its picks as text (`quvi:<n>`, a memory's ref, a skill's name). Removing a link, a doc or a skill does
  not touch the setups that name it; a turn skips what it cannot find.
- Applying and saving a setup check every entry and refuse the whole setup for one that is gone.
- The panel draws only the choices the server offers, so an entry that is gone was neither shown nor removable, and
  re-saving the default ran into the same refusal. Repositories already had the way out: a picked one stays listed so it
  can be taken out.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Where a gone entry is dealt with | **When a saved setup is read for the panel** — the new conversation's default and the setup sheet's conversation setup | decided 2026-10-02 | Both read paths already passed through one place that names the old `quvi` as its link |
| (2) How | **Silently left out** — no row, no notice | decided 2026-10-02 | Asked with "left out, with a line naming what was left out" as the alternative |
| (3) What | quvi links, memories and skills | decided 2026-10-02 | Asked with "quvi links only" (the issue's scope) as the alternative; memories and skills had the same trap. Repositories already stay listed |
| (4) A picked link with no account id | **Kept** | arbitrary | Its row is drawn and the id is entered there, so it is not a trap |
| (5) The stored setup | **Not rewritten** on read; it changes when the person applies or saves | arbitrary | A read stays a read; a turn already skips what is gone |
| (6) The refusal | Unchanged, plus "새로 고침하면 그것을 뺀 설정으로 열려요" | arbitrary | It is still reached by a panel opened before the removal |

## 3. Alternatives

- **Draw a gone entry as a row that can be unticked** (as repositories) — tells the person why it went; more change on the
  screen. Not chosen.
- **Scrub every setup when a link, doc or skill is removed** — setups are JSON with no key to follow, and a skill leaves
  with a deploy, not with a removal anyone performs.
- **Let applying and saving drop a gone entry instead of refusing** — would also silently drop a typo or a link someone
  else owns in a hand-made request.

## 4. Consequences

- A person is not told that a link, memory or skill left their default; the status line and the panel simply no longer
  show it.
- The stored default keeps the gone entry until the person saves again; nothing reads it unfiltered for the panel.
