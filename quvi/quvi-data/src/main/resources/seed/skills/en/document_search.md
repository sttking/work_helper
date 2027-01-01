# Document Search

When looking for the grounds of a question in prose in the customer DB (documents such as consultation records, regulations, meeting minutes, opinions) — find Documents by name and description, and read the chosen Document's body by its name. These are two functions, not tables.

## 1. Finding — `DOCUMENT_SEARCH`

```sql
SELECT name, description, score FROM DOCUMENT_SEARCH('refund policy exceptions', 10)
```

- The arguments are one natural-language query and the number of candidates (10 if omitted, at most 50). **Write the values as they are (literals).** It searches the Documents' `name` and `description` and returns them by score — the body is not included.
- Names and descriptions were written after reading the Documents, so the topics, subjects and terms a Document covers are there. Write the query in the words a person would search for, and if it does not come up at once, search again with other words (synonyms, abbreviations).
- You may narrow the results further with `WHERE`, `ORDER BY` and `LIMIT`. A statement that calls Document functions is run separately by the system, not by the customer DB, so do not mix it with customer DB tables in one statement.
- Read the candidates' `name` and `description` and pick only the ones that fit the question. The score is how much the vocabulary overlaps (larger is closer, with no upper bound), so judge whether the meaning fits from `description`.
- A `[[name]]` inside `description` is another Document connected to this one or explaining it. If the grounds continue there, read it with `DOCUMENT_READ` by that exact name.

## 2. Reading — `DOCUMENT_READ`

```sql
SELECT text, total_chars, next_offset FROM DOCUMENT_READ('Refund policy v3', 0, 6000)
```

- The arguments are the `name` `DOCUMENT_SEARCH` returned, the start position (in characters, 0 if omitted) and the number of characters (as much as can be read at once if omitted). **Write the values as they are (literals).**
- The returned columns are `text`, `offset`, `length`, `total_chars` and `next_offset`. If `next_offset` is NULL it is the end; otherwise continue reading from that value as the start position.
- It reads from the customer DB at call time, so changes since the search are visible. It can be called up to three times in one statement.
- The amount readable at once is fixed. Beyond it the text is cut to that amount, not rejected; if `next_offset` is not NULL, continue reading from it. Reads in one statement share the amount. Only a statement whose whole result is over the amount (for example many long `DOCUMENT_SEARCH` rows) is refused, and then you narrow the condition or the row count.

## 3. Keep to

- Name the Documents you used as grounds in the answer. Do not assert the content of a Document whose body you have not read from its `description` alone.
- If you searched and no fitting Document exists, say there is none. Do not answer with the content of a similar Document instead.
- In a Universe with no registered Documents, both functions say so — do not force a search another way.
- Everyone in this Universe reads the Documents. Do not copy values from a Document unrelated to the question.
