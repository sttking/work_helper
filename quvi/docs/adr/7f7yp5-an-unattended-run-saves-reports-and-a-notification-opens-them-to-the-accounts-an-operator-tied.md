# 7f7yp5. OpenInCanvas saves a report where no one can, opens it to the Trigger's and the agent's accounts, and a Notification only links it — Decision Record

> Date: 2026-12-03
> Decision: `OpenInCanvas` takes `save`: where no one is present to save a draft, it saves the page as the caller's personal report, opens it additively to the accounts the Conversation Trigger lists and the accounts the agent names, and returns its id; `replacePrevious` overwrites only the report the same Trigger saved last. `SendNotification` may carry such a report's link; it opens the report to no one.
> Rejected: new `SaveReport`/`ListReports` tools — a second write tool and a list for a choice the Trigger itself can key (an earlier draft had them); gating `save` to Trigger runs — the report is the caller's own either way; an agent-named `replaces` id — it needs a list and lets a model aim at a person's report; per-recipient report accounts that the Notification shares to after the send — a recipient is an address and a second list of readers on each recipient scatters who can open one report (an earlier draft had it); sharing to the whole Universe at save time — it publishes before anyone decided who may read; leaving sharing wholly to a person — a new report each run would reach no one; reusing `EditContext`/`AddContext` — a report is not agent behaviour.
> 영향 도메인: report, notification, mcp_server_forward

## 1. Context

A run started by a Conversation Trigger can build a page but cannot hand it to anyone: `OpenInCanvas` leaves a draft that a person saves, and no person is there. The only reports an alert could point to were ones that already existed. A recipient is a mail address, while a report opens only for a signed-in account, so a bare link is not enough.

## 2. Decision

- `OpenInCanvas` gets `save`, `replacePrevious` and `shareWith`. With `save` it does not open the screen: it saves the HTML file of the workspace as a report of the signed-in caller and returns `reportId`. No new tool, group or default wiring; a deployment that has `OpenInCanvas` linked has it. The call is not limited to Trigger runs: the report is the caller's own either way.
- Right after saving, the report is added (never replaced) to the designated recipients: the accounts the Conversation Trigger lists (`reportShareUserIds`, set by an operator on the Trigger screen) and the accounts the agent passes in `shareWith`. Both must be accounts of the Universe; an agent-named account outside it rejects the call before anything is saved. A listed account that has left is skipped. A failed opening leaves the saved report and says so.
- Each agent-saved report carries a mark with the Conversation Trigger that saved it. `replacePrevious` replaces the latest report that Trigger saved and is still the caller's; with none it saves a new one. An agent never names a report id to replace, so a person's report and another Trigger's report are out of reach. Every replace leaves a Report Version.
- `SendNotification` takes `reportId` on quvi's own Orchestrator only. The link goes in every mail recipient's mail. The Notification opens the report to no one.

## 3. Why

A recipient is an address, and a report opens only for a signed-in account, so the readers have to be named by account. The Trigger is where an operator already says what a recurring run is for, so the standing readers go there once and every run — including the first — reaches them. The agent may add accounts too, for what the Trigger cannot know ahead (for example a name in the question), but only inside the Universe's accounts and only by adding, so a misled model cannot close or widen beyond the Universe. Replacing keeps the report and so its sharing. Limiting what an agent may replace to its own Trigger's last report, and what it may send to what an agent saved, keeps a person's personal report out of reach.

## 4. Consequences

- **`report.md`** — CR-I29 (an agent saves and replaces a report), CR-I30 (a Notification links an agent-saved report and opens it to no one).
- **`conversation_trigger.md`** — I22: the Trigger's report accounts.
- **`notification.md`** — the link rule: every mail recipient, opens to no one.
- **`mcp_server_forward.md`** — `reportId` on MSF-IN1.

## 5. Intended asymmetries / exceptions

- The link is not signed and has no expiry, unlike file links: who can open it is the sharing's decision. A recipient who is not among the accounts opened at save, and was not shared with by a person, is refused when they click.
- The agent choosing who may read a report is a deliberate narrow exception to the rule that a model never picks who gets what (`conversation_trigger.md` I12, MSF-IN1): the pick is bounded to the Universe's accounts, is additive, and the report is the caller's own.
- The result of a `save` call is read by the model (it needs the id), unlike an open, whose result leaves nothing to read.
- A Trigger's replace target is found by scanning agent-saved reports for its mark; the set is small because only agent-saved reports carry one.
- A viewer's re-run can show numbers different from the ones in the mail; accepted.

## Appendix

### Changelog
- **2026-12-03** — Written.
