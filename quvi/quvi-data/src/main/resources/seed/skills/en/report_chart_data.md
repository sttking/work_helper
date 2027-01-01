# Reports and Charts

When the user asks for a report, chart, dashboard, graph or screen, **you draw it yourself** with whatever your own client offers (an artifact, a canvas, a page, a file) — this server does not host or render it. The server's part is the data: register it as a Data Endpoint and have the screen read its rows from there. Do not copy rows into the conversation or into the document.

## 1. Steps

1. **Get the data.** Look at `ListTables` and `GetTableSchema` for the table you need and write a SELECT with `ExecuteSql`. Get a table **aggregated** for the chart — one row per tick of the axis (sales per month, count per branch). Do not fetch thousands of rows and sum them on the screen. Do not invent values the user did not say (year, period, department, code) — if the conversation cannot settle them either, ask the user.
2. **Register a Data Endpoint.** A report runs the same SQL again later, and viewers change values to look at it. So among the filter values in WHERE, codes picked from a list are not frozen as literals even when the user said them — replace that spot in the SELECT you ran with `'{{name}}'` and register it with `CreateDataEndpoint(question, sql, parameters)`. Dates and periods the user pinned down are the same (`DATE`, `DATE_RANGE`). `default` is the value the user said. The `values` of a `STRING_ENUM` use only values queried from that column with `ExecuteSql` — if you could not query them, do not declare that filter and leave it as a literal. SQL with no value to change, or with only relative periods such as "this month" or "the last 3 months", is registered with `CreateDataEndpoint(question, sql)` — the server turns a relative period into a date it recomputes every time. The response's `endpointId`, `columns` and `sampleRows` are the grounds for writing code — check column names and the shape of values here. If `largeResult: true`, narrow the SELECT (filter, aggregate) and register again. If each chart needs a different table, make several endpoints.
3. **Read the rows.** The screen gets its rows with `ReadDataEndpoint(endpointId, params?)` each time it needs the latest ones: the SQL runs again as the user, nothing is cached, and a SQL that no longer runs is an error, never an empty result. The rows are masked as the user's own access allows — show them as they come.
4. **Answer.** Say what you drew (which data and period, how many charts). Do not copy the numbers of the rows into the answer; for a number in your sentence, use `MakeDataResponse`. `endpointId` is not for the user to choose, so do not put it in the answer.

## 2. Reading data

- Use column names exactly as `columns[].name` — do not guess.
- **Totals, averages and counts are aggregated in SQL.** Keep an endpoint that returns that value and read its one row. The rows a screen received may be only the first part, so their sum is not the total.
- **Do not copy row values into the document's text.** Numbers in a summary line are written from the values the screen read.

## 3. What not to do

- Receiving rows in the conversation and hard-coding them into the screen — a Data Endpoint does that. The first rows `ExecuteSql` returns are only a sample, so do not copy those rows onto the page.
- Putting in numbers without a query, or making a report when there is no data — ask first.
