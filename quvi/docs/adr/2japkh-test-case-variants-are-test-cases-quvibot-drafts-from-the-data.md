# 2japkh. Test Case variants are ordinary Test Cases that QuviBot drafts from the data — the Question Variant screen and its measurement are removed — Decision Record

> Date: 2026-10-31
> Decision: Remove Question Variants as a separate object: the screen, the anchor-attached variant store, the Retrieval
> robustness measurement, promotion and the two drafting/judging nodes. A variant is an ordinary Test Case that
> QuviBot proposes with `SuggestAddTestCase`, following the product skill "Test Case 변형", after reading the values
> in the tables and running the SQL.
> Rejected: keep the screen and add a SQL-perturbation section beside it (#2601) — a second drafting node, a second
> candidate queue and a second registration path for what the Suggestion path already does; keep the variant object
> and move only drafting to QuviBot — it keeps the measurement nobody reads and needs a variant tool of its own.
> 영향 도메인: test_infrastructure · semantic_layer_retrieval · sl_version · pipeline

## 1. Context

ADR [0136](0136-robustness-is-measured-at-retrieval-first.md) made a variant a sentence hanging on its anchor, sharing
the anchor's gold, graded first at Retrieval and promoted by a person to agent grading. Drafting was a one-shot node
(`QUESTION_VARIANT_DRAFT`) that saw only the anchor's question — deliberately not the gold, so the draft would not be
pulled toward the answer — and a second node (`VARIANT_MEANING_CHECK`) judged afterwards whether meaning held.

Neither node saw the data. A wording variant is valid only if the word it swaps in resolves to the same stored value,
and a variant that changes a condition is worth having only if the changed condition separates rows in this data.
Both are questions about values, which a node fed one sentence cannot answer. #2601 then proposed a third node to
perturb gold SQL, with its own candidate list and registration button — while QuviBot already has `ExecuteSql`,
`RetrieveCodeMapping`, `GetTestStatus` and `SuggestAddTestCase`, whose accepted proposals run their Gold SQL before
registering and travel on a Branch through a Pull Request.

## 2. Decision

1. **A variant is an ordinary Test Case.** It owns its Gold SQL and comparison settings, is numbered, run, regressed
   and versioned like any other case. There is no anchor link.
2. **QuviBot drafts variants, from the data.** The product skill "Test Case 변형" (`seed/skills/test_case_variation.md`)
   covers wording variants (same Gold SQL) and SQL variants (one change to the Gold SQL, question rewritten). It reads
   the anchor, looks at the values the change touches, runs both SQLs, and proposes with `SuggestAddTestCase`. A person
   accepts on the card or in the Suggestion queue.
3. **Removed**: the Question Variants screen and tab, the per-case variant panel, the variant endpoints, the Retrieval
   robustness endpoints, promotion and approval, the meaning check and its decision log, the nodes
   `QUESTION_VARIANT_DRAFT` and `VARIANT_MEANING_CHECK` and their seed prompts.

## 3. Why

What 0136 bought is a cheap Retrieval-only number for "does wording break retrieval". Its price was a parallel object
model — anchor-attached storage, its own review flags, its own approval, its own exclusion from regression and reference
counts — plus two LLM nodes that could not see what decides whether a variant is valid. That number is not worth the
price once QuviBot can author variants that are checked against the data.

What is given up, knowingly:

- **Cheap grading.** Variants now run the agent like any case. The skill keeps the count low: only variants the
  answering agent could plausibly get wrong while getting the anchor right.
- **Regression dilution.** Variants enter pass rates and homogeneous clusters. The skill drops SQL variants whose
  result equals the anchor's, which is where dilution was worst.
- **Following the anchor.** A variant copies its Gold SQL; editing the anchor no longer flags it. A variant is a case
  in its own right, so a wrong one fails visibly and is fixed or deleted like any other.

The open question "making gold's period notation substitutable" is settled the same way: substituted gold is a new
case, authored from the values a column really holds, accepted by a person.

## 4. Consequences

- **`test_infrastructure.md`** — §13 is removed; 13 joins 4 and 5 as an empty section number. TI-I63–TI-I74, TI-I81,
  TI-I90, TI-C14–TI-C19 and TI-A25–TI-A28 are vacant IDs. The actions promote and flag leave the vocabulary. The open
  question on substitutable gold periods is closed by decision 2.
- **`semantic_layer_retrieval.md`** — SLR-I11 and SLR-C9 are vacant IDs.
- **`sl_version.md`** — SV-I17 no longer lists variants among Test Case writes and diff fields.
- **`pipeline.md`** — the two nodes leave the node table. Deployed node rows with those names are skipped on read
  (PL-I12); the seed prompts are deactivated at boot because they left the manifest.
- **Stored data is not deleted.** The `variants` field of a case in the text store is no longer read, copied on fork or
  shown in diff; it is deleted with its case. `VARIANT_MEANING_DECISION` rows stay until their Universe is dismantled —
  the enum value is kept so dismantling still finds them.

## Appendix

### Changelog
- **2026-10-31** — Written.
