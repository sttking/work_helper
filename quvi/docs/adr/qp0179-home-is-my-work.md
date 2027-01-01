# qp0179. 홈 holds 내 작업 — 내 이슈 and 내 PR become one list on 홈; the tabs are 홈 · 채팅 · 배포 · 더보기 — Decision Record

> Partly superseded 2026-10-18: 홈 has no 새 공지 section — the 공지 screen is gone. The rest stands.

> Partly superseded 2026-10-04: an issue's row opens its GitHub address and has no sheet, and every row carries [대화하기]. A PR's row still opens its sheet. The rest stands.

> Date: 2026-09-30
> Affects: `../spec/ui_ux.md` (I10, I10a, the bottom bar) · `../spec/console_chat.md` (I22a) · `../spec/ui_glossary.md` (내 작업, 이슈) · `../spec/web_auth.md` · `server/src/modules/console/HomeWork.ts` · `server/src/controllers/{home,my-issues,my-prs}.controller.ts` · `server/src/console/{frame,island-pages}.ts` · `server/resources/static/css/console.css` (.tabbar) · `web/src/home/{Work,Home}.tsx`

## 0. Summary / TL;DR

The 내 이슈 and 내 PR screens are gone; 홈 holds 내 작업, one list of my assigned open issues and my unmerged PRs in
three groups — 지금 내 손이 필요해요 (conflicting PRs, then issues overdue or due today), 시작 전 (the other issues), 기다리는
중 (the other PRs, folded). A PR and the issue it closes are one row, placed by the PR. Rows open the sheets the two
screens had. Their addresses redirect to 홈. The phone tabs are 홈 · 채팅 · 배포 · 더보기; the rail's top is 홈 · 채팅 · 배포
with no "작업" heading; 홈 carries the count the two rows carried.

## 1. Context

- **The day is spent in the chat**; 홈, 내 이슈 and 내 PR were rarely opened (2026-09-30).
- **내 이슈 and 내 PR are one flow split in two.** In q-play an issue starts a conversation, the conversation opens a
  PR, the PR goes through 검수 and merges. The front of the flow was one screen, the back another.
- **The link between them already exists.** A 검수 cycle keeps the issues its PR declares with `Closes` (the
  linked-issues cache), so an issue and its PR can be one row.
- **홈 already shows lists as three rows plus "N건 더 보기" in the same card**, so a longer 홈 stays readable. Merging
  also removes 홈's hero ("지금 할 것" — the first row of 지금 is that) and the 내 이슈 / 내 PR number tiles.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where | 홈, as 내 작업, in the hero's place; no separate screen | decided 2026-09-30 | "홈으로 통합하고 싶은데", "홈으로 합치고" |
| (2) Groups | 지금 (conflicting PRs, then issues overdue / due today) · 시작 전 (other issues) · 기다리는 중 (other PRs) | design, agreed 2026-09-30 | Ordered by "what do I have to do"; a PR waiting on others asks nothing of its author |
| (3) 기다리는 중 | Folded by default, its count shown | decided 2026-09-30 | "'기다리는 중'은 접어두고" |
| (4) Rows per group | 3, the rest in the same card | follows 홈's existing lists (`NOTICE_CAP`) | One rule for every list on 홈 |
| (5) Issue ↔ PR | One row when the PR's cycle declares the issue and it is mine, in the same repository; placed by the PR | design | The work has moved to the PR; the PR's state says where it stands |
| (6) Tabs and rail | Tabs 홈 · 채팅 · 배포 · 더보기; the rail's top 홈 · 채팅 · 배포, no "작업" heading; 홈's count = urgent issues + conflicting PRs | decided 2026-09-30 (tabs, rail); design (the count) | "홈 / 채팅 / 배포 만 작업에 남기고 사이드바에서 '작업' 구분을 없애자" |
| (7) Old addresses | `/my/issues` and `/my/prs` redirect to `/home#work`; notices keep their text and links | design | Notices already sent, and bookmarks, must land somewhere; changing a notice's wording is a separate question |

## 3. Alternatives

- **One 내 작업 screen as its own tab.** A tab that would not be opened either; 홈 is where a login lands.
- **Keep the two screens and add a combined one.** Three places for one list.
- **Leading with the chat's conversation list** (issue and PR state on each conversation). Worth doing, but it is
  not a list of what I owe; left for later.

## 4. Consequences

- An issue and a PR are one row only when the PR declares the issue (`Closes`); otherwise they are two rows.
- PRs outside the 검수 (repositories other than quvi) are not in 내 작업, as they were not in 내 PR.
- The notices still say "내 이슈" / "내 PR 현황" beside a link that now opens 홈.
