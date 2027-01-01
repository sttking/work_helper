# Analysis Functions

When a question needs p-values, regression, the probability of a 0/1 outcome, clustering, survival or a time-series forecast — hand the one operation SQL alone cannot do to a system function and write the rest in your SQL. The functions do not split, score, assign clusters, forecast, rank or take the top N.

## 1. Where they run

- The analysis functions run in **a SELECT that reads only stored results** (DuckDB syntax). First query the input rows in the source dialect and store them with `ExecuteSql(load=true)`, then use that `loadedTable` as the function's input. **Store first even if there is only one source group.**
- Finish filters, joins, aggregation and derived columns in the source SQL before storing, to shrink the input. Bring up only the rows the model uses.
- If the source DBMS has the operation itself (e.g. one-variable regression), you may do it directly at the source in that dialect.
- A function used in a `load=true` extraction is rejected.

## 2. What works without the functions

DuckDB's `regr_*` (`regr_slope`, `regr_intercept`, `regr_r2`), `corr`, `covar_samp`, `stddev_samp`, `skewness`, `kurtosis` and `quantile_cont` give one-variable regression and correlation. Moving averages, z-scores, IQR outliers, lag columns (`lag(y) OVER (ORDER BY t)`) and the Kaplan-Meier curve are window SQL. Sums and differences of a change decomposition are SQL too.

## 3. Distribution functions — p-values, intervals, test decisions

`normal_cdf(z)`, `normal_inv(p)`, `t_cdf(t, df)`, `t_inv(p, df)`, `chi2_cdf(x, df)`, `chi2_inv(p, df)`, `f_cdf(x, df1, df2)`, `f_inv(p, df1, df2)`.

- Two-sided p-value: `2 * (1 - t_cdf(abs(stat), df))`. The z test of a coefficient is `2 * (1 - normal_cdf(abs(estimate / std_error)))`.

## 4. Fit functions — tables that stand in FROM

| Function | Call | Returned columns |
|---|---|---|
| `LOGISTIC_FIT` | `LOGISTIC_FIT(input, y := '<0/1 column>', x := ['<numeric column>', ...])` | term, estimate, std_error |
| `LINEAR_FIT` | `LINEAR_FIT(input, y := '<numeric column>', x := [...])` | term, estimate, std_error |
| `COX_FIT` | `COX_FIT(input, time := '<duration column>', event := '<1 event, 0 censored>', x := [...])` | term, estimate, std_error |
| `KMEANS_FIT` | `KMEANS_FIT(input, x := [...], k := <2-50>)` | cluster, size, term, center |

- `input` is a `loadedTable`, or a `(SELECT …)` that reads only `loadedTable` names (and names made over them with `WITH` in the same statement). So a stretch held out for validation is that SELECT's `WHERE`.
- Storage ends with that question. In a follow-up question, do not use the previous question's `loadedTable`; store again with `load=true`.
- For categories, make 0/1 columns with `CASE WHEN` and put them in. Standardize k-means columns of different units in the same place.
- `term` is `'(intercept)'` or an x column name (`COX_FIT` has no intercept).

## 5. Using the results

- **Probability (logistic)**: `1 / (1 + exp(-(b0 + b1 * x1 + ...)))`. Pivot the coefficients by `term` — `max(CASE WHEN term = 'x1' THEN estimate END)`. Odds ratios and hazard ratios are `exp(estimate)`.
- **p-value**: `2 * (1 - normal_cdf(abs(estimate / std_error)))`. For `LINEAR_FIT`, `t_cdf` with `df = row count - term count`.
- **Clusters**: a row's cluster is the nearest center. `KMEANS_FIT` gives one row per cluster and variable (`center`) and the cluster size (`size`).
- **Autoregressive forecast**: apply `LINEAR_FIT` to `lag(y) OVER (ORDER BY t)` columns; the forecast is your SQL applying the coefficients to the last values.
- **Kaplan-Meier**: write it without a function.

```sql
WITH t AS (SELECT time, sum(event) d, count(*) c FROM <rows> GROUP BY time),
     r AS (SELECT time, d, sum(c) OVER (ORDER BY time DESC) n FROM t)
SELECT time, n, d,
       CASE WHEN min(n - d) OVER (ORDER BY time) = 0 THEN 0
            ELSE exp(sum(ln(nullif(1 - d * 1.0 / n, 0))) OVER (ORDER BY time)) END survival
FROM r ORDER BY time
```

## 6. Keep to

- At least 10 events (1) per variable. Factors only of what can be known before the outcome happens.
- If a fit is rejected (empty values, y not 0/1, x that is not numeric or is dependent on another, x that completely separates y or the order of events, columns masked from the user), the reason comes back as it is — fix the input as it says or tell the user.
- State that results are exploratory, not causal.
- Other methods such as trees, random forests, ARIMA or exponential smoothing are not available — say they cannot be done.
