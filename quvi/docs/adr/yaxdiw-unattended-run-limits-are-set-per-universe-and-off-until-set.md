# yaxdiw. Unattended-run limits are set per Universe on a screen and are off until an operator sets them — Decision Record

> Date: 2026-11-02
> Decision: A Universe's operator sets three limits for unattended Conversation Trigger fires on the Trigger screen: the shortest cron interval at save, the interval between API-call fires of one Trigger, and API-call fires per hour. Each is off at 0, and a Universe that never set them has none.
> Rejected: deployment properties (`application.yml`) holding the values, on by default — one number per deployment cannot fit Universes that differ in callers and in cost they accept, a change needs a restart, and turning them on silently breaks existing callers; a limit per Trigger set by whoever creates the Trigger — the person who is limited could raise it; a count limit on Notification sends instead — it bounds what is sent, but the LLM turn or the SELECT has already run before anything is sent; also left out of this decision: a time budget for the MCP Event check tick — it is a scheduling rule across Universes, not a per-Universe policy, and nothing yet measures what it should be.
> 영향 도메인: conversation_trigger

## 1. Context

A Conversation Trigger starts a turn that calls an LLM with no one present. The Conversation Trigger spec listed "no limit on fire count or frequency" as an open question, and the fire address of an API-call Trigger, the one door open to the outside, had only overlap protection, which stops concurrent runs and nothing else.

Measured on the test server on 2026-11-02: a Trigger-started turn took 263 s and 116 s (two samples, most of it the data queries the turn issues). Nothing measures how often real callers fire, or how often a real cron is tighter than five minutes.

The Notification settings already work this way for what is sent: duplicate window and the daily cap per recipient are set per Universe on a screen. They cannot bound the cost of an unattended run, because the turn has run before it decides whether to send anything, and a Trigger with no recipients (QuviBot) sends nothing at all.

## 2. Decision

- The three limits are values of the Universe, stored with its Triggers and edited on the Trigger screen by a Universe Admin or System Admin (`GET`/`POST /conversation-trigger/limits`).
- 0 is off, and a Universe that never saved them has all three off. Nothing is on by default. A limit that cannot be read is treated as off.
- **cron**: with the limit set, a turned-on recurring Trigger whose cron has two neighbouring firings closer than the limit (scanning a year ahead) is refused at save. Saving it turned off is allowed.
- **API-call Trigger**: with the limits set, a Trigger fires at most once per interval and the Universe's API-call Triggers start at most the set number of turns in the last hour. Over a limit is 429 with the seconds to wait. Only fires that start a turn count; refused and busy calls do not.

## 3. Why

The cost is the turn, not the message, so the limit has to sit where a turn starts. What counts as too often depends on who calls and what the Universe will pay, which differs by Universe, so the value belongs to the Universe and to the people who answer for its cost. A screen lets them change it without a restart, and "off until set" means no existing caller breaks when this ships. The reason for the five-minute figure that was first proposed (a turn took 2–4 minutes) is a good starting value for an operator to read on the screen, but it is two samples and so is not a default.

Refused calls are not counted, because a caller that keeps calling would push its own interval away for good. A limit per Universe is checked and recorded under the same lock as the fire, so it holds whichever instance receives the call.

## 4. Consequences

- **`conversation_trigger.md`** — invariants I15 and I16 rewritten as per-Universe and off by default, the 429 row, the limits API in the window contract, and the asymmetries that cron is measured at save only and that an unreadable limit means none.
- A Universe with no limit set behaves exactly as before this decision.

## 5. Intended asymmetries / exceptions

- A cron saved before a limit was set, or before it was raised, keeps running until it is saved again.
- Refused calls still write the Trigger's last-called time, which this decision does not limit.
- An operator who can create the Triggers can also change the limits; the limit protects the Universe's bill from a misbehaving caller, not from its own operators.

## Appendix

### Changelog
- **2026-11-02** — Written. Replaces the proposal of fixed deployment values (5 minutes cron, 1 minute and 60 per hour for API calls, 30 s tick budget for MCP Event) that was closed unmerged.
