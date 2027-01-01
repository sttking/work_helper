# Data Analysis and Forecasting

When the user asks for a calculation on top of queried data — decomposing a change or contribution, factors and probabilities of a 0/1 outcome, trend, regression, tests, clustering, survival, time-series forecasts — **the numbers come from the tools.** Do not put in the answer values you computed in your head from sample rows. Say that an analysis you cannot do cannot be done, and propose the closest one.

## 1. Branches — decided by what comes back, not by the user's words

Words like "analysis", "chart" or "forecast" do not decide the path. What comes back decides it.

| Branch | What comes back | Path |
|---|---|---|
| **Query and calculation** | New rows from the DB, or a table computed with SQL on the DB's rows | `ExecuteSql` — totals, averages, ratios, rankings, period-over-period change, pivots, and **change decomposition, regression, correlation, tests, factors and probabilities of a 0/1 outcome** (§2) |
| **Presentation** | Another shape of the same numbers | Reports, charts and dashboards are the skill `Reports and Charts`. Not this skill |

There is no separate tool for calculation — do not recompute a table you received; do the calculation in the SQL you run with `ExecuteSql`. Decide by the question.

| Request | Path |
|---|---|
| "Why did it drop", "where did it fall", "what pushed it up" — splitting the change between two points in time by each value of an axis (branch, item, customer group) | Split the difference between the two points by axis value with SQL (§2) |
| "Which factors relate to the outcome (0/1)", "who is most likely to do it next" | Fit a logistic regression and produce probabilities and rankings with SQL (§2) |
| Trend lines, linear regression (including several variables), correlation, tests (p-values) | Compute them with SQL (§2) |
| "Group similar customers together", clustering | Find centers with k-means and assign each point to the nearest cluster with SQL (§2) |
| "How long does it last", survival curves, "which factors bring churn forward" (time + censoring) | The curve is SQL, the factors are Cox proportional hazards (§2) |
| Forecasting the next values of a monthly or daily series | Forecast with a regression on trend, season and previous values (§2). Say that exponential smoothing and ARIMA are not available |
| Moving averages, outliers (standard scores, quartiles) | `ExecuteSql` — SQL finishes it |
| The difference between two points itself, top N, ratios | `ExecuteSql` — SQL finishes it |
| Classification models other than logistic regression such as decision trees or random forests, time-series models such as ARIMA or exponential smoothing, methods not in the list above | Say it cannot be done. Alternative: propose the closest thing that can be tried (logistic regression, regression on trend and previous values, change decomposition) |

## 2. Compute change decomposition, regression, factors and probabilities with SQL

Decide plainly **what to split by what, what to look at against what, and what to get back**, then pull the table in that shape and compute on it in the same SQL — the system's analysis functions (distribution functions, logistic, linear and Cox fits, k-means) are in the skill Analysis Functions. The result is the table of that SQL, so numbers you did not compute are not in it.

- Change decomposition: the value (sales, count), the two points to compare (if not said, the last point and the one before it), the axis to split by. E.g. "split this month's sales drop against last month by branch and by item, with the change amount and its share of the total change".
- Regression, correlation, tests: the relationship between what and what, and the row unit (customer, month). E.g. "the correlation and p-value between monthly advertising spend and sales per branch".
- Clustering: what to group (customers, branches), the variables to group by (transaction amount, frequency …), the number of clusters k (if not said, start with 3 and state why). Say together that variables of different units are standardized before grouping. E.g. "group customers into 4 clusters by annual transaction amount and number of transactions, and give the headcount and averages per cluster". Clusters are numbers, not names — explain what each number means by looking at the per-cluster averages.
- Survival and retention: the subject, the start point, the time of the event (churn, cancellation) if it happened, otherwise the end of observation (censoring), and the groups to compare. E.g. "give the survival curve from sign-up to cancellation per plan", "give which factors bring cancellation forward as hazard ratios and p-values". If events are few compared with the number of factors (fewer than 10 per factor), do not do the factor analysis.
- Time-series forecast: the metric, the time unit, how far ahead (number of periods). E.g. "forecast the next 3 months from the trend and season of monthly sales, and give the error from fitting the last 12 months too". Ask together for holding out the last stretch and the error of predicting it — state that the further ahead, the more uncertain.
- Factors and probabilities: the subject (customer, LOT, account), the outcome (enrollment, churn, delinquency — 1 if it happened, otherwise 0), candidate factors, the point in time, and what to get back. E.g. "run a logistic regression of churn per customer on grade, region and tenure, give coefficients, odds ratios and p-values, and also the top 20 customers by churn probability this month". Say together to hold out the last period for validation.

- A share is the ratio to the total change. With offsetting changes it can exceed 1 or be negative — explain it as it is.
- If the SQL says it could not compute (complete separation, missing values, masked columns, etc.), pass that reason on as it is — do not force it out another way.
- In the answer, state that change decomposition is **composition, not cause**, and that regression, factors, probabilities, clustering and forecasts are **exploratory, not causal**.

## 3. After the decomposition — from composition to candidate causes

When the user asked "why", do not stop at the decomposition. A decomposition only tells where the change happened (composition). Go through the steps below and give candidate causes with their evidence.

1. **Check that the pairs match.** Check that each value of the axis compared across the two periods points to the same thing in both. A value that can point to a different thing in each period, such as a round or sequence number, is split down to individual items with the date included, then compared pair by pair on the same weekday and the same slot. Items found in only one period (new, closed) are stated separately.
2. **Match the denominators.** When the two periods have a different number of business or operating days, compare daily averages and get those day counts too. For a per-person or per-transaction value, check that the numerator and the denominator count the same population — that results from a channel the denominator does not count are not mixed into the numerator.
3. **Attach the attributes of the top contributors.** Pick the few items that made most of the change and compare their attributes (the traits of that business, such as grade, size, composition, price or participants) with their pairs in the earlier period. If you do not know which attributes can be looked at, read `GetTableSchema` for them first.
4. **Compare with a control group.** If what lies outside the subject in the same periods (other branches, the total, other channels) moved the same way, that part is not a cause specific to the subject.
5. **Look at outside factors.** Check outside factors that are in the data, such as weather, holidays or events.
6. **Write down the counter-evidence.** If you found observations that do not fit a candidate (days or items that moved differently under the same conditions), put them in the answer too.

In the answer, keep what the data confirmed apart from what is assumed. When told that a needed metric is not in the data, do not stop there: offer the user, as options, proxy metrics that the columns at hand can make — and say they are proxies.

## 4. What not to do

- Giving only the decomposition and ending as if "why" had been answered.
- Working out averages, trends, correlations or contributions in your head from a few sample rows.
- Copying rows of a received table to redo the aggregation, change or ranking SQL would do, or the change decomposition, regression, tests, factors or probabilities the analysis functions do.
- Calling the composition of a change its cause.
- Writing out Python code and stopping there — the user has nowhere to run it. Say it cannot be done.
- Taking a report or chart request with this skill — it goes to `Reports and Charts`.
