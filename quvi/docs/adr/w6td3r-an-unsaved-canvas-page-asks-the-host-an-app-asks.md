# w6td3r. An unsaved Canvas page asks the host an app asks — Decision Record

> Date: 2026-12-26
> Decision: a draft open in the Canvas speaks to its host over the MCP Apps port a saved Quvi App uses. It may call tools that
> read, stay inside and need no question, and may hand over a file that the person saves as an attachment of the conversation.
> Rejected: a message of the Canvas's own for saving and reading — the same page would need other code once saved as an app;
> any read-only tool — a tool that fetches a web page is a read, and its arguments carry data out; saving under `outputs/` —
> the agent is told of attachments by name and not of a file that appears there, and the agent's own files would be overwritten;
> asking about every read — a page that reads as it opens would ask before it shows anything.
> 영향 도메인: `quvi_app`, `chat_workspace`

## 1. Context

A page the agent writes into the Canvas ran sealed: no network, no session, and nothing to ask. People asked for picture editing
and a whiteboard there. Both can be drawn in such a page, but what was drawn had no way back to the conversation, and the page
could show only the rows copied into it when it was written. A saved Quvi App already asks its host for tools and files.

## 2. Decision

- The Canvas puts the same product file at the head of a draft that saving puts at the head of the app, and hosts it with the same
  host code. The page's own code calls `window.quvi.request`.
- A draft's calls are judged by quring, since a draft has no manifest: only a tool the conversation offers its model unasked, and
  whose server declares both that it only reads and that it does not reach outside.
- A file goes to the conversation's attachments, asked about every time, never over another file unless the person picks that.
- The page gets no way to open an address, and the frame's sandbox and policy stay as they were.

## 3. Why

One protocol for both states means a draft that works keeps working once saved, and there is one host to keep safe. The person
approves an app's tools by saving it; before that nobody has, so the line is drawn where no approval is needed. MCP takes a tool
that says nothing to reach outside; following that closes the way out through an unmarked tool, at the cost that a server which
marks nothing is not readable from a draft. The data surface marks all its tools.

Attachments already have limits, a place in the composer, removal, and a path to a model that looks at pictures.

## 4. Consequences

- **`quvi_app.md`** — QAP-I17 is new. QAP-I3 and QAP-I9 stay the rules of a saved app.
- **`chat_workspace.md`** — CW-I26 says that what the page needs of the screen it asks its host.

## 5. Intended asymmetries / exceptions

- A draft saves pictures and an app does not (QAP-I9): a draft's file goes into the conversation, an app's onto the person's disk.
- A saved app may call a tool that writes or reaches outside, after its manifest is approved; the same page as a draft may not.

## Appendix

### Changelog
- **2026-12-26** — Written.
