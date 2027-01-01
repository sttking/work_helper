# rthnqg. The conversation setup is one dialog with sections, and every chip opens it — Decision Record

> ⚠️ **Partially superseded by ADR [gqbx5q](gqbx5q-the-composers-setup-is-one-button-of-icon-chips.md)** (2026-11-08) — the setup chips are one button of icon chips that collapse into +N rather than wrap, and a section holding nothing (원격 디렉토리 included) has no chip; that it opens the whole dialog at the section last used stands.

> Date: 2026-11-08
> Affects: `../spec/console_chat.md` (I33, I40, I45, I53) · `../spec/remote_dirs.md` (I13) · `../spec/ui_glossary.md` · `web/src/chat/setup.tsx` · `web/src/chat/setupParts.tsx` · `web/src/chat/composer.tsx` · `web/src/chat/Remote.tsx` · `server/src/modules/webchat/ChatSetupService.ts` · `contracts/src/chat.ts`

> ⚠️ **Partially supersedes ADR [s1z9fy](s1z9fy-the-presets-are-one-card-with-a-saved-or-changed-state.md) and ADR [h4w9nc](h4w9nc-the-presets-plus-makes-an-empty-preset-and-the-card-is-one-row.md)** — the presets' card of tabs becomes one selector in the dialog's head; what a preset holds, its saved-or-changed state and the empty preset stand.

## 0. Summary / TL;DR

- The conversation's setup is **one dialog**: a list of sections on the left (저장소 · MCP · 원격 디렉토리 · 메모리 · 스킬 · 고급), the chosen section on the right, the presets as one selector in the head, a one-line summary of the pick and [취소] [적용] at the foot. A section's explanation is a tooltip beside its title, not a paragraph. A new conversation shows the same sections in place of its messages.
- **Every setup chip under the composer opens the whole dialog** (at the section last used), not a part of it. The chip row wraps instead of hiding chips; 원격 디렉토리 always shows, PC 경유 only while it is on.
- **원격 디렉토리 lists everything it can attach**: the person's past `server:directory` picks, most used first (counted as repositories' "N회" are), and every server they may attach, each with its past directories and a path to type. The directory is kept as typed.
- 더보기's "대화 설정" item goes: the chips are the way in.

Decided 2026-11-08, in conversation.

## 1. Context

- The setup had grown section by section into one long sheet of paragraphs: each part explained itself in a hint, and each row repeated labels the section had already said. The person called it verbose.
- Each chip opened only its own part. Under the composer the chips are small and many, so finding the right one to press cost more than opening the whole setup and picking a section.
- Attaching a remote directory meant a separate picker with steps, and a person could not see at a glance which servers and directories they use.

## 2. Decision

1. One dialog, sections on the left, presets in the head, summary and [취소] [적용] at the foot; explanations as tooltips. The new conversation uses the same sections inline.
2. Every setup chip opens the dialog; the row wraps.
3. 원격 디렉토리: attached rows (alias editable in place), 자주 쓴 곳 (most used first, ties by most recent, from the person's conversations' setups), 모든 서버 (unusable ones dimmed with the reason; expanding gives past directories and a path to type). In the desktop app a server also has [둘러보기], the app's own picker.
4. 고급 holds the switches: PC 경유 네트워크, Agent Merge 차단, 자동 메모리.
5. 더보기 no longer has 대화 설정.

## 3. Alternatives

- **Keep one chip per section** — rejected: on a narrow composer the person hunts for the chip; inside the dialog the sections are one click apart.
- **Keep the paragraphs and trim words** — rejected: the paragraphs repeat what the rows already show; a tooltip keeps the explanation for whoever asks.
- **Keep the picker as the way to attach** — kept only as [둘러보기]: most attachments are a directory used before or a path the person knows.

## 4. Consequences

- A person reaching a section opens the dialog first: one more press for someone who knew which chip they wanted.
- 자주 쓴 곳 counts what setups carried, not how much a directory was used in a turn.
- A typed directory that does not exist is found at the first command, which fails with the server's words.
