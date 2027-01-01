# hm7e04. Documents are found through a Document Index; Notes, Clips and the Alchemist retire — Decision Record

⚠️ **Partially superseded by ADR [embqfs](embqfs-a-document-is-one-row-with-an-authored-entry-on-the-version-axis.md)** (2026-11-05) —
§2.2 (the LLM as the only author of an entry) and §2.8 (Document Queries off the Version axis): a Document is one row,
people and QuviBot write entries on the Version axis, observation stays shared. The Document Index, the two functions,
no body in quvi and the refresh still stand.

> Date: 2026-11-01
> Decision: the agent searches the documents a Document Query yields directly, with two SQL functions —
>   `DOCUMENT_SEARCH('query' [, k])` returns each candidate's `name`, `description` and score, and
>   `DOCUMENT_READ(name, offset, length)` reads one document live from the customer DB and returns a slice of its text.
>   Each document carries an LLM-generated `name` and `description` that sit over whatever the customer DB holds, the
>   way the Semantic Layer's names and descriptions sit over the physical table's. The Document Index is those entries
>   themselves, ranked lexically at each call from the Document rows; it has no store of its own and holds no body. A
>   statement that calls a function is expanded by the server and runs on a stateless in-memory DuckDB. An entry is
>   written when a document is first seen or its content checksum changes. Notes, Clips, the Alchemist, review and
>   assay, and the commit history go. Management is a tab of the Semantic Layer screen, not a screen of its own.
>   "Unstructured", "Origin", "Note" and "Clip" are retired words.
> Rejected: a derived search projection (a DuckDB file with a BM25 index) — it adds per-instance state that must be
>   kept equal to the RDB, a bundled extension and a file lifecycle to rank a few thousand short entries that application
>   code ranks at each call, and its macro limited `k` to a named argument; keeping Notes as the only unit consumers read (NOTE-I3) — it forced authoring, curation, conflict review and
>   commit history around a search that is only lexical, and the original need was only to let a DBMS without LLM
>   functions search prose by meaning; indexing document bodies — it would make quvi hold a copy of customer prose and
>   rebuild an index from a re-read of the whole corpus, while a description written to carry the searchable terms
>   gives the recall that matters at a fraction of the cost; an LLM judgment on each row at query time — a cost per question that grows
>   with the corpus, and the agent already judges when it picks from a list of names and descriptions; vector search —
>   the substrate engine is pinned to an old release for air-gapped hosts and no embedding store is committed;
>   `name` and `description` taken only from the customer's columns — they are written for people and for the DB, not
>   for choosing among documents, the same gap the Semantic Layer's own names and descriptions close.
> 영향 도메인: unstructured_element (→ document), note, note_storage, assay, attachment_table, nl2sql_runtime,
>   mcp_server_forward, agent_custom_context, pipeline, ui_ux, tui, analysis_functions, ui_glossary

⚠️ Supersedes the part of ADR [0138](0138-unstructured-knowledge-enters-as-a-column.md) that makes reading go through a
synthesized Note only, and retires the Note authoring agent of ADR [0028](0028-ek-drift-maintenance-agent-merge-assayer-digester.md) with the
unattended triggers of ADRs [0045](0045-ek-auto-alchemist-unattended-authoring.md) and
[0095](0095-ek-unattended-is-alchemist-behind-a-trigger.md). What 0138 and its successors fixed about the entrance stays:
the customer DB is where prose lives, quvi builds no connectors, a Document Query is a SELECT the admin registers
(ADRs [0142](0142-unstructured-origin-is-a-row-and-designation-takes-a-row-key.md),
[0146](0146-unstructured-source-is-a-query-like-code-mapping-collection.md)).

The decisions that built the Note machinery carry a banner pointing here: 0028, 0041, 0042, 0045, 0064, 0065, 0067, 0072,
0075, 0077 (the Alchemist surface only), 0085, 0086, 0090, 0091, 0095, 0107, 0108, 0139 and 0145 (the body cap only).

## 1. Context

- The need was one sentence: let an agent search prose columns by meaning on a DBMS that has no LLM functions.
- What grew from it was a knowledge-management product. An agent (the Alchemist) read each document, picked Clips,
  and wrote a Note from them; a Note bound several documents, so keeping it true meant units, exclusion rulings,
  authority kinds, a conflict queue, checks, a body cap, a read budget and a commit history with revert. That is
  about eleven thousand lines of service code and four specs for a result that is searched lexically.
- Meaning entered at authoring time, because search at query time is BM25 and `LIKE` over name, description and body
  (NOTE-C2). The authoring was what made the search "semantic"; nothing else was.
- The Semantic Layer already shows a cheaper way to the same end: a model or column keeps the DB's name and
  description, a semantic name and description sit over them, retrieval is lexical, and the agent (an LLM) makes the
  choice from the short list. Names and descriptions are what an LLM chooses by.
- Nobody used the Note machinery in a deployment, so there is no data to carry.

## 2. Decision

1. **A document is what a Document Query yields**, as before; its Document Key does not move when the content changes.
   "Origin" was the name of the foundation a Note stood on; with no Note it has no meaning and goes.
2. **Each document has a `name` and a `description` that an LLM writes**, one call per document and never per question
   (a pipeline node, the Document Indexer). What the customer's columns offer (a title, a summary, the key) is input to
   that writing, not the entry itself. An entry is written when the document is first seen or its content checksum
   differs from the one the entry was written from; the change token only skips a round trip. A failed generation
   leaves the document searchable by its key and the start of its body, and is retried later.
3. **The Document Index is the entries themselves**, per Universe. It holds no body, and it is no store of its own: the
   entries are columns of the Document rows, and `DOCUMENT_SEARCH` ranks them in application code at each call. So a
   refresh's writes are found at once and no instance holds state that another must be brought in line with. With the
   entries lost, the Document Queries alone are enough to write them again.
4. **The agent has two functions and no table.** `DOCUMENT_SEARCH('query' [, k])` returns at most `k` rows of `name`,
   `description`, `score` (default 10, maximum 50). The ranking is the Semantic Layer's own retrieval for Models (BM25 with token-set
   and n-gram Jaccard) over name and description read as one text, so a Korean particle on the query or on the indexed
   term does not hide a match. Because only names and descriptions are searched, the description is written to name the topics, entities
   and terms a reader would search by. `DOCUMENT_READ(name, offset, length)` reads the document live from the customer DB
   under the Document Query's Operator and returns one slice (`text`, `offset`, `length`, `total_chars`, `next_offset`,
   which is NULL at the end), cut to a read budget that follows the consuming LLM's window, so a long document is read
   in pieces. Neither is a DuckDB function: before the statement runs, the server replaces each call with the rows it
   returns (the arguments are literals), and the statement then runs on a fresh in-memory DuckDB that holds no table,
   so it can filter, order, join those rows or process a read text with SQL, and cannot mix with customer-DB tables. The
   catalog table and its score macro leave the table list and the schema lookup. Names are unique per Universe; the
   system disambiguates a collision, so the agent addresses a document by name.
5. **How the agent learns of them** is a product skill, `Document Search`, loaded into the SQL agent, like the analysis
   functions; a deployment with no Document Query pays its one list line, and a call there answers that no document
   is registered.
6. **A Document Index refresh replaces the assay cycle.** It runs on a schedule (one party at a time across instances,
   through the existing scheduler lock), when a Document Query is saved, and when an admin presses Index now. Per
   Document Query it enumerates, stands new documents and retires gone ones (a failure to read is not "gone"),
   and regenerates the entries of changed documents. A retired document leaves search and is
   not deleted.
7. **Who may read is unchanged in kind**: documents skip the row and column permission axis and everyone in the Universe
   reads them; the columns an admin hides are the admin's responsibility; chat attachments never enter as documents.
8. **Management is a tab of the Semantic Layer screen** named Document. The separate Unstructured screen goes. Document
   Queries stay off the Semantic Layer Version axis: a save takes effect at once. The commit-checkpoint axis that
   carried them goes with the Note commit history, so a Document Query has no checkpoint revert; an edit is undone by
   editing again.
9. **Retired words** (listed in the glossary as forbidden synonyms): Unstructured, Origin, Note, Clip, Note catalog,
   Alchemist, Assayer.
10. **Removed with them**: structured Notes and session tables (nothing could create one once chat attachments left the
    data path), the file-upload extraction path (no entrance remains), the body cap, the Alchemist agent and its MCP
    surface, its console mode and the pipeline type ALCHEMIST.
11. **The Origin table is renamed with the word.** `quvi_origin` becomes `quvi_document` and its key column `origin_id`
    becomes `document_id`, with the primary key and unique constraint names, in a changeset of its own (v2.17.5), since the
    word is retired and the row it names is the Document. The sequence keeps its name (`seq_quvi_origin`): a renamed table
    does not rename its sequence (DL-N4). The Document row has new columns for the description, the index state, error
    and time, and the indexed content hash. The tables of the retired machinery are dropped by a changeset, since no
    deployment holds data in them.

## 3. Why

- The original need is met by a short list of names and descriptions an LLM chooses from, with lexical recall in front
  of it. That is how the Semantic Layer and Code Mapping retrieval already work (ADR 0159); a document is one more
  thing retrieved that way.
- The cost that remains is one LLM call per changed document, paid at indexing, never per question. Authoring a
  synthesis, which needed a curator, a review queue and a history, was a far larger cost for the same recall.
- Indexing entries and not bodies keeps the rule that quvi holds no copy of customer prose, needs no search store apart
  from the rows it already has, and moves the weight of recall onto the one thing an LLM writes well: a
  description that names what the document is about.
- Dropping the Note layer lets the agent read the document itself, so a quotation is the customer's current text, not a
  paraphrase. The risk that came with raw text is length; `DOCUMENT_READ` slices bound it.

## 4. Consequences

- **`document.md`** (new, prefix `DOC`) replaces `unstructured_element.md` and carries the entrance rules that stay:
  the Document Query and its output contract, the Document Key, change judging, retirement from search, the Operator,
  and the Document Index with the two functions, the entry, the refresh and the product skill.
- **`note.md`, `note_storage.md`, `assay.md`, `attachment_table.md`** are retired with their prefixes; their rule
  numbers are left empty, never reused. The prefix `UE` of `unstructured_element.md` is retired the same way.
- **`nl2sql_runtime.md`, `mcp_server_forward.md`, `agent_custom_context.md`, `pipeline.md`, `ui_ux.md`, `tui.md`** drop
  the Note tools, the Alchemist pipeline and console mode and the Unstructured screen, and add the Document tab, the
  Document Indexer node and the two functions.
- **`sl_version.md`, `resources_version.md`** drop the knowledge commit checkpoint; Document Queries stand off every
  version axis.
- **`analysis_functions.md`** drops the LLM-judgment function it listed and never had.
- **`ui_glossary.md`** retires the words in decision 9 and defines Document, Document Index, Document Indexer and
  Document Query.
- **Deployment settings** move with the names. There is no DuckDB data directory or search-extension directory any more
  (`QUVI_NOTE_DUCKDB_*` is not read and nothing replaces it), and the image no longer bakes the DuckDB `fts` extension;
  the memory ceiling of one document function statement is `QUVI_DOCUMENT_SQL_MEMORY_LIMIT` (absolute, default `256MB`);
  the one-call read budget is `QUVI_DOCUMENT_READ_WINDOW_FRACTION`; the attachment size limit, shared by quvi and web_quvi, is
  `QUVI_ATTACHMENT_MAX_BYTES` (it was `QUVI_NOTE_MAX_UPLOAD_BYTES` and is no longer read). Keys that only the retired
  machinery used (the body garbage collector, the live mirror, the catalog reindex switch, the spreadsheet ingest
  caps) are gone. The refresh knobs are listed in `deploy-tuning`.
- **Physical names.** `quvi_origin` is renamed `quvi_document` (decision 11). The `quvi_note_scheduler_lock` table keeps
  its name and now holds the leases of every background cycle; its `assayer` row became `document_index` and the `gc` row
  (id 2) is deleted and not reused.
- A deployment's scale-out needs no knowledge-specific coherence rule: the entries are RDB rows and search reads them.

## Appendix

### Changelog
- **2026-11-01** — Written.
- **2026-11-01** — Amended before the first deployment: the DuckDB search projection (BM25 file, fingerprint rebuild) is
  dropped for the Semantic Layer's Model retrieval run in application code over the Document rows; `quvi_origin` is renamed `quvi_document`.
