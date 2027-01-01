# Project Memory

## Read the spec before you work
- **Read the `docs/spec/<domain>.md` of the domain you are changing first** — each file at the `docs/spec/` root is one domain. Code says what it does; the spec says what it must be
- **Before writing or editing a spec, read `docs/spec/AGENTS.md` and the shared convention it points to** — intent comes from the person, not the code; a bug goes to an issue, not into the spec
- **When you change a screen, read `docs/spec/ui_ux.md` and the `/frontend-component` skill** — fixes to existing screens included, not only new ones (the skill is quring-web's parts list and the taste casebook)

## Deployment
- **Prod**: GitHub Actions CI/CD only (`main` push → GHCR → auto deploy). Prod cannot be accessed or debugged from here
- **Deployment server issues start at `docs/spec/deployment.md`** (tuning: `/deploy-tuning`). A deployment server involves only **(1) the built container image, (2) that server's `docker-compose.yml`, (3) that server's `.env`** — and **those compose/env values may differ from the ones committed here (differing is normal)**

## Versioning (pom.xml)
- **The development line (`main`) is always `X.Y.0-SNAPSHOT`**; only release lines (`release/vX.Y`) carry a fixed version (`X.Y.Z`)

## Architecture
**The spec is the source of truth; code implements it.** This section gives direction only — for directory layout, read the code.

- **`quvi-data/`** — the data agent server, formerly called quvi; `quvi` now names the product as a whole (quvi-data, quring-agent, quring-web). Deployments keep its old names: compose service `quvi`, image also published as `ghcr.io/daquv-core/quvi`, `QUVI_*` keys, Java package `com.daquv.quvi`. NL2SQL agent, Semantic Layer, Document Index, operator console server, MCP forward server, test/eval harness, context (prompts/tools/rf) management. No UI. **Every channel ends here**
- **`web_quvi/`** — the former browser screens (admin and chat), replaced by quring-web and `apps/` and removed from `main`; the release lines that ship it keep their own copy. To read its code, use the last commit that has it, `663355253fe7`: `git show 663355253fe7:web_quvi/<path>`
- **`quvi-desktop/`** — the desktop app's shell (Electron; derived from an internal agent app's desktop shell without its company-internal extensions, history kept). Its own deployment unit, no container image: `npm ci && npm run typecheck && npx vitest run` in `quvi-desktop/`, CI `.github/workflows/quvi-desktop.yml`. A call kind, link message or tray row of the extension plugs in through `quvi-desktop/src/main/extensions.ts` — the shell never names an extension. What an installed app reads when it looks for an update (the release tag's form, `appId`) keeps its name
- **`quvi-mobile/`** — the phone app's shell (React Native with Expo): one web view on the server, no screen of its own that the server can draw. Its own deployment unit, no container image; `android/` and `ios/` are generated from `app.config.ts` and never committed. CI `.github/workflows/quvi-mobile.yml` makes an installable trial APK. Spec `docs/spec/mobile_app.md`
- **`nginx`** — SSL reverse proxy. The proxy conf is injected by the deployment server, not the repo (`docs/spec/deployment.md` D10)

Runtime topology and build/deploy seams: `docs/spec/deployment.md`

## Surface placement — which door a new capability goes out through

**Choosing among the four surfaces (external API, agent tool, screen, slash command) follows a fixed order — `docs/spec/ui_ux.md` is the source of truth.** Check it when building a capability and when adding a surface to an existing one.

The order: **is it called from outside (default no) → read or write → a read may have several surfaces, a write has one → if a screen, which bundle and whose.** Page or tab inside that screen follows the `/frontend-component` skill, not `ui_ux.md`.

- ⛔ **A slash command is not a kind of surface** — it is a handle on an agent tool, so no tool means no slash command (exception: it stands in for a screen on a channel that cannot draw one)

## Coding Conventions
- **Before creating a file, read the existing implementations in the same directory and follow their pattern**
- **No inline FQCNs**
- **DB compatibility**: must work with any commercial DBMS (Oracle, PostgreSQL, MySQL, MSSQL, …). No vendor-specific code (native queries ANSI SQL only, no `@JdbcTypeCode`, mind dialect differences). **Test SQL/JPQL too**
- **HTTP methods: GET/POST only on every seam** — read = GET, create/update = `POST /{id}`, delete = `POST /{id}/delete`. No `@PutMapping`/`@DeleteMapping`/`@PatchMapping`, no front-end `method:'PUT'/'DELETE'` (`docs/spec/service_seam.md`)
- **Only `Serializable` value objects go in the session; no JPA entities** — customer WAS (JEUS etc.) serializes the session. **Embedded Tomcat skips that path, so local, docker and `mvn test` never surface it**
- Entities: no prefix (e.g. `User`, `Workflow`), builder on the constructor. Two annotation tiers:
  - **Immutable (config/definition)**: `@Getter @NoArgsConstructor(access=PROTECTED)` + `@Builder` — no setters
  - **Mutable (runtime data)**: `@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder`
- **Before persisting any value, place it by DL-I20 (`docs/spec/data_layer.md`)** — a short value goes in a column of its owner row; anything with concurrent writers that need one winner, an expiry or a heartbeat gets a table of its own; only text that can exceed one column or grows without bound goes to `quvi_text_store` via `TextStoreService` (never a CLOB/TEXT/JSON column on an entity). Text only — no binary, base64 included (DL-I7, DL-I14)
- **Script venv packages**: `uv pip install`, not `pip install`. venv path: `script/.venv/`
- **No front-end CDN (air-gap)**: vendor JS/CSS libraries under `static/` — admin part `static/js/libs/`·`static/css/libs/`, chat part `static/chat-js/vendor/`·`static/chat-css/vendor/`, shared by both parts: one copy in `static/shared-js/vendor/` (e.g. Monaco — do not copy per part)
- **No customer names, customer cases or customer account ids in code, comments, tests, fixtures, specs or seed**. One build ships to every customer, so a name written for one is shown to the others. Use neutral values (`user1`, `Acme`) and generic examples; when a past case matters, cite its issue number — the issue says which customer. `script/check_customer_terms.py` (PR check) matches every tracked file against `script/customer_terms.txt` — add a new customer's names and account ids there (it can live in the repo because `script/` never goes into a jar or image)
- **Product vocabulary in code follows `docs/spec/ui_glossary.md` exactly** — comments, javadoc, logs, exception messages, prompts and tool descriptions sent to an LLM, and names in code too (packages, classes, methods, fields, variables, files). A name keeps an old or forbidden word only when renaming it is unavoidable — it is stored at customer sites and cannot be converted (sequence names, Audit Log lines, keys inside files customers hold such as exports; a table or column is renamed by a rename changeset, one per domain, `docs/spec/data_layer.md` DL-N3, and a stored enum value or text_store key is converted once at startup, DL-A2) or code outside this repository reads it (MCP paths, tool names and fields, and the few paths outside systems call or hold as links, `docs/spec/service_seam.md` SS-C4). quvi-data's own API is not one of them: it is never exposed outside, so every quvi-data path and field is the web_quvi↔quvi-data contract — rename both sides in one PR. A config key or env var set on deployment servers is not unavoidable: rename it with an alias that still reads the old name. The same holds for a tool argument, setting area or setting field already stored in Suggestions, cards and Audit Log lines: rename it, keep reading the old name (`@JsonAlias`, `SettingArea#formerNames`, `SettingEdit` former fields), and keep the Audit Log rule for the old name beside the new one. Do not translate (`Semantic Layer` is never "의미 계층"/"시맨틱 레이어"), do not coin synonyms (`Document` → "문서 항목", `Document Index` → "문서 색인"), do not use retired names (`머신러리`·`피드백 원장`·`Note`·`Clip`·`Origin`·`Alchemist`·`Unstructured`·`Custom Report`·`QuviBot`)

### Javadoc and comments — only what code cannot tell

No API docs are published, so javadoc is **a note to the next maintainer**.

- **Test: *if this comment were deleted, would the reader lose anything?*** If not, delete it. The reader sees the code beside it, so what the body shows is restatement, not contract — `@param` type, shape and default included
- **Default is no comment.** Write one only for:
  - `contract` — caller obligations types cannot express: nullability, units, ranges, thread safety, close/ownership, call order
  - `why` — why not the obvious approach (trade-off)
  - `trap` — "changing it this way breaks it"
- **Do not write**: signature restatement (`@param nodeId Node ID`) · method tables of contents in class docs · changelogs, history, incident logs (git log owns those) · copies of spec text · the same explanation repeated N times · **references to docs (spec/adr) the reader does not need** (they go stale fast)
- **Placement**: class doc = one-line identity + invariants spanning the class (1–6 lines) · method doc = contract only (**usually 0 lines**) · **rationale lives in inline `//`**. Promoting rationale to javadoc copies it onto every method

### quring (quring-agent · quring-web) — quvi-data's Orchestrator and web_quvi's screens moved, then redesigned where a quring spec says so
- ⛔ **A screen action ships with its conversation tool** (QRG-I8, AGH-I35) — whatever a person can do on a quring screen, the agent can do behind a confirmation card, what is done to a conversation or a room included. A new write fails `WriteEndpointParityTest` until it has an area, a tool or one of the closed reasons
- **Read `docs/spec/quring.md` before designing or changing anything in quring** — the principles a feature is judged by: one source for every customer, what customers differ on is a setting with someone who may change it, an agent manages those settings, only a person answers a write confirmation, and there are sessions and messages but no notifications
- **quring is a solution delivered to customers, not one company's own agent** — nothing that only one company needs goes into quring's code: not its tools, its names or its addresses. A deployer's own tools are separate services deployed beside quring and attached to it as registered MCP servers, with the person's OAuth consent. What quring owns is the generic way to attach and run tools: the MCP server registry and server grants, the conversation sandbox, and the address a tool is met at. Before adding something to quring, ask whether a customer would want it; if not, it is a tool beside it.
- **The folders are `quvi-agent` and `quvi-web`, the packages `com.daquv.quviagent` and `com.daquv.quviweb`; the images are `quvi-agent` and `quvi-web`, and settings are read as `QUVI_AGENT_*` and `QUVI_WEB_*`; the deployed services are still called quring-agent and quring-web** — a branch from before the rename takes main in with `script/rename_to_quvi.py` (its first lines say how). `com.daquv.quring.agent.migration.AppsWithoutUniverseMigration` keeps its old name and the changelogs keep every letter: Liquibase counts the class name in the checksum of a changeset already applied, and a server whose changeset "changed" does not start. New migration classes go to `com.daquv.quviagent.migration`
- **quring-agent is quvi-data's chat Orchestrator taken out; quring-web is web_quvi's chat screen taken out** — both are already proven at enterprise customers. Before building anything there, read the feature's `docs/spec/<domain>.md` and its quvi-data / web_quvi implementation (web_quvi's from the commit named under Architecture), then **port it**: the same behaviour, wording, numbers, CSS classes and shortcuts. Copy the code, CSS and tests in; do not redesign on your own
- **Differ only where quring's design changed it** — the default chat and its sub-sessions, the work pane, rooms between people (`sub_session.md`, `conversation_list.md`, `messages.md`), Session·Workflow records, quring's identity and tokens, quvi-data's `/mcp/data` attached as an MCP server, presets, several participants in a conversation. There the quring spec and its issue win over web_quvi's screen. Any other difference goes in the PR as a "differs from quvi-data / web_quvi" table with its reason; without a reason, do it as they do
- **Done means the same as quvi-data / web_quvi, for what is ported** — their tests for it ported and passing. A side-by-side screenshot against web_quvi on a server is not a closing condition: an issue closes on its merge

### quring-web
- **Draw a screen from the parts in `quvi-web/frontend/src/components/`** — a screen's own CSS keeps only that screen's layout. Missing variant → a modifier on the part, not a redraw in the screen (`/frontend-component`)
- **No `alert()` / `confirm()`**: `showAlert(msg, type)` (toast) and `await confirmDialog(msg, opts)` (confirm); multi-line explanation goes into `<InfoTip>`
- **Colours, radii and fonts only through `src/styles/tokens.css`** — a colour literal anywhere else fails `tokens.test.ts`; a new colour token gets a light and a dark value
- **What quring-web takes from web_quvi (icons, fonts, logo, renderer, vendor libraries) is copied into `frontend/src/vendor/`** — that copy is the original now

## Testing
- **Failsafe (`@Tag` integration tests) does not run in `mvn test`** — it belongs to `script/integration-test.sh` (dialect-it, sqlglot-it etc. need containers)
- **Integration test skeleton** — new integration tests extend the per-project base:
  - **quvi-data**: `BaseIntegrationTest` (`@SpringBootTest` + `@ActiveProfiles("test")` + `@Transactional`), H2 in-memory
- **quvi-data unit tests run in parallel per class** (`quvi-data/src/test/resources/junit-platform.properties`):
  - **A test that starts a Spring context needs a `@ResourceLock` on its DB** — `"h2-" + <its DB name>`, so the classes of one DB queue among themselves and beside those of another. Extending `BaseIntegrationTest` does it (`SharedDatabaseLanes` spreads those classes over a few DBs by their names); a context that does not extend it declares its own DB with `TestDatabases` and the lock with it
  - **A test that creates a new context (`@MockBean`, its own `@SpringBootTest`, `@TestPropertySource`) or disables rollback declares its own DB with `TestDatabases`** — otherwise its `create-drop` wipes another context's schema and unrelated tests fail at random. A `BaseIntegrationTest` subclass declares one only when it needs its own context, and joins a shared name (`TestDatabases.ROLLBACK_OFF`) instead of coining one per class (⛔ never on a subclass that needs no new context)
  - **What costs is the number of context variants, not tests** — `SpringContextBudgetTest` enforces the cap
  - **A test asserting an elapsed-time bound is `@Isolated`**
  - **A test that captures logs (`ListAppender`) or calls `Locale.setDefault` is `@Isolated`** — loggers and the default locale are JVM-wide, so a class running beside it breaks it only sometimes (`JvmGlobalStateTestsAreIsolatedTest`)
- **quring-agent unit tests run in several JVMs, class by class** (`surefire.forks` in its pom) — inside one JVM classes run one after another, so they share a context and its H2 without locks. What two JVMs could share is outside them: a fixed port or one opened and closed to get a dead address (use `RefusingPort`), a fixed file path, one real DBMS (`docker-compose.agent-it.yml` runs with one fork) A `@TestConfiguration` nested in a test class gives that class a context of its own even when its content equals another's (about 5 s in CI): import a shared one, as `TestPeople.Identity`, and leave no rows another class on it trips over.
  - **A context's own sweeps do not run in tests** — a new `@Scheduled` that writes rows and runs more often than hourly gets its interval turned up in `src/test/resources/application.properties`: on the real clock it ends rows a test set up on its own clock
  - **Liquibase runs once per test run** — `SchemaAppliedOnce` copies its result into the H2 of every later context, in the other test JVMs too
- **A test that needs the master changelog applied uses `AppliedChangelog`** (applied once per JVM, per context). Calling `liquibase.update()` directly adds 20s to the build for that one class

### Test purpose — write only tests worth having

`docs/spec/*.md` is the primary source of truth for invariants and intent. A test does not supplement the spec; it carries *the boundaries the spec cannot reach* in executable form — **every new test class must fall into one of these five, or it is not written.**

- `boundary` — a system seam contract (e.g. quvi-data↔LLM provider HTTP, quring-agent↔quvi-data MCP, DB dialect). Use real containers/HTTP where possible (see the `@Tag("dialect")` pattern)
- `invariant` — an executable lock on a spec invariant. **State the claim it locks as a sentence; do not cite spec file names, `§` or bare numbers** (coordinates drift). If the rule is a rule card, add a `Rule: CL-I4` line to the class javadoc — `script/spec_links.py check` verifies it
- `incident` — prevents a past production/dev bug from recurring. One line with date and symptom (and the issue number if needed) — no customer name
- `property` — a quantitative guarantee (count, latency bound, size, complexity) prose spec cannot express
- `refactor-safety` — a pure behaviour-level (input → output) regression signal. **No `verify(mock).*`** (couples to implementation); not for meaningless paths like one-line delegation

## DB Access
- **No direct DB access, reads included** — never connect with CLI clients like `psql`/`mysql`, not even for SELECT. Get DB information through the project's sanctioned tools (e.g. `script/dump_ddl.py`) or the application API

## DB Schema Migration (Liquibase)
- **Rules: `docs/spec/data_layer.md`; procedure: the `/write-db-changeset` skill** — read both before writing a changeset
- **Never change schema/data with direct SQL** — always a Liquibase XML changeset. **Never edit a deployed changeset** (checksums)
- **Always ask the user how to bump the version for a new changeset** (e.g. `v1.0.0` → `v1.0.1`). Never add to an existing version directory
- **The app (Java) alone owns referential integrity and cascade — do not rely on DB FKs.** New FKs are NO ACTION + `context="with-fk"`, and the parent delete path deletes children explicitly
- **No CHECK constraints on value sets (enums)** — the application enum owns the allowed values
- **Identifier names are `{prefix}_{table}_{column}`**, max 63 chars — **never rename an existing name for being long**

## Context Seed Data (prompts / tools / response_formats)
Rules: `docs/spec/context.md` (CTX-I1–I5); tool authoring: the `/tool-authoring` skill. Read both before changing.

- **Change context data only in `quvi-data/src/main/resources/seed/`** — changesets are schema-only. Seed rows are product-owned, re-applied to existing deployments on every startup, and operators cannot edit them
- **Change the Korean (`prompts/`) and English (`prompts/en/`) standard prompts together.** Tool `description`/`parameters` are English only
- **`seed/prompt_history.yaml` is frozen — never edit it**
- **Standard prompts that load on every question carry only what every business domain uses** — procedures only some domains use go to Product skills (`seed/skills.yaml`)
- **Seed nothing into custom context (custom memory/skill)**
- **Javadoc minimalism does not apply to tool `description`/`parameters`** — the reader is an LLM that never sees the handler code
