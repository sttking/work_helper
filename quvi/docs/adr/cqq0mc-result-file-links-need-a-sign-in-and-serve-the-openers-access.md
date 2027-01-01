# cqq0mc. Result-file links need a sign-in and serve the opener's access — Decision Record

> Date: 2026-11-06
> Decision: a result-file link (row file, report HTML, workspace file) points at one target and opens only for a signed-in person, for 7 days. A row file goes to any person of the answer's Universe, read with that person's access; a report goes out as the opener's view; a workspace file goes only to its owner. A Notification mail carries no file itself, only links: the evidence rows (the row-file rule) and, for recipients an operator opted in, a file the agent made.
> Rejected: no-sign-in signed link (7b2n7b) — a leaked link opened the file to anyone until expiry, and one hour was too short for mail and chat; only the asker opens a row link — the person who receives a Notification or a colleague handed the link could not get it; attaching the rows or files to the Notification mail — a copy with no sign-in and no expiry, and it bypassed the recipient's evidence row limit; letting the model paste file links into the message — it copies long tokens by hand, nothing checks the link matches the evidence, and a file made in the turn has no link until the turn ends.
> Relation: partially supersedes ADR [7b2n7b](7b2n7b-result-files-are-signed-links-and-report-html-is-assembled-once.md) — §2 decisions 1–2 (a link opens without sign-in for one hour, as the link's target person) and §3. Its report HTML assembly, key path and `downloads.html` stay.
> 영향 도메인: nl2sql_runtime, auth_and_roles, notification, voc, secret_at_rest, mcp_server_forward

## 1. Context

7b2n7b made the link the permission: whoever held it got the file, as viewed by the asker, for one hour. It
chose this because people on the user surface may have no QUVI web account.

Two needs broke that balance. Notifications should let a recipient get every row of the answer behind the mail,
and mail is opened hours or days later; a one-hour link is dead by then, and a longer no-sign-in link is a longer
open door, since mail is forwarded, sits in mailboxes and is fetched by security scanners. And an MCP client
already authenticates by OAuth; the person it hands a link to is the same person, so a link that also works for
anyone else adds risk without serving anyone.

## 2. Decision

1. **A result-file link needs a sign-in.** web_quvi sends a person without a session to the login screen and back
   to the link. The signature names the target; the person is whoever signed in.
2. **What the link serves is the opener's access.**
   - **Row file**: any person of the answer's Universe. The asker gets their own rows as before. Anyone else gets
     the statement run again under their own identity, inside the stored window too, since stored rows were
     filtered by the asker's access. An item that cannot run again (attachment, Document, assembled) has only the
     asker's rows, so only the asker gets it.
   - **Report HTML**: assembled from the opener's view of the report.
   - **Workspace file**: only the workspace's owner. The file is a snapshot filled with the owner's rows when it was
     written and cannot be reread for someone else.
3. **A link lives 7 days.** With sign-in guarding it, the measure is how late a recipient opens it, not how fast a
   leak spreads. Without an at-rest key the signing key derives from the deployment key kept in the DB, as the
   Notification response link's does, so a restart does not close links.
4. **A Notification mail carries links, never files.** The mail and its [응답하기] screen link every row of the
   answer as CSV or Excel, read with the opener's access by the row-file rule; an answer that cannot run again gets
   no link in the mail. A file the agent made goes as a link only to mail recipients an operator opted in (off by
   default): it opens for people of the Notification's Universe, as it was sent, without rereading — the
   Notification already sends the caller's view to the recipients the operator chose, and the opt-in stands in for
   the evidence row limit a file does not have.

## 3. Why

Sign-in moves the risk of a link from "anyone who sees it" to "people who could already sign in", so the
lifetime can follow how people read mail and chat. Serving the opener's access keeps a link from widening anyone's
view: handing a link to a colleague gives them only what they could query themselves.

The cost is the people 7b2n7b protected: a person with no QUVI login (an unregistered delegated id, a person
authenticated only by a front system) can no longer open a link. A deployment where that matters lets those people
sign in through the same IdP, or hands files through the caller holding a key (the REST paths stay).

## 4. Consequences

- **`nl2sql_runtime.md`** — NR-C18: `links` need a sign-in, go to the answer's Universe with the opener's access,
  and close after 7 days. The files-made item: workspace links go only to the owner, 7 days.
- **`auth_and_roles.md`** — AR-C15: the link is not an identity; the signed-in person is. AR-I16 and AR-I24 drop
  the signed link from the doors that stand a person.
- **`notification.md`** — the mail and the [응답하기] screen link every row of the answer; a recipient holds
  whether it receives files the agent made.
- **`mcp_server_forward.md`** — MSF-IN1: quvi's Orchestrator can name one `outputs/` file on `SendNotification`.
- **`voc.md`** — VOC-A5: the screen's table stays as the mail carried it; the download beside it is
  `notification.md`'s.
- **`secret_at_rest.md`** — SEC-I4: both 7-day links derive from the DB-kept deployment key when there is no
  at-rest key.

## Appendix

### Changelog
- **2026-11-06** — Written.
