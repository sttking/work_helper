# Config Binding (where settings enter the code) — Business Intent

> ID prefix: CB
> Related: `deployment.md` (what a deployment server actually runs), `secret_at_rest.md`.

## 1. Purpose / Why

Where a server connects, how long it waits and which features it turns on come not from code but
from settings that differ per deployment. Almost every point where a setting enters the code carries
a default (178 of 182 when this standard was set), so **a misspelled key raises no exception and no
warning: it falls back to the default and the server starts normally.** A server whose settings took
effect looks the same as one whose settings did not. The problem is not that something is broken but
that **a break cannot be seen**, and this repo cannot check it either: a deployment server runs only
the container image, its own `docker-compose.yml` and its own `.env`, and those normally differ from
what is committed here (DEP-D1). This spec fixes two things: **which keys must pass through the
deployment's hands**, and **how one knows such a key took effect**. Whether a value is right
("is a 30-second timeout correct") is out of scope.

## 2. Tiers and vocabulary

The tier comes first; without it "why does this key have a default" has no answer.

### States

| Tier | Criterion | Surface | When unset |
|---|---|---|---|
| L0 required to start | without it the app can do none of its work | yml `${ENV}` with no default | refuse startup (CB-I7) |
| L1 required per deployment | the value depends on **facts of the deployment environment** (topology addresses, customer identity, license, instance identity); a default is right only by chance | yml `${ENV:default}` + startup log | start; the startup log shows it |
| L2 tunable per deployment | the default is usually right, but environment traits (customer DB, network, feature tier, retention policy) can change it | yml `${ENV:default}` | start |
| L3 code constant | the value comes from **the code's internals** (token budgets, algorithm parameters) and a deployment has no reason to change it; includes global fallbacks already overridden through the DB or a screen | none | start |

### Actions

| Action | Meaning |
|---|---|
| declare | List a key in yml, as a `${ENV:default}` placeholder or a literal. |
| start | The app starts and serves, with defaults where values are unset. |
| refuse | Refuse startup: the app does not start. |
| log | Write the key's resolved value, or the meaning of its being unset, in the config surface block of the startup log. |
| gate | Register a bean only when a property condition holds. |
| consolidate | Move a key's injection points into one binding owner. |

### Other terms

- **Config surface block**: the block the startup log prints once (`=== config surface ===`), one
  line per declared L1 and L2 key.
- **Unset / empty**: unset means the variable is absent from the process; empty means present as `""`.

#### CB-I1 · Every L1 and L2 key is declared in yml
- **Applies to**: L1 and L2 keys
- **Rule**: each is declared as `${ENV:default}`. L1 or L2 keys that exist only in code: 0.
  Exception: CB-A5.
- **Why**: yml is where a deployment reads which env names exist (CB-C1); a key only in code is
  invisible to it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### CB-I2 · Code default and yml placeholder default are the same string
- **Applies to**: L1 and L2 keys
- **Rule**: the code's default and the yml placeholder's default are equal as strings.
- **Why**: the yml default is the one that applies, so a differing code default misleads whoever
  reads the code.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService` · `ConfigSurface` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### CB-I3 · A yml literal and the code default are the same
- **Applies to**: L3 keys declared in yml as a **literal**
- **Rule**: the code default equals the literal. CB-I1 to CB-I3 are locked by one property test in
  quvi-data and one in web_quvi, comparing the code's config surface declaration with yml; a mismatch
  fails the build.
- **Why**: yml always wins, so a differing code default is dead and only misleads the person
  reading the code.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRefBuilder` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### CB-A1 · L1 is exposed, not refused
- **Applies to**: L1 keys
- **Rule**: an unset L1 key does not refuse startup; it is logged (CB-I4). Only L0 refuses. It is not an exception that the
  license (`quvi.license.value`) is L1: without it every build still starts, and one CI made serves nothing
  (`deployment.md` DEP-D23). It is logged as set or unset only; its fields have a startup line of their own.
- **Why**: strictness is paid not here but **at customer sites nobody here can reach**. Measured,
  L1 holds no key worth a startup failure: for each of its keys, unset is not by itself a fault.
  The ones whose empty value turns a feature off are the CB-I4 L1 lines. The others start on a
  default that is wrong only for some deployments:
  - `quvi.public-base-url` defaults to localhost. A deployment that outside clients reach (MCP
    OAuth redirects, result and notification links) and that leaves it unset **hands them
    localhost links with no error**; its startup line is the only trace. A deployment no outside
    client reaches works with it.
  - web_quvi's quvi-data addresses default to the standard topology (CB-A2).

  Nor was L0 just an existing behavior filed into a tier: in real container deployments L0
  was not locked either (CB-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfigSurfaceLogger` · `InstanceIdProvider` · `PublicBaseUrl`
- **Tests**: none
<!-- /generated -->

## 3. Settings surface (keys a deployment fills)

### L0 — unset refuses startup

#### CB-A2 · `quvi.api.base-url` and `quvi.api.ws-url` are L1, not L0
- **Applies to**: `quvi.api.base-url`, `quvi.api.ws-url`
- **Rule**: they have no code default and so look L0, but yml always supplies one
  (`${QUVI_API_BASE_URL:http://quvi:8199/v3}`), the property always resolves, and they are L1.
- **Why**: the tier follows what happens when unset, not how the code reads the key.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CB-A3 · `cors.allowed-origins` does not refuse an empty value
- **Applies to**: `cors.allowed-origins`
- **Rule**: like `quvi.api.key` it can be empty, but an empty value does not refuse startup.
  Only keys whose empty value is itself a fault are refused (CB-I7).
- **Why**: a same-origin deployment behind the nginx reverse proxy works with it empty; refusing
  would stop deployments that run fine today.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CB-I7 · An empty L0 key counts as unset
- **Applies to**: L0 keys whose empty value is itself a fault
- **When**: the app starts
- **If any**:
  - the key is unset
  - the key is empty
- **Then**: refuse startup. The service that reads the key enforces it in its own startup check of required settings: web_quvi for the key it presents to quvi-data.
- **Otherwise**: start
- **Also**: quvi-data reads the same `QUVI_API_KEY` only as the key it accepts on web_quvi's log push, and an empty value there is not a fault: a deployment with no web_quvi (quvi-data beside quring) starts with that door closed, and a person stands by the trusted issuer's token (`mcp_server_forward.md` MSF-IA10). Which of the two a deployment is, is told by whether it sets the key: set means web_quvi is in front and the push door takes exactly that key, unset means there is none.
- **Why**: leaving the yml default off does not lock L0. A compose file passing
  `QUVI_API_KEY: ${QUVI_API_KEY}` without a guard, with no value in the host `.env`, prints one
  warning and **injects an empty string**; the placeholder resolves (`quvi.api.key=""`), the app
  starts, and every call delegated to quvi-data returns 401: "login works but the screen is empty". The
  lock lives in the app because what reaches the server is the container image and its compose file
  may differ from this repo's (DEP-D1); this repo's compose passes the key through as it is and leaves the
  refusing to web_quvi, so a deployment with no web_quvi starts quvi-data without one.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConsoleHopKey#ConsoleHopKey`
- **Tests**: `ConsoleHopKeyTest`
<!-- /generated -->

### Environment variables yml references

#### CB-C1 · The env-name list lives in yml; only the five without defaults are contract
- **Applies to**: the env names a deployment writes in `.env`
- **Rule**: the full list is not copied anywhere; it is read from yml when needed:
  `grep -rhoE '\$\{[A-Z_][A-Z0-9_]*' */src/main/resources/application*.yml | sed 's/\${//' | sort -u`.
  The contract is only the five with no default: `SPRING_DATASOURCE_URL`, `DB_USERNAME` and `DB_PASSWORD`
  (a failed datasource connection already stops startup), web_quvi's `QUVI_API_KEY` (quvi-data reads
  it with an empty default, CB-I7) and web_quvi's `CORS_ALLOWED_ORIGINS`. All others have defaults, and no default points at a vendor-hosted environment.
- **Why**: a transcript is not locked and drifts (it drifted twice in three weeks), while yml is in
  this repo and readable offline. With nearly every key defaulted, unset does not show as a startup
  failure, which is why the tiers and CB-I4 exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### CB-I8 · Every env the app receives is declared in yml, and code never reads the environment
- **Applies to**: the env names `docker-compose.yml` passes to the services, and production Java in
  quvi-data and web_quvi
- **Rule**: each env name compose passes to a service is a `${ENV}` placeholder in that service's own
  `application.yml` (an env only the other service reads does not count), and no production code calls
  `System.getenv`. Exempt: `TZ` and `JAVA_MAX_RAM_PERCENTAGE`, which the OS and
  the JVM read, not the app. A new env is added by declaring it in yml first (CB-I1); an env the app
  does not read is removed from compose.
- **Why**: Spring maps an env name onto a property on its own, so a yml literal plus a same-named env
  works while appearing in no env list (CB-C1 greps yml placeholders); a direct `System.getenv` has no
  yml entry at all, so a deployment that cannot set env (a WAR on a WAS) cannot reach it. Both
  happened: `QUVI_WORKFLOW_DATA_*` and `APP_THEME_PRIMARY_COLOR` lived as literals, `DUCKDB_DATA_DIR`
  was passed and read by nothing, and the egress TLS skip was read from env by one call path and
  from yml by another. The lock is a static check (`script/check_env_entry.py`, run by the PR check on the
  repo checkout), not a convention, because the next env is added by someone who has not read this spec.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/check_env_entry.py`
- **Tests**: none
<!-- /generated -->

## 4. Contract when unset — keys whose value switches a feature

#### CB-I4 · A key that turns a feature off when empty says so in the startup log
- **Applies to**: keys whose empty value turns a feature off
- **When**: the app starts
- **If all**:
  - the key is empty
- **Then**: log that it is unset and what that turns off
- **Otherwise**: —
- **Also**: the key keeps this form (changing it to an `enabled` toggle breaks the deployment
  contract). The L1 lines:

| Key | Unset means |
|---|---|
| `quvi.instance-id` | falls back to HOSTNAME, else a new UUID every boot; after a restart the instance cannot find its own rows, so startup does not end its leftovers at once (DEP-D15) |
| `system.expire.date` | the system expiry check is off; login is never blocked by expiry |
| `quvi.default-universe-id` | users with no assignment and delegated actors stay without coordinates, so their queries are refused |
| `quvi.bootstrap-api-key.value` (secret: its line says only set or unset, CB-I5) | no API key is registered at startup; a deployment where no DBA inserts one has no key, so every delegated call is refused; a deployment whose key went in another way needs nothing |

  `system.expire.date` is the one security-relevant key: empty, authentication skips the whole
  expiry check, so a misspelled key keeps **an expired system logging in**, and the only warning is
  logged when expiry blocks a login, so in normal times nothing shows. Check its startup line.
- **Why**: for such a key a misspelled name and a deliberate off look the same (both empty, no
  trace); logging the resolution at startup is the means to tell them apart.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpExternalIssuer` · `McpOAuthFrontResource`
- **Tests**: `FeatureOffKeysSayWhatTheyTurnOffTest`
<!-- /generated -->

#### CB-I5 · The startup log carries no secret
- **Applies to**: the config surface declaration
- **Rule**: a secret key is declared only as a secret: its line says set or unset, never the value
  or any part of it. Any other declared key logs its resolved value, so a value derived from a secret
  is not declared at all. `quvi.api.key` is not declared: unset, it refuses startup, so the startup
  failure, not the log, tells it apart.
- **Why**: a log is copied and kept where secrets must not be. Set or unset is still worth a line
  where an empty secret silently switches a feature off.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ConfigSurfaceLoggerTest`
<!-- /generated -->

#### CB-I6 · A conditional bean gate is an explicit `enabled` toggle
- **Applies to**: every gate
- **Rule**: gate on an `enabled`-style toggle, never on a key that "would have a value" such as a
  URL or a path.
- **Why**: the gate condition looks only at whether the key exists, before placeholders resolve, so
  `key=` (empty) counts as present, and a feature switched off by emptying its URL starts switched on.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServer#PROPERTY_ENABLED`
- **Tests**: none
<!-- /generated -->

#### CB-A9 · `quvi.ui-probe.token` is set only on a shared internal test server
- **Applies to**: `quvi.ui-probe.token` (web_quvi, and quring's quring-agent under the same name and env, PID-I26), the key of the automatic UI check entry
- **Rule**: it is an L2 secret, empty by default. Only a shared internal test server sets it, so that agents testing the
  UI there can sign in. With the key set, the entrance still opens an account only when an Access Admin allowed it for
  that account, and only as far as that allowance goes (AR-I26): a server that has the key and no allowed account lets
  nobody in. A customer deployment leaves the key empty, and then the entrance does not exist at all rather than
  refusing. The key is taken from a request header, never from the address. The same key opens one more path,
  `GET /ui-probe-accounts`, which tells the key holder which accounts the entrance would open and nothing more (AR-I26);
  it exists exactly where the entrance does.
- **See**: AR-I26
- **Why**: the test server runs the same image and compose as a customer, so the key needs an env path (CB-I8); the key
  alone proves the caller is the check, not which account it may enter, so the account's own allowance decides that,
  and empty must mean absent. The list exists because the entrance refuses every account in the same way, so a caller
  cannot otherwise learn which ones to ask for. An address lands in the front proxies' access logs; a header does not.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfigSurface`
- **Tests**: none
<!-- /generated -->

#### CB-C3 · Password login is one setting both services read, and web_quvi does not start with it off and no IdP door
- **When**: web_quvi starts
- **If all**:
  - `quvi.auth.password-login-enabled` (`QUVI_PASSWORD_LOGIN_ENABLED`) is false
  - OIDC login is not configured: its issuer, client id **or** client secret is empty
- **Then**: refuse startup. The error names the empty settings by their env names, never a value.
- **Otherwise**: start
- **Also**: the key is L2, true by default, and one env for quvi-data and web_quvi, like the chat part's toggle: quvi-data
  refuses the password doors and web_quvi hides and refuses their screens (AR-I29). quvi-data logs its value in the config
  surface block; web_quvi, whose check declares any key named with `password` a secret (CB-I5), logs one start-up line
  when it is off instead. An issuer that is set but cannot be reached is not caught here, because its metadata is read at the first
  login; the way back is turning the setting on again (AR-I29).
- **See**: AR-I29
- **Why**: off with no IdP door is a deployment nobody can log in to, and it shows only as every login failing. One
  key read by both keeps the screens and quvi-data's refusal from disagreeing; two keys would let them drift silently.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

## 5. What stays L3 and why

#### CB-A4 · Code-only keys are assigned, not missing
- **Applies to**: the keys below, which exist only in code and have no yml surface
- **Rule**: each is L3; its value comes from the code's internals.
  - **Token budgets**: `quvi.quvibot.read.window-fraction`. The window the read tools size
    against is `quvi.read.window-tokens` alone (yml surface); no consumer has its own value.
  - **Batch and sweep parameters**: `quvi.orphan-sweep.enabled` `quvi.orphan-sweep.interval-ms`
    `quvi.branch.auto-close.interval-ms` `quvi.branch.auto-close.initial-delay-ms`
    `quvi.code-mapping.auto-collect.tick-interval-ms` `quvi.code-mapping.auto-collect.initial-delay-ms`
    `quvi.anomaly-watch.enabled` `quvi.anomaly-watch.interval-ms`
    `quvi.anomaly-watch.lease-seconds` `quvi.anomaly-watch.max-turns` `quvi.anomaly-watch.max-notifications-per-run`
    `quvi.report.rows-sweep-delay-ms`
    `quvi.report.rows-sweep-initial-delay-ms` (the old `quvi.custom-report.*` path is the fallback of every `quvi.report.*` key) `quvi.workflow-data.orphan-result-grace-hours`
    `quvi.workflow-data.orphan-result-batch` `quvi.workflow-data.orphan-result-sweep-delay-ms`
    `quvi.workflow-data.orphan-result-sweep-initial-delay-ms` `quvi.audit-log.retention-interval-ms`
    `quvi.audit-log.retention-initial-delay-ms` `quvi.conversation-retention.interval-ms`
    `quvi.conversation-retention.initial-delay-ms` `quvi.agent-sql.scope-sweep-ms`
    `quvi.query-guard.pool.generation-poll-interval-ms`
    `quvi.liquibase.stale-lock-minutes` `quvi.workflow-resume.enabled` `quvi.workflow-resume.interval-ms`
    `quvi.workflow-resume.max-age-ms` `quvi.workflow-resume.max-attempts`
    `app.db-pool.salesforce-bulk-threshold-rows` (the row count above which a Salesforce extraction reads the rest
    through one Bulk API query job instead of REST pages; 0 turns Bulk off)
    `quvi.pipeline.tick-interval-ms` `quvi.pipeline.http-retry-base-ms` `quvi.pipeline.http-max-pages` (the page
    limit at which an HTTP source run fails rather than stopping short). The Pipeline's retention, network, source row
    cap, concurrency and stale limit keys are L2 and declared in yml.
  - **MCP session and stream knobs**: `app.mcp.poll-interval-ms` `app.mcp.reconnect.initial-delay-ms`
    `app.mcp.reconnect.max-delay-ms` `quvi.mcp-server.session-ttl-seconds` `quvi.mcp-server.session-sweep-ms`
    `quvi.mcp-server.stream-keepalive-ms` `quvi.mcp-server.stream-timeout-ms`
    `quvi.mcp-server.data-response.max-rows` `quvi.mcp-event.lease-seconds`
    `quvi.mcp-event.stream-timeout-ms` `quvi.mcp-event.heartbeat-ms`
  - **Coordination knobs** (quvi-data): `quvi.instance.registry.enabled` `quvi.instance.heartbeat-ms` (the old
    `app.quvibot.sse.heartbeat-ms` is its fallback) `quvi.instance.stale-ms` (the old `app.quvibot.sse.relay.stale-ms`
    is its fallback) `quvi.lease.sweep-ms`.
  - **Eval Run knobs**: `quvi.eval.case-hard-timeout-ms` `quvi.eval.access-shape-timeout-ms`
    (the old `quvi.test.rls-shape-timeout-ms` is its fallback). Each of them still reads its former `quvi.test.*` key as
    a fallback, and the `app.eval.*` keys and `QUVI_EVAL_*` env their former `app.agent-test.*` keys and
    `QUVI_AGENT_TEST_*` env — a deployment server's own `.env` may still carry the former names
  - **Default result page size**: `app.nl2sql.result-page-size` (CB-C2)
  - **Document function statement bounds**: `quvi.document.sql.max-rows` `quvi.document.sql.timeout-millis`, the row
    cap and time limit of one statement. It holds only the literals the server expanded into it, so neither depends on
    the deployment. The memory ceiling beside them, `quvi.document.sql.memory-limit`, is L2 and declared in yml.
  - **Global fallbacks of per-DB Source settings**: `quvi.query-guard.execute.timeout-ms`
    `quvi.query-guard.similarity.response-top-k`, the fallback of each DB Source's Query Guard settings. The higher
    surface is the admin screen, not deployment env, so they are not declared in yml.
  - **Packaging paths** (web_quvi): `app.report-fonts.dir` `app.theme.domain-assets-img-dir`, paths inside the
    `/app/domain-assets` mount whose other readers hard-code it; a deployment moves the mount (`DOMAIN_ASSETS_DIR`),
    not the path.
- **Why**: a deployment has no reason to change them. Declaring the Query Guard fallbacks would read as "the
  global authoritative setting" (the same reason stands in the `quvi.query-guard` block comment of
  `application.yml`).

This list is not locked either; regenerate it as the keys the code injects minus the keys yml
declares. The census must cover three forms: field injection, keys read only by a conditional bean
gate (including a gate named through a code constant, whose string sits only in the constant's
declaration), and type-binding records, whose field names are the keys under a prefix. A census of
field injection alone missed `quvi.mcp-server.enabled` for a long time.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentQueryService` · `McpDataPlaneService`
- **Tests**: none
<!-- /generated -->

#### CB-A5 · Map-valued keys are exempt from CB-I1
- **Applies to**: keys whose key set differs per deployment (e.g. `quvi.pre-authenticated.attribute-headers`)
- **Rule**: they cannot be declared as one `${ENV:default}` line. Map keys containing upper case are
  given through `SPRING_APPLICATION_JSON`.
- **Why**: binding from env names lowercases map keys.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CB-C2 · `app.nl2sql.result-inline-threshold-rows` is the one literal knob for how many rows a response carries; the page size follows it
- **When**: the app starts with `app.nl2sql.result-page-size` set
- **If all**:
  - the page size is larger than `app.nl2sql.result-inline-threshold-rows`
- **Then**: refuse startup
- **Otherwise**: start
- **Also**: the threshold is L3 (no env path) but is declared in yml **as a literal**, because it is
  **the only operating knob for how many rows one response carries**: the inline↔lazy split, the cap
  on a result page's `limit` and that `limit`'s default all follow it. To change it, edit that one
  line. The page size defaults to the threshold, so it is not in yml and is set only for a **smaller**
  default page. The literal and the code default are kept equal by CB-I3.
- **Why**: a page size above the threshold would deliver fewer rows than the advertised page size.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRefBuilder#checkPageSizeWithinThreshold` · `Nl2sqlResultStorageService#pageLimit` · `WorkflowController#getRows` · `quvi-data/src/main/resources/application.yml`
- **Tests**: `Nl2sqlResultPageLimitTest`
<!-- /generated -->

#### CB-A6 · One-off migration switches are never declared
- **Applies to**: `quvi.migration.creport-datasets-json.enabled` and `.dry-run`
- **Rule**: they are not declared in yml. Give them once through env when needed, and remove them
  from code when the migration is done.
- **Why**: declared in yml they look like a permanent setting.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDatasetsJsonBackfill` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

## 6. Why injection points stay scattered, and how far they are consolidated

#### CB-A7 · Consolidate only two axes
- **Applies to**: where setting keys are injected
- **Rule**: do not convert all injection points to type-binding classes. Consolidate only:
  1. **a prefix read through two mechanisms** (a type-binding class and field injection): merge it
     into one. Two routes for one prefix are copies that can diverge.
  2. **one key injected again in many files**: one binding owner (the three `quvi.api.*` keys were
     written in 51 places across 28 files).

  Everything else stays scattered: what already sits in one file gains nothing, and web_quvi's habit
  of gathering related keys in one class by constructor injection, without type binding, already
  gets most of the gain.
- **Why**: converting all 182 points (counted when this standard was set) makes keys class fields that the compiler and IDE see, but it
  touches 79 files and is hard to undo.

<!-- generated: spec-links — do not edit -->
- **Code**: `LogSourceProperties`
- **Tests**: none
<!-- /generated -->

## 7. Out of scope

- **Whether a value is right** ("is 30 seconds correct"); this spec owns whether the intended value
  actually arrived.
- **Storing and encrypting secrets**: `secret_at_rest.md`.
- **Checking a deployment server's real `.env`**: not reachable from here; this spec sets the
  code-side net.
- **JVM arguments**: the GC log flag (`JAVA_GC_LOG_OPTS`) and heap ratio (`JAVA_MAX_RAM_PERCENTAGE`)
  are process env read by the entrypoint and Dockerfile, not yml placeholders or app properties, so
  they are not in the config surface declaration. Owner: `/deploy-tuning` skill §8 and `observability.md`.
