# 8wzt3b. A label review decides what a column name keeps — Decision Record

> Date: 2026-11-05
> Decision: the LABEL node names each column for its own turn and saves it PENDING. A new UTILITY node, LABEL_REVIEW,
>   runs after the turn has answered and decides whether that label freezes under the column name, and with what
>   wording. When it cannot decide, nothing freezes.
> Rejected: more "do not put this in the label" rules in the LABEL prompt (#2633, #2818) — the response format already
>   said so and question-specific labels were still saved, because the task itself cannot be done from one question;
>   asking the LABEL node for two names, one for the screen and one to save (tried and reverted in #2652) — the same
>   generation still has to answer the second job from one use; reviewing inside the turn — the screen does not need
>   the answer, so it would only make the chat wait; a store of every use of a column name for the review to read —
>   left until measurement shows the review needs more than the turn at hand and the wording held from an earlier turn.
> 관계: partially supersedes [0160](0160-labels-are-approved-by-default-reject-teaches-the-next-one.md) (D1, and the
>   objection to an LLM judge in its §2 (라)).
> 영향 도메인: column_label_gate, pipeline

## 1. Context

Since ADR 0160 a generated label was ACTIVE at once, with no judgment, and people took down the wrong ones. In one
deployment people rejected 652 labels (daquv-core/projects#903). Nearly all of them were right for the question that
produced them and wrong for the next question with the same column name: `주문건수` saved as "2026년 9월 19일 강남지점
주문건수", `올해_총매출` as "2026년 9월 금·토·일 총매출", `202401` as "2024년 1월 입장인원". The column name is the
cache key, so the first question's period, filter and wording were reused for every later one.

Two PRs tried to stop this in the LABEL prompt by forbidding question-specific words (#2633, #2818). The label schema
already said the same thing and the labels were still saved. The LABEL node was asked to name a column so that the
name fits every later question with that column name, from one question. No one can do that from one use, so the
generation filled the gap with what it saw.

The machine guard left by 0160 (CL-I5) does not help here. It asks whether one column name came from different
aggregates. A filter in WHERE does not change the aggregate, and once a label is ACTIVE the column hits the cache and
is not seen by the save path again, so a second meaning rarely gets recorded.

## 2. Decision

1. **The LABEL node names the column for its turn.** Its label is shown for that turn (CL-I6) and saved PENDING. The
   response format no longer asks it to leave out the question's period, filter or rank.
2. **A label review decides what freezes (CL-I12).** After the turn has answered, off the question path, the
   LABEL_REVIEW node gets, per column, the column name, the turn's label, its display type, the wording an earlier turn
   left PENDING and the wording people rejected for it; and once per turn, the SQL as the agent wrote it, the meaning of
   the Semantic Layer columns and Expressions it refers to, and the question. It answers `freeze` with the wording to
   save, or `hold`. It does not see result values.
3. **When the review cannot decide, nothing freezes.** No LABEL_REVIEW node, a failed call, an unreadable reply or a
   full queue all leave the label PENDING. The cost is the next question's cache miss.
4. **Freezing checks the row again.** The review runs later than the turn, so a take-down, rejected wording or
   another turn's freeze in between wins.
5. **What stays from 0160.** The machine guards (CL-I4 rows 1–3, CL-I5) decide what reaches the review. A person's
   take-down is still final and still teaches (CL-I3, CL-I4). `quvi.label.gate.enabled=false` still turns automatic
   freezing off.
6. **LABEL_REVIEW is a UTILITY node** (PL-I2b): one LLM call with a response format, no tools, no custom context.
   It is not optional, so every version gets its node config by default.

## 3. Why

0160 rejected an LLM judge for two reasons: a second LLM after the LABEL node would duplicate it, and two LLMs agreeing
is no evidence when they can be wrong the same way. Both rested on the two doing the same job — naming a column so the
name holds for every question. They no longer do. The LABEL node names a column for one question; the review decides
what the column name settles. The review also reads different input: the SQL with the SELECT expression and the
question's WHERE side by side, rejected wording for that column, and the wording an earlier turn left behind. That is
the input the question "what holds across uses" needs, and the LABEL node never had it.

0160's measure still holds: the need is "pressing approve every time is tedious", so the second job goes to a machine,
not back to a person. What changes is that the machine now does the job, where 0160's vocabulary judge and then no
judge at all could not.

Running it after the answer costs nothing on screen. The turn shows its own label whatever the review says, and a
held label only means the next question generates a label again.

## 4. Consequences

- **`column_label_gate.md`** — CL-I1 becomes "saved as generated, frozen only by the label review". New CL-I12 (the
  review: input, verdict, failure, write-time recheck). CL-I2 narrows to a wrong freeze; CL-I4 row 4, CL-I5, CL-I7 and
  CL-I9 name the review as the way to ACTIVE. CL-I3 notes that the review reads the same rejections. §5 adds two
  limitations: the review sees one use at a time, and rejections still teach a LABEL node that now names for its turn.
- **`pipeline.md`** — LABEL_REVIEW joins UTILITY.

## 5. Intended asymmetries / exceptions

- **Failing closed here, open in CL-I2.** A review that cannot decide freezes nothing, while a wrong freeze is left
  for a person. What is wrong when it is wrong differs: an unfrozen label costs one LLM call on a later turn, and a
  machine cannot tell a wrong freeze from a right one any better the second time.

## Appendix

### Changelog
- **2026-11-05** — Written.
