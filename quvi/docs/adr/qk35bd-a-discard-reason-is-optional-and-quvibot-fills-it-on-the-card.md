# qk35bd. A discard reason is optional, and QuviBot fills it in on the judgment card — Decision Record

> Date: 2026-11-20
> Decision: [Discard] no longer requires a reason, on the Suggestions screen (one, picked or a Batch) or on a judgment
> card; a reason given is still kept. `ReviewSuggestion` takes a discard reason, and the card shows it in its reason
> field, where the person may change or clear it before pressing.
> Rejected: keeping the reason required — an obvious discard has nothing to say, and the field only slows the queue
> down; letting QuviBot close a Suggestion with its reason — a person presses every judgment (zzypv8 D3 stands);
> requiring a reason on the card only — the card and the screen send one judgment through the same server path, and a
> rule that differs by window is the one UX-I2 rules out.
> 영향 도메인: suggestion · quvibot
> 관계: replaces the required discard reason of ADR [`zzypv8`](zzypv8-a-person-presses-the-card-that-judges-a-suggestion-or-gold-candidate.md)
>   (§0 [버림], §2 card, §5 asymmetry) and of ADR [`dgdkku`](dgdkku-suggestions-screen-applies-and-dismisses-quvibot-card-stays.md)
>   (§0 [버림…]). zzypv8's D3 — a person presses the judgment — stands.

## 1. Context

zzypv8 made a reason required for [Discard]: whoever next sees a Suggestion on the same target judges by it. dgdkku
kept the rule when the Suggestions screen gained its own [Discard], and extended it to discarding picked Test Case
Suggestions and a whole Batch with one reason.

Background reading leaves Test Case Suggestions faster than they are worth registering (SG-A6), so many discards from
the queue are obvious and have nothing to say, yet each needed a sentence to get past the button. On the judgment card
the opposite holds: the card is raised in a conversation where the person and QuviBot have just said why the
Suggestion should go, and the person still had to write that again — QuviBot had no way to put it on the card.

## 2. Decision

- A discard reason is optional wherever [Discard] stands. Given, it stays on the Suggestion as before.
- `ReviewSuggestion` takes an optional discard reason. The card puts it in its reason field; the person may keep,
  change or clear it, and [Discard] sends whatever the field holds.
- A Suggestion is still judged once, and only by a person pressing.

## 3. Why

The reason exists for the next judge, not as a gate on judging. A required field on an obvious discard records a
sentence typed to pass it, which tells the next judge nothing. Where a reason does exist — in the conversation behind a
judgment card — it is captured without typing, so the cases that have something to say keep saying it.

## 4. Consequences

- **`suggestion.md`** — SG-I12 drops its "no reason" row and states the reason is optional; SG-C3 puts QuviBot's
  discard reason in the card's field; SG-A6 and SG-A9 ask one optional reason for several; the Discarded state and the
  discard action say "when one was given".
- **`quvibot.md`** — BOT-A5: [버림] closes with the card's reason field, filled in by QuviBot.

## Appendix

### Changelog
- **2026-11-20** — Written.
