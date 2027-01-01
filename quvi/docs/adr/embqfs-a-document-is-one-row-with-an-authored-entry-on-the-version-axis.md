# embqfs. A Document is one row whose entry is authored on the Version axis — Decision Record

> Date: 2026-11-05
> Decision: a Document is one row of a Document Query's result, and its Document Key is unique in that result: rows
>   are never joined into one document. A Document's `name` and `description` are like a Semantic Context Skill's:
>   the Document Indexer writes the first entry, and a person (the Document tab) or QuviBot (on a Branch) may rewrite
>   them; a description cites another Document as `[[name]]`. What people write rides the Semantic Layer Version axis
>   — the Document Query and the entry a person or QuviBot wrote — and what the system observes is shared: which
>   Documents stand, their content checksum and the entry the Document Indexer wrote. A written entry whose
>   Document's content changed afterwards is marked drifted, for QuviBot or a person to fix on a Branch.
> Rejected: joining rows by Document Key in `doc_seq` order — a Note-era need; a document that spans rows is several
>   Documents that cite each other, and the joined form brought an order column, a per-document row cap and a class of
>   unreadable documents; Document Queries off the Version axis (hm7e04 §2.8, SV-A5) — once people write entries,
>   who wrote what and who approved it needs the axis, and Code Mapping already shows that a free SELECT on physical
>   names rides it (CM-I1); letting a regeneration overwrite a written entry — it silently drops what a person wrote,
>   citations included; keying observation by statement fingerprint as Code Mapping does — every statement edit would
>   give every document a new identity, regenerate every entry and detach every written one; letting the Document
>   Indexer write citations — it would need every other name in its prompt, and a citation is a claim a person
>   answers for.
> 관계: partially supersedes ADR [hm7e04](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)
>   §2.2 (the LLM as the entry's only author) and §2.8 (Document Queries off the Version axis)
> 영향 도메인: document, sl_version, quvibot, ui_glossary

## 1. Context

- hm7e04 kept from the Note era a document made of several rows: one Document Key, its rows' `body` joined in
  `doc_seq` order. That shape served Notes, which synthesized many rows. With Notes gone the need is only a name and a
  description over a prose value, found the way a Skill is found. The joined form still cost an order column in the
  output contract, a per-document row cap, a refusal for multi-row documents without order, and an open question on
  where that refusal shows. No deployment has registered a Document Query.
- hm7e04 made the LLM the entry's only author and put Document Queries off the Version axis, reasoning that a statement
  names physical columns, not Semantic Layer elements. Code Mapping's collection query is also a free SELECT on physical
  names and rides the axis; its reason is authorship ("who decided what, when, with what"), not element references
  (CM-I1).
- People need to correct an entry, and documents that continue one another need to point at each other. Semantic
  Context Skills already do both: a person and QuviBot edit them, and free text cites by `[[name]]` (SL-I32).
- A written entry goes stale when the document's content changes. The refresh already observes content per document,
  so this staleness can be detected without a new observation.

## 2. Decision

1. **A Document is one row.** The output contract loses `doc_seq`. A Document Key yielded by more than one row is a
   contract breach: registration is refused when the trial-run shows one, and at a refresh that key's Document fails to
   read with the reason, and nothing else of the statement is affected. The document text is the context columns, then
   `body`.
2. **The entry has two layers.** The Document Indexer writes the *generated* entry (shared observation). A person or
   QuviBot writes a *written* entry on a Version (authored). The entry a Version shows is its written entry when it has
   one, otherwise the generated one. Search, `DOCUMENT_READ` by name and citations use the Version's entries.
3. **Names are stable.** The Document Indexer writes a name once, the first time it succeeds; a later regeneration
   rewrites the description only. Renaming is a written entry. A rename rewrites `[[old]]` in the Version's other
   written descriptions, as a Skill rename does.
4. **Citations** are `[[name]]` in a written description and point at a Document of the same Universe; they are
   checked on save and by Check references, warning and never blocking. The Document Indexer writes none.
5. **Drift.** A written entry keeps the content checksum it was written against. When the observed checksum differs, the
   entry is drifted: shown on the Document tab and to QuviBot, kept as it is, and cleared by writing it again or by
   reverting it to the generated entry.
6. **Version axis, Code Mapping's split.** Document Queries and written entries are per-Version rows: forked with the
   Branch, merged by per-item diff with a three-way conflict check, restored by revert. A Document Query keeps a
   reference that stays the same across Versions, and a Document's identity is (that reference, Document Key value).
   Which Documents stand, their checksums and the generated entries are shared and are observed from **active main's**
   Document Queries only. A Branch that adds or changes a Document Query sees it by trial-run until merge.
7. **QuviBot** gets two tools: one lists Documents with their entries and drift, one writes or reverts an entry. Both
   act on the Branch. Registering a Document Query stays on the screen.
8. **A failed generation is retried by the kind of failure**: a transient failure backs off, an unreadable answer stops
   after a few attempts until the content changes, a contract breach waits for the statement to change, and a missing
   LLM setting stops the statement's pass at once.
9. **A long body is described in slices**: the Document Indexer reads it by offset and refines the entry with each
   slice, up to a configured number of slices.

## 3. Why

- One row as one Document is what a name-and-description index needs: the boundary is the row the customer DB already
  has, and continuity between documents is expressed where a reader sees it, in the description.
- Two layers keep the cheap part automatic and the valuable part safe: generation keeps every Document findable with no
  person involved, and nothing a person wrote is overwritten by a machine.
- Stable names matter because names are addresses: citations, Test Case expectations on what was found, and an agent
  that read a name in an earlier turn all break when a regeneration renames a document.
- Observation from active main only: observation is shared, so if every Branch observed its own statements, two
  statements would stand and retire the same Documents. A Branch's statement is a proposal; trial-run shows what it
  yields.

## 4. Consequences

- **`document.md`** — DOC-I1, DOC-I3, DOC-I5, DOC-I7, DOC-I9, DOC-I10, DOC-I12–DOC-I16, DOC-C1–DOC-C3, DOC-C6–DOC-C8,
  DOC-A2, DOC-A3, DOC-A9 and DOC-A12 rewritten; DOC-A4 and DOC-A10 emptied; DOC-I20 (written entry), DOC-I21
  (citations), DOC-I22 (drift) and DOC-I23 (retry by kind) added. Its three open questions close: multi-row documents
  no longer exist, retries follow the failure kind, long bodies are read in slices.
- **`sl_version.md`** — SV-A5 rewritten: Document Queries and written entries ride the axis, the Document set is shared.
- **`quvibot.md`** — BOT-C39, the two document tools.
- **`ui_glossary.md`** — Document, Document Index, Document Indexer and Document Key say one row, Version entries,
  slices and a unique key.

## Appendix

### Changelog
- **2026-11-05** — Written.
