# qp0007. The source of truth (SoT) for facts about in-house members becomes the q-play member API — Decision Record

> ⚠️ **Partially superseded by ADR [9tqx2c](9tqx2c-the-app-keeps-no-copy-of-the-github-login.md)** (2026-10-03) — the GitHub login among the member facts copied into `chat_user`: it is no longer written there, but read from the login OAuth proved or, failing that, from the member API held in memory. The display name, employment, team and title copy, the hourly sync and its other rules stand.

> Date: 2026-09-10
> Affects: `../spec/issue_tasks.md`(§2 person mapping) · `MemberSyncService` · `ChatUser.applyMember/fromMember` · `application.yml`(`qplay.member-sync.*`) · `chat_user.member_synced_at` · `DepartedUserProbeService`(abolished)

## 0. Summary / TL;DR

The member facts in `chat_user` (GitHub login · display name · employment) have **the q-play member integration API as their SoT**, and q-play **overwrites those values into `chat_user` every hour.** No separate table is added, and a person who is on the roster but has never used Chat gets a new row. A row that is not on the roster is not touched. The probe that guessed at departures from a silhouette avatar is removed. The key is the same `QPLAY_API_KEY` as the claude usage API, and dev also has one per account.

"Overwriting · creating rows · removing the probe · a key on dev too" is **decided** (2026-09-10), the 1-hour period is **decided** (2026-09-10), and the 3 minutes to the first sync after boot is **arbitrary**.

## 1. Context

#198 "내 업무" filters by issue assignee (GitHub login), so a Chat email ↔ GitHub login mapping is needed. On 2026-09-08, when `chat_user.github_login` was added, a 21-row seed cross-checked by hand against control-plane's `docs/MEMBERS.md` was put in, and no writer was provided (0 call sites for `updateGithubLogin()`).

It went out of step within a day (#236, 2026-09-09). The member API q-play released had 24 active people while the seed had 21, and a new joiner (voneat, `github_login: voneatp`) was "no mapping" in q-play even though the handle was on the roster. For departures, too, there was no authoritative employment information, so `DepartedUserProbeService` was guessing from whether the avatar PNG was a gray silhouette.

On the same day, commit 34008bf had already brought in `ClaudeUsageClient`, which attaches to the claude usage API on the same server (`10.178.0.26:8080`) with a Bearer key, and the `QPLAY_API_KEY` setting — the integration was not at zero, and there was a precedent for the key, the reachability and the HTTP client.

Measured 2026-09-10 (`status=all`): 34 people (25 active, 9 left), `employment_status` ∈ {`active`,`left`}, a `left_on` date, and `github_login` null for 2 of the active people (gsg0817 · yws).

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| SoT | q-play `GET /api/v1/members?status=all` | decided 2026-09-10 | "take the q-play value as correct, unconditionally" (2026-09-10) |
| Where the copy lives | overwrite the existing `chat_user` columns (no separate `member` table) | decided 2026-09-10 | Query code and schema unchanged. The copy is marked by the single `member_synced_at` column |
| On the roster with no Chat row | a row is created with `users/<email>` as the PK | decided 2026-09-10 | "if there is an employee who has never spoken to it, we do have to add them". Someone must be an assignee candidate even without using Chat |
| A row not on the roster | not touched (no deletion, no departure marking) | measured | The `population` warning in the API response — partner, service and shared accounts are outside the set |
| Join key | the company email (case-insensitive), all rows with that email | measured | A GitHub login ≠ an email. The login is the roster value as it is, and null if null (no inferring from a prefix) |
| Departure judgement | `employment_status != active` → mark `account_gone_at`, active → clear it. The probe is removed | decided 2026-09-10 | "remove the probe". Accepting that departures of people outside the roster are not detected |
| Period | 1 hour (`fixedDelay`), a full sync (`changed_since` not used) | decided 2026-09-10 | "let's sync every hour". At 34 rows no increment is needed |
| First sync after boot | 3 minutes | arbitrary | About the same place as the existing probe (2 minutes). No grounds |
| Display-name conflict | on a row the roster wrote, a Chat event does not overwrite `display_name` | measured | Without blocking it, every time someone talks to the bot it flips to the Workspace name and disagrees with the roster for an hour |
| Key | reuse `QPLAY_API_KEY`, and a per-account `auth/.env` is mandatory on dev too | decided 2026-09-10 | "the API key was already registered … dev must have the key too" |
| On failure | skip the edition, keep the copy, log only | measured | #236 §4-1 availability — a q-play outage must not stop assignee candidates or DMs. An empty roster is also treated as a format change and not applied |

## 3. Alternatives

- **A separate `member` mirror table** (#236 (1)-a) — has the advantage that "q-play is the SoT, this is a cache" shows up in the schema. Overwriting the existing columns was chosen, and the copy marker is `member_synced_at` instead. It also avoided the cost of changing 3 query sites to an email join.
- **No mirror, call every time + an in-memory cache** (#236 (1)-c) — no DB change, but availability is tied directly to q-play. If q-play is down at the moment a candidate card is drawn, the candidates are empty.
- **Keeping the probe as an auxiliary for people outside the roster only** — has the advantage of retaining departure detection for partner and shared accounts. Removal was chosen (the cost of maintaining heuristic code > the value of detecting departures of people outside the roster).
- **`changed_since` incremental sync** — with 34 people a full query is simpler, and an increment cannot see "a person who was deleted".
- **Using the email itself as the PK when creating a row** — the Google Chat resource-name format (`users/…`) has to be kept so that later it sits naturally in one table with real event rows. `users/<email>` is also a format the Chat API accepts as a user alias.

## 4. Consequences

- ~~A roster row (`users/<email>`, no DM) and a Chat row (`users/123`, with a DM) can coexist for the same email.~~ **They do not coexist (2026-09-17, #324·#354).** This decision first allowed coexistence and only made DM queries prefer the row that has a DM, and within a week two symptoms appeared — the same person on two lines in the assignee candidate card (#324), and the gateway's assignment screen picking the roster row with `findFirstByEmail` and refusing with "DM 이력 없음" (#354). Since 7 query sites pick the first row by email, instead of adding a defense to each query, **the splitting of the row into two was itself removed**: when a Chat event arrives (`ConversationLogService.absorbMemberRow`), the Chat row absorbs the roster row with the same email (login · display name · employment · sync time · web_admin · claude_mail_forward) and the roster row is deleted. It is checked not only on the first event but on every event, so anyone who split in the meantime is merged on their next message. Rows that had already split were cleaned up by `20260917_chat_user_absorb_member_rows.sql`. The DM preference in `findFirstByEmailIgnoreCaseAndDmSpaceNameNotNull` remains as a defense.
- For a person with no `github_login` on the roster (currently gsg0817 · yws), q-play does not fill it in — it is resolved by registering it on the q-play roster. Putting it in by hand on the q-play side is overwritten with null on the next edition (intended).
- Departures of people outside the roster (partner and shared accounts) are no longer detected. If they were DM recipients, the DM fails quietly.
- In an environment with no `QPLAY_API_KEY`, one warn line at boot is followed by the hand-written seed staying as it is — verifying "내 업무" on dev requires the key.
- One migration, `20260910_chat_user_member_synced_at.sql` — it must be applied with psql on dev and prod for the app to boot.
