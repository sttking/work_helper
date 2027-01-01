# wv7k2b. The admin is the CTO and a permission list, and an admin can close a backport as not needed — Decision Record

> ⚠️ **Partially superseded** (2026-11-09) — (8): a backport closed as not needed is told to the CTO, unless the CTO closed it; there is no second-reviewer list. The rest stands.

> ⚠️ **Partially superseded** (2026-11-10) — §0's paths a closed line skips: automatic creation and the hourly missing-backport sweep are gone; [백포트 생성], an old [다시 시도] card and a resumed creation skip it. A not-needed row is also the answer a merge's backport prediction is compared with. The rest stands.

> Date: 2026-11-04
> Affects: `../spec/permission_lists.md` (§2 · I7 · §4) · `../spec/web_auth.md` (§2 · I5 · I14 · §6) · `../spec/pr_gateway.md` (I15 · I36 · I37a) · `server/src/modules/permissions/PermissionListService.ts` · `server/src/auth/google-oidc-user.service.ts` · `server/src/modules/gateway/{GatewayBackportService,GatewayQueueModel}.ts` · `server/src/db/schema/{permission_member,gateway_backport_waiver}.ts` · `web/src/gateway/` · `web/src/permissions/`

## 0. Summary / TL;DR

- **Who is an admin.** The configured CTO, and whoever is on the new `ADMIN` permission list. The CTO chooses that
  list on the permission page, like every other scope. The `chat_user.web_admin` marker is no longer read. It had no
  screen at all. The configuration names one admin and one only, the CTO.
- **Closing a backport as not needed.** A backport tracking row on the PR routing board gets a [불필요] button next
  to [백포트 생성], one per destination line. Pressing it closes that line's backport for good. The automatic
  creation, the hourly missing-backport sweep, [백포트 생성] and an old [다시 시도] card all skip the line, and the
  row leaves the board once every line is settled. Any admin can press it. No reason is asked. The second-reviewer
  list is told, except the person who pressed. There is no undo.

## 1. Context

On 2026-11-04 the board's backport tracking floor showed four originals with "not created" and a create button
only. A verdict of every line decides "this goes into both" at review time. But the decision can stop holding later:
the other line may receive the change some other way, or the code it touched may go away. The only exits were:

- waiting until the row ages out of the 30-day window;
- turning the destination line's backport off, which turns it off for every PR;
- a re-review that changes the verdict.

Direct-push candidates already had [무시], "this line does not need it" (`pr_gateway.md` I37). A reviewed original
had no counterpart.

The question of who may press led to the admin itself. The board's buttons were open to every web admin. A web
admin was a boolean column on the chat user table, seeded by a migration on 2026-08-11 (CTO + in-house staff) and
changed since only by hand in the database. It sat outside the permission page, where the CTO keeps every other
power. It was decided (2026-11-04) that the only admin the configuration declares is the CTO, and every other admin
is chosen on the permission page.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Who is an admin | The configured CTO, or a person on the `ADMIN` list. Asked on every request, as the marker was | decided 2026-11-04 | One place for powers. The CTO is configuration already |
| (2) How many admin scopes | One, standing for everything the marker opened (the admin screens, their buttons, the admin notices) | decided 2026-11-04 | The smallest change. A screen that needs its own list can split off later |
| (3) The list's first day | Exactly the marked rows, one per lowercased address, leaving out accounts marked gone | follows permission_lists I7 | Nobody gains or loses a screen because the model changed. A gone account cannot sign in anyway |
| (4) The old column | Stays in the table, unread, while the swap runs the old code on the other slot. A later migration drops it | follows deploy_runtime I12 | A migration runs before any slot moves |
| (5) Where the [불필요] button is | Next to every [백포트 생성] on the board: the tracking row and the merge-pending card | decided 2026-11-04 | It is the same per-line decision wherever the line is shown |
| (6) Who may press it | An admin (1) | decided 2026-11-04 | The board is the admin's |
| (7) A reason | None | decided 2026-11-04 | |
| (8) Who is told | The second-reviewer list, except the presser, without a thread (`chat_delivery.md` I26), under a kind they can turn off | decided 2026-11-04 | The merge notices already go to that list |
| (9) When it is refused | Whenever [백포트 생성] would refuse because of the cycle or the line (not the latest approved cycle, a backport cycle, not a destination line), and whenever the line already has a backport in progress (a backport cycle, a creation marker, a running creation) or is already closed | decided 2026-11-04 | A backport in progress ends on its own path (rejection, closing the PR) |
| (10) Where it is kept | A database row per original cycle and destination line, holding who pressed and when | decided 2026-11-04 | It is a person's decision. The state markers on the box's disk are not |
| (11) Undo | None | decided 2026-11-04, not asked for | |

## 3. Alternatives

- **The second-reviewer list presses [불필요].** It reuses an existing list. It was not chosen: the board and its
  buttons are the admin's, and the point of (1) is that the admin is chosen on the same page.
- **One scope per admin screen.** It is finer-grained, but it multiplies the decisions for no case that needs it
  today.
- **Tell the original's final approver.** Every other backport notice goes to that person. It was not chosen: closing
  a backport is a board decision, and the board's shared notices go to the second-reviewer list.
- **A marker file beside the creation marker.** It needs no migration. But the markers belong to the box's disk and
  some expire. A decision should outlive both.

## 4. Consequences

- **Gained:**
  - Who is an admin is visible and editable on one page, by the one person the configuration names.
  - A backport that stopped being needed leaves the board the day someone says so, without turning a line off or
    re-reviewing a merged PR.
- **Cost:**
  - Until a later migration drops it, `web_admin` is a dead column, and the member sync still carries it across a row
    merge.
  - A wrong [불필요] cannot be taken back on the board. The backport is then opened by hand on GitHub.
  - An admin who is not the CTO is now a row the CTO must keep up. Leaving the company does not take a person off the
    list, but a gone account gets no admin notice.
