# glxj1x. A chat turn has no length limit, only a silence limit — Decision Record

> Date: 2026-11-19
> Decision: web_quvi stops waiting on a chat turn only when quvi has sent nothing on its connection for 15 minutes
> (`app.websocket.silence-timeout-ms`). The 30-minute cap on a turn's total length is gone.
> Rejected: raising the total cap per deployment — every cap still cuts the next longer turn mid-work; a total cap beside
> the silence limit — a turn's length is not known when it starts, so any total is a guess that cuts real work.
> 영향 도메인: `web_transport`

## 1. Context

- web_quvi put one deadline on every chat question: the answer had to arrive within `app.websocket.request-timeout-ms`
  (30 minutes) of the question. Progress frames passing through did not move it.
- When the deadline hit, web_quvi closed its connection to quvi with a normal close, and quvi read that as the person
  cancelling: the running workflow stopped, and the turn ended as "stopped by the user".
- On 2026-11-19 one deployment's orchestrator turns (many data queries, web searches and a report) ended at exactly
  1,800 s after the question, three times in a row, each while progress frames were still flowing. The person had
  pressed nothing.
- q-play reached the same point on its own conversation turns and settled it the same way (its ADR v7k2qd: three turns
  cut at 30 minutes mid-work; no length limit, a 15-minute silence limit).

## 2. Decision

- **No length limit.** A turn that keeps sending frames is waited on as long as it runs. The person's stop
  (WT-I9) is what ends a working turn early.
- **A silence limit of 15 minutes.** Every frame quvi sends on the turn's connection, progress or terminal, restarts it.
  When it runs out, the wait ends with a notice that says the answer made no progress for that long — not that the
  person stopped it.
- **The old key still reads.** A deployment that set `app.websocket.request-timeout-ms` keeps that value, now as the
  silence limit.

## 3. Why

A cap on length assumes turns are short. Agentic turns are not: one question can call dozens of tools, and how long it
will take is not known when it starts. A cap on silence catches what the deadline was for — a turn that has stopped
answering holds a thread and a connection with nothing to show — without cutting one that is working.

15 minutes follows q-play's measured choice. In the turns above, the longest single quiet stretch was one LLM call of
about 106 s and one AskData call of about 4 minutes, well inside it.

## 4. Consequences

- **`web_transport.md`** — WT-I11 settles the silence limit; WT-I9 and WT-I10 no longer name a total cap.

## 5. Intended asymmetries / exceptions

- A turn that keeps sending frames forever (a loop that keeps reporting progress) is not cut by web_quvi. The person's
  stop ends it, as it ends any turn.

## Appendix

### Changelog
- **2026-11-19** — Written.
