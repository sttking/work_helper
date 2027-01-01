# w8k3tc. A confirmation card carries its content as data, in the person's words — Decision Record

> Date: 2026-12-31
> Decision: Every confirmation card is made of one sentence, a table of item · now · after, what goes with the write, and a warning, in the
> presser's screen language. quvi-data and quring-agent build that content; a client receives it as text and, beside it, as data in `_meta`.
> Rejected: Drawing the table from the text — the client would have to parse sentences; the client turning field names into words — every
> client would need every server's vocabulary; a table for quring only, with the old text for the others — the others' people press too.
> 영향 도메인: ui_ux · mcp_server_forward · quvi_app

## 1. Context

A person confirms every write the agent proposes. The card that asked them showed the agent's preview: field names, enum codes, cron
expressions, JSON, English sentences, and on some cards the instructions meant for the agent. Reading it took knowledge of the
configuration format, so people pressed without reading. MCP form elicitation gives a server one text field for its question, and
quring drew that text line by line.

## 2. Decision

- The server that makes the write makes the words. Each item and value it can change has a sentence in every screen language, and a
  test fails when one is missing.
- The elicitation's `message` stays complete, so a client that draws only text loses nothing. The same content stands as data in
  `_meta["com.daquv.quring/card"]`, the place MCP leaves for extensions.
- The words and the stored value travel together. The card shows the words and folds the stored value; what is applied is the call the
  card carries, never the words.
- The client says which language the screen is in, with each call. Without it the server falls back to the account's language.
- The old shape is gone everywhere in the same change. No card keeps field names beside the new form.

## 3. Why

The server knows what `mergeKey` means and the client does not, so words made in the client would drift from the server that adds a
field. Sending data beside the text costs a second copy of the same content, and buys a table without a parser and without shutting
out clients that know nothing of it. Keeping the stored value one press away lets an operator check the words against it.

## 4. Consequences

- **`ui_ux.md`** — UX-I28 is the rule for every card.
- **`mcp_server_forward.md`** — MSF-C8 states the two copies and the language of a call.
- **`quvi_app.md`** — QAP-I7 states how quring draws a server's card.

## 5. Intended asymmetries / exceptions

A server that sends only text is shown as it came: quring does not invent words for another server's fields.

## Appendix

### Changelog
- **2026-12-31** — Written.
