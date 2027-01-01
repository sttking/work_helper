# Document — Business Intent

> ID prefix: DOC
> Related: ADR [`hm7e04`](../adr/hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)
>   (documents are found through a Document Index; the authoring machinery retired) ·
>   [`embqfs`](../adr/embqfs-a-document-is-one-row-with-an-authored-entry-on-the-version-axis.md)
>   (a Document is one row; written entries and Document Queries ride the Version axis) ·
>   [`0138`](../adr/0138-unstructured-knowledge-enters-as-a-column.md) (entry fixed to the customer RDB) ·
>   [`0142`](../adr/0142-unstructured-origin-is-a-row-and-designation-takes-a-row-key.md) (the unit is a row key) ·
>   [`0144`](../adr/0144-execution-without-a-person-gets-a-designated-one.md) (designated person) ·
>   [`0146`](../adr/0146-unstructured-source-is-a-query-like-code-mapping-collection.md) (the source is a Document Query) ·
>   [`0159`](../adr/0159-retrieval-narrows-and-the-llm-decides.md) (retrieval narrows, the LLM decides).

## 1. Purpose / Why

An agent that answers from data needs not only the data but the prose that interprets it: consultation records, issue bodies, review
opinions, minutes. The need is one sentence: **let an agent find prose by what it is about, on a DBMS that has no LLM
functions.** This domain owns the door prose comes in through and the way the agent finds and reads it.

quvi-data does not fetch the prose. Instead of a connector per prose service, **it is pointed by one SELECT statement at
prose already loaded in the customer DB.** Most deployments already load it; where not, that is one job per
deployment, while quvi-built connectors would be (deployments × services), and access stays inside the customer's
boundary. So the product's boundary is one sentence: **quvi-data reads only what SQL reaches.**

**A Document is one row** of the statement's result. A thread of messages or a document split over rows is several
Documents, and their continuity is written where a reader sees it: a description cites another Document by
`[[name]]`. The statement still decides what a row is (a join, a filter, a title column), so loading shape stays the
customer's.

Finding is the Semantic Layer's own way, applied to documents: a semantic table or semantic column keeps the DB's
name and description and a semantic name and description sit over them; retrieval is lexical; the agent, an LLM,
chooses from the short list. Here each Document keeps the name its statement and key give it, and **a name and a
description a person or the agent writes sit over it**, the way a Semantic Context Skill is written, on a Branch; what
people write rides the Semantic Layer Version axis and what the system observes is shared. quvi-data calls no LLM, so a
Document nobody has written is found by its derived name alone. The agent searches those names and descriptions with
one SQL function and reads the document itself, in slices, with another.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| standing | A Document for a Document Key the statement yields; it is searchable. |
| retired | A Document out of search and kept, with its reason: withdrawn (a person withdrew the statement) or disappeared (the key stopped being yielded) (DOC-I7). |
| read failed | A Document Query that did not run to the end under its Operator. One state whatever the cause (permission, a physical column gone, a statement error, unreachable). |
| PENDING | A standing Document whose generated entry has no description: it is searchable by its derived name alone (DOC-I15). |
| READY | A standing Document whose generated entry has a description. |
| written | A Document has a written entry on a Version: on that Version it wins over the generated entry (DOC-I20). |
| drifted | A written entry whose checksum differs from the content checksum the Document holds (DOC-I22). |

### Actions

| Action | Meaning |
|---|---|
| register | An admin saves a new Document Query with its fields on a Branch (DOC-C7). |
| edit | An admin changes a registered Document Query on a Branch. |
| withdraw | An admin removes a Document Query on a Branch. |
| trial-run | Run the wrapped statement once under the Operator before saving, reading a few rows (DOC-C7). |
| save | Store a registration or edit on a Branch; it reaches active main by merge (DOC-I9). |
| reject | Refuse a registration, an edit or a call, saving or changing nothing. |
| warn | Tell the admin at registration; saving still proceeds. |
| enumerate | Run the statement to the end and list every Document Key with its change token. |
| read | Get a document's content under the Operator: its row's context columns and `body`. |
| skip | Leave one document unread, saying the reason to whoever asked. |
| stand | Make a Document for a newly enumerated Document Key. |
| retire | Put a Document in the retired state: out of search, kept. |
| write | A person or the agent (`EditDocument`) stores a Document's name and description on a Branch (DOC-I20). |
| revert | Remove a Branch's written entry so the generated entry serves again (DOC-I20). |
| serve | Use an entry on a Version for search, `DOCUMENT_READ` by name and citations (DOC-I20). |
| mark | Flag a written entry as drifted, to the person managing Documents and to the agent (DOC-I22). |
| refresh | Enumerate, stand and retire (DOC-I18). |
| lease | Take or renew the single-flight lease under which one party runs a refresh (DOC-I19). |
| place | Put a file in the conversation's agent workspace for it to open with its own tools. |
| notify | Show the person one warning line in the turn. |

### Other terms

- **Document**: one row of a Document Query's result, addressed by its Document Key. Its prose stays in the customer DB
  (DOC-I4). The Document row in quvi-data holds its identity, its change state and its generated entry; it is shared by
  every Version.
- **Document Query**: one SELECT statement an admin registers. Its result forms documents. It has the same shape as Code
  Mapping's collection query: the statement is free and **the output column names are the contract**. It belongs to a
  Universe and rides the Semantic Layer Version axis; a **ref** that stays the same across Versions names the statement
  (DOC-I9).
- **Output contract**: the column names a Document Query's result must carry.
  - `doc_key`: the Document Key. With several, `doc_key_1`, `doc_key_2`, …, whose numbering is the key order. **At
    most eight key columns**: one identity cell must hold the whole key value, so its width sets the cap. Beyond it
    registration is rejected (DOC-I10).
  - `body`: the prose body.
  - `updated_at`: the update time. Optional.
  - every other output column is a **context column**: carried, name and value, at the head of the document text.
- **Document Key**: the value that points at one document. Two properties are required: **it is unique in the result**,
  and **it does not move when content changes**.
- **document text**: the context columns at the head, then the row's `body`. The offsets of `DOCUMENT_READ` count its
  characters.
- **entry**: a Document's `name` and `description`. The agent sees the entry and nothing else of a Document until it
  reads the body.
- **generated entry**: the name and description the Document row itself holds, shared by every Version. The name is
  derived from the Document Query's name and the Document Key when the Document stands (DOC-I15); the description is
  empty until one is recorded.
- **written entry**: an entry a person or the agent writes on one Version, with the content checksum it was written
  against (DOC-I20).
- **citation**: `[[name]]` in a written description, pointing at another Document of the same Universe (DOC-I21).
- **Document Index**: the entries of a Universe's standing Documents, which `DOCUMENT_SEARCH` searches where they live,
  in the Document rows. It is no store of its own and holds no body (DOC-I16).
- **content checksum**: the checksum of a document's text. The Document holds the last one recorded for it; a written
  entry holds the one it was written against (DOC-I5, DOC-I22).
- **change token**: a value that tells whether a document changed without re-reading it (DOC-I5).
- **read budget**: the most one `DOCUMENT_READ` call returns, a fixed share of the deployment's read window (DOC-C3).
- **Operator**: the person under whose authority a Document Query runs, chosen with the registration.
- **admin**: the person who registers and maintains Document Queries: a Semantic Layer level of that Universe, since
  Document Queries and written entries are Version rows (SV-A5). Curation readers read them.

## 3. Invariants

#### DOC-I1 · The only permanent entry for prose is the Document Query; one Document is one row
- **Applies to**: every path by which permanent prose enters quvi-data
- **Rule**:
  - nothing but an admin registering a Document Query brings in permanent prose: no adapter reading a prose service
    directly, no entry for uploading permanent documents
  - one statement stands several Documents, as many as the Document Keys it yields, each one row
  - a Document's identity is (the Document Query's ref, Document Key value). It points at the statement itself, not
    its name, body or Version, so renaming it, editing its body or carrying it to another Version keeps the same Document
    as long as the same key value comes out
- **Why**: adapters multiply by deployments and services, and each needs read permission on the whole service,
  inviting the deployment's security review; loading into the customer's own DB is one job per deployment within one
  approved access. The entry is a statement, not a column choice, because what a row is (a join, a filter, which columns
  ride along) differs by loading shape and only SQL expresses it. One row is one Document because the index is a name
  and a description over a prose value: joining rows into one document served a synthesis that no longer exists, and it
  cost an order column, a row cap and documents that could not be read. Rows that continue one another are tied by
  citations (DOC-I21). Identity is detached from the body and the Version because statements are edited often and move
  between Versions, and the entries must not lose their document at each move.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentKey` · `DocumentQueryContract` · `DocumentQueryService`
- **Tests**: `DocumentKeyIsTheDocumentBoundaryTest`
<!-- /generated -->

#### DOC-I2 · A Document Query is not on the query surface; the agent reaches documents only through the document functions
- **Applies to**: the agent's question path, and the customer DB columns a statement reads
- **Rule**:
  - the agent neither sees nor runs a Document Query; it finds documents with `DOCUMENT_SEARCH` and reads them with
    `DOCUMENT_READ` (DOC-C1, DOC-C3)
  - hiding the **customer DB columns** a statement reads from the query surface is Semantic Layer curation, not this
    domain: the admin hides prose columns with `EXCLUDED`
  - registration warns when it can recognize that a column the statement reads is on the query surface, and does not
    force hiding it (DOC-C7)
- **Why**: a condition on prose is its content ("complaints about delivery"), so structured columns cannot narrow it,
  and substring search over a prose column exhausts the call budget first; finding by meaning is what the entries are
  for. Hiding is not automatic: it needs parsing the statement, so the guarantee silently vanishes where parsing fails,
  and it would block columns that also serve structured queries (a short title loaded with the body). `EXCLUDED`
  already does the whole job (not exposed, derived definitions cleaned up), so no second value is needed.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentFunctions`
- **Tests**: none
<!-- /generated -->

#### DOC-I3 · A Document Key stands for one row, so reading is the same whichever statement it came from
- **Applies to**: reading one document, the rows of one Document Key
- **Evaluation**: first matching row, top to bottom

| # | Condition | read | skip |
|---|---|---|---|
| 1 | the Document Key yields more than one row | no: no row is that document | yes, saying the key repeats; the statement's other Documents are read |
| 2 | otherwise | yes: its context columns, then its `body` | no |

- **Also**: whoever reads a document to write its entry and `DOCUMENT_READ` read the same document text, so a quotation
  is the customer's text.
- **Why**: with one row per Document, a repeated key means the statement's boundary is wrong, and picking one row would
  pick differently at each read, unsettling change detection and the offsets of `DOCUMENT_READ`. Refusing only that
  Document keeps the rest of the statement readable while the admin fixes it; registration refuses it up front
  (DOC-I10).

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentContentSource#fetch` · `DocumentKey` · `DocumentRenderer`
- **Tests**: `DocumentKeyIsTheDocumentBoundaryTest` · `DocumentQueryWrapSeamIntegrationTest`
<!-- /generated -->

#### DOC-I4 · The customer DB is the canonical copy of the prose; quvi-data keeps no replica of it
- **Applies to**: the prose a Document Query reads
- **Rule**:
  - the prose is taken in by reference only. It is read when `DOCUMENT_READ` is called, each time from the customer DB
    under the Operator.
  - quvi-data does not integrate or migrate the prose: it holds no store of it to search, refresh or keep in line with the
    customer DB. The Document Index holds no body.
  - what a `DOCUMENT_READ` call returned is the result of that turn's execution. It is kept in the conversation record
    like the result of any other statement (NR-I17); it is not a replica of the document and nothing reads the
    document from it.
- **Why**: the canonical copy lives outside, so a replica only adds something to keep consistent and to age: the
  document's change would have to be chased, and a search over bodies would have to be rebuilt (DOC-A12). A record of
  what a turn executed is a different thing: it states what was read at that moment and is never brought up to date.
  What quvi-data does keep as its own is what people wrote about a document: its written entries (DOC-I20).

<!-- generated: spec-links — do not edit -->
- **Code**: `Document` · `DocumentContentSource`
- **Tests**: none
<!-- /generated -->

#### DOC-I5 · A change token is evidence of change only when it determines content
- **Applies to**: the change evidence an enumeration lists for one Document
- **Rule**:
  - the enumeration lists each Document Key with its change token: the pair (max `updated_at`, row count) of the key,
    under the same statement and DB Source. A result with no `updated_at` has no token.
  - an unchanged token says the content is unchanged. A moved or missing token says only that the content has to be
    read, and the content checksum decides whether it changed.
  - a token is evidence only when it **determines** content. An aggregate over the whole result is never a token.
  - **an enumeration that did not count every Document Key is never used as the whole** (DOC-I7 row 2).
  - a whole document vanishing is caught as disappearance (DOC-I7), not as a change.
- **Why**: a value *derived* from content need not *determine* it: row count and total length stay put when `abc`
  becomes `abd`, and trusting them means never reading, so the edit is missed forever. The DB moves an update time at
  every edit. A result-wide aggregate moves when any document changes and forces every unchanged one to be re-read.
  Row count joins the max because a key that gains or loses a row (DOC-I3 row 1) may not move the max: the count moves,
  so a repaired key is read again. A cut-off enumeration is not the whole because an uncounted document looks missing:
  it would never stand and its prose would silently reach no search.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentContentSource#versionOf` · `DocumentReconcileService#reconcile`
- **Tests**: `DocumentQueryWrapSeamIntegrationTest` · `DocumentTokenSeesRowCountTest` · `DocumentTokenSeesTheStatementTest` · `ReadFailureIsNotSourceGoneTest`
<!-- /generated -->

#### DOC-I6 · Documents do not ride the row and column permission axis; everyone in the Universe reads them
- **When**: a Document Query is registered
- **If any**:
  - a table the statement reads has a row rule
  - the tables the statement reads cannot be determined
- **Then**: warn the admin
- **Otherwise**: no warning
- **Also**: the entries and the text of a document read through a statement over a row-ruled table are visible to every
  user of the Universe. An entry is written from the document, so it carries the document's visibility, not a narrower
  one.
- **Why**: shaping applies just before a query executes, and enumeration and `DOCUMENT_READ` read the customer DB on their
  own, never passing that point. Reading per permission combination multiplies the cost of every read, and blocking ruled tables
  kills the feature where permissions are used. So it is **turned into a declaration**: registering after the warning
  is the admin's judgment that "the whole Universe may read this". Undeterminable tables lean to warning, because
  silence gives the same result without the admin knowing. Hiding a column the statement reads from the query surface
  is the admin's own curation (DOC-A6).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `RowRuleWarningIsJudgedOnTheSavedVersionTest`
<!-- /generated -->

#### DOC-I7 · A vanished Document is never deleted, only retired from search
- **When**: the Document set of a Document Query is judged
- **Evaluation**: first matching row, top to bottom

| # | Condition | retire |
|---|---|---|
| 1 | the Document Query's ref is no longer on active main | yes: every Document of it, reason withdrawn |
| 2 | the statement is in read failed, **or** the enumeration did not count every Document Key | no: the Document set is not judged; standing Documents stay searchable |
| 3 | a Document Key has been missing from fully counted enumerations several consecutive times (a configured streak) | yes: that Document, reason disappeared |
| 4 | otherwise | no |

- **Also**:
  - the reason is kept, so the list tells a withdrawn statement from a vanished document
  - the streak count returns to 0 whenever the key is seen in between, **only for Documents not yet retired**: a retired
    Document does not come back by itself when its document reappears; it stays retired until a person acts
  - a Document retired as withdrawn stands again when its ref returns to active main (a revert or a later merge): the
    withdrawal was a decision, and that decision was undone
  - a read failure shows as the statement's state, at the place a person fixes it (statement and Operator), and closes
    by editing or withdrawing the statement. A cause with nothing to undo on our side (a GRANT) clears itself the
    moment a run succeeds.
  - a retired Document leaves search and refresh but keeps its entry
- **Why**: a lost document does not make its entry false, and auto-deleting what the system and the admin built leaves
  nothing to restore; showing it would put a document with uncheckable grounds into answers. Keeping and hiding each
  prevent a different accident. The reason is kept because withdrawal is a decision and disappearance an observation,
  restored differently. A missing key is an observation, and a narrowed edit or a transient state also looks empty, so
  one observation does not retire. A read failure is not disappearance because its causes (permission, a physical
  column gone, a statement error, an outage) cannot be told apart vendor-neutrally: retiring blind would wipe a
  statement's documents from answers on one outage.

<!-- generated: spec-links — do not edit -->
- **Code**: `Document#retire` · `DocumentReconcileService`
- **Tests**: `ReadFailureIsNotSourceGoneTest`
<!-- /generated -->

#### DOC-I8 · Conversation attachments never enter as documents; the conversation's agent opens them
- **When**: a turn carries a file the user uploaded in the conversation
- **If all**:
  - the conversation's agent has a workspace that holds the file
- **Then**: place the file in the agent's workspace; quvi-data does not receive it
- **Otherwise**: do not use the attachment, and notify
- **Also**:
  - an attachment does not become a Document, is not put in the Document Index and adds no table to the list.
  - the data surface (MCP) has no files: whoever calls it holds the attachment and puts what it needs into the
    question.
  - no entry exists for taking a file permanently: material meant to last belongs in the customer DB, where a Document
    Query reaches it.
- **Why**: quvi-data's data surface sits behind the agent that talks to the person. Handling files is the caller's job;
  an outside agent also reads its own files. If the data path loaded attachments itself, two readers would read the
  same file in different ways, and a session-lifetime file would sit in a permanent index. Not discarding silently
  because the user believes the answer saw the attachment.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-I9 · What people write rides the Version axis; the Document set is observed from active main only
- **Applies to**: Document Queries, written entries, and the Documents they concern
- **Rule**:
  - a Document Query and a written entry are per-Version rows, like the rest of the Semantic Layer: they are written on
    a Branch, forked, merged by per-item diff with a three-way conflict check, and restored by revert. Active main is
    never written directly.
  - a Document Query keeps one ref across Versions: a fork, a merge or a rename never gives the same statement a new
    ref, so its Documents keep their identity (DOC-I1).
  - **which documents exist is observation, shared by every Version**: Documents, their content checksums and their
    generated entries are not on the axis. They are observed only from **active main's** Document Queries, by running
    each to the end in the customer DB and counting Document Keys: a new key stands a Document, a vanished key's
    Document retires (DOC-I7).
  - a statement added or changed on a Branch stands and reads nothing until merge; its trial-run shows what it yields.
- **Why**: Code Mapping already draws this line (CM-I1): what people write needs "who decided what, and who approved
  it", and once people write entries that holds here too. A statement names physical columns, not semantic columns,
  but that was never the reason for the axis. The document set stays off the axis because **it is not our axis's
  event**: the customer system inserts and deletes rows regardless of us. Observing from every Version's statements
  would let two statements stand and retire the same Documents; a Branch's statement is a proposal, and trial-run is
  how it is seen.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentReconcileService#reconcileWithdrawals` · `DocumentRefreshRunner#runUniverse` · `DocumentVersionService`
- **Tests**: `DocumentRefreshRunnerTest` · `DocumentVersionAxisTest`
<!-- /generated -->

#### DOC-I10 · A Document Query keeps the output contract, checked at registration
- **Applies to**: the statement a registration or edit would save
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject |
|---|---|---|
| 1 | it is not a SELECT that runs wrapped as a derived table | yes |
| 2 | its result lacks the Document Key **or** `body` | yes |
| 3 | it has more than eight key columns | yes |
| 4 | the trial-run's enumeration yields a Document Key from more than one row | yes: the rows are separate Documents and need a key each (DOC-I3) |
| 5 | it changes the key-column composition (how many, which names) while Documents of the statement stand | yes: that is withdrawing it and registering a new one |
| 6 | otherwise | no |

- **Also**: editing the statement body is allowed; before saving, the count of **existing keys the new statement does
  not yield** is shown so a person confirms the retirement scale. Importing a file is the exception: choosing the file
  is the confirmation given in advance, so an import overwrite is saved at once and the count comes back in the import
  result as a warning. Retirement follows only when the Version merges to main.
- **Why**: Document identity is tied to the output contract (DOC-I1), so those columns are what the machinery relies on,
  whatever the body. At registration, because a breaking statement would otherwise sit with no Document until a much
  later refresh. Wrappable, so the light enumeration (keys and tokens) and the body read of one document come from
  one statement. Key composition is the shape of Document identity: changed, the same documents get other key values,
  all retire and stand anew, and every entry loses its document. Body edits stay open because widening a filter or
  adding context columns is common and usually keeps key values; the scale is shown because a person must know when it
  does not.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentQueryContract`
- **Tests**: `DocumentQueryOutputContractTest`
<!-- /generated -->

#### DOC-I11 · A Document Query takes an Operator, and Document reads run under that Operator's authority
- **When**: a Document Query runs
- **If all**:
  - its Operator is still valid
- **Then**: read **and** enumerate with the Operator's authority, for the refresh and for `DOCUMENT_READ` alike. Designating is this domain's part; **narrowing to that authority is the transport boundary's**:
  the gateway under delegation, or on a direct connection quvi-data's session switch when the DB Source turns on Execute as
  subject. Either way the customer DB judges.
- **Otherwise**: do not read under any other identity; the run is a read failure (DOC-I7), and a `DOCUMENT_READ` call
  fails with that reason
- **Also**: the Operator is one person, set **on the statement**. No statement is without one, and withdrawing it
  ends reads under that authority.
- **Why**: document reads skip access shaping (DOC-I6), but not authority: every run runs as someone. An unstated
  identity is **chosen by nobody**, and what it reads is set by the deployment apart from registration, so the two
  drift apart both ways silently. An Operator bounds that: **a statement opens only what that person can already
  read**, so registration grants nothing and withdrawal has nothing to revoke. It comes with the statement because
  the author alone knows what it reads. Not the requester's identity: the text a document yields would then differ by
  who asks and widen with every reader, against DOC-I6. Substituting another identity for a lapsed Operator would
  restore the very state this rule removes.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentContentSource` · `DocumentQueryReader`
- **Tests**: `DocumentIndexServiceTest` · `DocumentQueryOperatorTest` · `DocumentReadFailureKindTest`
<!-- /generated -->

#### DOC-I15 · A Document is addressed by its name, which is unique in the Universe
- **Applies to**: the `name` of a Document in a Universe, and every call that takes one
- **Rule**:
  - names are unique among the Universe's Documents on each Version. A Document stands with a name derived from its
    Document Query's name and its Document Key. When another Document, retired included, already has that name, or a
    written entry on any Version answers to it, a fingerprint of the key tells the two apart; when that is taken too the
    Document does not stand and the statement's state says so. A written name another Document already answers to is
    rejected (DOC-I20).
  - once a Document stands, only a written entry changes the name it answers to.
  - the document functions take and return names only: no Document Key and no internal id reaches the agent's context.
- **Why**: the agent copies a name from `DOCUMENT_SEARCH` into `DOCUMENT_READ`; with two documents of one name the call
  would not know which was meant. Copying a name is natural and safe for an LLM; numeric ids add prompt noise and leak
  an implementation detail. The Semantic Layer identifies semantic tables and semantic columns by name the same way.
  Names are addresses (citations, Eval Case expectations on what was found, a name the agent read in an earlier turn),
  so a name that moved on its own would break them; a person who renames answers for that, and citations follow
  (DOC-I21).

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentNames` · `DocumentReconcileService#reconcile`
- **Tests**: `ReadFailureIsNotSourceGoneTest`
<!-- /generated -->

#### DOC-I16 · The Document Index is the entries themselves, searched where they live; it holds no body
- **Applies to**: the Document Index
- **Rule**:
  - it is, per Universe and Version, the entries of the standing Documents: each Document's written entry on that
    Version, otherwise its generated entry, which is the derived name alone while the Document is PENDING. No document
    body and no Document Key is searched.
  - there is no derived store. `DOCUMENT_SEARCH` ranks the entries read from the Document rows at the call, so what a
    refresh just wrote is found at once and no instance holds state another must be brought in line with.
- **Why**: the entries are only names and descriptions, small enough that ranking them in application code at each call
  is cheap, so a search engine's file would add what must be kept equal to the RDB, per instance, for no gain. Durable
  ownership stays with the RDB, because what people write needs a store with backup and migration. Because only entries are searched, nothing here copies customer prose (DOC-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentEntries#standing` · `DocumentIndexService#find`
- **Tests**: `DocumentIndexServiceTest`
<!-- /generated -->

#### DOC-I18 · A refresh observes the customer DB and brings the Document Index in line
- **Applies to**: every refresh, whatever started it (DOC-C6)
- **Rule**:
  - per Document Query: enumerate the Document Keys with their change tokens; stand a Document for each new key and
    retire the Document of each gone key (DOC-I7); and stop there. A refresh reads no document body, calls no LLM and
    writes no name or description: a Document nothing has written stays PENDING.
  - which statements are sources is set only when an admin registers them; the system never sweeps anywhere for
    candidates. **Registration is idempotent**: the same document never becomes a Document twice, and the Document Key
    decides it.
  - a statement in read failed is not judged (DOC-I7 row 2) and its standing Documents stay as they are.
  - this is observation, not enactment (DOC-I9): it records what the customer DB holds and never edits it.
- **Why**: documents change by paths the system does not see, so a refresh that *pulls* and compares is path-agnostic
  and misses none; an event *push* is complete only if every change path signals. A refresh costs the enumeration and
  nothing else. Enumeration is a different job from reading: it counts what an already registered statement yields
  now, and without it a new document would reach no search. quvi-data calls no LLM, so a refresh cannot describe a
  document; the Document stays findable by its derived name until someone writes an entry.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentIndexService#refresh` · `DocumentReconcileService#reconcile`
- **Tests**: `DocumentIndexServiceTest`
<!-- /generated -->

#### DOC-I19 · Refreshes share one single-flight lease, held per Document Query
- **Applies to**: every refresh, from the schedule, a save or an admin
- **Rule**:
  - a refresh starts only if it can take the lease; otherwise it does not start and leaves its work to the next one. The
    lease is the scheduler lock the instances already share, so one refresh runs at a time across instances.
  - the lease covers **one Document Query**, not the whole cycle, and is renewed per statement. If a renewal fails
    (another party took over meanwhile), the cycle stops there and the next one takes the remaining statements.
- **Why**: a lease covering the whole cycle leaves a dead party's lease alive as long as one slow statement takes; a
  short lease without renewal lets two parties stand and retire the same Documents at once.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentRefreshRunner` · `SchedulerLockService`
- **Tests**: `DocumentRefreshRunnerTest`
<!-- /generated -->

#### DOC-I20 · A written entry wins on its Version and is written only on a Branch
- **Applies to**: a Document's entry on one Version
- **Evaluation**: first matching row, top to bottom

| # | Condition | serve |
|---|---|---|
| 1 | the Version has a written entry for the Document | the written entry |
| 2 | otherwise | the generated entry |

- **Also**:
  - a person writes, and the agent with `EditDocument`; both write to a Branch, and active main is
    refused like any Semantic Layer write. Revert removes the Branch's written entry.
  - a write may change the name, the description or both; an empty part keeps the current value.
  - a written name another Document already answers to on that Version, or holds as its generated name, is rejected.
  - a write records the content checksum the Document holds, if any, as what the entry was written against (DOC-I22).
- **Why**: the generated entry keeps every Document findable by name with nobody involved, and what a person wrote must
  not be overwritten by a machine. Skills are written the same way, by a person or the agent on a Branch, which is the shape
  this follows. Rejecting a taken name keeps names addresses (DOC-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentEntries` · `DocumentEntryService#revert` · `DocumentEntryService#write`
- **Tests**: `DocumentIndexServiceTest` · `DocumentVersionAxisTest`
<!-- /generated -->

#### DOC-I21 · A written description cites other Documents by `[[name]]`, and a rename carries its citations
- **Applies to**: written descriptions on one Version
- **Rule**:
  - `[[name]]` in a written description points at the Document that answers to that name on the same Version. It is how
    rows that continue one another (a thread, a document split over rows, a rule and its exception) say so.
  - a generated description carries no citations.
  - renaming a Document by a written entry rewrites `[[old name]]` in that Version's other written descriptions; a
    revert that changes the name back does the same. When that would make a citing description longer than a written
    description may be, the rename or revert is refused and the refusal names the citing Document.
  - a citation is checked when it is written and on request: no Document of that name, a retired one, or the Document
    itself is a warning, never a refusal.
  - citations point only at Documents: not at Semantic Layer definitions or Skills, and they do not cite Documents.
  - search does not score the brackets; the agent sees the citation as written and reads the cited Document by name.
- **Why**: continuity between rows is meaning a reader needs, and a name is what an agent can follow. A citation is a
  claim a person answers for, and a rename rewrites only written descriptions, so a generated citation would be one
  nobody answers for. Warnings and not refusals because a cited Document can retire later on its own. Documents stand off the
  Semantic Layer's citation space because their set is observation (DOC-I9), not Version content.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentEntryService#citationWarnings` · `DocumentEntryService#renameCitations` · `DocumentIndexService#find`
- **Tests**: `DocumentKeyIsTheDocumentBoundaryTest` · `DocumentVersionAxisTest`
<!-- /generated -->

#### DOC-I22 · A written entry whose Document changed afterwards is drifted until written again
- **When**: a Document's entry on a Version is read
- **If all**:
  - the Version has a written entry for the Document
  - the checksum the entry was written against is recorded
  - the Document holds a content checksum
  - the two checksums differ
- **Then**: mark the entry drifted, to the person managing Documents and to the agent (`ListDocuments`); serve it as it is
- **Otherwise**: the entry is not drifted
- **Also**: writing the entry again, or reverting it, clears the drift. The checksum it was written against travels with
  the entry through fork and merge. The Document's content checksum is recorded by every `DOCUMENT_READ` that succeeds,
  over the whole document text whatever slice it returns; until one is recorded for the Document, none of its written
  entries is drifted.
- **Why**: the written entry described content that has changed, and only a person or the agent can say whether it still
  holds; overwriting would discard what they wrote, ignoring would let it go stale silently. Drift is judged from
  checksums already recorded, so it costs no new read of the customer DB. Whoever writes an entry reads the document
  with `DOCUMENT_READ`, and that call fetches the whole text anyway, so the checksum is recorded there.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentEntry#driftedFrom`
- **Tests**: `DocumentVersionAxisTest`
<!-- /generated -->

## 4. Contracts

### 4.1 Finding and reading — the document functions

**The document functions are what the agent can see of documents**: two SQL functions inside `ExecuteSql` and nothing
else. Other specs call them by their names.

#### DOC-C1 · `DOCUMENT_SEARCH` returns the candidates, never the body
- **Applies to**: the SQL agent finding documents
- **Rule**:
  - `DOCUMENT_SEARCH('query' [, k])` returns at most `k` rows of `name`, `description` and `score`, best score first.
    `k` defaults to 10 and is at most 50: no call returns more than 50 rows. Both arguments are literals.
  - it searches the Document Index (DOC-I16) of the Version the question runs on, not the customer DB; only standing
    Documents are candidates, by the entry that Version shows (DOC-I20).
  - a row carries no body, no Document Key and no internal id (DOC-I15). To read, the agent passes the `name` to
    `DOCUMENT_READ`.
  - the agent chooses from the short list by its names and descriptions: retrieval narrows and the LLM decides
    (ADR 0159).
- **Why**: one table of names and descriptions is small enough to hold in the agent's context whatever the corpus, and
  the agent already judges a name and a description well; sending bodies would make the cost grow with the corpus.
  The bound on `k` keeps one call from filling the window.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentFunctions` · `DocumentIndexService#find`
- **Tests**: none
<!-- /generated -->

#### DOC-C2 · Search: the Semantic Layer's retrieval over name and description
- **Applies to**: the matching inside `DOCUMENT_SEARCH`
- **Rule**:
  - a Document's name and description, citation brackets removed, are read as one text and scored against the query by
    the retrieval the Semantic Layer uses for semantic tables: BM25 over the words, plus token-set and character
    n-gram Jaccard, at the default weights of that retrieval. `score` is that sum: greater than 0, higher is closer,
    with no upper bound. A Document with no score is not a candidate. Order is score descending, then `name`.
  - the n-gram part bridges Korean particles in both directions: the query "매출액은" finds "매출액", and "매출액" finds
    "매출액은", where whole-word matching alone would find neither.
  - matching is lexical only. No author enumerates aliases, tags or synonyms to widen recall; what a reader might search
    by is the description's job, so it names the topics, entities and terms a reader would search by, not a summary of
    the whole.
  - a Document with no description yet is found by its derived name alone (DOC-I15).
  - vector search is not committed (Open questions).
- **Why**: a second ranking invented for Documents would drift from the one that is already tuned and tested; the Semantic
  Layer shows that BM25 with n-gram recall, followed by an LLM that chooses from the short list, is enough for names and
  descriptions. The corpus per Universe is small, so it is built at each call and no state has to be kept equal to
  the RDB (DOC-I16).

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentSearch` · `TextRetriever`
- **Tests**: `DocumentSearchTest` · `DocumentSqlRunnerTest`
<!-- /generated -->

#### DOC-C3 · `DOCUMENT_READ` returns one slice of the document text, read live
- **Applies to**: the SQL agent reading a document
- **Rule**:
  - `DOCUMENT_READ(name, offset, length)` returns one row: `text`, `offset`, `length`, `total_chars`, `next_offset`. The
    text is the slice of the document text (see Vocabulary) from character `offset`; `next_offset` is where to read on,
    and is NULL at the end. The name is the one the question's Version shows (DOC-I20).
  - the document is read from the customer DB at the call, under the Operator (DOC-I11), as active main's Document Query
    yields it now (DOC-I9). A failed read fails the call with its reason; nothing partial comes back.
  - `length` is cut to the **read budget**: a fixed share of the deployment's read window (SBX-C4). The slice is cut to the budget and `next_offset` says there is more; the call is not
    rejected. A long document is read in as many calls as it needs.
  - the budget binds one call, not the turn's accumulation, and applies only to the document functions, never to
    answer-data queries. Reads in one statement (up to DOC-C4's three) share the budget, each cut to its share, so
    reading two documents in one statement is cut, not refused. What a cut cannot shrink (many long `DOCUMENT_SEARCH`
    rows) is refused when the statement's result is over the budget, saying how to narrow it.
  - a name that is not a standing Document fails the call, saying so.
- **Why**: bodies are a context resource, not answer data, and a result that silently stops short misleads: `next_offset`
  makes the cut visible and lets the agent read on to the end. The budget follows the window because at read time the
  window is the binding constraint. Accumulation is not bound because accumulated history belongs to the safety backstop
  that context compaction absorbs: the logical limit (one call) is kept apart from the backstop. Reading live rather
  than from a copy is DOC-I4: the text the agent quotes is the customer's, current.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentFunctions` · `DocumentIndexService#read`
- **Tests**: `DocumentFunctionsTest` · `DocumentIndexServiceTest`
<!-- /generated -->

#### DOC-C4 · A statement that calls a document function is expanded by the server and runs on DuckDB only
- **Applies to**: an `ExecuteSql` statement containing `DOCUMENT_SEARCH` or `DOCUMENT_READ`
- **Rule**:
  - the server replaces each call with the rows it returns, then runs the statement on a stateless in-memory DuckDB, not
    on the customer DB. The statement may wrap the call: filter, order, limit or join the rows it returns, or process a
    read text with SQL string functions.
  - at most three calls of each function per statement; an argument that is not a literal is refused, saying the form.
  - it cannot also reference a customer-DB table or a semantic table: it is refused with the reason, and the agent
    runs the parts as separate statements and combines them itself.
  - agent SQL runs on a connection sealed against local-file and internal-network access, with a fixed memory ceiling
    (the federation substrate's own seal is FED-I22). The statement also has a cap on result rows and on running time;
    past either it is stopped, saying how to narrow it, so one statement can neither fill the heap nor hold a thread.
- **Why**: the functions answer from quvi-data's own entries and reader, not from a DBMS, so one statement cannot be split
  between them and a customer DB without translating parts into another engine's grammar, which silently changes
  meaning. Replacing the call by its rows needs no function inside the engine, so the engine holds no state: it is a
  calculator for the wrapping SQL. The agent writes the combination in two steps and sees both results. The seal is
  because agent SQL is the untrusted input.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentFunctions#expand` · `DocumentSqlRunner`
- **Tests**: `DocumentSqlRunnerTest` · `DuckDbSourceSealTest` · `FederationSubstrateTest`
<!-- /generated -->

#### DOC-C5 · The agent learns of the functions from a product skill; there is no catalog table
- **Applies to**: how the agent knows the document functions exist
- **Rule**:
  - the functions are described by the product skill `Document Search`, loaded into the SQL agent on demand. A
    deployment with no Document Query pays one list line for it.
  - a call in a Universe with no Document Query answers that no document is registered.
  - the table list and the schema lookup show no document table and no catalog; entries and bodies are never injected
    into the prompt: they enter context only when the agent calls a function.
- **Why**: finding documents is a capability some deployments never use, so its procedure is loaded when the work calls
  for it, like the analysis functions, and the always-on prompt carries only what every domain uses. A table in the list
  would cost every question its columns and would suggest a customer table the agent could join; a function does
  neither. Content is what costs, so only an explicit call exposes it. A call that answers "none registered" lets the
  agent stop instead of retrying a search that cannot succeed.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProductSkills` · `quvi-data/src/main/resources/seed/skills.yaml`
- **Tests**: none
<!-- /generated -->

### 4.2 Refresh

#### DOC-C6 · A refresh starts on a schedule, on save, or when an admin asks for one
- **Applies to**: what starts a refresh (DOC-I18)
- **Rule**:
  - **schedule**: a period set once for the whole deployment, not per statement. Every instance runs the schedule and
    the lease lets one of them act (DOC-I19).
  - **merge**: a merge that changes active main's Document Queries refreshes that Universe right after it commits, so a
    new or edited statement's documents are searchable without waiting for the period. A refresh that fails or cannot
    start does not undo the merge. A save on a Branch starts nothing (DOC-I9).
  - **on demand**: an admin starts it (DOC-C8) to refresh active main's statement at once.
  - no event fires on a change in the customer DB. The schedule pulls it.
  - what starts a refresh decides *when*, never *how far*: there is no setting that lets a statement skip the
    reconciliation or search.
- **Why**: documents change in the customer DB by paths we do not see, so the periodic pull is what keeps the index true;
  merge and refresh on demand only shorten the wait where a person is looking at the result. A merge is a definition and a
  refresh an observation (DOC-I9), so the first never depends on the second succeeding.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentController` · `DocumentIndexScheduler` · `DocumentRefreshRunner`
- **Tests**: none
<!-- /generated -->

### 4.3 Registration and management

#### DOC-C7 · Registering or editing a Document Query
- **When**: an admin saves a registration or an edit
- **Evaluation**: first matching row, top to bottom

| # | Condition | save | warn |
|---|---|---|---|
| 1 | a required field is missing | no: reject | — |
| 2 | the trial-run under the Operator does not open | no: reject | — |
| 3 | the trial-run breaks the output contract, a Document Key from more than one row included (DOC-I10) | no: reject | — |
| 4 | the statement reads a column that has Masking (DM-A2) **or** a key name (PX-IENC8) | no: reject | — |
| 5 | otherwise | yes; an edit first shows the count of existing keys the new statement does not yield (DOC-I10) | when a read table has a row rule **or** the read tables cannot be determined (DOC-I6); when a read column is recognizably on the query surface (DOC-I2) |

- **Also**:
  - required fields: **a name** for the statement (what the admin calls it in the list; it is not a Document's name,
    DOC-I15); **DB Source**, one already registered, whose choice also sets the credentials, so there are no connection
    fields here; **statement**, a SELECT keeping the output contract (DOC-I10); **a description of what kind of prose
    it is**, which tells whoever writes entries for its documents what the prose is; **Operator** (DOC-I11), one person, by default
    the registering person, shown and changeable.
  - the trial-run reads only a few rows to check the contract and shows the number of documents and how the first few
    documents render.
  - all fields ride the Semantic Layer Version axis: they are saved on a Branch and reach active main by merge (DOC-I9).
  - withdrawing on a Branch retires every Document of the statement once it is merged (DOC-I7 row 1); their entries stay.
- **Why**: rejection, not a warning, because such a registration does not work. Previewing the document count is
  where an unintended boundary shows.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentController` · `DocumentMaskingGuard#rejectIfReadsMaskedColumn` · `DocumentQueryService`
- **Tests**: `DocumentKeyNameGuardTest` · `DocumentMaskingGuardTest` · `DocumentQueryCardHandlerTest` · `DocumentQueryExportImportTest` · `DocumentQueryOutputContractTest` · `TrialRunRefusesWhatRegistrationRefusesTest`
<!-- /generated -->

#### DOC-C8 · Management is part of the Semantic Layer, with no new channel
- **Applies to**: where Document Queries are registered and the Document Index is seen
- **Rule**:
  - management is part of the Semantic Layer screen: no separate screen of its own.
  - registering, changing, withdrawing and refreshing on demand are writes a person answers for: each is a
    confirmation card the person confirms (UX-I20), never a write the agent makes on its own. The screen stands beside
    it on the same core path. The procedure is `ui_ux.md` §4.
  - a Document's entry is written in two places, like a Skill: by a person, and by the agent's `EditDocument` on its
    Branch (`ListDocuments` reads entries and drift). The SQL agent writes nothing.
  - management is for admin, set by the path matcher and not per handler.
  - the statement, the Operator, refresh on demand, the read failed state, and each Document's entry on the selected Version
    (written or generated, drifted, READY or PENDING) are managed together. When
    the schedule runs is one setting for the whole deployment and is not here.
- **Why**: Document management follows the Version axis like the rest of the Semantic Layer screen, so that is where a person
  looks for what the agent can find; a write a person answers for is confirmed by that person, whichever door it comes
  through. Entries are written by the agent too because they are edited the way Skills are, and the agent fixes drift
  where it reads it. A floor set
  per handler opens silently the moment a new handler forgets the line, and the 200 response hides it on screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentController`
- **Tests**: `AdminCurationScopeAuthzTest` · `ScopeSurfaceIsReadOnlyTest`
<!-- /generated -->

#### DOC-C10 · Document entries: the operator tools read them with drift and write one Document per call on the conversation's Branch
- **Applies to**: reading and writing a Document's name and description through the operator tools
- **Rule**:
  - the read lists the Version's Documents with the entry that Version serves, whether it is written, whether it
    drifted, and the generated entry beneath a written one; drifted Documents come first.
  - the write sets one Document's name, description or both on the conversation's Branch, or reverts it to the
    generated entry; it addresses the Document by the name the read returned. Its rules are DOC-I20 and DOC-I21: a taken
    name is rejected, a rename carries the Branch's citations, citation problems come back as warnings.
  - registering, changing, withdrawing or indexing a Document Query is a confirmation card the person confirms, not
    an entry write (DOC-C8). Document Queries are on the same screen, so these cards are `op`s of the write and reading
    Document Queries or trying a statement are `view`s of the read (UX-I5); a call with neither is the entry read or
    write above.
- **Why**: entries are edited the way Skills are, so the agent writes them on its Branch like any Semantic Layer
  edit, and it is the one that fixes drift (DOC-I22) because it can read the changed text with `DOCUMENT_READ`. One
  Document per call keeps a write reviewable and strict for weaker models.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditDocumentHandler` · `ListDocumentsHandler` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries (false-positive guard)

#### DOC-A1 · Documents skip the permission axis while executed queries ride it
- **Applies to**: documents and query results from the same data
- **Rule**: two things from the same data get different rules.
- **Why**: DOC-I6.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A2 · Registration is per statement, Documents are per document
- **Applies to**: the count of Documents
- **Rule**: one thing a person wrote once yields thousands of Documents, one per row.
- **Why**: DOC-I1. The count is proportional to the real pieces of prose.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A3 · A statement takes effect at merge, but its document set is known only by running it
- **Applies to**: the Document set of one statement
- **Rule**: one Document set is settled across two moments: the merge that puts the statement on active main, and the
  refresh that observes what it yields.
- **Why**: DOC-I9.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A5 · The statement body can be edited, the key composition cannot
- **Applies to**: edits to a Document Query
- **Rule**: two parts of one statement get different rules.
- **Why**: DOC-I10. Key composition is the shape of Document identity.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `DocumentQueryOutputContractTest`
<!-- /generated -->

#### DOC-A6 · The statement is off the query surface automatically; the columns it reads are hidden by the admin
- **Applies to**: two faces of the same prose
- **Rule**: they get different rules.
- **Why**: the statement is this domain's definition, so its exposure is set here; columns are Semantic Layer
  curation and follow that axis (DOC-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A7 · Same shape as Code Mapping's collection query, owned by another domain
- **Applies to**: Document Query versus collection query
- **Rule**: the outputs differ: one is a code dictionary the Semantic Layer uses, the other is Documents.
- **Why**: both "SELECT from the customer DB under an Operator to make a derivative", so the Operator rule is the
  same.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A8 · A statement that keeps failing leaves its documents searchable, though not readable
- **Applies to**: a Document Query in read failed
- **Rule**: its Documents still appear in search, because an entry says what the document is about, not whether it can be
  read now; a `DOCUMENT_READ` of one fails with the statement's reason until the statement is fixed.
- **Why**: DOC-I7. With causes indistinguishable, retiring costs more (every document gone from search on one outage),
  and the failure shows where a person fixes it. Reading is live, so it cannot succeed while the customer DB refuses
  the Operator (DOC-I11).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A9 · Revert restores statements and written entries, never the Document set
- **Applies to**: a revert of active main, and the Documents of the statements it restores
- **Rule**: the statements and written entries of the reverted-to commit come back; which Documents stand, their
  generated entries and their checksums do not. A restored statement's Documents are observed again at the next
  refresh, and those retired as withdrawn stand again (DOC-I7).
- **Why**: DOC-I9. Statements and written entries are what people wrote; the Document set is the customer DB's state,
  which a record of definitions cannot return.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A11 · Prose lives outside, entries live inside
- **Applies to**: what quvi-data persists
- **Rule**: no copy of the prose, but the entry written from it is persisted.
- **Why**: the entry is what someone wrote about the document, not a copy of it. Without it nothing would tell the agent
  what a Document is about short of a scan of all the prose.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DOC-A12 · Search sees the name and description, not the body
- **Applies to**: a word that occurs only in a document's body
- **Rule**: `DOCUMENT_SEARCH` does not find it. The agent finds the document by what it is about and reads the body to
  find the word.
- **Why**: searching bodies would need quvi-data to hold a copy of customer prose (DOC-I4), and a lexical match over whole
  bodies drowns the few documents that matter. The description is written to carry the terms a reader would search by
  (DOC-C2); a term it misses is a miss of the writing, fixed by a written entry (DOC-I20).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Prose service connectors.** No adapter reads conversation, document or ticket services directly (DOC-I1); loading
  that material into the DB is the deployment's job.
- **Loading files as customer DB rows.** Reading documents and INSERTing them into an existing DB is not this
  product's job; it brings column mapping, type inference and schema evolution, a separate domain.
- **Searching the body, or by meaning beyond the words of a name and description.** Search is lexical over entries
  (DOC-C2, DOC-A12); vector search is not committed.
- **Verifying Document Key stability.** Whether an admin's keys stay put when content changes is not checked: it is
  a property over time that one run cannot answer. A moving key shows as the same document retiring and standing
  anew, and is closed by editing the statement.
- **Describing a document with an LLM inside quvi-data.** A refresh calls none (DOC-I18).
- **Judging the quality of an entry.** No gate rates a name or a description; a person or the agent who finds one
  wanting writes it (DOC-I20).
- **Citations between Documents and the Semantic Layer or Skills.** Document citations point only at Documents
  (DOC-I21).
- **Joining several rows into one document.** A Document is one row (DOC-I1); continuity is a citation.
- **Automatic hiding of the columns a statement reads.** (DOC-I2.)

## Appendix

### Open questions

- Whether to offer help that reads the preview documents and drafts the description of the kind of prose. The line
  (once at authoring time, a person approves) is the same as other domains' draft help.
- Whether vector search is wanted if lexical recall misses prove the need; if so it extends inside the search engine
  with no separate store.

### Cross-reference

- `semantic_layer.md`: `EXCLUDED`, which hides prose columns from the query surface, and its cleanup of derived
  definitions carry DOC-I2's hiding; Document management is part of its screen. Its citation rule (SL-I32) is the model
  for DOC-I21, in a separate space.
- `sl_version.md`: fork, merge, revert and the write gate that Document Queries and written entries follow (SV-A5).
- `code_mapping.md`: the precedent of the same shape (free SELECT, output-name contract, run under an Operator, off
  the Semantic Layer Version axis).
- `access_shaping.md`: shaping applies only just before execution (premise of DOC-I6). Designating an Operator while
  the transport boundary narrows (DOC-I11) is the same boundary as that domain keeping the judgment outside.
- `sql_execution.md`: the executing subject is never empty (premise of DOC-I11). The session switch on a direct
  connection and where it turns on are owned there and by `db_connection.md`.
- `nl2sql_runtime.md`: the table list and schema lookup that show no document table (DOC-C5), and `ExecuteSql`, where the
  functions are called.
- `context.md` · `agent_custom_context.md`: the product skill `Document Search` (DOC-C5).
- `federation.md`: combining results of separate statements (DOC-C4).
