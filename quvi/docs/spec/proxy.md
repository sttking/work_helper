# Proxy Transport — Business Intent

> ID prefix: PX
> Related: [`db_connection.md`](db_connection.md) (transport as an axis, reachability) ·
>   [`access_shaping.md`](access_shaping.md) (placeholders the gateway fills) ·
>   [`egress_transport.md`](egress_transport.md) (TLS of the outbound call) ·
>   ADR [0046](../adr/0046-sql-result-carrier-source-type-and-custom-wire-cutover.md) (three endpoints, carrier cutover).

## 1. Purpose / Why

quvi-data runs the SQL it generates on the customer DB, but it cannot assume a direct JDBC connection everywhere. A site
may have one or more of: network separation or gateway policy that keeps quvi-data off the DB; data reachable only
through site-specific view functions or a catalog (`get_acct_info(...)`); queries allowed only under site-specific
authentication or contract identifiers (business or contract numbers); a policy of validating and auditing SQL on
the customer side before running it. This customer-specific logic (SQL rewrite, auth secrets, identifier mapping,
view function catalog) changes per customer over time; built into quvi-data, quvi-data would have to know every customer's
policy and change code with each. **The proxy transport moves that responsibility out of quvi-data.** quvi-data sends an SQL
string and a little trace context over one standard contract; the **gateway** that rewrites, authenticates and runs
it is a customer asset whose inside quvi-data neither knows nor needs to. **It is named `proxy`, not `custom`, for this
reason**: what varies per customer is *behind* the endpoint, never the endpoint. Request and response shape, type
vocabulary and where the auth header goes are fixed for every customer (PX-I3); a customer builds a proxy that takes
SQL in a fixed shape and passes it to its DB, not an API of its own design, and `custom` promised that freedom and so
misstated the contract. No reference gateway lives in this repo (PX-A7): customers write theirs from §4 alone, so §4
must be self-contained without examples.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| JDBC | Transport value: quvi-data connects to the DB directly. |
| PROXY | Transport value: quvi-data delegates execution to a gateway. Every path that is not direct is PROXY; there is no third value. |
| `carrier` | Type vocabulary declaration: `columns[].type` holds carrier tokens **or** `java.sql.Types` codes and names. `jdbc` is accepted as the same value. |
| `native` | Type vocabulary declaration: `columns[].type` holds vendor native type names. |
| undeclared | `meta.typeVocabulary` is absent or holds an unknown value. |

### Actions

| Action | Meaning |
|---|---|
| delegate | Send an operation to the gateway endpoint for it (PX-C1) instead of running it in quvi-data. |
| dispatch | Choose the path an operation takes: delegation, or the dialect's JDBC strategy. |
| inline | Write a value into the SQL string itself, not as a bind parameter. |
| guard | Reject the request when an identifier could close the dialect's quotes or read as more than one name (a quote, whitespace, `;`, `.`, a control character). The script of its letters is not checked. |
| escape | Write a literal by the string-literal escape of the DB Source's dialect: each `'` doubled to `''`, except BIGQUERY, which writes `\'` (and `\\` for a backslash) because GoogleSQL reads `''` as a syntax error. |
| read | Interpret a carrier field (a column type, a value) as a quvi-data type or value. |
| fold | Read an unrecognized type as `OTHER` and log a WARN; the response is not rejected. |
| restore | Rebuild a typed value (decimal, date-time, binary) from its string by the header type. |
| propagate | Return a failure to quvi-data's caller with an error code and HTTP status. |
| reject | Refuse a query, request or response; nothing is sent or used. |
| accept | Take a response format as valid input. |
| introspect | Fetch table and column metadata of a DB Source. |
| wrap | Write an encrypted column's condition value as a token the gateway encrypts (PX-IENC2). |
| mark | List a result column in `params.decrypt` for the gateway to decrypt (PX-C11). |
| skip | Leave a step out for a DB Source; nothing runs in its place. |

### Other terms

- **proxy transport**: the transport that delegates SQL execution outside quvi-data; orthogonal to direct JDBC.
- **gateway**: an outside HTTP service meeting the §4 wire contract: a thin proxy to one backend, or a routing
  proxy to several backend DBs.
- **transport**: the execution mechanism axis of a DB Source, JDBC or PROXY.
- **dialect**: the SQL grammar axis of a DB Source (`POSTGRESQL`, `MYSQL`, `ORACLE`, `MSSQL`, `BIGQUERY`,
  `SNOWFLAKE`, …); orthogonal to transport.
- **execution subject**: the `userId` sent with delegated SQL: under whose permission the statement runs. The
  gateway picks a role and permission context from it; sending it empty leaves that choice to the gateway's default
  (PX-I7). `workflowId`, sent with it, names one execution for audit and trace and decides no permission.
- **responsible person**: who stands as execution subject for an execution no person triggered; who that is, and
  how chosen, is owned by that execution path's domain.
- **introspection on demand**: fetching metadata (table and column lists) synchronously, delegated to a dedicated
  REST path (`/schema`, PX-C13) whose dialect is fixed inside the gateway.
- **carrier token**: one of the 19 type names of PX-C6.

## 3. Invariants

#### PX-I1 · Dialect and transport are orthogonal axes
- **Applies to**: every DB Source
- **Rule**: the value of one axis never decides the other. Orthogonality does not mean every combination is
  reachable: which dialects are reachable directly, and when an unreachable combination is refused, is owned by
  `db_connection.md`.
- **Why**: the same dialect must take the direct or the delegated path as customer policy requires (the earlier
  single axis, dialect `CUSTOM_API`, was split into these two). Orthogonality of axes and reachability of
  combinations are separate claims; bound in one sentence, they let one infer that a dialect with no driver connects
  directly.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConnectionType` · `DbSource#transport` · `DbSourceService#validateReachable` · `SetupService`
- **Tests**: `DbSourceServiceReachabilityTest` · `DbSourceTransportTest`
<!-- /generated -->

#### PX-I2 · Every DB Source has a dialect, PROXY included
- **Applies to**: every DB Source
- **Rule**: the dialect is never empty, on a PROXY DB Source as on any other.
- **Why**: quvi-data builds execution and plan SQL per dialect, so quvi-data decides the dialect even when delegating.
  Introspection's dialect is fixed inside the gateway, but there too the dialect serves as the gateway's routing
  hint (PX-A9).

<!-- generated: spec-links — do not edit -->
- **Code**: `ConnectionTester#test` · `quvi-data/src/main/resources/db/changelog/v1.0.0/002-create-tables.xml` · `quvi-data/src/main/resources/db/changelog/v1.5.0/001-add-connection-type-and-migrate-custom-api.xml`
- **Tests**: none
<!-- /generated -->

#### PX-I3 · The wire contract is one canonical contract
- **Applies to**: the §4 wire contract and every gateway
- **Rule**: every customer accepts it as is. A gateway may convert to other identifiers or formats inside, but the
  input and output quvi-data sees are one.
- **Why**: per-customer wire formats would put per-customer branches into quvi-data, which defeats this transport's reason
  to exist. It is also why the transport is named `proxy` (§1).

<!-- generated: spec-links — do not edit -->
- **Code**: `LegacySchemaResponseAdapter` · `ProxyService`
- **Tests**: none
<!-- /generated -->

#### PX-I4 · Delegated SQL is one string with every value inlined
- **Applies to**: each value quvi-data puts into SQL it delegates; the SQL travels in the field each endpoint names
  (`sql` for `/sql`, `explain` for `/explain`)
- **Evaluation**: first matching row, top to bottom

| # | Condition | inline |
|---|---|---|
| 1 | an Access Rule placeholder (`{{VAR}}`, AS-I4) that quvi-data did not fill | no: the token stays in the SQL text. The gateway fills it from its own session or auth context and runs it; sent to the DB unfilled, it fails with a syntax error |
| 2 | an identifier | yes, after guard |
| 3 | otherwise | yes, after escape (a literal, in the DB Source's dialect) |

- **Also**: quvi-data sends no bind parameters. Row 1 is not one: the payload is still one SQL string and the token is
  text inside it. It is the only value not inlined, because its source is outside quvi-data by definition (the user's
  permission context is a customer asset), so quvi-data cannot fill it. JDBC direct has no such exception: there is
  nobody to fill it, so a placeholder left in execution mode fails closed (AS-I4 row 4).
- **Also**: introspection sends no SQL: `schema` and `tableName` go into the REST path (PX-C13) URL-encoded, not
  guarded. The guard exists to keep an identifier inside SQL text; in a URL-encoded path value there is nothing to
  break out of, and the guard would reject real catalog names with spaces. An empty value or one with a control
  character is rejected.
- **Also**: the guard ignores script because customer catalogs hold Korean names, and a rejected name cannot be
  previewed, filtered or downloaded on PROXY at all.
- **Why**: not every gateway can be assumed to support prepared statements; one string-only assumption keeps adapter
  authors from wavering. Introspection is done by the gateway in its own dialect, so only a standard REST path
  crosses the boundary; whatever field it travels in, SQL crossing to the outside is always a string.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShapingService#shape` · `DbBrowseService#decorate` · `ProxyIntrospectionStrategy` · `SqlExecutor#streamBounded`
- **Tests**: `AccessColumnRuleFillerGateTest` · `DbBrowseFilterLiteralTest` · `DbBrowseProxyIdentifierGuardTest` · `DbSourceRunVariablesOnDelegatedSourceTest` · `ProxyIntrospectionStrategyTest` · `SqlExecutorBoundedReadTest`
<!-- /generated -->

#### PX-I5 · quvi-data does not judge delegated SQL's fitness for its target
- **Applies to**: SQL delegated to a gateway
- **Rule**: dialect and semantic fitness (tables exist, types, whether it really runs) is not quvi-data's
  responsibility; the gateway or actual execution owns it. The dialect-aware safety gate quvi-data runs before execution
  is a separate layer (PX-A5).
- **Why**: the gateway's own parser and executor judge fitness more accurately, and checking with them is natural
  there; quvi-data's safety gate looks only at well-formedness and read-only.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#executeQuery`
- **Tests**: none
<!-- /generated -->

#### PX-I6 · Schema introspection works on every transport and every dialect
- **Applies to**: schema introspection of a DB Source
- **Evaluation**: first matching row, top to bottom

| # | Condition | introspect |
|---|---|---|
| 1 | the transport is PROXY | yes, through `/schema` (PX-C13) |
| 2 | the dialect connects by SDK (today BIGQUERY) | yes, through that dialect's SDK (DB-A3) |
| 3 | otherwise | yes (JDBC), through JDBC metadata or per-dialect introspection SQL |

- **Why**: the consumers are Semantic Layer editing and import: whatever firewall policy a customer has, the schema
  must be readable to register a semantic table. (Query Guard's nightly metadata collection was once a consumer; it
  retired when its judgment became structure-only, ADR 0079.)

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryIntrospectionStrategy` · `InformationSchemaService#strategyFor` · `ProxyIntrospectionStrategy`
- **Tests**: `BigQueryIntrospectionStrategyTest` · `InformationSchemaServiceTest` · `ProxyIntrospectionStrategyTest`
<!-- /generated -->

#### PX-I7 · A delegated request never leaves the execution subject empty
- **Applies to**: every delegated request
- **Rule**: whether a person or the system assembled the execution, quvi-data puts a person in `userId` (PX-C10). Empty
  would mean not "this statement needs no permission" but "we did not decide whose permission it runs under",
  leaving that to the gateway's default. **The gateway does not tell a person's query from system curation**: whom
  to put there is quvi-data's judgment, and the wire has no field that marks it.
- **Why**: once empty-identity requests are common, a deployment picks a role from the empty identity itself (one
  did), and what that role can read is managed by hand and written nowhere on quvi-data's side. Each time quvi-data reads
  more, the deployment must follow, and a mismatch goes unnoticed. Always filling the subject reduces the
  deployment's rule to **one identity**, and caps what quvi-data can read at that person's permission. Delegation is not
  marked on the wire because it is a distinction inside quvi-data: marked, every gateway must know it, one that does not
  silently ignores it, and the contract would need yet another device to catch that. The gateway needs to know only
  whose permission, and that slot exists.

<!-- generated: spec-links — do not edit -->
- **Code**: `DesignatedOperator#rejectionFor` · `ProxyService#executeQuery` · `SqlExecutor#execute`
- **Tests**: `CodeMappingCollectionServiceTest`
<!-- /generated -->

## 4. Contracts

#### PX-C1 · One endpoint per operation
- **Applies to**: quvi-data's outbound HTTP calls to a gateway
- **Rule**: SQL execution is `POST {base}/sql` (§4.1), plan retrieval `POST {base}/explain` (§4.2), introspection
  `GET {base}/schema/...` (§4.3), and value encryption for a Pipeline load `POST {base}/encrypt` (§4.6). They are not
  merged into one endpoint.
- **Why**: they take different request shapes (POST with an SQL string, GET REST, POST with values). The decision
  narrative for the first three is ADR 0046 F/G.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyIntrospectionStrategy` · `ProxyService#executeQuery` · `ProxyService#explainQuery` · `ProxyService#fetchSchema`
- **Tests**: `ProxyIntrospectionStrategyTest` · `ProxyServiceTest`
<!-- /generated -->

#### PX-C2 · The base URL and common headers
- **Applies to**: every endpoint
- **Rule**:
  - the DB Source's `host[:port]` is the **base URL**; quvi-data appends the operation path (`/sql`, `/explain`,
    `/schema/...`). A host registered with a common path prefix (`https://proxy.example.com/api/v1/query`) gets the
    suffix after that prefix. Content-Type is `application/json`
  - `Authorization` carries the DB Source's password value as is. quvi-data adds no prefix such as `Bearer `; a customer
    that needs one puts it in the value
  - `X-API-User` carries the DB Source's user value, and is added only when there is one
- **See**: PX-A10
- **Why**: what the header means is the gateway's; quvi-data only carries it.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient#postJson` · `ProxyService#authHeaders` · `ProxyService#buildUrl`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

#### PX-C3 · The common response carrier and its failure
- **Applies to**: every response of every endpoint. The canonical carrier is
  `{"success", "columns", "rows", "meta", "error"}` (PX-C5); `/schema` also accepts a legacy format (PX-A4)
- **Evaluation**: first matching row, top to bottom

| # | Condition | propagate |
|---|---|---|
| 1 | a transport or infrastructure failure | as `EXTERNAL_SERVICE_ERROR` (HTTP 502) |
| 2 | `success=false` (a query failure) | as `PROXY_QUERY_FAILED` (HTTP 422): quvi-data classifies the `error` string into its own error code vocabulary, puts a guidance sentence first and the original text after |
| 3 | otherwise | no (`success=true`): `columns` + `rows` are the result; null `rows` is an empty list, and `columns` is carried even with zero rows |

- **Also**: the classification is a heuristic on the original wording and lives only in quvi-data: the wire has no
  classification code field, and `error` is the carrier's only expression of failure.
- **Also**: `meta` is the gateway's slot for extra information. quvi-data reads two keys, `typeVocabulary` (PX-C7) and
  `truncated` (PX-C14), and ignores the rest.
- **Why**: the status differing from row 1 is the point: under 502, web_quvi discards the whole 5xx upstream body
  and the cause never reaches the user. A failure field added to the wire would make every deployed gateway
  non-compliant.

<!-- generated: spec-links — do not edit -->
- **Code**: `LegacySchemaResponseAdapter#readRows` · `ProxyService#fetchSchema` · `ProxyService#postAndParse` · `ProxyService#queryFailure`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

#### PX-C4 · Timeout and egress
- **Applies to**: quvi-data's outbound calls to a gateway
- **Rule**: quvi-data's timeout defaults to 300000 ms (`app.proxy.response-timeout-ms`). Calls go through the single
  egress transport; the response body is buffered whole in memory, with no separate size knob. Skipping TLS
  verification for a customer's in-house CA or self-signed gateway (its meaning, scope and hostname difference) is
  owned by `egress_transport.md`, whose egress policy this transport shares.
- **Why**: outbound TLS has one owner, so this spec does not restate it.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `ProxyService#responseTimeoutMs`
- **Tests**: none
<!-- /generated -->

### 4.0. Result representation — header + row-array

#### PX-C5 · A result is one column header plus positional rows
- **Applies to**: `columns` and `rows` of every carrier; the same shape as quvi-data's internal carrier (NR-I9)
- **Rule**:
  - columns are declared once; rows are arrays. Row objects that repeat column keys (`[{column: value}]`) are not used
  - `rows` are positional arrays aligned to the `columns` index. **A null keeps its position**; an element is never
    omitted because it has no value
  - `columns` is carried even with zero rows (`"rows": []`)

```json
{
  "columns": [
    { "name": "dept_nm",   "type": "VARCHAR" },
    { "name": "amount",    "type": "DECIMAL", "precision": 18, "scale": 2 },
    { "name": "closed_at", "type": "TIMESTAMP" }
  ],
  "rows": [
    ["영업1팀", "1234567.89", "2026-07-01T09:30:00"],
    ["영업2팀", null,          "2026-07-02T14:05:00"]
  ]
}
```

- **Why**: an empty result is not an unknown schema; quvi-data's schema-only consumers depend on the difference (NR-I9).

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#carrierRowsToMaps` · `ProxyService#toSqlResult`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

#### PX-C6 · The forms `columns[].type` takes
- **Applies to**: each `columns[].type`: the type the source result-set metadata stated, not a display type (a
  labeling result). Matching is by exact token, never by substring
- **Evaluation**: first matching row, top to bottom; for a string both rows 2–4 could take, PX-C7 decides

| # | Condition | read |
|---|---|---|
| 1 | a JSON number | as a `java.sql.Types` code, with the same mapping as the JDBC direct path. Negative codes are valid (`BIT`=-7, `TINYINT`=-6, `BIGINT`=-5, `NVARCHAR`=-9 …). No vendor correction: `91` (`Types.DATE`) is `DATE` even on an Oracle DB Source. Permanent, equal to row 2 |
| 2 | a carrier token | as that token. Recommended; the canonical form |
| 3 | a `java.sql.Types` constant name (`"TIMESTAMP_WITH_TIMEZONE"`, `"NUMERIC"`, `"NCHAR"`) | converted to its code, then as row 1. Permanent |
| 4 | a vendor native name (`VARCHAR2`, `INT4`, `TINYTEXT`, `DATETIMEOFFSET` …) in the dialect's vendor table | by that table. Temporary and due for sunset, never promoted to contract; new gateways use rows 1–3 |
| 5 | otherwise | fold, including a dialect or token missing from the tables (`POSTGRESQL` + `VARCHAR2`) |

- **Also**: the carrier tokens are `BOOLEAN` · `TINYINT` · `SMALLINT` · `INTEGER` · `BIGINT` · `DECIMAL` · `REAL` ·
  `DOUBLE` · `CHAR` · `VARCHAR` · `CLOB` · `BINARY` · `BLOB` · `DATE` · `TIME` · `TIME_TZ` · `TIMESTAMP` ·
  `TIMESTAMP_TZ` · `OTHER`. A vendor type that cannot be classified is sent as `OTHER`.
- **Also**: ⚠️ **these 19 are this spec's list, not `java.sql.Types`.** 17 share JDBC spelling, but `TIME_TZ` and
  `TIMESTAMP_TZ` shorten `TIME_WITH_TIMEZONE`/`TIMESTAMP_WITH_TIMEZONE`, and `NUMERIC`, `FLOAT`, `NCHAR`, `NVARCHAR`,
  `BIT`, `VARBINARY` … are folded into the carrier vocabulary and absent. **Telling a gateway "follow the JDBC
  standard" is itself dangerous**: the more faithfully it follows, the more it diverges at those two points (the
  gateway guide §3.2 owns that warning).
- **Also**: row 3 is the same signal as row 1 in another notation. quvi-data converts the name to its code and runs the
  same interpreter, so the two cannot disagree; the name table is read from `java.sql.Types` itself by reflection,
  never copied by hand. The gateway guide §3.2 presents it as fully allowed.
- **Also**: row 4's per-dialect tables sit in one isolated place, so sunset deletes only them (ADR 0046 D,
  corrected). ORACLE, POSTGRESQL, MYSQL (+MARIA), MSSQL are **machine-extracted from the JDBC driver's internal
  table**, the one the driver reports column types from, so they agree with the JDBC direct path by definition.
  BIGQUERY's SDK reports no type code, so there is no such table: its names are **read from the SDK** and its mapping
  is **the direct BigQuery path's own, called rather than copied**, so it agrees with the direct path by the same
  definition. DATABRICKS, REDSHIFT, SYBASE and SAP_IQ have no driver here and are **documentation-based and
  unverified**; SNOWFLAKE bundles its driver but its table has not been re-extracted with it, so it is the same. DB2
  and CLICKHOUSE drivers are available and the `dialect-it` leg records the type names they report, but only for
  the columns that leg plants, so their tables are not verified whole.
- **Why**: since the 19 are not the JDBC standard, requiring a gateway to translate JDBC names into ours is itself a
  source of misclassification: the gateway would re-implement the translation table. A hand-copied table is such a
  source too, on either side.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnType#fromJdbc` · `ProxyService#toColumnHeader` · `ProxyWireTypeResolver#resolve`
- **Tests**: `ProxyWireTypeResolverTest`
<!-- /generated -->

#### PX-C7 · The vocabulary declaration settles spellings two vocabularies share
- **Applies to**: a string `columns[].type` (a number is PX-C6 row 1 whatever the declaration), under the optional
  `meta.typeVocabulary`
- **Evaluation**: first matching row, top to bottom

| # | Condition | read |
|---|---|---|
| 1 | declared `native` | by the dialect's vendor table first, which beats a carrier token of the same spelling (the vendor readings below). A token the table lacks: decide: as a carrier token or Types name / fold |
| 2 | declared `carrier` | as a carrier token or Types name only: the vendor table is never consulted and Oracle `DATE` is not promoted. The declaration is trusted |
| 3 | the dialect is ORACLE or TIBERO and the token is `DATE` | as `TIMESTAMP` |
| 4 | otherwise | undeclared: as a carrier token, then a Types name, then by the vendor table |

- **Also**: some vendor names share a carrier token's spelling with a different meaning (carrier reading → vendor
  reading). The collision is between vocabularies, not dialects, so knowing the dialect does not settle it:
  - MSSQL `TIMESTAMP`: a time → **row version binary**, `BINARY`
  - BIGQUERY · DATABRICKS `TIMESTAMP`: a time with no TZ → a UTC instant, `TIMESTAMP_TZ`
  - MYSQL `BLOB`: `BLOB` → the driver reports `BINARY`
  - SNOWFLAKE `REAL`: 32-bit → 64-bit, `DOUBLE`
  - ORACLE · TIBERO `DATE`: date only → date and time, `TIMESTAMP`
- **Also**: when ambiguous, read the wider precision: an undeclared MySQL `"FLOAT"` is read as `DOUBLE` (64-bit).
- **Also**: 📌 the surest way around the ambiguity is sending numeric codes (PX-C6 row 1).
- **Why**: undeclared, falling over to the vendor reading would break gateways that keep the contract. Oracle `DATE`
  is the one exception: Oracle has no date-only type, so the two readings cannot collide. Tibero shares it: it
  is read as the oracle dialect and its `DATE` likewise carries the time of day. `jdbc` is a synonym of
  `carrier` because 17 of the 19 tokens share `Types` spelling and the two tables agree on every shared name, so no
  input reads differently. A number cannot be ambiguous, so it needs no declaration. Read narrow, a value that is
  really 64-bit loses precision on load; read wide, nothing is lost.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#toSqlResult` · `ProxyWireTypeResolver#resolve`
- **Tests**: `ProxyWireTypeResolverTest`
<!-- /generated -->

#### PX-C8 · `DECIMAL` requires precision and scale
- **Applies to**: `precision` and `scale` in a column header
- **If all**:
  - the type is `DECIMAL`
  - `precision` **or** `scale` is missing
- **Then**: reject the response
- **Otherwise**: read them on `DECIMAL`; on other types they are omitted (or null)
- **Also**: a gateway that does not know the precision declares `VARCHAR` instead and sends the value as a string.
- **Why**: inside quvi-data's type rules "precision unknown" is indistinguishable from Oracle's unqualified `NUMBER`
  (taken as an integer and loaded as an integer type), so a gateway sending only `{"type":"DECIMAL"}` could
  **truncate an amount column with a fraction to an integer**.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#toColumnHeader`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

#### PX-C9 · Value encoding carries precision
- **Applies to**: each value in `rows`
- **Evaluation**: first matching row, top to bottom

| # | Condition | restore |
|---|---|---|
| 1 | the column type is `DECIMAL`, `DATE`, `TIME`, `TIME_TZ`, `TIMESTAMP` or `TIMESTAMP_TZ` | from a **string**, by the header type |
| 2 | the column type is `BINARY` or `BLOB` | from a **base64 string** |
| 3 | otherwise | no: a JSON primitive (integer, floating point, `BOOLEAN`) |

- **Also**: in a date-time string the ISO `T` separator is canonical, but a **space** (`"2026-06-16 09:00:00.0"`,
  JDBC's timestamp-to-string form) is accepted too: quvi-data normalizes it to `T` just before restoring, and a
  `TIMESTAMP`/`TIMESTAMP_TZ` holding a date only (`"2026-06-16"`) gets midnight. A `TIMESTAMP_TZ` with no offset
  (date only, or the timestamp-to-string form) is read in UTC. This normalization ignores the dialect: what is
  broken is the format, not the vendor.
- **Also**: ⚠️ **a `DECIMAL` must not be sent as a JSON number.**
- **Why**: JSON has no decimal type, and a receiver parsing it as a double loses precision (a JavaScript gateway
  breaks it before serializing). A string restored by header type is **the only path that keeps precision**.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#reviveValue` · `ProxyWireTypeResolver#normalizeTemporal`
- **Tests**: `ProxyServiceTest` · `ProxyWireTypeResolverTest`
<!-- /generated -->

### 4.1. `POST {base}/sql` — SQL execution

#### PX-C10 · `/sql` runs one query under its execution subject
- **Applies to**: SQL execution delegated to a PROXY DB Source
- **Rule**:
  - body: `{"sql": string, "workflowId": string|null, "userId": string|null, "params": object|null}`
  - `sql`: one SELECT/WITH query whose dialect, identifiers and literals are already fixed (PX-I4); Access Rule
    placeholders the gateway must fill may remain (PX-I4 row 1)
  - `userId`: the execution subject (PX-I7): for a query a person triggered, that person; for an execution the
    system assembled, its responsible person
  - `workflowId`: names one execution, for audit and logs; it decides no permission (PX-A8)
  - `params`: extra instructions to the gateway, carried as one body with the statement. Its only key is `decrypt`
    (PX-C11). With nothing to decrypt quvi-data sends `params` as null, never an empty object
  - response: the carrier (PX-C3); `columns` + `rows` are the query result, returned to the caller unprocessed, or its
    leading rows when the gateway says it cut them (PX-C14)
- **Why**: the judgment that planted encryption tokens in the statement also decides the decrypt list, so the two
  travel together. An empty object would make deployments that do not know this contract try to interpret its keys.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#executeQuery` · `SemanticSqlGateway#toExecutable` · `SqlExecutor#execute`
- **Tests**: `DbBrowseWorkflowIdPerExecutionTest` · `EncWrapperTest`
<!-- /generated -->

#### PX-C11 · `params.decrypt` carries a position only when it can be counted
- **When**: quvi-data builds a `params.decrypt.columns` entry

```json
"params": { "decrypt": { "columns": [
  { "index": 0, "resultColumn": "계좌번호", "sourceColumn": "enc_acct_no", "decryptKeyName": "account.enc_acct_no" }
]}}
```

- **Fields**: `index` is the result column's 0-based position; `resultColumn` its name in the result (the alias, if
  any); `sourceColumn` the original physical column; `decryptKeyName` the Decryption Key Name on that column's
  semantic column, which the gateway passes to its decryption module as is. quvi-data does not interpret it.
- **If all**:
  - the SELECT clause holds no star (`SELECT *`, `t.*`)
- **Then**: mark each entry with its `index`
- **Otherwise**: mark every entry without the `index` key (absent, not null); the gateway matches by `resultColumn`
- **Also**: a column selected twice gives one entry per alias.
- **Why**: how many columns a star expands to is the DDL's business, so quvi-data cannot count positions, and one star
  shifts every later number. A shifted number is not a syntax error but a **silent wrong answer: the wrong column
  decrypted**.

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper#decryptColumns` · `EncWrapper#expandStar`
- **Tests**: `EncWrapperTest`
<!-- /generated -->

#### PX-C14 · A gateway that returns only the leading rows says so with `meta.truncated`
- **When**: a `/sql` response arrives
- **If all**:
  - `meta.truncated` is `true`
  - `rows` holds at least one row
- **Then**: read `rows` as the result's leading rows, with more rows after them (NR-I5, NR-C17)
- **Otherwise**: read `rows` as the whole result
- **Also**:
  - the request carries no row limit. When quvi-data wants a later range it appends the dialect's page clause to the
    statement (NR-I17); the gateway runs that statement as received and applies its own limit to it the same way.
  - how the gateway knows more rows exist, and what its limit counts (rows or bytes), is the gateway's own; `truncated` is
    all quvi-data reads. A gateway over the Databricks SQL Statement Execution API passes that API's `manifest.truncated` on as
    this key.
  - a gateway that cuts without the mark makes quvi-data count the rows it received as the whole result: `rowCount` and
    anything computed from it are wrong with no error.
- **Why**: only the gateway knows it cut, and a cut is the source owner's policy, so quvi-data passes it on to the caller
  instead of paging around it. A required key would make every deployed gateway non-compliant (PX-C3), so absence reads
  as whole. A mark on zero rows is ignored because callers page by the rows they received and would never advance.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessRuleSourceLocator#run` · `ProxyService#toSqlResult` · `SqlExecutor#executeStreaming` · `SqlExecutor#streamBounded`
- **Tests**: `AccessRuleSourceLocatorTest` · `AllRowsRefuseSourceCutTest` · `DbBrowsePreviewPageOnProxyTest` · `DbBrowseStoredStreamSourceCutTest` · `NotificationConditionTestSourceCutTest` · `SourceTruncatedResultTest`
<!-- /generated -->

### 4.2. `POST {base}/explain` — plan retrieval

#### PX-C12 · `/explain` stands without a consumer
- **Applies to**: retrieving an execution plan through a gateway (on JDBC quvi-data runs EXPLAIN itself)
- **Rule**:
  - ⚠️ **no quvi-data path calls it, and a new gateway need not implement it.** The contract is kept, not deleted, and
    holds as written when a consumer returns; a gateway that already implements it is harmless
  - body: `{"explain": string, "workflowId": string|null, "userId": string|null}`. The SQL to plan travels in
    `explain`, not `sql`, inlined as PX-I4. There is no `params`: `decrypt` names result columns, and plan rows have
    none
  - the gateway runs it as its dialect's EXPLAIN and returns **plan rows**, not query results, in the carrier
    (PX-C3). The rows are dialect-native EXPLAIN output, which quvi-data parses per dialect: Oracle a plan_table
    projection (`id`, `parent_id`, `operation`, `options`, `object_name`, `cardinality`, `cost` …); PostgreSQL one
    `QUERY PLAN` column holding `EXPLAIN (FORMAT JSON)` text. Per-dialect example JSON is in the gateway guide
- **Why**: its only consumer, plan collection for predict-timeout/Query Guard, went when similarity judgment stopped taking
  the plan as input (ADR 0078, `query_guard_and_predict_timeout.md` §6).

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#explainQuery`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

### 4.3. `{base}/schema/...` — introspection (GET REST)

#### PX-C13 · `/schema` introspects by REST path, reading fields by name
- **Applies to**: introspection of a PROXY DB Source (PX-I6)
- **Rule**:
  - `GET {base}/schema/tables[?schema={schema}]` lists tables and views (and functions); `GET
    {base}/schema/table/{tableName}[?schema={schema}]` returns column meta. `schema` is optional; without it the
    gateway returns everything. Both identifiers are URL-encoded, not guarded (PX-I4). quvi-data generates no
    introspection SQL: the dialect is fixed inside the gateway
  - canonical response: the carrier. quvi-data reads fields **by column header name, case-insensitively** (key case
    varies by implementation): `/schema/tables` gives `table_name`, `table_schema`, `table_type`, `table_remarks`;
    `/schema/table/{tableName}` gives `column_name`, `data_type`, `is_nullable`, `ordinal_position`,
    `column_default`, `character_maximum_length`, `numeric_precision`, `numeric_scale`, `column_remarks`
  - comments (`*_remarks`) come inline in the rows; there is no separate call
  - values: `is_nullable` is `"YES"`/`"NO"`; `data_type` is the source type name string, which quvi-data maps to its
    internal type by field name, not as a PX-C6 type token; `ordinal_position`, length, precision and scale are
    integers or null
- **See**: PX-A4 (the legacy response format)
- **Why**: the gateway answers in its own dialect, so only a standard REST path crosses the boundary.

<!-- generated: spec-links — do not edit -->
- **Code**: `InformationSchemaService` · `ProxyIntrospectionStrategy` · `ProxyService#fetchSchema`
- **Tests**: `ProxyIntrospectionStrategyTest` · `ProxyServiceTest`
<!-- /generated -->

### 4.4. Common contract

### 4.5. Encrypted columns (I-ENC)

For deployments whose canonical DB keeps some columns encrypted. **The keys and the encryption and decryption logic
belong to the gateway**; quvi-data only marks "this position holds a value to encrypt under this name / decrypt this
column under this name". Per-column meta is the semantic column's Encryption Key Name (condition direction)
and Decryption Key Name (output direction) (SL-I12). The names' grammar is the gateway's and differs per customer.
How the format was settled: [ADR 0147](../adr/0147-encrypted-column-marking-for-the-gateway.md).

#### PX-IENC1 · The two directions are judged separately
- **Applies to**: an encrypted column in delegated SQL
- **Rule**: the condition direction looks at `WHERE`, `HAVING`, `JOIN ON` and `CASE WHEN`; the output direction
  looks at the outermost `SELECT` clause. They may overlap, or only one may apply.
- **Why**: a column used only in conditions and never shown (a resident number) and one only output (a log payload)
  both exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComparisonSites#extract` · `EncWrapper#decryptColumns` · `EncWrapper#wrap`
- **Tests**: `EncWrapperTest`
<!-- /generated -->

#### PX-IENC2 · The condition token sits inside quotes
- **Applies to**: a wrapped condition value
- **Rule**: it goes out as `'{{enc.<Encryption Key Name>:<value>}}'`. **The gateway adds no quotes.** A name may hold
  dots (`order.acno`), so the gateway splits name from value at the **first colon**; a colon in the value is part of
  the value. This differs from the Access Rule placeholder `{{VAR}}` (no quotes, PX-I4 row 1): the quotes tell the
  two apart.
- **Why**: two token conventions share the braces, so one visible mark must separate them.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComparisonSites#apply` · `EncWrapper#collect`
- **Tests**: `EncWrapperTest`
<!-- /generated -->

#### PX-IENC3 · A position that cannot be wrapped rejects the query
- **Applies to**: each position of an encrypted column in delegated SQL
- **Evaluation**: first matching row, top to bottom

| # | Condition | wrap | reject |
|---|---|---|---|
| 1 | the condition value holds `{{` or `}}` (an already wrapped value included) | no | yes |
| 2 | a column with a Decryption Key Name but no Encryption Key Name is used in a condition | no | yes |
| 3 | the owning table is not settled (a CTE, a derived table), or a `NATURAL JOIN` side carries an encrypted column (the compared columns are not written) | no | yes |
| 4 | an encrypted column a subquery exports transformed by a function (outside, it cannot be traced back to the original) | no | yes |
| 5 | a whole-value comparison: `=`, `!=`, string `IN`, `IS NULL` | yes | no |
| 6 | selected as is; `GROUP BY`/`PARTITION BY`; `COUNT`; a join between encrypted columns; a function in the outermost `SELECT` (PX-IENC4) | — | no |
| 7 | otherwise | no | yes: partial match (`LIKE`), range comparison, ordering, an order-sensitive aggregate (`MAX`/`MIN` …), a function on the condition side (`TRIM(enc) = '…'`), a numeric literal comparison, matching against a value in `DECODE` or simple `CASE` (that value is not wrapped; write `CASE WHEN enc = '…'`) |

- **Why**: a position left unwrapped either sends the plaintext value to the gateway and DB (a leak) or compares
  plaintext with ciphertext and returns **zero rows without an error** (a silent wrong answer).

<!-- generated: spec-links — do not edit -->
- **Code**: `ComparisonSites#extract` · `ComparisonSites#siteNodes` · `EncWrapper#collect` · `EncWrapper#verifyUsage`
- **Tests**: `DbBrowseEncryptedColumnOnProxyTest` · `EncWrapperKeyedColumnTest` · `EncWrapperTest`
<!-- /generated -->

#### PX-IENC4 · A function in the outermost SELECT is not blocked; position decides the decrypt list
- **Applies to**: each position of a column with a Decryption Key Name in the outermost `SELECT`
- **Evaluation**: first matching row, top to bottom

| # | Condition | mark |
|---|---|---|
| 1 | a position used only for comparison (the compared arguments of `DECODE(enc_a, enc_b, 'Y', 'N')`, a `CASE WHEN` condition), `COUNT`, or a `GROUP BY`/`PARTITION BY` key | no |
| 2 | otherwise | yes: the value flows into a result cell (as is, `NVL(enc_a, enc_b)`, `TRIM`, a result argument of `DECODE`/`CASE`), **including** through functions that mix plaintext into the cell or change the ciphertext (`NVL(enc, '없음')`, `SUBSTR(enc, …)`). A cell mixing columns with different names takes the first column's name |

- **Also**: in a `SELECT` mixed with a star, cells are matched by name only (PX-C11), so a transformed expression
  needs an alias.
- **Why**: dropping a ciphertext-changing function from the list would send ciphertext to the user instead of
  failing. A failure to decrypt such a cell is the gateway's to surface, and how to decrypt such values is the
  gateway's business.

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper#decryptColumns` · `EncWrapper#derivedOutput` · `EncWrapper#verifyUsage`
- **Tests**: `DbBrowseColumnStatsDecryptListTest` · `DocumentQueryReadMarksTheDelegatedStatementTest` · `EncWrapperTest`
<!-- /generated -->

#### PX-IENC5 · Encryption marking happens only on PROXY connections
- **Applies to**: SQL on a DB Source whose semantic columns carry key names
- **If all**:
  - the transport is PROXY
- **Then**: wrap condition values and mark output columns (PX-IENC1–4)
- **Otherwise**: neither, even with names stored (JDBC, BigQuery); `params` is null
- **See**: SL-I13
- **Why**: the gateway is the only party that receives the tokens and `params.decrypt`.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShapingService#fragmentsFor` · `SemanticSqlGateway#encWrap`
- **Tests**: `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### PX-IENC6 · Marking sits just before access shaping, for Semantic SQL and Physical SQL alike
- **Applies to**: where encryption marking runs (SX-I1)
- **Rule**: it runs right before access shaping in the gate for Semantic SQL and in the gate for Physical SQL alike
  (where SX-I6 skips shaping, at the place shaping would sit), so it covers stored-SQL replay surfaces, the agent and
  statements the system assembles. The conditions an Access Rule injects are marked like the body's: literals are
  wrapped, placeholder slots are not (the filler or the gateway fills them). A rule position that cannot be wrapped
  (PX-IENC3) rejects the query when the rule is mandatory and skips the rule when it is best-effort.
- **Why**: marking belongs to the connection, not to the statement's vocabulary (SX-I1). The gateway encrypts only
  wrapped values, so an unwrapped condition on an encrypted column compares plaintext with ciphertext and silently
  returns the wrong rows, whichever way the statement was written.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShaper#markEncryption` · `PhysicalSqlGateway` · `SemanticSqlGateway#toExecutable`
- **Tests**: `DocumentQueryReadMarksTheDelegatedStatementTest` · `PhysicalSqlPipelineTest` · `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### PX-IENC7 · Masking condition values is not quvi-data's role
- **Applies to**: the plaintext value inside a condition token
- **Rule**: no log, trace or stored record substitutes it.
- **Why**: the value is already plaintext in the question, the agent's SQL and the response's SQL list, so the
  token exposes nothing new. If a customer requires masking, its scope is taken as separate development, and the
  place that erases must use the same judgment as the place that wraps, so it sits beside the wrapping.

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper#collect` · `SemanticSqlGateway#encWrap`
- **Tests**: none
<!-- /generated -->

#### PX-IENC8 · A column a Document Query reads carries no key name
- **Applies to**: a semantic column with an Encryption Key Name **or** a Decryption Key Name, and a Document Query
  that reads it
- **Rule**:
  - registering or editing a Document Query that reads such a column is rejected (DOC-C7). Reading includes a function
    over the column, a condition on it and a star over its table.
  - setting a key name on a column that has none is rejected while a Document Query on that Branch reads the column;
    a JSON import skips the key names of that column with a warning. Editing or clearing the key names of a column
    that already has one is not rejected.
  - a merge or rebase that would bring the two together on one Version is rejected, naming the Document Query and the
    column.
  - a statement that cannot be parsed is not rejected; its reads still pass marking like any delegated SQL
    (PX-IENC3, PX-IENC6).
  - the rule holds on every transport, not only PROXY.
- **Why**: a key name says the customer keeps the value encrypted because it is sensitive. A Document's text is
  decrypted prose that `DOCUMENT_READ` hands to an agent (DOC-C3), and the reads the
  system assembles around a Document Query group, order and compare by the Document Key, positions PX-IENC3 rejects.
  Kept apart where they are set, the conflict shows at the save rather than as a failed refresh or a decrypted value
  in quvi-data's own records. Key names belong to the column, and a DB Source can move to PROXY later, so the transport
  does not narrow the rule.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentMaskingGuard#rejectIfAnyDocumentQueryReadsKeyedColumn` · `DocumentMaskingGuard#rejectIfReadsKeyedColumn` · `DocumentMaskingGuard#rejectKeyNameIfReadByDocumentQuery` · `SemanticColumn#wouldGainKeyName`
- **Tests**: `DocumentKeyNameGuardTest` · `ImportDoesNotSetAKeyNameOnAColumnADocumentQueryReadsTest` · `MergeDoesNotJoinADocumentQueryAndAKeyNameTest`
<!-- /generated -->

### 4.6. `POST {base}/encrypt` — value encryption for a Pipeline load

#### PX-C15 · `/encrypt` returns one encrypted value per value it is handed, in order
- **Applies to**: a Pipeline column whose handling is load encrypted names this PROXY DB Source as its gateway (DP-I16)
- **Rule**:
  - body: `{"keyName": string, "values": [string|null], "workflowId": string|null, "userId": string|null}`
  - `keyName`: the column's Encryption Key Name, which the gateway passes to its encryption module as is (PX-IENC2
    uses the same names). quvi-data does not interpret it
  - `values`: the plaintext values in their text form, in order; one request carries values of one `keyName` only
  - `userId` and `workflowId`: as in `/sql` (PX-C10): the execution subject and the run they belong to
  - response: the carrier (PX-C3) with one column, whatever its name, and exactly one row per value in the request's
    order; each row's cell is the encrypted value as a string, null where the value was null
  - the gateway runs no SQL for it and writes nothing; quvi-data writes the returned values to the Pipeline's target itself
  - a response with other than one column, whose row count differs from the request's value count, whose cell is not a
    string or null, or whose cell is null or absent where the request's value was not null, is rejected as a wire
    violation (PX-C3 row 1)
  - a gateway serving no Pipeline need not implement it; a Pipeline that names a gateway without it fails its run
- **Why**: writes are refused on a delegated transport (DB-C10), so a Pipeline writes over the target's direct
  connection, which has no gateway on its path. Handing the gateway only the values keeps the keys and the encryption
  where they already are, and a position-for-position answer is the only way to put each ciphertext back on its row.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#encryptValues`
- **Tests**: `ProxyEncryptContractTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### PX-A1 · Column filter values in table preview and download: PROXY refuses what JDBC binds
- **When**: a table preview or download carries a column filter value
- **If all**:
  - the transport is PROXY
  - the value holds a backslash **or** a control character (such as newline or tab)
- **Then**: reject the request; the filter is not dropped to send the rest
- **Otherwise**: inline it as an escaped string literal on PROXY; JDBC binds every value, these included
- **Why**: a backslash means different things inside strings across dialects, so an inlined literal cannot be
  written safely in one form. JDBC uses binds and has no such problem, so it is not blocked to match.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#decorate` · `DbBrowseService#stringLiteral` · `DbSource#requiresInlineLiterals` · `PlaceholderFiller#safe`
- **Tests**: `DbBrowseFilterLiteralTest`
<!-- /generated -->

#### PX-A2 · Transport is dispatched before dialect
- **When**: quvi-data runs an operation on a DB Source
- **If all**:
  - the transport is PROXY
- **Then**: delegate it whatever the dialect; within PROXY the operation picks the endpoint (PX-C1)
- **Otherwise**: dispatch to the dialect's JDBC strategy
- **Why**: the gateway handles every execution in its own dialect, so quvi-data needs no per-dialect client.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#transport` · `SqlExecutor#execute` · `SqlExecutor#streamBounded`
- **Tests**: `DbSourceTransportTest`
<!-- /generated -->

#### PX-A3 · PROXY DB Sources are left out of nightly measurement
- **When**: the nightly pipeline reaches the steps that run SQL on the customer DB to measure time (safe pool
  revalidation, candidate promotion, tuning verification)
- **If all**:
  - the transport is PROXY
- **Then**: skip those steps for that DB Source
- **Otherwise**: run them
- **Also**: ⚠️ **the result is not "less accurate" but "no safe pool grows for that DB Source"**: without
  measurement nothing is promoted or demoted (YJ-Q018), and the operator's direct register (YJ-Q024) is its only
  pool path.
- **Why**: **what a measured time means** depends on transport (a direct JDBC statement and a BigQuery job both measure
  the DB; DB-A3): an HTTP round trip mixes in gateway queueing and network, so it cannot ground
  "this SQL is slow on the DB". What a gateway would have to provide to open this is in Open questions; PX-I4 stays
  as it is.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbTransport#support` · `QueryGuardScheduleService#executableTargets`
- **Tests**: `DbSourceTransportTest`
<!-- /generated -->

#### PX-A4 · `/schema` accepts the v3.0 legacy response; `/sql` and `/explain` do not
- **Applies to**: a `/schema` response
- **If all**:
  - the body holds `data` instead of `columns`: the v3.0 deployed gateway format `{"success", "message", "data":
    [{field: value}]}` (row objects, the PX-C13 field names)
- **Then**: accept it through one isolated adapter; legacy sunset deletes that adapter and its call sites
- **Otherwise**: read it as the canonical carrier (`columns` present)
- **Also**: `/sql` and `/explain` responses follow the carrier hard cutover (no tolerant reader, ADR 0046 D).
- **Why**: the hard cutover aims to stop a zero-gain parallel path from becoming permanent (ADR 0046 §3-(4)). This
  acceptance is isolated and due for sunset, not permanent, so it does not break that aim: gateways deployed in the
  v3.0 format exist, and the adapter is a clean-delete unit (ADR 0046 E's isolation pattern), so removal costs are
  bounded. `/sql` and `/explain` are new contracts with no legacy; the exception arises only at `/schema`, which has
  a deployment history.

<!-- generated: spec-links — do not edit -->
- **Code**: `LegacySchemaResponseAdapter` · `ProxyService#fetchSchema` · `ProxyService#postAndParse`
- **Tests**: `ProxyServiceTest`
<!-- /generated -->

#### PX-A5 · Pre-execution SQL checking is a dialect-aware safety gate, bypassed by no dialect
- **Applies to**: every statement before execution, on any transport and dialect
- **Rule**: quvi-data parses it offline with an in-JVM parser in the connection's dialect and checks SELECT-only and single
  statement (the pre-execution SQL compile check). This is a **safety gate** guaranteeing a well-formed read-only
  single statement, not a fitness judgment against the backend. Parsing in the connection's dialect lets
  dialect-specific syntax such as BIGQUERY backticks pass, so it is not a false negative, and **no dialect, BIGQUERY
  included, bypasses the gate.** Fitness (tables exist, types, whether it really runs) stays outside quvi-data: the
  gateway owns it on PROXY, actual execution on JDBC (PX-I5).
- **Why**: the earlier checker was dialect-blind and could not handle BIGQUERY backticks, so a dialect bypass was
  needed. The checker is dialect-aware, so that premise is gone, and bypassing BIGQUERY would only lose the
  read-only safety gate.

<!-- generated: spec-links — do not edit -->
- **Code**: `PhysicalSqlGateway#verdictFor` · `SemanticSqlGateway#toExecutable` · `SqlReadOnlyGuard#check`
- **Tests**: `SqlCompilerTest` · `SqlReadOnlyGuardTest`
<!-- /generated -->

#### PX-A6 · There is no inbound (reverse) variant
- **Applies to**: the transport axis
- **Rule**: quvi-data does not listen as an MCP server for a customer orchestrator to long-poll pending SQL jobs. Every path
  that cannot connect directly goes through this proxy. MCP is just one more endpoint that can sit behind the proxy;
  it is no reason to widen the transport axis.
- **Why**: with two values, one judgment, "direct or not", settles every branch. A third value (this variant was once
  designed as `MCP_INBOUND` and retired, with neither a stored value nor running code) would split every place using
  that judgment (dispatch, reachability, introspection, the nightly batch) three ways, and real demand to pay for it
  has never come. When it does, this decision is reversed.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConnectionType` · `DbTransport`
- **Tests**: none
<!-- /generated -->

#### PX-A7 · No gateway implementation lives in the repo; the contract ships as documents
- **Applies to**: what customers receive for building a gateway
- **Rule**: customers receive the wire contract (§4 and the gateway guide), not running code. The gateway is a
  customer asset, not part of quvi-data's build output; each customer writes its own **from scratch** to its policy and
  runs it on a separate host.
- **Why**: customer-specific business logic (SQL rewrite, auth secrets, business entity mapping) cannot be built into
  quvi-data; that is the transport's purpose. And example code in the repo is **not under build or test, so it rots
  silently when the contract changes.** That happened: an example gateway (one POST, `{success,count,data}` row
  objects) never followed the three endpoints and the carrier cutover (ADR 0046), and a copy of it breaks with a
  `/sql` 404 and then a fail-loud carrier parse. A stale example is worse than none.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService`
- **Tests**: none
<!-- /generated -->

#### PX-A8 · The two identifiers in one request bind differently
- **Applies to**: `workflowId` and `userId` of a delegated request
- **Rule**: a gateway may use `workflowId` freely for its own audit, rate limiting and debugging, or ignore it.
  Ignoring `userId` runs the statement under another permission (PX-I7).
- **Why**: one names an execution, the other decides whose permission it runs under.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProxyService#executeQuery` · `SqlExecutor#execute`
- **Tests**: none
<!-- /generated -->

#### PX-A9 · The dialect has two roles: quvi-data's SQL dialect and the gateway's routing hint
- **Applies to**: a PROXY DB Source's dialect
- **Rule**: it is (1) quvi-data's own hint for which dialect to build execution and plan SQL (`/sql`, `/explain`) in, and
  (2) a routing key a customer can use where the gateway routes to one of several backend DBs. Because it serves both,
  a connection has exactly one dialect. Introspection's dialect is fixed inside the gateway, so introspection is not
  a target of (1) (PX-C13).
- **Why**: a gateway may be a thin proxy to one backend or a routing proxy to several. Either way quvi-data needs one
  dialect per connection, and the routing mechanism (separate hosts, body extension, headers …) is the customer's
  decision.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#transport` · `DialectSyntax` · `InformationSchemaService#strategyFor` · `ProxyService#executeQuery`
- **Tests**: `DbBrowseIdentifierQuoteTest`
<!-- /generated -->

#### PX-A10 · The auth scheme is the customer's; quvi-data carries the header
- **Applies to**: the `Authorization` header (PX-C2)
- **Rule**: its value is interpreted by the gateway, so a customer uses its own policy freely (IF server JWT, HMAC,
  basic, mTLS …). quvi-data carries the password value written on the DB Source without adding a single prefix.
- **Why**: who owns authentication decides the freedom. In this transport quvi-data opens the TCP connection and the
  gateway verifies, so quvi-data has no auth responsibility and nothing to standardize. Had it come to quvi-data, one standard
  would have had to be fixed; the retired inbound variant mandated OAuth 2.1 alone for that reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#dbUserPw` · `EgressHttpClient#postJson` · `ProxyService#authHeaders`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Everything inside the gateway**: SQL rewrite (table → function, column meta conversion …), auth secret
  management (JWT, HMAC, AES, whatever the method), business entity catalog mapping (view function names and
  arguments differ per customer), customer identifier conversion (`workflowId` → a customer identifier). All are the
  outside's responsibility; this spec neither defines nor enforces them.
  - **Boundary refinement 1, shaping into a permission-friendly form**: the boundary above stands (permission filter
    rewrite is outside), but quvi-data shapes generated SQL into a form that permissions slot into easily (values
    uninterpreted, filled by an outside filler). Values, judgment and rewrite stay outside; only cooperation on shape
    is in quvi-data, a refinement, not a reversal. Detail: [`access_shaping.md`](access_shaping.md),
    [ADR 0023](../adr/0023-rls-cls-shaping-value-external-shape-in-quvi.md).
  - **Boundary refinement 2, substitution**: quvi-data fills placeholders from **attributes the caller hands over with
    the identity**. It writes in a value it was given; the *judgment* stays outside: who is in which department is
    decided by the IdP and the customer, and quvi-data writes down their answer. quvi-data owning judgment tables (which
    department may see which table, …) is not part of this and stays outside. So **the gateway is an option, not a
    precondition, for per-requester permission**. Detail:
    [ADR 0161](../adr/0161-quvi-fills-the-placeholder-from-attributes-it-is-handed.md).
  - **Boundary refinement 3, enforcement**: on a direct connection with Execute as subject on, quvi-data's JDBC transport
    **switches the DB session's identity to the execution subject** before running: the direct transport boundary
    does what the gateway does with `userId`. Who can read what is still decided by the customer DB's GRANT and
    POLICY; quvi-data only says who. Delegated connections are unchanged: the gateway does it there. Detail: SX-I10 ·
    `db_connection.md` §4 ·
    [ADR 0167](../adr/0167-direct-connections-run-as-the-subject-when-the-connection-says-so.md).
- **Operating the gateway**: key and IV management, business or contract identifier mapping, the view function
  catalog, backend base URLs, how it is deployed and started. All customer-side; quvi-data does not own them.
- **A gateway's validate endpoint or tool**: whether it has dry-run validation, and under what contract, is the
  customer's decision; quvi-data does not impose it (PX-I5).
- **A bind parameter or prepared statement contract**: the gateway receives SQL strings only (PX-I4). Bind
  parameters lie outside the contract; introducing them means changing §4 itself.
- **The schedule of Query Guard's nightly batch**: its cron and retry periods are operating decisions. What is collected per
  transport is PX-I6; the rest belongs to the Query Guard domain or operations.

## Appendix

### Open questions

- **What must a gateway provide before nightly execution and timing open on PROXY DB Sources (PX-A3)?** A time
  measured on PROXY is DB execution + gateway + network. It is not a mere quality signal but **the measured anchor of
  safe pool entry and demotion** (YJ-Q018, YJ-Q019), so contamination is not diluted; it sets as the reference.
  The two directions differ: **inflated**, fast SQL fails to be promoted, the pool does not fill, and the gate never
  intervenes on that DB Source (YJ-Q025); **deflated** (a gateway result cache …), heavy SQL enters as a safe
  reference. Revalidation runs *the same SQL repeatedly*, so behind a caching gateway the latter is the normal path,
  not an exception. A per-DB Source threshold absorbs a constant offset but **not variance** (network jitter, gateway
  load), so promotion and demotion flap.
  - A heavier constraint: HTTP has no counterpart of a query timeout, so **there is no way to cancel a runaway
    query.** When the client gives up, the gateway and the DB behind it keep running. Nightly execution runs SQL
    *that may be slow on purpose*, which collides head-on with protecting the production DB from runaway queries.
    quvi-data's timeout is global (`app.proxy.response-timeout-ms`), so it cannot cap measurement at the per-DB Source
    threshold the label derives from (YJ-Q014). The gateway also serializes the full result payload.
  - **Candidate resolutions**: (a) have the gateway put the **DB-side execution time** in the response `meta` (quvi-data
    reads only `typeVocabulary` there, so there is room for a new key): quvi-data then measures DB time rather than the
    round trip and the contamination goes; **the request contract (PX-I4) does not change.** (b) require
    **server-side cancellation or a time cap**, a separate requirement (a) does not cover.
  - So this is **a survey of the other side's capability**, not our wiring design. Until both are confirmed it stays
    JDBC-only (PX-A3); decide by whether the gateway of a customer with real demand can provide (a) and (b).
- **PX-C7 row 1 — under a `native` declaration, how is a token the vendor table lacks read?** The old text says only
  that the vendor table "beats" a carrier token. Option "as a carrier token or Types name": `native` gives the vendor
  table precedence, and the standard readings remain as fallback. Option "fold": `native` declares that every type is a
  vendor name, so a token outside the vendor table is unknown. Today the code does the first.
- **Does the catalog qualifier of a three-part name take the guard?** On PROXY with BigQuery, Snowflake or Databricks
  the catalog goes in front of `schema.table`. Today it has its own check when the DB Source is saved, and a value
  that fails is left out of the SQL instead of rejected. Option "guard": one check for every identifier in delegated
  SQL, and a bad catalog fails the request. Option "its own check": a catalog is a connection setting, not a name
  picked per request; PX-I4 row 2 then names that exception.
- **Can the gateway compare an encrypted column after decrypting it, and by what mark?** Today a mark means only "encrypt
  this value" (condition) or "decrypt this result cell" (output, outermost `SELECT`), so the DB evaluates a condition on
  ciphertext and a `LIKE`, a range or an ordering on an encrypted column cannot be expressed (PX-IENC3 row 7). Those
  positions reject the query, and a mandatory Access Rule written that way rejects every query on its table. Opening
  them needs a new mark in the contract (a condition-side decrypt) and a gateway that can evaluate it, which means
  fetching rows and filtering them there. quvi-data cannot decrypt a customer column itself (the keys and the module belong
  to the gateway). Until a gateway of a customer with real demand confirms it can, rejecting stays; decide by whether
  it can.
