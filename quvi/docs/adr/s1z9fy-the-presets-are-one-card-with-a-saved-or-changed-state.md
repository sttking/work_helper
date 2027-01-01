# s1z9fy. The presets are one card: a tab per preset, and a line that says saved or changed — Decision Record

> ⚠️ **Partially superseded by ADR [rthnqg](rthnqg-the-conversation-setup-is-one-dialog-with-sections-and-every-chip-opens-it.md)** (2026-11-08) — the presets are one selector in the setup dialog's head, not a card of tabs; what a preset holds and its saved-or-changed state stand.

> ⚠️ **Partially superseded by ADR [h4w9nc](h4w9nc-the-presets-plus-makes-an-empty-preset-and-the-card-is-one-row.md)** (2026-10-06) — §2 (1) and (7): the status line stands beside the tabs rather than under them, without the preset's name, and the ＋ tab makes an empty preset under a typed name instead of saving the pick. The card, its tabs, the status line's states and actions, ⋯, the search and [＋ 지금 설정을 프리셋으로] with none saved stand.
> Date: 2026-10-06
> Affects: partly supersedes [k3p8vw](k3p8vw-a-new-conversation-starts-from-a-named-preset.md) §2 (6) and [m7tq2d](m7tq2d-picking-is-where-a-conversation-starts-context-management-makes-what-it-carries.md) §2 (2)·(3) · `../spec/console_chat.md` (I45) · `web/src/chat/setup.tsx`·`setup.css` · `web/src/triggers/Triggers.tsx`

## 0. Summary / TL;DR

The presets were drawn in three pieces: a chip row with a search and a 관리 link above the pickers, and a "프리셋으로 저장"
text link below them. Which preset the pick came from was not kept — a chip was marked only while the pick equalled it
as saved, so one change switched the chip off with no word about it, and the save link could not say whether it would
replace that preset or make a new one. Now the presets are **one card, as a game draws loadouts**: a **tab per preset**
(★ first, then the most recently used, as before), the one the pick came from underlined, and under the tabs a **status
line** — "저장된 그대로예요", or "● 수정됨" with [저장] (over that preset), [새 프리셋으로] and [되돌리기]. Renaming,
★ and removal are the active tab's ⋯ menu. The server and its API are unchanged.

## 1. Context

- 2026-10-05, in chat: the preset UI looked worse than the rest of the screen, and the save button's meaning was
  unclear — "저 버튼도 너무 의미가 모호하게 생겼다". A game's skill or equipment presets were the reference.
- The panel kept no "picked preset": the chip that was on was computed from the pick equalling a preset as saved. The
  save link pre-filled the name only in that state, which is never the state one saves from — after a change the name
  field was empty, a typed name met "이미 있어요", and 덮어쓰기 was one more press.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Shape | **One card: tabs over a status line**, placed where the chips were — above the pickers on [새 대화] and in the setup sheet | decided 2026-10-05 |  |
| (2) The pick's preset | **Kept by the panel: the tab pressed**; before any press, and once that preset is gone, the one the pick equals as saved; none when the pick is no preset's | arbitrary | What "수정됨" and "되돌리기" are relative to; the server still sees the setup alone (k3p8vw (5) unchanged) |
| (3) Changed | **A dot on the tab and "● 수정됨" on the line**, with [저장] = save over that preset, [새 프리셋으로] = a name is asked, [되돌리기] = the pick is put back to the preset as saved | decided 2026-10-05 | Save over and save as new split, so the old "이미 있어요 → 덮어쓰기" is reached only by typing another preset's name on purpose, and is kept for that |
| (4) Unchanged | "저장된 그대로예요" (and "· 새 대화의 기본" for ★), with [복제해서 새 프리셋으로] | arbitrary | A copy is the one thing left to do from a saved state |
| (5) No preset's | "저장된 프리셋과 다른 설정이에요" with [새 프리셋으로] — a conversation's own setup, in the sheet | arbitrary | The sheet opens on picks that were never a preset |
| (6) Renaming, ★, removal | **The active tab's ⋯ menu**; ★ is disabled for the preset that is ★, and 지우기 for ★ while others remain, saying why | decided 2026-10-05 | Replaces 관리's second list of the presets (m7tq2d (3)); the server's refusals are drawn before they are met |
| (7) None saved | **The card says so and offers [＋ 지금 설정을 프리셋으로]**; a ＋ tab does the same once there are presets | decided 2026-10-05 |  |
| (8) Search | **Kept: a small 찾기 field at the end of the tab row once there are two or more**; the active tab stays while filtering | arbitrary | k3p8vw (2)·(3) decided "no limit, found by name" and this change does not revisit that |
| (9) A trigger's pick | **The same card, tabs and 되돌리기 only** — nothing is saved from a trigger | arbitrary | A trigger's pick is its own, not a preset's |

## 3. Alternatives

- **Keep the chips and add a 수정됨 badge and a 되돌리기 link.** Still three pieces; the save link's two meanings stay.
- **Drop the search.** Would reopen k3p8vw (2)·(3) without it having been asked for.
- **Real tab semantics (`role=tablist`).** The tabs switch a pick, not panels; they stay pressed buttons, as the chips were.

## 4. Consequences

- **The 관리 list is gone**, and the m7tq2d (3) wording "in place, under the chips" with it; where those actions live
  ([새 대화] and the sheet, m7tq2d (2)) is unchanged.
- **Starting a conversation without saving is as before**: the preset is untouched and the changed pick is the
  conversation's alone; the line now says so while it is the case.
- **The panel's "picked preset" is the panel's**: it is not stored, so a page reloaded or a sheet reopened falls back to
  the preset the pick equals as saved, as before.
