# frt8hd. A Quvi App's file is saved by its host, and the sandbox stays narrow — Decision Record

⚠️ **Partially superseded by ADR [hx3v9t](hx3v9t-an-app-saves-files-that-are-opened-not-run-checked-by-their-bytes.md)** (2026-12-29) — which types are
saved, and that a file is text only (§2.2, and binary types among the rejected). That the host asks, records and then saves, and
that the sandbox stays narrow, holds.

> Date: 2026-12-17
> Decision: a Quvi App that offers a file asks its host with the MCP Apps `ui/download-file` request; the console asks the
>   person in its own dialog, records the save and hands the file to the browser. The app's frame keeps `allow-scripts`
>   only. Any app may ask; only one inline text file of JSON, CSV or plain text, at most 20 MB, under a name the host makes safe.
> Rejected: `allow-downloads` on the app's frame — any app's code could then put any file on the person's disk with nobody
>   asked, and the console would neither see nor record it; a namespaced host method of our own — the MCP Apps draft already
>   defines `ui/download-file` for exactly this, so an app written for another host works unchanged; saving at the app's word
>   without a dialog — no gesture of the person crosses the port, so the host cannot tell a press from the app's own code;
>   only the product's own apps — an uploaded app's export would have no way out but copying text, while the dialog, the
>   types and the name already hold for any app; binary types and links the host fetches — nothing that exports needs
>   them yet, and binary content is whatever the app says it is.
> 영향 도메인: quvi_app, audit_log

## 1. Context

The admin Quvi App ports web_quvi's admin screens, and the Semantic Layer export is one of the operations that stay on a
screen (UX-I20, ADR n98w15). web_quvi's Version screen showed a Version's or a Branch's JSON (Semantic Layer or Global
scope) with Copy and Download. In the platform the app runs in a frame sandboxed with `allow-scripts` alone (DEP-D19), so
the browser refuses any download it starts, and the app had no export.

## 2. Decision

1. The app asks its host with `ui/download-file`, the MCP Apps request for a host-mediated download; the host announces
   `downloadFile` among its capabilities.
2. The host takes one file given inline as text, of JSON, CSV or plain text, at most 20 MB in UTF-8, and names it from the
   last segment of the address the app gave, made safe and ending in the type's extension.
3. Every file is put to the person in the console's own dialog — the app's name, the file's name as it will be saved and
   its size — one at a time.
4. Once approved the platform records the save (person, app, type, size; no name or content) and only then the browser
   saves it. A save that cannot be recorded is not made.
5. The sandbox is not widened.

## 3. Why

The sandbox is what makes running someone else's code beside the person's session acceptable; each flag added to it is a
capability every app gets at once, product's and uploaded alike. Routing the file through the host keeps the one place
that already speaks for the person — the console — in front of it, as it is for the app's writes (QAP-I3, QAP-I5).

## 4. Consequences

- **`quvi_app.md`** — QAP-I9 is the rule; `ask` and `record` cover a file, `save` is a new action.
- **`audit_log.md`** — AU-C11 lists the save under `Other`.

## Appendix

### Changelog
- **2026-12-17** — Written.
