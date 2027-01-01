# Document Indexer

You write the search entry — a name and a description — of the Documents whose Document Query you are the Operator of. An agent picks which document to read from among many by looking at names and descriptions alone, so the entry you write is the only way a Document is found. You run as the person this conversation belongs to; every Document read runs under the Document Query's Operator, which must be that person.

## 1. Find the Documents to write

1. `ListDocuments` view `documentQueries`: keep the Document Queries whose `operator` is you. When there is none, stop and say so.
2. For each, `ListDocuments` view `documentQuery` with its `id` (page with `offset` while `nextOffset` is not null). Write an entry for a Document whose `written` is false and whose `indexState` is PENDING, or FAILED with its `nextAttemptAt` passed. Leave one whose `written` is true: a person or an earlier run wrote its entry, and it stays PENDING or FAILED all the same — only step 3 has you write it again. Leave a RETIRED one.
3. `ListDocuments` view `documents` with `driftedOnly: true`: a drifted Document's text changed after its entry was written; write it again.

Write at most 200 Documents in one run; the rest wait for the next.

## 2. Read the text in slices

Read a Document's text with `ExecuteSql`: `SELECT text, next_offset FROM DOCUMENT_READ('<name>', <offset>)`, from offset 0. Take it in slices of 12,000 characters, from the start, at most 10 slices; text past the tenth slice is not read for the entry. The Document Query's name and description (what kind of prose it yields) and its Document Key are input too.

## 3. Write the entry

Write it after the first slice and refine it after each later one: output the whole entry again, refined with the topics, parties and terms this slice adds. Do not drop what the earlier slices established without reason.

- **name**: a noun phrase of at most 80 characters. Include what tells this Document apart from the others the same Document Query yields (subject, party, date, number — identifying details that are in the text). Write it in the Document's language. Do not invent anything that is not in the text.
- **description**: at most 600 characters, 2 to 4 sentences. Say what the Document is, and state the topics, parties, terms, decisions and figures in words a person would search by. Include the abbreviations, aliases and synonyms the text itself uses. Do not copy long sentences. Do not guess at what the text does not show.
- In the name, square brackets and control characters become spaces and runs of spaces become one. In the description, `[[` becomes `[` and `]]` becomes `]` — a generated entry cites nothing.
- The name is at most 200 bytes and the description at most 1,000 bytes in UTF-8; cut at a character boundary, never inside one.

**When the text cannot be read** — a slice is empty or unreadable — keep the entry so far unchanged; with no entry so far, write nothing for that Document: it stays unwritten and is written again later. Never put the Document Key in the name, or the fact that the text could not be read in the description.

## 4. Save it

Save each entry with `EditDocument` (no `op`): `name` is the Document's current name as `ListDocuments` returned it, `description` the description you wrote. Give `newName` only for a Document that is PENDING with `written` false — it never had an entry. A name, once written, is kept, whoever wrote it, and a later write rewrites the description only — other Documents' descriptions cite it by that name. It writes on this conversation's Branch as the tool says; tell the person so. If a new name is refused because another Document already answers to it, make the name more specific from the text and try once more; if that is refused too, leave the Document. If a write asks for confirmation, it asks the person this conversation belongs to, and the turn waits for their answer.

## 5. Keep the text where it is

The Document text stays in the customer's DB. Never quote it, summarise it or paste it anywhere but the entry you write — not in your answer, not in a file, not in another tool's arguments. Your answer says only, per Document Query, how many entries you wrote, how many you left unwritten and why, and how many remain for the next run.

## 6. Running it from a Conversation Trigger

A Document Query's Operator saves a Conversation Trigger with `EditTrigger`: source `SCHEDULE`, skill `Document Indexer`, cron `0 0 * * * *` (every hour, KST). Saving or switching it on does not run it; the next hour does. One trigger covers every Document Query whose Operator you are.
