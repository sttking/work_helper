# q7fpzs. The QuviBot screen owns which session it shows — Decision Record

> Date: 2026-11-06
> Decision: Which QuviBot session a tab shows is the screen's state, as in chat. The session list, search, rename,
> delete and the stored conversation go over web_quvi's REST surface to quvi; the long-lived connection only learns
> which session the tab watches (with how much of it the screen already drew) and carries turns and their progress.
> Rejected: the connection owns the viewed session (open, new, list, rename, delete, search and history paging as wire
> messages; connect-time reattach by target header) — the screen's work sat in quvi's channel core, a sidebar click went
> through the slash command router, and chat and QuviBot split the same screen job two ways.
> 영향 도메인: quvibot, tui

## 1. Context

The QuviBot console started as a socket terminal client. When it moved to the browser (ADR 0062, 0104), the server
side kept the terminal's shape: one long-lived connection per tab held the viewed session, pushed the session list,
answered sidebar clicks (open, new, rename, delete, search) as wire messages and replayed the stored conversation in
pages over the same wire. Reattach resolved the target from connection headers at connect time. Opening a session from
the sidebar was routed through the slash command router to a command class, although no `/resume` command existed.

The chat screen had already settled the same job differently: the browser holds which conversation is open, the list
and stored messages are REST reads through web_quvi, and the socket carries turns. Two shapes for one screen job made
each side's code read as the exception to the other.

## 2. Decision

- The screen decides which session it shows: the address `?session=`, otherwise the most recent session in the
  person's list, otherwise a new conversation. The screen issues the id of a new conversation.
- The session list, search, rename, delete and reading a stored conversation are REST calls (browser → web_quvi →
  quvi). They take the person's catalog, never the connection's state.
- The connection receives `watch` (this tab shows session X, the screen drew N turns of it, and whether the person
  picked it) and `new_session` (a new conversation with the screen-issued id, its Branch and custom context). It
  answers with the turns stored after N and a running turn's progress so far, paged, then live frames.
- The connection keeps only a "the list changed" signal; it no longer pushes the list.
- A picked session goes to that session's Branch; a session entered without picking (address, most recent, reconnect)
  may take the operator pointer — the same split the connect-time reattach and the sidebar open had before.

## 3. Why

- The stored conversation and the list are consistency-critical reads of stored data; WS/SSE is the progress and
  control plane (WT-I3). The REST read has no frame limit, so whole-history paging over the wire is no longer needed;
  paging stays only for what the connection itself sends on watch.
- With the screen owning the viewed session, the server no longer resolves a reattach target from headers, and the
  sidebar does not depend on the slash command router.
- "Drawn N" closes the gap between the REST read and the watch: a turn saved in between is sent on watch, so it is
  neither lost nor drawn twice.

## 4. Consequences

- **`quvibot.md`** — BOT-A8, BOT-A10, BOT-A13, BOT-A14, BOT-A17, BOT-A19, BOT-A20, BOT-A21, BOT-A22 restated for the
  screen-owned session; the open question on BOT-A19's scope closes (the list's scope, BOT-A8's catalog).
- **`tui.md`** — the open note on how the console differs from other surfaces names the screen, not the connection,
  as the owner of the viewed session.
