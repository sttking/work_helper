# m4s7tq. QuviBot turns belong to the session, not the connection — several sessions run side by side — Decision Record

> Date: 2026-10-25
> Decision: A QuviBot turn is owned by its session; the connection only chooses which session it is looking at. Opening
> another session, starting a New session, reloading or losing the connection does not stop a turn — only the person's
> stop does, and only for the session on screen. Opening a running session draws what the turn has done so far and
> then streams the rest. There is no cap on sessions running at once. The chat screen keeps each running
> conversation's progress while the page is open and redraws it when the person comes back.
> Rejected: one connection per running session in the browser — keeps the turn tied to a connection, so a reload still
> stops every turn, and HTTP/1.1 deployments run out of streams per site; replaying every frame of a running turn —
> tool results ride frames up to the 1 MB frame cap, and a burst of them overflows the SSE hop's backlog limit;
> writing the in-progress turn to the text store at every node — rewrites the whole transcript per node, while the
> reopen case is served from memory in the instance that runs the turn; a per-person cap on running sessions — not
> wanted; the shared agent execution pool queues instead of refusing.
> 영향 도메인: quvibot · web_transport · chat_workspace

## 1. Context

- A QuviBot turn belonged to the connection (the browser tab). The connection held one active session and one running
  turn; while it ran, the sidebar was locked and the server refused opening another session or starting a New session,
  because the running turn saved into "the connection's current session". Closing the connection — a reload, leaving
  the page, a dropped network, the server reclaiming an idle stream — cancelled the turn (`quvibot.md` BOT-I3, ADR 0060:
  "nobody is left to receive the result").
- Operators hand QuviBot long jobs (run tests, read traces, edit the Semantic Layer) and want to start the next one
  while the first runs, the way they work with coding agents. The only way to do that was a second browser tab, and
  even then moving away from the page stopped the work. The spec itself parked "several sessions at once in one
  screen" as a separate decision that the connection-owned model could not hold.
- The chat screen already let answers outlive the connection (ADR qk12d8), but its browser dropped the progress of
  conversations not on screen (qk12d8 D3). Coming back to a conversation that was still answering showed only the
  frames that arrived after the return.

## 2. Decision

- **D1. A turn is owned by its session.** The server keeps the running turn of each session id in an in-instance
  registry. The connection that starts it hands over a copy of its conversation and of its branch context; the turn
  runs on its own thread with that copy, so the connection can open another session or switch branch without moving
  the turn's writes. When the turn ends, a connection still looking at that session takes over the turn's final
  conversation and branch before its next message. Messages sent to a running session keep joining it at the next
  tool boundary (`quvibot.md` BOT-I9a), from any connection looking at it.
- **D2. Only the person's stop stops a turn, and only on the session on screen.** Disconnects and stream reclaims close
  the connection and nothing else. For QuviBot this reverses ADR 0060's reading of a disconnect: the result is saved
  to the session and read when the session is opened again, so somebody does receive it. ADR 0060's other half stands
  — a stop still cuts the in-flight LLM call at once.
- **D3. Opening a running session draws it once, then streams.** The screen gets the saved transcript followed by the
  turn so far — the person's message, the finished tool cards, messages that joined it — and the tools still running
  are reopened as open cards. Frames sent after that snapshot are held for the connection until the last page of the
  replay has gone out, then delivered in order. Recording a step and sending its frame happen under the turn's one
  frame lock, and so do saving a finished turn's transcript and dropping its in-progress record — so a screen that
  attaches across either boundary never draws a step twice or misses one. Frames that the transcript does not keep
  (node summary lines, spinner text) are not replayed.
- **D4. The session list shows what is running.** Each row carries whether its session has a running turn. A session
  whose first turn is still running is listed even though nothing is saved yet, so the person can leave it and come
  back. A running session cannot be deleted — the turn would put it back in the list when it saves.
- **D5. No cap on running sessions.** Each turn's agent work queues on the agent execution pool all operators share;
  more turns make each slower, never refused.
- **D6. Session index writes are serialized per person within an instance.** The index is one JSON blob per person
  rewritten on every save; two sessions of the same person ending together used to be rare and now are not.
- **D7. The chat screen keeps off-screen progress while the page is open.** Each running conversation keeps its own
  progress record in the page; frames for a conversation not on screen update that record instead of being dropped,
  and coming back redraws it with the same renderer. A reload still loses progress — the server does not replay it
  (qk12d8 stands there).

## 3. Why

- Tying the turn to the session is what makes a session the unit of work. A browser-side workaround — one connection
  per running session — would have kept the turn's life tied to a tab, so a reload or a page change still stopped the
  work, and on HTTP/1.1 deployments each running session would hold one of the six streams a browser allows per site.
- Replay comes from the step record the transcript is built from, not from raw frames. Tool result frames are capped at
  the frame limit, not at the transcript's per-card limit; a burst of them would exceed the SSE hop's backlog and close
  the stream that was meant to show them. The step record is already capped and is what the screen draws on reopen.
- The registry lives in memory. A turn is already instance-bound (its thread, its LLM calls), so a durable registry
  would only show a running state that nothing could stream or stop. The cost is stated in the spec: another instance
  sees only the saved conversation, and a server restart ends running turns without saving them.
- A turn nobody watches keeps spending tokens until it ends or is stopped. That is the point of handing work off; the
  person stops it from the session, which the list shows as running.

## 4. Consequences

- **`quvibot.md`** — BOT-I3: the reasons to cancel are the person's stop alone. New BOT-I9c: turns belong to the
  session — concurrent sessions, stop scoped to the screen, reopen draws once then streams, running rows, no delete of
  a running session, no cap, instance-bound. §5: opening and New session are allowed while a turn runs; the connection
  owns only which session it looks at.
- **`web_transport.md`** — closing the inner hop on disconnect no longer cancels anything for QuviBot either.
- **`chat_workspace.md`** — progress of a conversation not on screen is kept while the page is open.

## Appendix

### Changelog
- **2026-10-25** — Written.
