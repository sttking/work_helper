# r4vw8s. Analysis answers are reviewed through QuviBot and a card, not by a new node — Decision Record

> Date: 2026-11-24
> Decision: a finished turn's analysis answer is reviewed in a QuviBot conversation. QuviBot reads the turn, says where it
>   caught, and the analyst reacts in their own words; `SubmitAnalysisReview` raises a confirmation card, and the
>   analyst's press records the review on the turn. How to conduct it is a Product skill. No Pipeline node is added.
> Rejected: an unattended node that critiques every turn — it would have to read result rows, which no unattended agent
>   does (SG-I18), and it would run before anyone knows the criteria; a Decision Node with a rubric of yes/no items —
>   the items are what nobody can state yet, so a list made now records only what it names; Prospector doing it — it
>   leaves Suggestions for Semantic Layer and context edits, and runs no SQL (SG-I21).
> 영향 도메인: quvibot · ui_glossary

## 1. Context

Whether an analysis answer can be relied on depends on things a reviewer checks without being able to list them — whether
the population changed between the compared periods, whether a definition changed under the comparison, whether the next
query followed from the first result. Analysts do this by tacit knowledge. The first design asked analysts to judge fixed
rubric items the agent had already judged; reviewers found that unnatural, because the items were invented before anyone
had seen how analysts judge. The Decision Node shape (a fixed set of choices, DN-I13) fits a judgment whose choices are known.

## 2. Decision

QuviBot, which already reads a turn and its conversation (BOT-C23, BOT-C24), says where it caught in free words; the
analyst reacts in theirs. A review keeps those words, the places they point at, what the analyst would have done instead
and criterion candidates; it is recorded by the analyst's press on a confirmation card (BOT-C41, BOT-C30). When recorded
reviews have settled into stable criteria, a criterion becomes a question of a Decision Node (DN-I13) — that later step is
not part of this decision.

## 3. Why

A node on every turn needs the result rows and a fixed output; the review needs neither yet. QuviBot acts under the
analyst's identity, so reading rows and running a check query are the analyst's own reads under their own access, which an
unattended read cannot be (SG-I18). The card path already exists for writes a person must own (BOT-C30), so no new screen
or endpoint is added.

## 4. Consequences

- **`quvibot.md`** — BOT-C41 records the rule; a Product skill carries how QuviBot conducts a review.
- **`decision.md`** — unchanged: criteria that settle later become questions of a Decision Node through DN-I13.
- **`ui_glossary.md`** — Analysis Review is a product term.

## Appendix

### Changelog
- **2026-11-24** — Written.
