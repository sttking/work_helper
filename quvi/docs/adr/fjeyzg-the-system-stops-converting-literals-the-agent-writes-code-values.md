# fjeyzg. The system stops converting literals to code values — the agent retrieves candidates and writes the code — Decision Record

> Date: 2026-12-04
> Decision: Automatic Code Mapping forward conversion is deleted on every execution path. `ExecuteSql` (query agent,
>   QuviBot, MCP data plane), the DB browser's SQL editor, Agent Test Gold execution and Gold run checks run literals
>   exactly as written. An agent that needs a code value retrieves candidates with `RetrieveCodeMapping`, picks one and
>   writes its code. Reverse labeling (result codes shown as registered names) stays. Gold runs as written; no migration.
> Rejected: keeping conversion on by default with the per-Node switch — a lexical top-1 that is not what the user meant
>   silently swaps the target and the statement runs; keeping it only for Gold — Gold is written with code values in
>   practice, and conversion there would grade a statement nobody wrote; a score floor — the score has no "same
>   meaning" scale, so no threshold separates right from wrong picks
> 영향 도메인: code_mapping · sql_execution · sql_eval · nl2sql_runtime · semantic_layer_retrieval · test_infrastructure ·
>   query_breakdown · federation · mcp_server_forward · quvibot · decoding_rule · semantic_layer · ui_glossary
> 관계: ADR [0159](0159-retrieval-narrows-and-the-llm-decides.md) 의 예외 (a)(code mapping forward) 를 대체한다.
>   ADR [0001](0001-smq-deprecation.md) 의 `code_mapping.md` 항목(가치 = 유사도 검색으로 변환), [0068](0068-code-mapping-application-boundary.md)
>   의 정방향 경계, [0089](0089-federated-query-agent-authored-per-source-extraction.md) D8 의 정방향,
>   [0123](0123-stored-sql-canonical-form-post-expansion-pre-shaping.md) §1 의 코드매핑 forward 단계,
>   [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md) 결정 7, [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md)
>   결정 4 의 `notices.codeMapping` 을 대체한다. 역방향 라벨링에 관한 결정은 모두 유효하다.

## 1. Context

Code Mapping collects the code tables' (name, code value) pairs so that what the user says ("카뱅") can meet what the
DB stores (`004528`). Since ADR 0001 the system did this itself: after the agent wrote its SQL, the SQL analyzer found
every comparison site, a lexical similarity search picked the top-1 registered name for each natural-language literal,
and its code value replaced the literal before execution. A `LIKE` pattern was expanded into `IN (…)` over matching
names' codes. Each turn carried an interpretation notice (`notices.codeMapping`, "I read X as code Y") and analysis
evidence listed the conversions. ADR 0159 recorded this as one of the two exceptions to "retrieval narrows and the LLM
decides": the query was one literal word and the candidates short names, so lexical was judged more accurate.

Later the agent got `RetrieveCodeMapping` (candidates with every code of each name, no score) and a per-Node
`autoCodeMapping` switch to turn conversion off. Conversion stayed on by default, and stayed on for every surface that
had no Node: the DB browser, Gold grading and Gold run checks.

Agent Test's convention said Gold is written with registered names and converted before it runs (`sql_eval.md`
SE-I45). In practice Gold SQL is written with code values as they are.

## 2. Decision

The CTO's decision, as stated: delete automatic Code Mapping forward conversion entirely. Since the Decision model
arrived, retrieval (`RetrieveCodeMapping`, then the agent picks) costs almost nothing extra and is far more accurate,
so lexical automatic conversion, which causes silent failures, has no reason to stay.

- No execution path converts a literal: agent `ExecuteSql` on every Node, QuviBot `ExecuteSql`, the MCP data plane, the
  DB browser's SQL editor (its response no longer lists literals changed to code values), Agent Test Gold execution and
  Gold run checks. `LIKE`-to-`IN` expansion goes with it.
- The pipeline Node override `autoCodeMapping` (the three-state switch on the pipeline wiring screen) and the runtime
  setting behind it are removed. Stored Node overrides that still carry the key are read with the key ignored.
- The interpretation notice `notices.codeMapping` and the value interpretations in analysis evidence are no longer
  produced. Old evidence rows still render in the chat, and old run results whose rewrite list holds a `CODE` item
  still render it.
- `RetrieveCodeMapping` is the way an agent writes a code value: retrieve candidates, pick the one the question means,
  write its code. When no candidate fits, the agent says so or asks instead of guessing.
- Gold runs as written. Its convention is code values; a Gold that compares a registered name is not converted. No
  migration of stored Gold.
- Kept: reverse labeling, the Code Mapping cache and retriever with its similarity strategies, collection and
  curation, the SQL analyzer's comparison sites (mark encryption and masking's condition values read them), and the
  analyzer's first pass (name resolution, `EXPRESSION()` expansion, alias trace, the code value trace reverse labeling
  reads, clause breakdown). The second pass existed only to replace literals and goes.
- No DB changeset.

## 3. Why

**Conversion failed silently, and silently is the worst way to fail.** The retriever ranks candidates whatever their
score, and the score has no scale that says "this means the same". A top-1 that is not what the user meant swapped the
target, the statement ran and the answer was about something else, with nothing for the agent or the person to notice
except a footnote. Issue #6371 shows the shape: a value the user named, `'9'`, absent from the column, was rewritten to
a different code and executed. The guards added over time (leave a literal that already is a code, a no-match filter at
score 0, the runner-up notice) each closed one case and left the shape: the system decided a meaning on the user's
behalf from letter overlap.

**What made it worth that risk is gone.** Conversion was kept because putting the right value in without an LLM call
was cheaper where codes are simple. With the Decision model the candidate pick costs almost nothing extra, and an agent
picking among candidates with the question in context is far more accurate than a lexical top-1. Combined codes over
several columns and names with many codes could never be solved by writing one code into one site; with candidates the
agent can write them. ADR 0159's exception (a) rested on "the literal is already the product of the context", but the
literal carries the user's word, not the meaning the agent settled on, so the context was not in fact consumed.

**Gold had the same problem in reverse.** The convention "write registered names in Gold, they get converted" did not
match practice (Gold is written with code values), and where it was followed it made the expected answer depend on a
similarity pick at grading time. Gold now runs as written, like the agent's SQL.

## 4. Consequences

- **`code_mapping.md`** — CM-I6, CM-I17, CM-A1, CM-A2, CM-A3, CM-A4 and CM-A7 are retired IDs. CM-I13 becomes "the
  system never converts a literal; the agent gets candidates and writes the code". CM-C13 keeps only Gold taking the
  agent's name resolution. CM-I3, CM-I9, CM-I11 (the convert column goes), CM-I18, CM-C1, CM-C14, CM-A10, CM-A11 and
  CM-A17 drop their forward parts; §1 states the two uses (candidates for the agent, reverse labeling). The vocabulary
  loses convert, expand, notify, no-match, forward and notice; "forward map" becomes "name map". §6's site-shape list and
  the "Code Mapping awareness" bullet go, and so does the re-query open question.
- **`sql_execution.md`** — post-processing is four steps (substitute formats, resolve names, mark encryption, shape);
  "resolve values" leaves SX-I1, SX-I2, SX-I4, SX-I5, SX-C1, SX-A1 and SX-A2, and Semantic SQL no longer includes a
  compared Code Mapping name. SX-C2 row 6 keeps only the missing active main.
- **`sql_eval.md`** — SE-I45 says Gold is written in code values and runs its literals as written; the `map` action
  goes. SE-I46: `CODE` rewrite items appear only on old results.
- **`nl2sql_runtime.md`** — NR-C12 has one transformation, NR-C10 drops forward Code Mapping, NR-C14's `notices` is
  `{access, attachments}`, NR-I16 and NR-C16 drop "after Code Mapping".
- **`semantic_layer_retrieval.md`** — SLR-A6: Code Mapping narrows too; no retrieval point writes its top-1 into a
  statement. SLR-C22 drops value interpretation.
- **`test_infrastructure.md`** — TI-I62 loses the `autoCodeMapping` three-state note; the executed layer is after name
  resolution and date substitution.
- **`query_breakdown.md`**, **`federation.md`**, **`mcp_server_forward.md`** (MSF-IO6, the LLM-less open question),
  **`quvibot.md`** (BOT-C25), **`decoding_rule.md`** §6, **`semantic_layer.md`** (SL-I25), **`ui_glossary.md`**
  (Semantic SQL) — references to conversion removed.
- Seed: the `ExecuteSql` and `RetrieveCodeMapping` tool descriptions, and the Product skills `code_mapping`,
  `gold_sql` and `raw_sql_breakdown` (Korean and English), stop promising conversion.

## 5. Intended asymmetries / exceptions

- **Reverse stays automatic while forward is gone.** Reverse applies one dictionary to every row of a result by exact
  match; there is no pick to get wrong, and leaving it to the agent would change only the codes it fetched beforehand
  (CM-I15's Why). Forward was a pick.
- **`ExecutionRewrite`'s `CODE` kind stays** for result rows stored before this decision; nothing new produces it.

## Appendix

### Changelog
- **2026-12-04** — Written.
