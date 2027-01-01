# knwbbb. A saved write is approved once, when it is made, and each call runs unasked — Decision Record

> Date: 2026-12-17
> Decision: A Data Endpoint that holds a write is no longer confirmed on each call. Its maker, a Universe Admin or System
>   Admin, approves the statement when it is made or edited ("this may run as a Data Endpoint"); after that, a call by
>   anyone MSF-IR2 lets call it runs at once, as the caller, and answers what it changed. Every other call-time check
>   stays: who may call, the owner still holding the role, PENDING refused, the values, SX-C6 rows 1–4, one transaction
>   and the result row cap. The report screen's confirmation before `quvi.write` goes with it.
> Rejected: keep confirming each call, lightly — an app's button (an action record, an allocation) asks the person on
>   every press, and a list of thirty decisions asks thirty times; the person who stands behind the statement already
>   approved it, and the caller's own authentication and permissions decide the rest; a batch confirmation or a list
>   parameter so one question covers many runs — it treats the symptom of the per-call question and adds a parameter type
>   no other channel needs; keep the confirmation on the report screen only — the report runs only its owner's own
>   endpoints from its owner's own document, the narrowest caller there is, so keeping a question there and none for an
>   app every employee calls would guard the wrong door.
> 영향 도메인: sql_execution (SX-C6, SX-C9) · mcp_server_forward (MSF-C8, MSF-IR9, MSF-IR10) · report (CR-I5, CR-C7,
>   CR-C41) · audit_log (AU-C9) · quvi_app (QAP-A1)

> ⚠️ This record partially supersedes ADR [kbamkg](kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md) (§2 point 2 and the report's confirmation) and ADR [vaaem8](vaaem8-a-data-endpoint-runs-as-whoever-calls-it-and-its-owner-may-share-it.md) (§2 point 4, "each call asks the person calling"): "each call asks again, lightly" now reads "each call runs unasked, as the caller".

## 1. Context

ADR kbamkg let a Data Endpoint hold a write: the statement is approved with its Query Breakdown when it is made, and each
call asked the person again, lightly — the endpoint, the values and the row cap — through the caller's own way to ask
(form elicitation, the chat card, the report screen's confirmation). "No person, no run."

Building an app that records actions into a business system (#10926) showed the cost. Every press of the app's button
asked the person again, and a day's list of recommendations asked once per row; the issue was about to add a batch
approval and a list parameter just to get around the question. The CTO's ruling (2026-12-17): the person who registered
the endpoint already said "this may run as a Data Endpoint"; after that, a caller authenticated through MCP (OAuth, as
themselves) needs no further permission.

## 2. Decision

1. **The approval is the maker's, once.** Making or editing a write endpoint still runs nothing, waits PENDING and is
   asked of its maker with the full write breakdown (SX-C9 row 4, unchanged). Only a Universe Admin or System Admin makes
   or approves one.
2. **A call runs unasked.** A call by anyone MSF-IR2 lets call it runs the statement with its values, as the caller, in
   one transaction, and answers `applied`, the message and the rows each statement changed. No form, no chat card, no
   report confirmation.
3. **Every other call-time check stays.** Unknown to the caller → refused as unknown (MSF-IR2); owner no longer holds
   the role → refused (SX-C9 row 6); PENDING → refused (row 7); a value its declaration refuses → refused (MSF-IR8,
   CR-I4); SX-C6 rows 1–4 judged again (writes on, names, one DB Source, fenced tables); the result row cap rolls back
   (SX-C10); the Audit Log line names the endpoint, the values and who approved it.
4. **SX-C6 row 5 no longer applies to a call.** "No person can be asked" was the condition for refusing an ask; a call
   asks no one, so a call from a turn no person opened, or from a client without form elicitation, runs like any other.
5. **The report screen asks nothing either.** `quvi.write` runs the embedded endpoint at once, as the report's owner; the
   embedded-id and owner checks of CR-C41 stay.

## 3. Why

What protects the data is who may call and under whose permissions it runs, and both stay: the caller is authenticated,
shaped by their own permissions, and limited to endpoints its owner shared; the statement is one an operator approved
with its full breakdown. A per-call question added no information the person did not have when they pressed the app's
button, and it made the Data Endpoint unusable as an app's write path at the volume the apps need. kbamkg's "the review
that matters is of the statement" carries through; only its "and each run is confirmed" goes.

The direction reverses kbamkg's rejection of "a Permit that lets a saved write run unasked", whose reason was that no
customer had asked for unattended writes. #10926 is that request, and the gate kbamkg kept (the maker's role, SX-C9 rows 2
and 6) is what makes an unasked run one the deployment allowed.

## 4. Consequences

- **`sql_execution.md`** — SX-C9 row 10 executes as the caller with no ask; row 9 judges SX-C6 rows 1–4. SX-C6's Also no
  longer says a saved write's calls are each confirmed.
- **`mcp_server_forward.md`** — MSF-IR10: a call answers `applied` with what it changed, never `confirmRequired`.
  MSF-C8 asks for a saved write only when it is made or edited. MSF-IR9: a write tool's description says each call runs
  at once.
- **`report.md`** — CR-C41 has no confirmation row; CR-I5 and CR-C7 keep `report-call-write` as an intent the parent judges.
- **`audit_log.md`** — AU-C9: a saved write's call is one line, refused or run, with no ask line.
- **`quvi_app.md`** — QAP-A1: the data surface asks about a write it has not already approved; a saved write runs unasked.
- **quvi-agent** — `WriteFile` `endpoints` no longer relies on a call answering `confirmRequired` to stay away from a write
  endpoint: it embeds only endpoints the list shows to be reads, and calls none when the list cannot be read.

## 5. Intended asymmetries / exceptions (optional)

- An `ExecuteSql` write is still asked every time (SX-C6). It is a statement nobody has reviewed; a saved write is one an
  operator reviewed when it was saved.

## Appendix

### Changelog
- **2026-12-17** — Written.
