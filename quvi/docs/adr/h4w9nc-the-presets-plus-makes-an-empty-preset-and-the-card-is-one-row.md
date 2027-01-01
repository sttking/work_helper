# h4w9nc. The presets' ＋ makes an empty preset, and the card is one row — Decision Record

> ⚠️ **Partially superseded by ADR [rthnqg](rthnqg-the-conversation-setup-is-one-dialog-with-sections-and-every-chip-opens-it.md)** (2026-11-08) — the presets are one selector in the setup dialog's head, not a card of tabs; what a preset holds and its saved-or-changed state stand.

> Date: 2026-10-06
> Affects: partly supersedes [s1z9fy](s1z9fy-the-presets-are-one-card-with-a-saved-or-changed-state.md) §2 (1) and (7) · `../spec/console_chat.md` (I45) · `web/src/chat/setup.tsx`·`setup.css`

## 0. Summary / TL;DR

The presets card's **＋ tab now makes an empty preset**: it asks for a name, saves an empty setup under it and picks
it, so the pickers are filled from nothing and [저장] puts them in that preset. Before, ＋ saved the current pick under a
new name — the same thing as the status line's [새 프리셋으로]. The card is also **one row**: the status line stands
beside the tabs instead of under them, and no longer repeats the name the underlined tab already shows; it drops under
the tabs only when the card is too narrow for both.

## 1. Context

- 2026-10-06, trying presets on [새 대화]: making one with ＋ seemed to leave no way to save it, and only
  changing an existing preset and pressing [새 프리셋으로] seemed to work. ＋ did save — the current pick, as soon as a
  name was typed — but "+를 누가 그런 식으로 생각해": a ＋ reads as a new, empty thing, and the card already had
  [새 프리셋으로] for the pick.
- 2026-10-06, on the status line: "여기 ui는 왜이렇게 상하로 길어?". The card was two stacked rows — about
  46px of tabs and 49px of status line, by the stylesheet — to say "기본 · 저장된 그대로예요", with the name drawn twice.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) ＋ | **An empty preset under a typed name, picked at once**; the pickers are then filled and saved over it with [저장] | decided 2026-10-06 | Chosen over removing ＋; "save the pick as new" stays [새 프리셋으로] and, with none saved, [＋ 지금 설정을 프리셋으로] |
| (2) When the empty preset is stored | **On [만들기]**, through the same save as any preset | arbitrary | The server and the panel's "picked preset" (s1z9fy (2)) stay as they are; a preset left empty is removed with ⋯ like any other |
| (3) A name already taken | **Refused with "이미 있어요" and no 덮어쓰기** | arbitrary | Replacing a preset with nothing is not what ＋ is for; overwriting stays [새 프리셋으로]'s, on purpose |
| (4) Shape | **One row: the tabs, then the status line**; the status line wraps under the tabs only when the card is too narrow | decided 2026-10-06 | Replaces s1z9fy (1)'s "tabs over a status line" |
| (5) The name on the status line | **Not drawn** when the pick is a preset, saved or 수정됨 — the underlined tab is the name | decided 2026-10-06 | Shown twice before; "새 프리셋"·"빈 프리셋"·"이름 바꾸기" still label the name field |

## 3. Alternatives

- **Remove ＋ and keep [새 프리셋으로] alone.** Offered; one way to make a preset, but no way to start one from nothing
  without clearing the pickers by hand first.
- **A draft tab kept only in the panel until [저장].** Nothing empty is stored if the person walks away, but it needs a
  preset the server does not know to be picked, saved over and named — a second kind of tab for one press saved.

## 4. Consequences

- **An abandoned ＋ leaves an empty preset** among the tabs until it is filled or removed.
- **Pressing ＋ clears the pick** (to the new, empty preset); [되돌리기] does not bring back what was picked before, as
  the pick is now that preset as saved.
- **On a narrow card the status line has no rule above it** when it wraps; the tabs' underline separates them.
