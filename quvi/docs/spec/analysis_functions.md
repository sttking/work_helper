# Analysis Functions — Business Intent

> ID prefix: AF
> Related: ADR [`q4zt8n`](../adr/q4zt8n-computation-on-a-stored-result-is-a-table-function-in-assembly-sql.md)
>   (a computation on a stored result is a table function in Assembly SQL),
>   [`x8k3vn`](../adr/x8k3vn-the-agent-sandbox-is-removed-sql-and-system-functions-do-the-analysis.md)
>   (SQL and system functions do the analysis);
>   [`federation.md`](federation.md) (the substrate the functions run on and the assembly statement that calls them).

## 1. Purpose / Why

An enterprise does not swap its DBMS for the latest one because an analysis would like a function it does not have,
and the substrate itself is pinned to an old engine for air-gapped hosts. So a normality test, a regression, a
logistic fit or a correlation is written by the agent in SQL, and the system supplies **only the operation no SQL on
that engine can express**, as a function the SQL calls: a distribution function, an iterative fit. A function fills a
gap; it never packages an analysis (AF-I1, AF-A1).

How an agent learns to call them is not this spec's: it is the product skill `Analysis Functions`, pulled with `Skill` when a
question needs a p-value, a fit or a cluster.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| supply | Provide a function to the agent's SQL on the substrate (AF-I1). |
| compute | Run a function's one operation on a stored result and produce its value or rows. |
| store | Keep the rows a function computed as a new load of this Query Scope (AF-I2). |
| refuse | Do not compute, and give the agent the reason as an execution error to correct (AF-I2). |

### Other terms

- **system function**: a function the system provides to SQL on the substrate. It computes one operation and returns
  its value or its rows.
- **distribution function**: the normal, t, χ² and F distribution functions and their inverses.
- **fit function**: a table function that estimates a model from a stored result and returns its parameters as rows.
  Four exist: logistic regression, multiple linear regression, Cox proportional hazards and k-means.
- **substrate**: the embedded DuckDB inside the quvi-data JVM where federation joins (`federation.md`).

## 3. Invariants

#### AF-I1 · A system function supplies only what the engine cannot compute; the analysis stays in the agent's SQL
- **Applies to**: functions the system provides to SQL on the substrate
- **Rule**:
  - the system provides a function only for an operation that no SQL on the engine can express as a bounded statement:
    - a special function the engine lacks: the normal, t, χ² and F distribution functions and their inverses, which a
      p-value, an interval or a test's verdict needs (DuckDB 1.0 has none of them, not even `erf`);
    - a fit that only converges, or whose solve has no bounded SQL form: the coefficients of a logistic regression, of a
      Cox proportional hazards model and of a multiple linear regression (any number of x), each with its standard
      errors, and the centers of a k-means clustering.
  - each function computes that one operation and returns its value or its rows (a regression or Cox fit returns one
    row per term: coefficient, standard error; a clustering returns one row per cluster and variable: the center, with
    the cluster's size). It does not split periods, hold out, score subjects, assign a row to a cluster, forecast, rank,
    pick a top N, apply refusal thresholds or write a sentence. Those are the agent's SQL: a probability is
    `1/(1+exp(-z))` over the returned coefficients, a holdout is a `WHERE` on the period, a cluster is the nearest
    center, an autoregressive forecast is the coefficients applied to the last values, a ranking is `ORDER BY … LIMIT`.
  - what the engine already has, the agent uses directly and the system adds nothing: the linear regression aggregates
    (`regr_slope`, `regr_intercept`, `regr_r2`), `corr`, `skewness`, `kurtosis`, quantiles, the sums and differences of
    a change breakdown, and the window functions: a Kaplan–Meier curve, a moving average, the lagged columns of an
    autoregression, a z-score or an IQR outlier test.
  - the safeguards of an analysis (time-split holdout, events per factor, excluding masked columns, "exploratory, not
    causal") are the product skill `Analysis Functions`'s and 「데이터 분석·예측」's instructions to the agent, not code in a
    function.
- **Why**: a function is a gap the DBMS leaves, not a place to hide an analysis. Whether the customer's engine computes a
  CDF is a property of the engine, and the customer cannot change it; how this question splits, scores and ranks is a
  property of the question, and the agent writes it. Packaged into a function, the method is invisible to the reviewer
  and to Trajectory, cannot bend to a question it was not written for, and repeats what SQL already does. Left out, the
  one step SQL cannot reach is what made the whole analysis hundreds of lines: a logistic regression written in DuckDB
  1.0 SQL is a recursive-CTE Newton iteration that matched the vetted code to four decimals but read as unreviewable;
  with the fit supplied, the rest is a few short statements. What a method needs beyond these fits (a tree, ARIMA) is
  not in the system: the agent says it cannot, and a function is added when a request for it shows up.

<!-- generated: spec-links — do not edit -->
- **Code**: `CoxFit#fit` · `KMeansFit#fit` · `LinearFit#fit` · `LogisticFit#fit` · `SubstrateFunctions#install`
- **Tests**: `AssemblyAnalysisFunctionsTest` · `AssemblyFunctionsTest` · `SubstrateFunctionsTest`
<!-- /generated -->

#### AF-I2 · A fit function stands in FROM and is computed before the statement runs, on a stored result
- **Applies to**: a call to a fit function in an assembly statement
- **Rule**:
  - a function that returns rows (the fit) stands in FROM. Before the statement runs the system computes it, stores its
    rows as a new load of this Query Scope and puts that load's name in the call's place. Its input is a load or a SELECT
    over loads, so a holdout is that SELECT's `WHERE`. That SELECT may also read a name that a `WITH` enclosing the call
    defines over loads. A call in an extraction (`load=true`) is refused.
  - a function refuses an argument whose column is masked from general users, judged by its lineage's physical column
    or by its own name: what it returns carries no lineage back to the masked value. Its own failure (no convergence,
    perfect separation, linearly dependent x, too few rows or events) returns to the agent as an execution error,
    self-correction input (FED-I3).
  - the functions live on the substrate, the one engine the system controls. A one-source question that needs one
    stores its result with `load` first and calls it in assembly (FED-A6); where the source DBMS has the operation
    itself, the agent may call it there in that dialect (FED-I3).
- **Why**: a fit is computed by the system and not by SQL, so it needs an input the system holds: a stored result of this
  question, which also carries the lineage the masking judgment reads. Computing it before the statement runs lets the
  agent's SQL read the parameters like any table. A masked column's value would otherwise leave the masking through the
  fit's output.

<!-- generated: spec-links — do not edit -->
- **Code**: `AssemblyFunctions#expand`
- **Tests**: `AssemblyAnalysisFunctionsTest`
<!-- /generated -->

## 4. Intended asymmetries

#### AF-A1 · A repeated analysis is not packaged into a function
- **Applies to**: the system's functions (AF-I1)
- **Rule**: from code alone, "the agent writes the same holdout, scoring and ranking every time; why not one function
  for the whole prediction?" It is intended. Only the operation the engine cannot express is a function; the steps
  around it stay in the agent's SQL even when they repeat across questions.
- **Why**: a step SQL can write is one the system can read before running and the reviewer can read after (FED-I18).
  Packaging it gains brevity and loses that, together with the freedom to change a step for one question. The rule
  for a new function is the gap, not the length: a missing operation becomes a function when no SQL on the engine can
  express it, and an analysis that is merely long becomes guidance in the product skill.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Out of scope

- **Which analysis a question needs and how the answer is worded.** The product skill 「데이터 분석·예측」 routes an
  analysis question to the data agent and sets what the answer says; this spec owns only what the functions compute.
- **The document functions.** `DOCUMENT_SEARCH` and `DOCUMENT_READ` are not system functions of this kind: they fill no
  gap in the engine, they answer from the Documents' entries and the customer DB, and they are owned by `document.md`
  (DOC-C1, DOC-C3).
- **Methods beyond the four fits** (decision trees, random forests, ARIMA, exponential smoothing). The agent says it
  cannot (AF-I1).

## Appendix

### Open questions

- **Do the fit functions run only on the substrate?** A fit needs a stored result today (AF-I2), so a one-source
  question moves its modeling rows to the substrate first. Whether a function should instead expand into the source
  DBMS's own dialect is undecided.
