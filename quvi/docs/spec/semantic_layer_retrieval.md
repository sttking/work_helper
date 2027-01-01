# Semantic Layer Retrieval — Business Intent

> ID prefix: SLR
> Related: `semantic_layer.md` (the catalog retrieved; description quality is retrieval quality's lever), `sl_version.md`
>   (SLR-I7), `eval_infrastructure.md` (gold SQL), `code_mapping.md` (SLR-A6),
>   `nl2sql_runtime.md` (the agent inlining the results; retrieval runs before it starts).
>   ADR [`0159`](../adr/0159-retrieval-narrows-and-the-llm-decides.md) (SLR-I3, SLR-I4 and the principle's exceptions;
>   its Code Mapping exception is undone by ADR `fjeyzg`, SLR-A6), [`bfcm3w`](../adr/bfcm3w-expression-linking-is-a-decision-node-that-falls-back-to-lexical-search.md)
>   (SLR-I4 with Expression Linking), [`0168`](../adr/0168-model-retrieval-narrows-by-cluster-not-by-table.md)
>   (SLR-I12), [`0001`](../adr/0001-smq-deprecation.md) §3·§4 (SMQ deprecation removed expression lazy-load, the direct
>   trigger of this domain).

## 1. Purpose / Why

The Semantic Layer supplies domain knowledge to the LLM agent that writes NL2SQL's SQL; this domain decides how that
catalog flows into the agent's prompt. A small catalog can be inlined whole; a large one (hundreds of semantic tables,
tens to hundreds of columns each, thousands of Expressions) cannot. This domain handles that scale one consistent way and
decides the retrieval algorithm **from data, on eval**: it fixes how the algorithm is decided, what is invariant and where
results go, not which algorithm, which is implementation and changes with eval data.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| small tier | A stage's (semantic table or Expression) catalog is inlined whole (SLR-I1). |
| large tier | A stage's catalog goes through retrieval; only the top-K is inlined. |
| seed | A semantic table that entered by score; it has a rank and score components (bm25, pairwise). |
| neighbor | A semantic table that entered at its seed's rank by 1-hop join adjacency; no score, but it names its seed. |
| candidate / looked up / selected / used | The stages of analysis evidence (SLR-C22). |
| applied | A Proposal whose changed keys the server has persisted (SLR-C16). |
| not applied | A finished measurement whose Proposal was not persisted: no improvement, a newer measurement of the same Version, or a failed application. Nothing waits on it. |
| INCLUDED / EXCLUDED / DEPRECATED | A semantic column's ColumnVisibility (`semantic_layer.md` §3). |

### Actions

| Action | Meaning |
|---|---|
| inline | Put catalog entries into the agent prompt. |
| narrow | Rank entries against the query and keep the top-K as candidates. |
| expand | Add a seed's 1-hop join neighbors at its rank. |
| select | SCHEMA_LINKING's LLM confirms semantic tables from the candidates. |
| admit | Keep an Expression as a candidate in the selected semantic tables' scope. |
| invalidate | Drop a Version's index entries built from a changed input. |
| record | Write retrieval facts to the trace, or a turn's per-item record. |
| recompute | Rerun a retrieval with the same query, Version, K and scope. |
| hold out | Remove a gold question from every entry's corpus before ranking. |
| match | Decide that a gold SQL uses an Expression. |
| fold | Normalize a writing difference by one rule on both sides. |
| tune | Search for retrieval weights. |
| apply | Persist a Proposal's changed keys as the Version's sparse override. |
| report | Return a value from evaluation, simulation or a surface. |
| classify | Assign an answer one query type. |
| count | Add a turn to an aggregate. |

### Other terms

- **Retriever**: searches catalog entries' descriptions by similarity to a natural-language query and returns top-K
  candidates. Built and cached per Version.
- **Pairwise similarity strategy**: a function giving two strings' similarity (`0.0–1.0`); the unit the retriever sums with
  weights. Same shape as Code Mapping's.
- **Retriever-level scoring**: scoring with statistics of the whole collection (e.g. IDF weighting), which pairwise cannot
  express.
- **Expected set**: the semantic tables and Expressions one gold SQL needs, derived from its AST (SLR-I6).
- **recall@K**: whether a query's top-K holds its expected set; the primary quality metric, averaged over gold cases.
- **Lenient recall target**: Expression retrieval's asymmetric bar: the expected 1–3 need only fall inside K (around 10),
  not be narrowed to exactly those.
- **SCHEMA_LINKING**: the LLM judgment step on the K retrieved semantic tables in the large tier; it keeps retrieval to
  *narrowing*, never *confirming*.
- **Analysis evidence**: the per-answer record of §4.7, shown as 「분석 근거」.

## 3. Invariants

#### SLR-I1 · The catalog is exposed hybrid, by scale
- **When**: a stage (semantic table or Expression) builds its part of the agent prompt
- **If all**:
  - the stage's catalog is in the large tier
- **Then**: narrow it by retrieval and inline only the top-K
- **Otherwise**: inline the whole catalog (small tier)
- **Also**: each stage applies its own tier split, independently (SLR-A4); the split threshold is set by eval (SLR-I5).
- **Also**: the semantic table stage's retrieval runs only inside SCHEMA_LINKING's prompt assembly, and SCHEMA_LINKING
  is off by default (PL-A1). With it off, the semantic table stage does not narrow whatever the tier: SQL_AGENT is offered
  the whole semantic table list and does the selecting itself (GetTableSchema). The Expression stage is unaffected; it
  narrows in GetTableSchema.
- **Why**: forcing retrieval infrastructure on a small catalog only adds precomputation, invalidation and miss risk; the
  ROI is negative.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#apply` · `TableRetrievalApplier#narrow`
- **Tests**: `ExpressionRetrievalApplierTest`
<!-- /generated -->

#### SLR-I2 · Retrieval depends on no external vector db
- **Applies to**: every retrieval index and algorithm
- **Rule**: the index is in-memory only. No separate retrieval library (Lucene and the like) or vector db infrastructure is
  brought in; the algorithms are our own implementation. Embedding as an algorithm is not barred (§6).
- **Why**: retrieval is trusted only with pruning (SLR-I3). A vector db pays when search is expected to fetch the answer,
  which this domain does not expect, so its main reason is gone (ADR 0159). The rest only eases the call: catalog
  cardinality is small; Code Mapping avoids one for the same reason (there code values are many and change often); an
  external library also costs under the air-gap deployment policy.

<!-- generated: spec-links — do not edit -->
- **Code**: `BM25Scorer` · `ExpressionRetriever` · `TableRetriever`
- **Tests**: none
<!-- /generated -->

#### SLR-I3 · Semantic table retrieval is input to LLM judgment, not its replacement
- **Applies to**: semantic table retrieval in the large tier, in a Universe where SCHEMA_LINKING is on
- **Rule**: retrieval narrows the top-K semantic table candidates and the SCHEMA_LINKING LLM makes the final selection
  among them. A retrieval result is never used directly as a confirmed selection; retrieval is trusted with recall only.
  With SCHEMA_LINKING off (PL-A1) the semantic table stage does not narrow and SQL_AGENT does the selecting (SLR-I1).
- **Why**: **miss cost**: SQL on the wrong table is quantitatively wrong, and LLM judgment is the recovery path from miss or
  over-recall. **The query's shape**: questions depend on the conversation ("drop the region from that table earlier").
  The utterance alone is no search query, and with history the longer past utterances pull search toward the past.
  Weighing the latest utterance in context is the LLM's work, not search's (ADR 0159).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SLR-I12 · Semantic table retrieval narrows by cluster, not by table
- **Applies to**: the top-K of semantic table retrieval
- **Rule**:
  - K is not the top K tables but a **budget filled by expanding seeds in rank order**
  - when a seed is picked, its 1-hop join-graph neighbors enter at the same rank; neighbors are not expanded again
  - the budget is checked only *before* a seed's expansion starts, so the last cluster enters whole even past the budget.
    Hence **there are ranges where raising K changes nothing**
  - overflow has no cap of its own: SLR-I13 **already bounds the final size to at most `K + K/2`**, and a device that cut
    it would bring back the exception of halving a cluster
- **Why**: bridge, mapping and code-master tables normally have descriptions unlike the question, so similarity never sees
  them — not a tuning problem; they are not what similarity looks at. Half a join path is useless, so a whole cluster comes
  before an exact budget (ADR 0168).

<!-- generated: spec-links — do not edit -->
- **Code**: `ClusterExpansion#expand` · `TableRetrievalApplier#narrow`
- **Tests**: `ClusterExpansionTest`
<!-- /generated -->

#### SLR-I13 · One seed cannot take more than half the budget
- **When**: a seed is picked (SLR-I12)
- **If all**:
  - its 1-hop degree, counted **within the Universe scope**, is more than K/2
- **Then**: do not expand it; it enters alone
- **Otherwise**: expand it
- **Also**: the threshold is the **fixed K/2**, not half of the remaining budget. Where the two rules meet: a seed of degree
  d expands only when `2d <= K`, so **when the budget cannot hold the cluster, expansion never turns on**; SLR-I12's
  "raising K changes nothing" ranges arise only once expansion is on.
- **See**: SLR-A3 (the rule binds seeds only)
- **Why**: it guarantees budget allocation, not hub detection, so no per-domain number needs defending, and it rides on a
  value already tuned, adding no knob. Against the remaining budget, one candidate set would give different results by
  order. Binding seeds only is deliberate: a subject table pulling in a hub is the answer; a hub pulling in 500 tables is
  not what was asked.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClusterExpansion#expand` · `JoinAdjacencyIndexLoader`
- **Tests**: `ClusterExpansionTest`
<!-- /generated -->

#### SLR-I4 · Expression retrieval is retrieval-only
- **Applies to**: Expression retrieval in the large tier
- **Rule**: the top-K Expression candidates retrieval narrows are inlined in the prompt as they are; there is no LLM
  selection step.
- **Why**: an Expression miss only means a hint goes unseen, and the agent can write raw SQL around it, so its miss cost is
  asymmetrically lower than a semantic table's (SLR-A1). That makes the lenient recall target hold, and an LLM step would
  not pay.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#apply`
- **Tests**: `ExpressionLinkingRetrievalTest` · `ExpressionRetrievalApplierTest`
<!-- /generated -->

#### SLR-I5 · Algorithm selection is decided from data, on eval
- **Applies to**: which retrieval algorithms (BM25, n-gram Jaccard, token cosine, …) combine with which weights, the top-K,
  and the scale tier threshold
- **Rule**: all of them follow eval results. None is settled by prior discussion.
- **Why**: fit depends on the Korean distribution of the descriptions and cannot be estimated beforehand. Where ground
  truth exists and can be measured, prior discussion wastes time and risks settling a wrong intuition.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuner` · `RetrievalConfigService` · `SettingService#resolveTableTopK`
- **Tests**: none
<!-- /generated -->

#### SLR-I6 · Eval ground truth is extracted automatically from gold SQL
- **Applies to**: retrieval eval labels
- **Rule**: Eval gold SQL is decomposed by AST into expected semantic tables (tables referenced in FROM/JOIN) and
  expected expressions (SQL fragments matching an Expression's `expr`, SLR-C6), which are the labels. No separate
  hand-labeled dataset is made.
- **Why**: gold SQL is the answer distribution NL2SQL must converge on, updated continuously in operation
  (`eval_infrastructure.md`); recall sufficient on it means operational quality sufficient.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEvalCaseLabelLoader` · `GoldCaseLoader`
- **Tests**: `ExpressionEvalCaseLabelLoaderTest`
<!-- /generated -->

#### SLR-I7 · The retriever index is bound to the Version
- **Applies to**: every retriever index (description embedding, token index)
- **Rule**:
  - the index is precomputed per Version; an admin edit of a catalog description (table, column) or of an Expression's
    comment invalidates that row's entry; activating a Version swaps the cache
  - **what invalidates is everything the index takes as input, not "a description edit"**. The inputs today: an
    Expression's comment and body, a semantic table's name and description, and SLR-I6's Gold corpus. Every path that
    changes an input invalidates the index of that versionId — a single edit, a bulk update (import, merge), and a path
    that is not a catalog edit (Eval Case editing) alike
  - the **owner of an input notifies** of its change
  - this invalidation does not differ by the target Version's kind (main or Branch)
- **Why**: the Version is the catalog's single consistency unit (`sl_version.md`), so retrieval determinism binds to it;
  another lifecycle breaks consistency. If each consumer tracked who changed its inputs, a wire would go missing each time
  an input was added — the same omission recurred three times, each at a different call site.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEvalCaseLabelLoader#invalidate` · `ExpressionRetrieverLoader#onCorpusChanged` · `SemanticCacheInvalidator` · `SlMergeService#rebaseBranch`
- **Tests**: `ExpressionEvalCaseLabelLoaderTest` · `ExpressionRetrieverLoaderTest` · `SemanticCacheInvalidatorTest` · `SemanticContextRenameRetrievalInvalidationTest`
<!-- /generated -->

#### SLR-I8 · Retrieval leaves in the trace what cannot be recomputed
- **Applies to**: every retrieval call of a turn, including one that did not narrow (candidates ≤ K)
- **Rule**:
  - the call is recorded in the turn's Semantic Layer Retrieval record, a turn record (TR-I23): the query used, the
    Version, K, the number of entries searched, whether it narrowed, and what entered the prompt (in rank order, each
    join neighbor with the seed that brought it). Expression retrieval also records the semantic table scope that narrowed its candidates
  - scores, and the ranks of candidates cut beyond K, are not recorded: recomputing with the same query, Version, K and
    scope gives the same (SLR-C18)
  - a retrieval miss must be detectable from it as a signal for the agent's Semantic Layer editing (description enrichment)
- **Why**: a retrieval miss propagating silently to the downstream agent is a main failure mode of enterprise NL2SQL.
  The LLM confirms (SLR-I3), so tracing back asks "was the expected item within K, or what rank", which a score does not
  answer: it has no scale for "this many points is right". Analysis evidence overlaps but exists only on turns answered
  with SQL, and the failed turns where misses must be sought have none.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalOutcome`
- **Tests**: `ExpressionRetrievalRecordsScopeTest`
<!-- /generated -->

#### SLR-I9 · Eval and simulation K equal runtime K
- **Applies to**: the top-K in the evaluation function of weight auto-tuning (§4.4) and retrieval simulation (§4.5)
- **Rule**: per domain it is the runtime K — the setting's Expression top-K or Table top-K — of the Version being imitated
  (K is a Version setting, SV-I1). The two Ks are separate fields, never merged into one value for evaluation.
- **Why**: tuning at another K misses the runtime optimum — turning one dial while watching another. While this rule was
  missing, evaluation hardcoded K=10 against runtime K=30; a recurrence is the same category of defect.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuner` · `SettingService#resolveExpressionTopK` · `SettingService#resolveTableTopK`
- **Tests**: none
<!-- /generated -->

#### SLR-I10 · Expression and join reference is the SQL analyzer's references, not a name substring
- **When**: the Expression candidates for the prompt are narrowed to the selected semantic tables' scope
- **Evaluation**: first matching row, top to bottom

| # | Condition | admit |
|---|---|---|
| 1 | the SQL analyzer extracted referenced tables (aliases resolved), and one of them or a table qualifying a referenced column is a selected semantic table | yes |
| 2 | the SQL analyzer extracted referenced tables, and neither they nor the tables qualifying referenced columns include a selected semantic table | no |
| 3 | no referenced table (a scalar without FROM), referenced columns exist, and any one of them is foreign | no |
| 4 | no judgment basis at all (e.g. analysis missed or failed), and the body names a selected semantic table | yes |
| 5 | no judgment basis at all, and the body names only other semantic tables | no |
| 6 | otherwise | yes |

- **Foreign column**: qualified (`table.col`) with a qualifier table that is not a selected semantic table, even when the
  name is shared; or unqualified, absent from the selected semantic tables' semantic columns and present in another
  semantic table's catalog. A column in a selected semantic table or in no semantic table is not foreign: exclusion takes
  positive evidence only, and unknown columns are kept.
- **Prefilter**: a substring match of semantic table scope tokens (semantic column name, physical column, semantic table
  name, physical tableName) in the `expr` body is only the first prefilter, never the authority. It is **recall-first**,
  since the resolver cannot recover what it drops, so its tokens are broad (semantic names alone would drop an Expression
  written with physical columns, or a tables-only one like `SELECT COUNT(*) FROM t`, before the resolver saw it).
  Cross-semantic-table removal is this table's work.
- **Accepted limit**: Expression↔semantic table ownership is not in the schema (Expressions are a flat pool per Version),
  so a fragment referencing a *genuinely shared column* unqualified is kept; dropping it would need ownership data that
  does not exist.
- **Correlated subquery**: a fragment whose subquery reads another table reaches the outer table only through qualified
  columns (`CASE WHEN t.x … (SELECT … FROM other o WHERE o.k = t.k)`), so referenced tables alone would show it only on
  the subquery's table; the qualifying tables count as references too.
- **Mixed scalar**: row 3 hides `acct_info.amt + other_tbl.fee` from an `acct_info` question until a multi-table
  Expression design exists (issue #2453).
- **See**: SLR-C4 (join adjacency) · SLR-I16
- **Why**: Expressions of other semantic tables sharing column names (`curr_cd`, `com_nm`, `view_dv`, …) leaked en masse
  by substring matching: one single-table gold question pulled 99 cross-semantic-table Expressions into the selected
  scope. Top-K (SLR-I4) only picks K from an already polluted set and neither causes nor fixes leakage, which wastes
  prompt budget and steers toward wrong Expressions, so references remove it *before* retrieval. Cascade and validation
  already match Expression↔semantic table by the same analyzer's references.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier` · `ExpressionScopeResolver` · `SemanticSchemaBuilder`
- **Tests**: `ExpressionScopeResolverTest` · `ExpressionScopeRulesTest` · `SemanticSchemaBuilderExpressionPrefilterTest`
<!-- /generated -->

#### SLR-I14 · An Expression's search text is its `/* */` comments
- **Applies to**: the index text of Expressions and Joins
- **Rule**: Expressions and Joins have no description field. Their index body is the `/* */` comments inside `expr`, with
  citation brackets stripped; the gold question corpus is added to it (SLR-C10).
- **Why**: the comments are the only prose an Expression or Join carries.

<!-- generated: spec-links — do not edit -->
- **Code**: `DescriptionCitations#strip` · `ExprComments#text` · `ExpressionRetrieverLoader` · `GoldCaseLoader`
- **Tests**: `ExpressionRetrieverLoaderTest`
<!-- /generated -->

#### SLR-I15 · The comparison key is `expr` with only citation brackets stripped
- **Applies to**: top-K selection and scope judgment of Expressions and Joins
- **Rule**: authoring surfaces (the operator tools, screens) give the cited original and the NL2SQL agent surface gives the stripped
  text; whichever of the two points at an item, it is the same item.
- **Why**: one item reaches different surfaces as different text, and keyed on either text alone it would split in two.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExprComments#keyOf` · `ExpressionReferenceIndexLoader` · `ExpressionRetrievalApplier` · `ExpressionScopeResolver#inScopeBodies`
- **Tests**: `ExprCommentsTest`
<!-- /generated -->

#### SLR-I16 · Names inside comments are not references
- **Applies to**: scope judgment's token matching (SLR-I10) and SQL reference extraction
- **Rule**: both read `expr` with its comments removed.
- **Why**: otherwise a table a comment cites would make the Expression count as that table's.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExprComments#strip` · `ExpressionScopeResolver` · `SemanticSchemaBuilder` · `SlExprWrapper`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

### 4.1 Retriever interface

#### SLR-C1 · What a retriever takes and returns
- **Applies to**: every retriever of this domain
- **Rule**:
  - input: a query string, topK, and a scope (e.g. a semantic table id list that limits Expression retrieval to those
    semantic tables)
  - output: a ranked list of entry id, score and rank. Scores need only be comparable, not normalized (a sibling of Code
    Mapping's retriever pattern)
  - the query is the NL2SQL request's input question plus conversation context; their token weights may differ, input
    first
  - a clarifying question the user has answered joins the query with its answer, and every retrieval of the turn
    (Schema Linking's semantic tables, the SQL agent prompt's Expressions, GetTableSchema's Expressions) narrows with
    that one query
- **Why**: one shape shared with Code Mapping lets the two retrieval domains reuse strategies (SLR-C5). The answer is the
  user's own correction of the question, so a retrieval that drops it narrows toward what the user did not mean; when
  the SQL agent prompt does not inline Expressions, GetTableSchema is the only place the agent gets them, and narrowing
  it with the question alone pushes the Expression the answer named (net sales, asked "sales?") out of K.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetriever#searchTopN` · `TableRetriever#searchTopN`
- **Tests**: `ExpressionRetrieverTest` · `TableRetrieverExplainTest`
<!-- /generated -->

#### SLR-C2 · A retriever scores in two layers, weighted by eval
- **Applies to**: a retriever's scoring
- **Rule**:
  - **retriever-level scoring**: collection-wide statistics (e.g. collection IDF weighting, document length
    normalization)
  - **pairwise weighted sum**: a weighted sum of similarity strategies (Code Mapping's weighted strategy pattern, reused).
    Any strategy without external dependency may be added freely
  - the two layers' combining ratio (α/β), each strategy's weight and top-K are all decided by eval (SLR-I5)
- **Why**: collection statistics cannot be expressed pairwise (SLR-C5), so they need a layer of their own.

<!-- generated: spec-links — do not edit -->
- **Code**: `BM25Scorer` · `ExpressionRetriever#explain` · `RetrievalConfigService` · `TableRetriever#explain`
- **Tests**: `CandidateFeaturesTest` · `ExpressionRetrieverTest`
<!-- /generated -->

#### SLR-C3 · Semantic table retrieval adds an expansion stage after scoring
- **Applies to**: semantic table retrieval (SLR-I12, SLR-I13)
- **Rule**:
  - expansion is a separate stage that takes the ranked list and builds the candidate set; it **does not add a join term to
    the score**
  - its result holds two kinds of element, seeds and neighbors (States)
  - adjacency is an **in-memory index** derived from the existing Join definitions, with the semantic table retriever's
    lifetime and invalidation per Version (SLR-I7); no new store is made (SLR-I2)
- **Why**: a bridge table's problem is not a low score but that score is the wrong measure for it; as a score term, a hub
  would rise to the top regardless of the question.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClusterExpansion` · `JoinAdjacencyIndexLoader` · `SemanticCacheInvalidator` · `TableRetrievalApplier#narrow`
- **Tests**: `ClusterExpansionTest`
<!-- /generated -->

#### SLR-C4 · Join adjacency is the SQL analyzer's references
- **Applies to**: the adjacency and degree of SLR-I12 and SLR-I13
- **Rule**:
  - SLR-I10's authority applies to joins as is: adjacency comes from references, not name substrings. The token-containment
    test that chooses which edges go into the prompt is not reused for degree
  - a Join's `expr` can reference **three or more semantic tables** (LATERAL, multiple joins), so an edge has no
    two-vertex guarantee: all the semantic tables one `expr` references are 1-hop neighbors of each other
- **Why**: a Join stores no endpoints; its one-line `expr` is the whole join clause (SL-I30). A name that is a substring of
  another, or appears by chance in a description or alias, would create a nonexistent edge and flip SLR-I13's K/2 test.

<!-- generated: spec-links — do not edit -->
- **Code**: `JoinAdjacencyIndex#link` · `JoinAdjacencyIndexLoader` · `JoinExprAnalyzer#analyzeReferences`
- **Tests**: `JoinAdjacencyIndexLoaderTest`
<!-- /generated -->

### 4.2 Pairwise similarity strategy interface

#### SLR-C5 · Pairwise similarity strategies reuse Code Mapping's interface
- **Applies to**: every pairwise similarity strategy
- **Rule**:
  - the interface is Code Mapping's similarity strategy interface as is: its core is one function from two strings to a
    similarity in `0.0–1.0`, with an accelerated path using a precomputed index and a name used in logs
  - the more kinds of strategy the better (each one's worth decided by eval, SLR-I5), within two constraints: no added
    external dependency (SLR-I2), so string operations only; and no collection-wide statistics, which belong to
    retriever-level scoring
- **Why**: a pairwise unit sees two strings only, so collection statistics cannot live in it.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeRetriever` · `NgramJaccardStrategy` · `SimilarityStrategy` · `TokenSetJaccardStrategy`
- **Tests**: none
<!-- /generated -->

### 4.3 Eval contract

#### SLR-C6 · Expected sets are extracted from gold SQL
- **Applies to**: each Eval gold SQL
- **Rule**:
  - **expected semantic tables**: extracted deterministically from the tables the AST references in FROM/JOIN; the
    existing SQL analyzer already provides the referenced tables, so this is practically free
  - **expected expressions**: detected in an AST walk as SQL fragments matching an `expr` body of the Version's
    Expressions (SLR-C7); this needs an extractor of its own
  - **every form of `expr` is a match candidate**: `expr` has no limit on expressiveness (SL-I20), so not only scalar
    fragments but full SELECT/CTE statements and table or join fragments must be candidates
  - the extractor (1) tries parsing per form and (2) returns to the caller the ids of Expressions that still fail
- **Why**: an Expression whose form does not parse matches **no gold** and vanishes from labels and corpus. Dropped
  silently, "0 Expressions evaluable" reads as missing gold: `SELECT ... FROM ...` bodies all fell out of a single
  `SELECT {body}` wrapper, logged only at debug level.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEvalCaseLabelLoader` · `ExpressionMatcher#matchBatch` · `GoldCaseLoader#load`
- **Tests**: `ExpressionMatcherTest`
<!-- /generated -->

#### SLR-C7 · A statement-form body matches by containment, not equality
- **Applies to**: matching an `expr` that is a full `SELECT ... FROM ...` against a gold SQL
- **Evaluation**: first matching row, top to bottom

| # | Condition | match |
|---|---|---|
| 1 | the body has no comparison unit (`SELECT * FROM t`) | no |
| 2 | some FROM/JOIN source of the Expression (table, inline view) is not in the gold (source gate) | no |
| 3 | some unit of the Expression is not in the gold | no |
| 4 | otherwise | yes |

- **Units**: projection, JOIN ON, WHERE predicate, GROUP BY/ORDER BY expression, CTE definition; ON and WHERE split at
  top-level AND. The reverse (the gold's units in `expr`) is not required.
- **Folding**: fold authoring habits by the same rules on both sides — table alias, schema prefix, sides of a comparison,
  literal quoting, function synonyms such as `NVL`/`COALESCE`. **Never fold what changes the row set**: `LEFT`/`RIGHT`/`FULL`
  joins stay distinct from `INNER` (while `FROM`, `JOIN` and `INNER JOIN` are equal and join order does not matter), and
  literal values themselves (`'1'` vs `'01'`) and inequality direction stay distinct.
- **No threshold**: containment is never relaxed into a match ratio (e.g. 60%).
- **Why**: gold normally *adds* conditions and ordering to the pattern, so structural equality of whole statements makes
  almost no labels. Mixed into the units, a large source such as an inline view would dominate and hide WHERE and projection
  differences; passing on source alone (or a unit-less body) would attach every Expression reading a table to every gold
  reading it, a label with no basis. Gold and Expressions are written by different hands, so unfolded habits erase labels of
  equal meaning. Measured on gold 36 · Expressions 13: containment raised evaluable from 2 to 18 at 1.06 matches per gold;
  a 0.7 threshold adds one evaluable (19) but jumps matches per gold to 3.1, blurring "which Expression did this gold use",
  and weight tuning (§4.4) then optimizes a wrong signal.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionMatcher`
- **Tests**: `ExpressionMatcherTest`
<!-- /generated -->

#### SLR-C8 · recall@K is measured per domain, and twice for semantic tables
- **Applies to**: retrieval evaluation
- **Rule**:
  - **recall@K**: for each gold case, the ratio of the expected set the retriever's top-K contains, averaged over cases
  - Semantic table recall@K and Expression recall@K are *measured separately* (the asymmetry of SLR-I3 and SLR-I4 can
    give them different fitting K)
  - **Semantic tables are measured twice** (SLR-I12): on the **seed budget**'s top-K by score, and on the **final
    result** expansion makes from the same budget. The gap between the two is what expansion actually caught, the
    material for judging whether 1-hop is enough
- **Why**: with one value, "recall rose because expansion made the set bigger" cannot be told from "recall rose because
  search got better".

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuner` · `RetrievalEvaluator`
- **Tests**: `RetrievalAutoTunerExpansionTest` · `RetrievalEvaluatorTest`
<!-- /generated -->

#### SLR-C10 · Gold-question ranks are optimistic; holding out removes the question from every entry
- **Applies to**: the Expression retriever's corpus and any measurement on a gold question
- **Rule**:
  - besides the description, the corpus carries the questions of gold tests whose expected set holds the Expression (an
    intended enrichment)
  - so recall measured with gold questions is **structurally optimistic**: the question is already in the document.
    Recall without that help is measured **held out** (SLR-C11)
  - BM25 uses collection statistics (idf, average document length), so holding out removes the question from **every
    entry**, not only the target
- **Why**: unseen wordings in operation get no such help.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEvalCaseLabelLoader#loadCorpusByExpressionId` · `HeldOutExpressionIndex` · `RetrievalSimulator#entriesWithoutTest`
- **Tests**: `HeldOutExpressionIndexTest`
<!-- /generated -->

#### SLR-C11 · The weight objective is held-out
- **Applies to**: the objective that chooses weights (§4.4)
- **Rule**:
  - the objective is held-out, and the two values (held-out and runtime corpus) are **reported together with the labels**
  - only the corpus enrichment is held out; **descriptions are untouched**
  - it applies only where held-out holds: the semantic table corpus is names and descriptions only, with no gold
    questions, so the semantic table domain's objective is unchanged
- **Why**: the label and the enrichment attach as one pair (the gold's question goes into the labelled Expression's
  document only), so on the runtime corpus the bias **distorts the search direction**, not just the value: BM25 is exact
  token match, so the objective improves monotonically with the bm25 weight, optimizing a gain absent in operation and
  underrating pairwise strategies. The lower held-out recall is bias removed, not a regression. Fitting a description to
  gold wording is normal operator editing, not contamination; held-out removes only the question under
  evaluation sitting in its own document.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuner#tuneExpression` · `RetrievalAutoTuner#tuneTable`
- **Tests**: `HeldOutExpressionIndexTest`
<!-- /generated -->

### 4.4 Auto-tune contract

The base frame of the tool that automates SLR-I5. The concrete algorithm (search strategy, grid resolution, iterations,
multi-epoch) is out of scope (§6); this contract fixes only input, unit, evaluation, output and rerun meaning.

#### SLR-C12 · What auto-tune reads and how it evaluates
- **Applies to**: one auto-tune run on a Version
- **Rule**:
  - **input**: all gold SQL of the Version (its Eval Cases), `eval_infrastructure.md`'s operational gold set; no separate
    dataset (SLR-I6)
  - **unit**: the Expression and semantic table domains tune *independently*, each with its own gold cases (those with
    non-empty expected expressions or expected semantic tables), K (SLR-I9) and weight set; neither decision affects the
    other
  - **evaluation**: SLR-C8's recall@K, held-out where it holds (SLR-C11), at each domain's runtime K. Which recall (micro,
    macro, set) is the objective is an algorithm decision (§6). The runtime-corpus value is reported, not optimized
- **Why**: the two domains have separate K and weights at runtime (SLR-I9), so tuning them as one would optimize a setting
  that does not exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `GoldCaseLoader#load` · `RetrievalAutoTuner#tune` · `SettingService#resolveExpressionTopK` · `SettingService#resolveTableTopK`
- **Tests**: `RetrievalAutoTunerExpansionTest`
<!-- /generated -->

#### SLR-C13 · Auto-tune proposes, the server applies, and overrides travel with the Version
- **Applies to**: auto-tune's output
- **Rule**:
  - the output is a weight map per domain. **The search persists nothing: its output is a Proposal, and applying it is a
    separate step** that the server takes after a merge under SLR-C16's guards. No person approves or dismisses it
  - on apply only the changed keys are persisted, as the Version's sparse override; unchanged weights fall through to
    the default, so a default update reaches them automatically
  - weight overrides follow the Version lifecycle (SLR-I7): **they are carried along every Version copy (Branch fork,
    merge, partial merge, revert)**. The global default (the row with no Version) is not copied
- **Why**: uncarried, every merge would reset tuning to the default, and what resets is always the *running main*'s value,
  silently. A Branch running weights other than main's measures numbers that do not represent main. The global default is
  already shared by fall-through; copied in, that Version would detach from default updates.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuner#applyProposal` · `RetrievalConfigService#resolveAll` · `SlVersionDataCopyService#copyRetrievalConfig`
- **Tests**: `RetrievalAutoApplyAfterMergeTest` · `RetrievalAutoTunerApplyGateTest` · `VersionCopyRetrievalConfigIntegrationTest`
<!-- /generated -->

#### SLR-C14 · Rerunning is safe, and only the latest Proposal is valid
- **Applies to**: repeated auto-tune runs on one Version, and their Proposals
- **Rule**:
  - each run searches anew from the *existing overrides as baseline*; with no improvement there is no Proposal (no-op).
    An improvement counts only if it holds on gold the choice did not use (cross-validated) and exceeds its own noise;
    a tie with the current weights keeps the current weights. It is idempotent ("one more run is safe"): apply is a
    separate step (SLR-C13), so the search never changes the Semantic Layer
  - a Proposal is valid only on the catalog as of its search; in a Version only the **latest** is valid, and an older one
    is never applied
  - Proposals are not persisted
- **Why**: a Proposal lost to a restart is regained by the next merge's run, while a kept one could be applied after the
  catalog changed, which is the greater danger.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuneJobManager#applyAutomatically` · `RetrievalAutoTuneJobManager#latestForVersion` · `RetrievalAutoTuner#runSweep`
- **Tests**: `RetrievalAutoApplyAfterMergeTest` · `RetrievalWeightSearchTest` · `WeightSelectionTest`
<!-- /generated -->

#### SLR-C15 · Auto-tune runs once, automatically, after a merge makes a new main
- **Applies to**: what triggers auto-tune
- **Rule**:
  - the only trigger is **one automatic run right after a merge creates a new main commit**
  - there is no manual trigger, recovery included: a run that failed or never ran is not started again by hand; the next
    merge measures again
  - revert is not a trigger
  - the run is in the background **after the merge transaction commits**; its failure does not affect the merge
- **Why**: a merge changes the catalog, ending the guarantee that weights chosen on the previous main are still optimal.
  Operators have no basis for "should I run it now", so nobody would run a manual trigger. A revert restores its
  point's weights too; tuning right after would undo it. Tuning includes the gold label build and is heavy, and inside the
  merge transaction would hold the merge. No Proposal and a failed merge are entirely different events. A manual
  re-measure existed only to rescue a Proposal waiting for approval; with the server applying it (SLR-C16), a missed run
  costs at most one merge's tuning.

<!-- generated: spec-links — do not edit -->
- **Code**: `MainVersionCommitted` · `RetrievalAutoTuneMergeTrigger`
- **Tests**: none
<!-- /generated -->

#### SLR-C16 · The server applies the new main's Proposal, under fixed guards
- **When**: a merge makes a new main, whose re-search (SLR-C15) ends
- **If all**:
  - the run did not fail
  - it found an improvement: at least one changed weight (SLR-C14)
  - it is still the Version's latest run
  - its Proposal has not been applied yet
- **Then**: apply the Proposal on the server as soon as the re-search ends, with no confirmation
- **Otherwise**: apply nothing; the weights stay as they were until the next merge's run
- **Also**:
  - there is no setting: every Universe applies it. Nobody approves, dismisses or re-measures it, on a screen or through
    the operator tools
  - an application that fails is logged and leaves the run finished and not applied; it never affects the merge
    (SLR-C15)
  - the merge ends with no tuning step (SLR-C17)
- **Why**: the weights matter only for candidate top-K retrieval in a large Universe. A person approving them cost a tool, a
  setting and a screen step, and the setting already defaulted to on. The guards keep what approval protected: a stale
  or failed run's values never land.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuneJobManager#applyAutomatically` · `RetrievalAutoTuneMergeTrigger#onMainVersionCommitted`
- **Tests**: `RetrievalAutoApplyAfterMergeTest`
<!-- /generated -->

#### SLR-C17 · The merge ends with no tuning step; auto-tune's results and retrieval simulation are shown nowhere
- **Applies to**: the merge dialog, every screen and every operator tool
- **Rule**:
  - the merge dialog closes as soon as the merge returns: no tuning step after it and no weight preview before it.
    Nothing on a screen starts a run, applies or dismisses a Proposal
  - no screen and no operator tool shows auto-tune's results (progress, proposed weights, improvement delta, the cases the
    Proposal makes worse, whether it was applied)
  - no screen and no operator tool runs retrieval simulation (§4.5) for an operator: neither the ranking of a typed
    question nor the top-K that would hold every gold case
  - a tune → measure → keep/revert loop with an Eval Run is open (Open questions)
- **Why**: no one decides on the weights (SLR-C16), so a step, a preview or a report of them informs no decision. A Universe with fewer
  Semantic Tables than Table top-K narrows nothing, so a lexical measurement there reads as a cause it is not. What was a
  candidate and what was picked is recorded per answer (§4.7, SLR-I8).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

### 4.5 Retrieval simulation contract

Retrieval computed without running a turn, for auto-tune (§4.4) to measure weights on. Nothing shows it to an
operator (SLR-C17).

#### SLR-C18 · Simulation is pure and equals runtime
- **Applies to**: every retrieval simulation
- **Rule**:
  - **no side effects**: it stores nothing and calls no LLM; pure computation
  - **runtime equivalence**: the top-K it computes equals the set the NL2SQL prompt actually receives for the same
    question, K (K from SLR-I9) and scope; a divergence is a defect
- **Why**: every strategy is deterministic, so the equivalence is achievable.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#apply` · `ExpressionRetriever#explain` · `RetrievalSimulator`
- **Tests**: `RetrievalAutoTunerAppliedWeightsTest` · `RetrievalSimulatorParityTest` · `RetrieverAssemblyParityTest`
<!-- /generated -->

### 4.7 User analysis evidence surface contract

For every answer SQL, the user is shown "the candidates this question received from the Semantic Layer, and which of them
this SQL used" (as 「분석 근거」; display policy slot
`analysisEvidence`). It is that turn's record, seen *after* the answer.

#### SLR-C22 · Analysis evidence separates three stages
- **Applies to**: each answer SQL's analysis evidence
- **Rule**:
  - **candidate**: the semantic tables the agent received as list or schema, and the Expressions and Joins carried in the
    prompt or a GetTableSchema response. A semantic table that became a candidate because the agent read it directly with
    GetTableSchema, not from the list, is shown as looked up
  - **selected**: the semantic tables SCHEMA_LINKING selected, only on turns where that step ran
  - **used**: what that SQL actually touched. Semantic table and column use is judged by the SQL analyzer's first-pass
    references (the same authority as SLR-I10; the agent's vocabulary before rewrite), normalized to semantic names
    (QB-I6), so a physical name the SQL wrote counts for its semantic table. Expression and Join use is judged by the
    structural matcher that sets Gold's expected expressions (SLR-C7), with the names on both sides folded to semantic
    names before they are compared
  - evidence stored with a value interpretation (the Code Mapping conversions the system once made in that SQL) shows
    it as stored; no new evidence carries one, since literals are no longer converted (CM-I13)
  - stage names are spelled as `ui_glossary.md` 「화면 골격의 공통어」 has them
- **Why**: offered, chosen and used are different facts about the turn, each judged by the authority that already
  decides it. Judged on names as written, a physical name would show as a phantom item and the semantic table it
  names as unused.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidence#build` · `SemanticExposure`
- **Tests**: `AnalysisEvidenceTest` · `FirstPassNamesTest`
<!-- /generated -->

#### SLR-C23 · Analysis evidence gives why an item became a candidate, with ranks only
- **Applies to**: each candidate in analysis evidence
- **Rule**:
  - the reason is stated as a fact: the rank of its similarity to the question, or the seed that brought it in by cluster
    expansion (SLR-I12). In a tier that did not narrow (SLR-I1), the fact that everything was a candidate is stated
  - **no scores, ranks only**
- **Why**: a user reads a scale-less score as confidence (why `RetrieveCodeMapping` carries no score to the agent
  either, CM-C14).

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidence#build` · `SemanticExposure#recordSchema`
- **Tests**: `AnalysisEvidenceTest`
<!-- /generated -->

#### SLR-C24 · Analysis evidence never writes "no" for what it does not know
- **Applies to**: the used stage in analysis evidence
- **Rule**: when the SQL could not be analyzed, semantic table use is left out; when it could not be matched, Expression
  and Join use is left out. A semantic table the SQL touched outside the candidates is not dropped; it stays, as used.
- **Why**: an unknown shown as "not used" asserts a fact nobody established.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidence#build`
- **Tests**: `AnalysisEvidenceTest`
<!-- /generated -->

#### SLR-C25 · Analysis evidence is a display-only derivation
- **Applies to**: producing and storing analysis evidence
- **Rule**:
  - the same grade as Query Breakdown's decomposition: its failure never blocks the response (QB-I3), it calls no LLM
    (QB-I4), and it is stored with the message as of generation (QB-I8)
  - it attaches to each response SQL item: use belongs to the item, candidates to the turn
  - it does not replace SLR-I8. It exists only on turns answered with SQL; re-tracing the query used goes through the
    trace's `retrieval` record
- **Why**: a display aid must never cost the user the answer, and failed turns still need their retrieval traced.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidence` · `Nl2sqlSqlItem`
- **Tests**: none
<!-- /generated -->

### 4.8 Per-item view contract (operator)

Reads §4.7's analysis evidence backwards: not one answer's candidates but **in which answers one Semantic Layer item was a
candidate, selected and used**. An operator view of one item, addressable so it can
be pointed to (the same shape as Audit Log). The "agent reference" axis of audit and trace evaluation stands here; Audit
Log does not carry it (AU-I9).

The agent reads it with `ListTables` area `analysisEvidence` (SLR-C42), and the workflow list op (TR-C7) takes one
item as a filter and returns the answers whose records carry it, read from the same records under SLR-C26 and SLR-C27. The
overall view's per-table counts (§4.9) answer how one table fared over a period.

#### SLR-C26 · The per-item view reads what answers recorded and never recomputes
- **Applies to**: the per-item view's data
- **Rule**:
  - when a turn ends, its analysis evidence is written once more as per-item records (the text_store turn slot); the tags
    the view filters by are rows of their own, one per turn and tag, written in the same write — a filter matches a whole
    tag, never a piece of the split text (DL-C1)
  - a record is the Semantic Layer as of then; when an item is later renamed or deleted the record stays as it was, which is
    why it carries the Version
  - it is a display-only derivation: a recording failure never blocks the answer
- **Why**: a recomputation would show today's Semantic Layer, not what the answer received.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceReadService`
- **Tests**: none
<!-- /generated -->

#### SLR-C27 · Items are identified by name and body
- **Applies to**: identifying an item in per-item records
- **Rule**: a semantic table by its semantic name (case folded); an Expression or Join by its body (`expr`, comments
  included) under the comparison key of SLR-I15 — as analysis evidence carries no id. A record carries the body the
  NL2SQL agent surface received as of then, unchanged by a later rename; asking with the registered body or with that
  recorded text finds the same records. Filtering uses the key's hash tag.
- **Why**: a record keeps the item as it was then (SLR-C26).

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceReadService#records` · `AnalysisEvidenceRecorder#fragmentTag` · `AnalysisEvidenceRecorder#modelTag`
- **Tests**: none
<!-- /generated -->

#### SLR-C28 · The view shows an aggregate and records, with Expressions and Joins by co-appearance
- **Applies to**: what the per-item view shows
- **Rule**:
  - aggregate: one semantic table, and the Expressions and Joins that appeared on the same answers — counts of candidate,
    looked up, selected and used, the number of users, and the last use
  - records: one item's answer list — time, user, channel, question, stage, rank, why it became a candidate, Version —
    each leading to that answer's Trace
  - stage names are SLR-C22's; no scores, for SLR-C23's reason
- **Why**: Expression and Join ownership by a semantic table is not in the schema (the scope judgment of decide: SLR-I10
  / SLR-I12 stands in for it), so the aggregate can only show **what appeared on the same answers**.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidence` · `AnalysisEvidenceReadService#records` · `AnalysisEvidenceReadService#summary`
- **Tests**: none
<!-- /generated -->

#### SLR-C29 · Counts are per turn; stage filters are per row
- **Applies to**: the counts and the records list of the per-item view
- **Rule**:
  - counts are per turn: several SQLs of one turn using the same item count as one use
  - the records' total is per answer, and is called answers
  - but one list row is one answer SQL, so a stage condition (used, candidate only) applies **per row**: filtering "used"
    for an item one of an answer's two SQLs used leaves only that SQL's row
- **Why**: per turn is the number a person reads as "how many times was it asked".

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceQueryRepository` · `AnalysisEvidenceReadService#records`
- **Tests**: none
<!-- /generated -->

#### SLR-C30 · Scope is Trace's
- **Applies to**: who sees per-item records and which Universe they belong to
- **Rule**:
  - the question is the user's utterance, so the roles that see Trace see it: a System Admin every Universe's, a Universe
    Admin only their own Universe's. The judgment is Trace's own, reused
  - the ruler is Trace's too: the Universe the utterance answered (TR-I9), not the record's Universe tag
- **Why**: two judgments would let the same utterance show on one screen and go missing on another.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceQueryRepository` · `TraceQueryRepository#appendWorkflowUniverse` · `TraceReadService#readScope`
- **Tests**: none
<!-- /generated -->

#### SLR-C31 · Aggregates count within a cap
- **When**: an aggregate is computed
- **If all**:
  - the turns matching the conditions exceed the cap (2,000)
- **Then**: count only the most recent ones and say so
- **Otherwise**: count them all
- **Also**: to count everything, narrow the period. Where an exact number is needed it is the records list's total, which
  SQL counts.
- **Why**: the exact number already exists in the records list, so the aggregate can stay bounded.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceQueryRepository#findRecent` · `AnalysisEvidenceReadService#summary`
- **Tests**: none
<!-- /generated -->

### 4.9 Overall view contract (operator)

Where §4.8 reads backward from one item, this groups **all answers of a period, with no item picked**, three ways:
frequent questions · query type · Table selection rate.

#### SLR-C32 · The overall view is Trace's Statistics
- **Applies to**: where the overall view lives and where it leads
- **Rule**:
  - it is Trace's Statistics and shares its conditions (period, user, Universe, kind)
  - a number leads to Trace's Workflow under the same conditions; conditions Workflow has no field of its own for
    (question group, exact account) are carried along as removable conditions
- **Why**: it counts the same utterances as Workflow and Session, over a period.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SLR-C33 · Statistics reads §4.8's records and shares its limits
- **Applies to**: the answer aggregates of Statistics
- **Rule**: only answers that left analysis evidence (turns answered with SQL) are counted; a turn that ended without SQL or
  whose execution failed has no record and is in no group (question counts are counted separately, SLR-C38). The cap
  (SLR-C31) and scope (SLR-C30) are §4.8's.
- **Why**: they are the same records.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#overview` · `AnalysisEvidenceQueryRepository#findRecent` · `AnalysisEvidenceReadService#MAX_SCAN` · `TraceReadService#readScope`
- **Tests**: none
<!-- /generated -->

#### SLR-C34 · A turn's shape is fixed when it is recorded
- **Applies to**: the query type and question group of a turn
- **Rule**: the record also carries the turn's query type and question-group key; the representative is the first SQL that
  has a breakdown. A record written before shapes were recorded counts as pre-record and groups by question sentence; it is
  not recomputed.
- **Why**: Query Breakdown is not kept in the record, so it cannot be counted again later.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#TYPE_UNRECORDED` · `QuestionShape#representativeIndex`
- **Tests**: none
<!-- /generated -->

#### SLR-C35 · Query type is the SQL's shape
- **Applies to**: classifying an answer's query type from its breakdown's slots
- **Evaluation**: first matching row, top to bottom

| # | Condition | classify |
|---|---|---|
| 1 | no breakdown | undeterminable |
| 2 | the SQL has a window, CTE, subquery or set operation | composite |
| 3 | ordering key **and** row limit | ranking / Top N |
| 4 | classification key | per-X aggregate |
| 5 | metrics only | single-value lookup |
| 6 | otherwise | list lookup (no aggregate) |

- **Order**: decide: the precedence above / another (e.g. a classification key wins over ordering and limit).
- **Also**: skipped rows (OFFSET), odd limits and set-aside conditions alone do not make it composite. It looks at
  neither an LLM nor the question sentence. It cannot tell the question's meaning (cause,
  interpretation): the same shape is the same type.
- **Why**: so counting again gives the same result.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown` · `QuestionShape#classify`
- **Tests**: `QuestionShapeTest`
<!-- /generated -->

#### SLR-C36 · The same question is the same breakdown slots and the same semantic tables
- **Applies to**: grouping answers into question groups
- **Rule**:
  - compared: each metric's function and source column, each condition's column and operator, classification and ordering
    keys, whether a row limit exists, and the semantic tables used, all by semantic name (QB-I6)
  - **dropped: values, aliases, table qualifiers, listing order, the size of the row limit**
  - an answer with no breakdown groups by its sentence (whitespace and case folded)
  - a group's representative question is its most frequent sentence
- **Why**: the dropped slots are where the LLM writes the same question differently each time; kept, one question would
  split into many groups. The price is that "Seoul sales" and "Busan sales" are one group (the same question's form).

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService` · `QuestionShape#groupKey` · `QuestionShape#textKey`
- **Tests**: `QuestionShapeTest`
<!-- /generated -->

#### SLR-C37 · Account is a condition, not a separate view
- **Applies to**: viewing Statistics by account
- **Rule**: viewing by account is viewing the three groupings again under that account. The account condition is exactly
  that one id. The "accounts" a group counts are accounts, not people.
- **Why**: with shared department accounts one account is a department, and a partial match would bring `finance_team2`
  along with `finance`.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#overview` · `AnalysisEvidenceQueryRepository#countQuestions`
- **Tests**: none
<!-- /generated -->

#### SLR-C38 · How much an account asked is counted from utterances, not records
- **Applies to**: question counts and the account list
- **Rule**:
  - they are counted from utterance rows: questions · of those, answered with SQL (has a record) · ended in error
  - a question is what a user typed (chat, API) or had an outside agent ask over MCP (MSF-ID14). Unless a channel is
    chosen, test, console conversation and report turns are not counted;
    the answer aggregates likewise
  - query type and Starter Question conditions belong to answers and do not apply to question counts
  - the account list is the one before an account is chosen
- **Why**: records exist only on turns answered with SQL; counted from them alone, questions that ended without SQL or in
  an error would be missed, and an account that asked only those would vanish from the list.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#overview` · `AnalysisEvidenceQueryRepository#CHANNEL_QUESTIONS` · `AnalysisEvidenceQueryRepository#countQuestions`
- **Tests**: none
<!-- /generated -->

#### SLR-C39 · Channel is filtered on the utterance row
- **Applies to**: the channel condition of Statistics and of §4.8
- **Rule**:
  - channel is filtered on the utterance row (entry type, whether a session exists), not on the record — in §4.8 too
  - §4.8 with no channel does not filter (tests included); Statistics' default is "user questions". Going from here to
    §4.8 carries period, Universe, channel and account (exactly that id), so both count the same thing
  - going to Trace carries the same conditions plus the question group. The group key is also written in the record's tag,
    so Trace filters one group as is (an answer with no group key, and a pre-record turn, are found by sentence). Trace
    has no conditions of its own for these; only what was carried shows, and it can be removed
- **Why**: the record's channel is an execution-state value (Eval is `TEST`) that does not match the entry type a
  person picks, and question counts include utterances that have no record.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceQueryRepository#appendChannel` · `AnalysisEvidenceRecorder#groupTag`
- **Tests**: none
<!-- /generated -->

#### SLR-C40 · One Universe ruler for every number in Statistics
- **Applies to**: the Universe condition of Statistics
- **Rule**: every number is filtered by the Universe the utterance answered (the same ruler as §4.8 and Trace, TR-I9).
  Question counts include utterances without records, so only the utterance row's Universe can filter them, and the answer
  aggregates use the same ruler. Starter Question and gold case are matched in the Universe written in the record (where
  the question came in).
- **Why**: on different rulers, Statistics' question and answer counts would cover different ranges ("more answers than
  questions").

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#gold` · `AnalysisEvidenceOverviewService#starterTexts` · `TraceQueryRepository#appendWorkflowUniverse`
- **Tests**: none
<!-- /generated -->

#### SLR-C41 · Starter Questions are recognized by sentence only
- **Applies to**: marking and excluding Starter Questions, and gold-case presence
- **Rule**:
  - a Starter Question the person sends is the same record as a typed question (SQ-I2), so a turn is marked only when its sentence
    equals a Starter Question of that turn's Universe
  - choosing exclusion removes that turn from every count it was in
  - gold-case presence is matched only by an equal sentence in the same Universe
  - when it cannot be read, the gold-case answer is left blank, never written as "none"
- **Why**: the record holds nothing else that tells a sent Starter Question from a typed one.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceOverviewService#gold` · `AnalysisEvidenceOverviewService#starterTexts` · `GoldEvalCaseLookupService#byQuestion`
- **Tests**: none
<!-- /generated -->

#### SLR-C42 · The per-item view is read through the agent's read tool
- **Applies to**: the per-item view's aggregate and records (SLR-C28) wherever a person or an agent reads them
- **Rule**:
  - the Analysis Evidence screen and the operator tools read them through `ListTables` area `analysisEvidence`, views `summary` and
    `records`; no tool answers the screen alone. A view answers what the screen's own request answers for the same
    person: the answers asked in the person's own Universe, System Admin included, and whether the person may read other
    people's answers is decided as on the screen
  - it is open to the roles that open the screen, an Auditor included
  - a date that is not an ISO date, a kind that is not M, E or J and a page size outside 1 to 200 are refused before the
    request, naming the value that failed; no argument names a Universe
- **Why**: the per-item view is the evidence for refining the Semantic Layer, which is the agent's work as much as an
  operator's, and one computation behind both doors keeps their counts alike.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnalysisEvidenceSettingArea` · `AnalysisEvidenceViews`
- **Tests**: `AnalysisEvidenceViewsTest`
<!-- /generated -->

## 5. Intended asymmetries

#### SLR-A1 · Semantic table and Expression miss costs differ
- **Applies to**: the steps on top of the shared retrieval infrastructure
- **Rule**: semantic table = retrieval → LLM judgment (SLR-I3); Expression = retrieval-only (SLR-I4) — never an LLM
  generation step.
- **Why**: it comes from NL2SQL's nature: an agent cannot succeed on a wrong table, but can go around an unshown
  Expression with raw SQL.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#apply` · `GetTableSchemaHandler` · `TableRetrievalApplier#narrow`
- **Tests**: none
<!-- /generated -->

#### SLR-A2 · The column stage has no retrieval
- **Applies to**: exposing a selected semantic table's columns
- **Rule**: every INCLUDED column of a selected semantic table is inlined in the prompt. A permanent invariant (§6).
- **Why**: four grounds.
  - **INCLUDED is already noise curation.** EXCLUDED is the operator's explicit "noise for NL2SQL", so every INCLUDED
    column left is meant for the agent; filtering it again by retrieval doubly negates curation.
  - **A column miss has no way around**, unlike an Expression's. An unseen column cannot appear in SQL: with `amount`
    visible and `currency` hidden, currency conversion is inferred wrongly or left out, breaking SQL correctness.
  - **Wide-table explosion goes through EXCLUDED.** Tens to hundreds of columns is not a normal operating assumption; when
    it happens, the operator trims noise columns with EXCLUDED, curation's normal path, not automatic hiding by retrieval —
    the same spirit as description enrichment through the operator tools.
  - **A column is read by its siblings.** An opaque name such as `T002M235` is grounded to its meaning mostly by the
    names beside it, and with the siblings hidden that grounding nearly vanishes. Returning a few of a table's columns
    would remove the context that makes those few legible — in exactly the coded-schema deployments quvi sells into.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetTableSchemaHandler` · `SemanticSchemaBuilder`
- **Tests**: none
<!-- /generated -->

#### SLR-A3 · Expansion rules bind seeds only
- **Applies to**: SLR-I12 and SLR-I13
- **Rule**: a neighbor's degree is not looked at, and a neighbor is not expanded again.
- **Why**: made symmetric — neighbors expanded too, or their degree measured too — it becomes 2-hop or the rule loses its
  direction. Expansion answers a **directed question**, "what else does using this subject table need", so an asymmetric
  rule is natural.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClusterExpansion#expand` · `TableRetrievalApplier#narrow`
- **Tests**: `ClusterExpansionTest`
<!-- /generated -->

#### SLR-A4 · Scale tiers are independent per stage
- **Applies to**: SLR-I1
- **Rule**: the semantic table and Expression stages each have their own tier split; one entering the large tier does
  not take the other along.
- **Why**: a catalog can have few semantic tables and many Expressions, or the reverse.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionRetrievalApplier#apply` · `SettingService#resolveExpressionTopK` · `SettingService#resolveTableTopK` · `TableRetrievalApplier#narrow`
- **Tests**: `ExpressionRetrievalApplierTest`
<!-- /generated -->

#### SLR-A5 · External retrieval infrastructure is avoided, algorithm diversity encouraged
- **Applies to**: SLR-I2 vs SLR-I5
- **Rule**: external libraries and vector dbs are avoided, yet the more kinds of algorithm the better. Diversity comes from
  our own implementations, added freely within what can be expressed without external dependency.
- **Why**: what is avoided is a dependency, not an approach.

<!-- generated: spec-links — do not edit -->
- **Code**: `BM25Scorer` · `ExpressionRetrieverLoader` · `SimilarityStrategy` · `TableRetrieverLoader`
- **Tests**: none
<!-- /generated -->

#### SLR-A6 · Retrieval not confirming is quvi-data's principle, not this domain's alone
- **Applies to**: every retrieval point in quvi-data
- **Rule**: Code Mapping's retriever, on the same similarity strategy interface (SLR-C5), narrows too: it returns
  candidates and the agent picks (CM-I13). No retrieval point writes its top-1 into a statement or a decision on its
  own. A new retrieval point follows the same order (ADR 0159 §5).
- **Why**: Code Mapping once wrote its top-1 into the SQL, on the reasoning that one literal word against short names
  is where lexical beats an LLM. A top-1 that was not what the user meant silently swapped the target and the
  statement ran, while letting the agent pick from candidates costs almost nothing extra and is far more accurate
  (ADR `fjeyzg`).

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeRetriever` · `RetrieveCodeMappingHandler` · `SimilarityStrategy`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Expansion of 2 hops or more.** With one hub, 2-hop reaches practically the whole graph, and enterprise schemas rarely
  lack hubs. It also contradicts SLR-I13, blocking a hub's neighbors when the hub is a seed and opening the same set when it
  enters as a neighbor. Closed by rule, not left to measurement.
- **Partial take of a hub's neighbors.** Choosing some neighbors by query score cuts the score-0 bridge table first and
  brings back what SLR-I12 fixes. Choosing by lowest degree has no defect but waits until its need is measured.
- **Retrieval at the column stage.** SLR-A2 is a *permanent invariant*: "not done", not "not done yet". Revisited only if
  wide-table operating patterns change fundamentally.
- **External vector db infrastructure.** Closed by SLR-I2 while retrieval only prunes. Reopening needs eval proof that
  lexical recall falls short and that in-process strategies cannot fix it.
- **Vector embedding retrieval as an algorithm.** Separate: an in-process embedding strategy is not barred by SLR-I2.
  Retrieval starts on stdlib and collection statistics; a vector strategy is considered only when eval recall falls short,
  and this spec is updated then.
- **Turning the Semantic Layer into a customer-specific SLM weight substrate** (weight consolidation instead of retrieval
  lookup): a frontier decision outside this domain.
- **Concrete algorithms, hyperparameters, auto-tune's search strategy.** This spec fixes only how they are decided (§4.4).
  Algorithm combination and K, weight grid and search method (coordinate descent, grid, adaptive refinement, random
  search), epochs, and how many weights are tuned are plan and code decisions that change with eval data.

## Appendix

### Open questions

- **SLR-I1 — should semantic table narrowing move in front of SQL_AGENT?** Narrowing runs only inside SCHEMA_LINKING,
  which is off by default, so a default deployment in the large tier hands SQL_AGENT the whole semantic table list.
  Moving narrowing ahead of SQL_AGENT would change default behavior; it waits on measuring what the whole list costs
  there (SLR-I5, SLR-I9).
- **SLR-C28 — which rule's scope judgment stands in for semantic table ownership?** The source named "I12", but the
  ownership limit and scope judgment are in SLR-I10; SLR-I12 is cluster narrowing.
- **SLR-C35 — which query type wins when a breakdown fits several?** The kinds were listed without precedence. The
  table's order (composite, ranking / Top N, per-X aggregate, single-value, list) is what the code does today.
- **A retrieval auto-tune loop for the agent.** Nothing shows auto-tune's measurement (SLR-C17), and the Proposal is applied
  by the server after a merge (SLR-C16). An operator tool that tunes would compose with an Eval Run into a Semantic Layer
  improvement loop (tune, then an outside agent's Eval Run measures the pass rate, then keep or revert the Branch).
  Against: (1) the operator tools grow by one more, (2) the high-stakes risk of the agent running a heavy,
  Branch-mutating op on its own, (3) unproven composition value. Branch isolation and revert are the same either way.
