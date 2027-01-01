# qgqnq9. A Notification mail's look is a Universe setting, limited to the mail text's style allowlist — Decision Record

> Date: 2026-11-23
> Decision: the look of the tables and text in a Notification mail (table, header cell, cell, text, table title) is a
>   per-Universe mail style kept with the Universe's other Notification settings. Each slot holds inline CSS
>   declarations that are added after the built-in default; an empty slot is the default. Saving refuses any
>   declaration outside the style allowlist the mail text already uses, and sending passes the stored value through the
>   same allowlist again. A slot holds at most 500 characters. A Universe Admin edits it on the Notification screen.
> Rejected: changing the built-in look in code per request — every customer request becomes a code change and a
>   release, and one build ships the same look to every customer; a free HTML mail template — whoever writes it decides
>   where the values go, so values can no longer be kept escaped; a separate allowlist for the mail style — two lists
>   that both end in the same style attribute drift, and the wider one becomes the way in; replacing the default
>   instead of adding to it — the default carries declarations the allowlist does not let an operator write back
>   (the outer margin), so a replaced slot could never get it again; per-column or per-call styling
>   through SendNotification arguments — deferred, see §4; keeping the style in the stored Notification settings — that
  document lives in the text store, which holds long text, and a short list of declarations fits one column.
> 영향 도메인: notification

## 1. Context

A Notification mail draws its tables and text with a fixed inline look (mail apps do not run scripts and some drop
style blocks, so every look is an inline style attribute). Customers ask for a different look — larger text, other
borders, a header colour, wider cells — and each request so far needed a code change, a review and a release, and then
applied to every customer because one build ships everywhere. The mail text already accepts a closed set of inline
style declarations (property → value pattern) that keeps resource loading and screen-covering values out.

## 2. Decision

- The mail style is a Universe setting: five slots — table, header cell, cell, text, table title — each a list of
  inline CSS declarations. It is kept as one JSON text column on the Universe's settings row, the way the customer
  screen's surface floors are, because the slots can grow (per-column and per-call styling are deferred, see §4) and a
  column per slot would need a changeset for each. It is a short list of declarations, not long text, so it does not
  go to the text store.
- A slot's declarations are added after that slot's built-in default and override the same properties. An empty slot
  is the default, and clearing every slot returns the mail to the default exactly. The header cell is drawn on top of
  the cell style; a numeric column's right alignment always comes last.
- Saving refuses the whole style when any declaration in any slot is outside the mail text's style allowlist, naming
  the declaration. Sending re-checks the stored value with the same allowlist; a slot that no longer passes is sent with
  the default only. Values in tables and text stay escaped whatever the style.
- A slot holds at most 500 characters. This is a new number: the closest existing bound in the area is the SMTP
  fields' 255, which bounds a host name or an address, not a declaration list. 500 holds about fifteen declarations,
  far more than any look asked for so far, and keeps a runaway paste out of every mail.
- The whole style, as stored, is at most 4000 bytes, the column's size. Korean font names make a slot's bytes up to
  three times its characters, so the slot cap alone does not bound it. Saving refuses a style over the size.
- It is edited on the Notification screen's mail channel tab, below the SMTP settings, with its own save, by a Universe
  Admin — the same people who edit the Universe's other Notification settings. The screen shows each slot's default as
  the empty field's hint, lists the allowed properties (sent by quvi, so the list cannot drift from the allowlist), and
  draws a live preview by setting the typed value as a style attribute only.

## 3. Why

A setting turns a release per request into an operator's edit, and lets one customer's look stay with that customer.
Reusing the mail text's allowlist keeps one closed set for everything that reaches a style attribute in the mail: what
is safe in the text is safe in the table, and narrowing the list narrows both. Adding to the default instead of
replacing it keeps what only the default can express (the outer margins) and makes an
empty slot mean exactly what it says. Checking again at send time means a narrowed allowlist takes effect on values
saved before it.

Universe Admin rather than System Admin: the System Admin gate on the SMTP settings exists because they are one set for
the whole deployment and hold the relay's password. The mail style is per Universe, runs nothing against a customer
database and changes nobody's recipients, so it carries the weight of the Universe's other Notification settings.

## 4. Consequences

- **`notification.md`** — I12 (the mail style and its allowlist), the I3 sentence pointing at it, the per-Universe
  settings contract, the screen contract, §5 (it sits on the mail channel tab though it is per Universe) and §6 (no free
  template, no per-column or per-call styling, the response card and links are not styled).
- Later: per-column styling (for example highlighting a status column) and a style passed by the caller of
  SendNotification. Both would need the same allowlist; neither is decided.

## Appendix

### Changelog
- **2026-11-23** — Written.
