# hx3v9t. An App saves files that are opened, not run, checked by their bytes — Decision Record

> Date: 2026-12-29
> Decision: the types an App's host saves grow from JSON, CSV, plain text, HTML and PowerPoint by PDF, Excel, Word, PNG, JPEG,
>   STL, STEP, 3MF and OBJ. Every added type is checked by its bytes before the person is asked.
> Rejected: saving any type the app names — a program or a script would be one press from the person's disk; naming what is
>   refused instead of what is saved — a type nobody thought of would be saved; `application/octet-stream` with the extension
>   taken from the name — the bytes would have nothing to be checked against; a library that reads the formats — the check only
>   has to tell a type from another, and signatures and a ZIP's directory do that.
> 관계: supersedes the types of ADR frt8hd (§2.2)
> 영향 도메인: quvi_app

## 1. Context

ADR frt8hd let an app save text only, because nothing that exported needed more; PowerPoint and HTML followed for reports. Apps
people make now produce other files: a page that designs a part has an STL to give, and could give it only as text, which
landed as `.stl.txt`.

## 2. Decision

1. A type is saved when a program opens it and nothing in it runs by being opened. SVG, scripts, archives, executables and the
   Office types that hold macros stay refused.
2. The type the app writes picks the check and the extension; the bytes decide whether it is saved. A package must be one whole
   ZIP with its main part and no macro.
3. The registered media types are the names. Five others in wide use are read as the registered one.
4. The host's list is the only one. The server records the type it is told and refuses only what is not shaped as a media type.

## 3. Why

A list of what is saved fails closed: a type left out costs an app a refusal, where a type left out of a refusal list costs the
person. The name of a type is the app's word, so it alone would let a program through under a model's name. The check does not
judge whether a file is well made or harmless in the program that opens it — the person's approval stands there, as before.

The file is saved by the browser, so a second list on the server would stop nothing the first does not, and the two would drift.

## 4. Consequences

- **`quvi_app.md`** — QAP-I9 lists the types, what is asked of their bytes and the names they are known by. QAP-I17 keeps its own
  list: what a draft saves goes into the conversation as an attachment.

## Appendix

### Changelog
- **2026-12-29** — Written.
