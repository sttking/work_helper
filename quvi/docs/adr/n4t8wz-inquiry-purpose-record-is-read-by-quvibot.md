# n4t8wz. The inquiry purpose record is read by QuviBot; the settings stay on their screen — Decision Record

> Date: 2026-12-17
> Decision: QuviBot reads the inquiry purpose record (choices, the inquiries under them, the undeclared inquiries) with one
>   read tool, `ReadInquiryPurposes`. The settings stay on the Settings screen only.
> Rejected: keeping the record on its own screen — the Admin app's record screen is removed (#10965), and a record with no
>   door but a screen that is gone cannot be read at all; a screen-only tool for it — app-only tools are removed by the
>   same decision.
> Relation: partially supersedes ADR 6wq3pk (§2.2, the record).
> 영향 도메인: inquiry_purpose

## 1. Context

ADR 6wq3pk kept both the inquiry purpose settings and the record of choices off QuviBot, on their screens. The record was
read through app-only tools by the Admin app's record screen. #10965 removes app-only tools and removes that screen,
because a list screen is something an agent does with the same tools.

## 2. Decision

1. **The record is read through `ReadInquiryPurposes`**, a general read tool visible to the model, with views for the
   choices, the inquiries under chosen choices and the undeclared inquiries. It is for the readers of the record
   (Universe Admin, System Admin, Auditor), in the Universe the person stands in, and writes nothing.
2. **The settings are unchanged**: Settings screen only (ADR 6wq3pk §2.1).

## 3. Why

The reason ADR 6wq3pk gave for the record — no curation task needs it — was about the agent's own work; the record is an
audit read for people, and with the screen removed the agent is the way people ask for it. One read tool carries it, as a
screen gets at most one read tool (UX-I5).

## 4. Consequences

- **`inquiry_purpose.md`** — IP-A2 and IP-C1 state the read tool and keep the settings off QuviBot.
