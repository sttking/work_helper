# kws45s. The person's words pass a compaction by code, and the summary has no draft — Decision Record

> Date: 2026-12-27
> Decision: A compaction between turns keeps the person's folded words verbatim beside the summary, as one within a turn already did. The summarizing model writes the summary only; the `analysis` field it filled first is gone.
> Rejected: keeping the draft so that the summary misses less — removing it lost no more (76 of 80 against 77 of 80 details), and it took 29% of the time; dropping the draft alone — both forms lose details once a conversation is folded several times; a longer summary prompt — the loss is the model's, and code can prevent it.
> 영향 도메인: orchestrator_adapter

## 1. Context

A conversation folded once usually keeps everything, but not always: of ten runs that folded once and then asked for the eight
rules the person had set, eight gave all eight, one gave seven and one gave a single rule. Folded again and again, more is lost. Rules the person stated, such as a table never to use, an amount or a column, vanished from
the summary of the summary. Only a fold within a turn kept the words themselves.

The summarizer also filled a check-only field before the summary. Nobody read it, and the person waited for it.

## 2. Decision

Both kinds of fold write the folded words after the summary, up to a tenth of the token count that starts a compaction,
counted in characters. Past that the oldest words are left to the summary. A single
message larger than the limit is left to the summary by a fold between turns, so that one large paste neither keeps the fold
from shrinking the conversation nor pushes out the rules before it; a fold within a turn still keeps the latest message whole.
The output schema has the one field `summary`.

## 3. Why

Measured on made-up conversations in a 32k window, folded four times with 16 rules in all:

| Rules still there after the fourth fold | before | no draft | no draft, words kept |
|---|---|---|---|
| Qwen4-35B, 5 conversations | 77 of 80 | 76 of 80 | 80 of 80 |
| Qwen3.8-27B, 3 conversations | 42 of 48 | not run | 48 of 48 |

Folded once, the nine runs with the words kept all gave eight of eight.

The four folds together took 30.6 s a conversation instead of 37.7 s on the 35B model, and 91.7 s instead of 96.6 s on the 27B.

Others do the same. Codex keeps up to 20,000 tokens of user messages (`codex-rs/core/src/compact.rs`,
`COMPACT_USER_MESSAGE_MAX_TOKENS`). Claude Code's changelog records that it "now write[s] the summary directly, without a
draft first".

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I27: the folded words of the person are kept verbatim by both kinds of fold.
- The message that replaces the conversation folded between turns is longer, by at most a tenth of the token count that starts a
  compaction, counted in characters.

## Appendix

### Changelog
- **2026-12-27** — Written.
