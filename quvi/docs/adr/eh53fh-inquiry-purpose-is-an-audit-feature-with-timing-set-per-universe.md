# eh53fh. Inquiry purpose is an audit feature whose timing the Universe sets — Decision Record

> Date: 2026-12-09
> Decision: Inquiry purpose is a product feature for customers who must audit why data was read, not a one-customer accommodation. A Universe that turns it on also sets **when** the purpose is declared — once per login (the default), before each inquiry, or after the fact — and whether downloads and exports are inquiries too. A Universe that leaves it off is bound by none of it.
> Rejected: Keep login-once as the only shape — it answers one reading of the audit requirement, and customers who must tie a reason to each execution or to a month of executions cannot use it; one fixed policy for every Universe that turns it on (per inquiry only) — a declaration asked on every question becomes a reflex for the customers who only need a session-level one; recording only questions — a downloaded or exported result leaves quvi with no trace of why it was taken
> 영향 도메인: inquiry_purpose, audit_log, auth_and_roles

## 1. Context

Inquiry purpose came out of one customer's security requirements (#2734 items 3, 11 and 12). The requirement text left the record's unit open — each query, or once per login — so it was built as the smallest reading that answered it: one declaration per login, held for the login, checked at the question entries and the MCP data surface's `ExecuteSql` (IP-I1, IP-I2). It was treated as something built because one customer asked.

Looking again at what customers ask for, the need is not rare among enterprises. Audit of *why* data was read sits beside audit of *who* read it (the Audit Log), and customers differ in how they want it:

- some require a purpose to be picked for every execution, or the execution does not run;
- some collect the SQL executed over a month and have the person who ran it write the reason afterwards;
- some need the purpose recorded when a result is downloaded or exported, not only when it is queried.

## 2. Decision

1. **It is a first-class audit feature.** The spec states the business reason in those terms (`inquiry_purpose.md` §1), not as one customer's accommodation.
2. **The Universe sets the timing**, one of: *at login* (once per login, held for the login — today's behaviour and the default), *at each inquiry* (a purpose is chosen for every inquiry and covers that one only), *after the fact* (inquiries run without a purpose, and each is later declared by the person who made it).
3. **What counts as an inquiry** is set by the Universe: questions and the MCP data surface's `ExecuteSql` always, downloads and exports of a result optionally. Which further execution surfaces are inquiries stays open (IP-I1's open question).
4. **A Universe with inquiry purpose off is bound by nothing here** — no screen, no refusal, no record line. This is IP-I1 row 1 and does not change; every new option sits behind the switch that is off by default.
5. Every declaration, whichever timing produced it, is an appended line that nothing edits or deletes (IP-I3).

## 3. Why

The audit question is the same everywhere — what did this person look at, and for what — but the unit of "for what" is the customer's, so the product offers the unit instead of fixing one. Login-once was right for the reading it was built for: asking on every question turns a declaration into a reflex, and the earlier reasoning (IP-I2's Why) still holds for customers who need no more than a session-level declaration. It is therefore kept as the default and the only shape existing Universes see. What reversed the balance is that the per-execution and after-the-fact shapes are asked for by customers who would otherwise not adopt the feature at all, and an option costs the Universes that do not want it nothing.

Downloads and exports are included because the result leaving the screen is where an audit most wants a reason, and a record that stops at the query cannot show it.

## 4. Consequences

- **`inquiry_purpose.md`** — §1 states the audit reason; the timing and the inquiries it covers are rule cards (IP-I7 – IP-I9); IP-I2 is the login timing; IP-I3 reuses a same-day line only under that timing. Settings (IP-I6, IP-C1) and the record read (IP-C2) grow with them; what is not yet settled is in its Open questions.
- **`audit_log.md`**, **`auth_and_roles.md`** — to be checked when the cards are implemented: whether the new declarations and the download/export refusals are Audit Log lines through the common entrance, and who may declare after the fact for whom.
- **ADR 6wq3pk** — unchanged: the settings and the record stay on their screens and off QuviBot.

## 5. Intended asymmetries / exceptions

- The timing option applies only to a Universe that has turned inquiry purpose on. A Universe that is off is not asked and not recorded, even for downloads — by design, so a customer who does not need it sees no constraint.

## Appendix

### Changelog
- **2026-12-09** — Written. Direction set by the owner after reviewing which customers need purpose audit; timing and coverage details are in the spec's Open questions.
