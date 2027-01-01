# w5kq3n. A mail style's white-space decides how a table cell wraps — Decision Record

> Date: 2026-12-08
> Decision: A `white-space` declaration in a Universe's mail style for the cell or column-name slot is the last word on how that cell wraps. The default cell style keeps `white-space:pre-line`, so a mail style that sets nothing still shows the line breaks inside values; a style that sets `nowrap` or `normal` gets one line per cell. `pre` joins the allowlist so a deployment can have both: no automatic wrapping and the value's own line breaks.
> Rejected: re-appending `white-space:pre-line` after the mail style (PR #8618) — the operator's `nowrap` was saved, shown as accepted, and then silently undone in every mail; mapping `nowrap` to `pre` behind the operator's back — the sent HTML would differ from what the operator wrote and previewed.
> 영향 도메인: notification

## 1. Context

The mail style (ADR qgqnq9) lets each Universe shape the evidence table: declarations from its allowlist are appended after the default style of each slot, so the last declaration wins. The default cell style carries `white-space:pre-line` so that a line break SQL puts into a value shows as a line break in the mail — values are escaped, so this is the only way a query can split a cell over lines.

`white-space` is on the allowlist. A Universe that set `white-space:nowrap` on the cell slot therefore turned those line breaks off. A code review read this against the notification spec ("only the line breaks inside table cells and column names show as line breaks"; "the mail style changes the look only — values are carried as I3 says") and PR #8618 made the line-break rule come after the mail style, so it always won.

A deployment then saved `white-space:nowrap` on both the header and cell slots on purpose: its columns are narrow, and long values folding inside a cell made the daily table hard to read. After the release that carried #8618 the saved setting stayed in place and the preview accepted it, but every sent mail ended each cell's style with `;white-space:pre-line`, so the table folded again. Nothing in the settings could undo it.

## 2. Decision

- How a cell wraps is look, not value. The mail style's `white-space` for the cell or column-name slot is applied as written, after the default style, like any other declaration.
- The default stays `white-space:pre-line`: a Universe that writes no `white-space` sees exactly the mail it saw before, line breaks included.
- `pre` is added to the `white-space` values the allowlist accepts, so "no automatic wrapping, but keep the value's line breaks" is one declaration away.
- What stays invariant is I3's real guarantee: values are escaped whatever the mail style says. A `white-space` declaration can change where text folds; it cannot make a value be read as markup.

## 3. Why

The reason for #8618 was sound — an operator could switch line breaks off without meaning to. But the cure removed the choice for operators who meant it, and did so invisibly: the setting was saved and previewed, then overridden at send time. A rule a setting cannot reach, on a property the allowlist offers, is a contradiction the operator cannot see from the screen.

Line breaks inside values are the query author's formatting, while whether a narrow column folds is the reader's layout; the mail style exists precisely so each Universe can pick its layout without a code change (qgqnq9). Keeping `pre-line` as the default protects the operator who never touches `white-space`, and `pre` gives the operator who wants both a way to say so.

## 4. Consequences

- **`notification.md`** — I3 says the line breaks show when the mail style does not set that slot's `white-space`; I12 says a slot's `white-space` is look and is applied as written (`nowrap`·`normal` fold the value's line breaks into one line, `pre` keeps them without wrapping), with the reason added to its rationale.

## Appendix

### Changelog
- **2026-12-08** — Written. Reverses the re-appended `white-space:pre-line` of PR #8618.
