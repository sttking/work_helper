# 3kq8xw. App prompts are files in this repository, and a save on 공용 컨텍스트 관리 is a commit — Decision Record

> Partly superseded 2026-11-11 by [n3h8xe](n3h8xe-tests-read-a-copy-of-the-prompts-and-check-the-live-files-only-for-what-the-code-reads.md): "tests read `prompts/` instead" and the server's tests on `prompts/`'s text — tests that need a prompt's wording read a copy, and the live files are tested only for keys, placeholders and the markers the code reads.

> Date: 2026-10-13
> Affects: `../spec/app_prompt.md` · `../spec/web_auth.md` · `../spec/deploy_runtime.md` · `../spec/claude_agent_harness.md` · `prompts/` (new) · `server/src/modules/claude/{AppPromptService,prompts/catalog,prompts/files.testkit}.ts` · `server/src/modules/gateway/GatewayGithubClient.ts` · `server/src/config/GatewayProperties.ts` (`AppPromptFiles`) · `server/src/controllers/{quvi-link-console,admin-audit}.controller.ts` · `web/src/prompts/AppPrompts.tsx` · `server/drizzle/0061_drop_app_prompt_revision.sql` · issue #1249

## 0. Summary / TL;DR

- **An app prompt's text is `prompts/<key>.md` on this repository's `main`**, one file per key. The table
  `app_prompt_revision` is dropped.
- **The app reads and writes the files through GitHub**, as the line ledger does. A call reads the branch's current
  files as it starts. A save on 공용 컨텍스트 관리 is one commit straight to `main`: the admin is its author and the
  automation App its committer.
- **git keeps the history.** The screen's history list and [되돌리기] are gone. Undoing a save is reverting its commit,
  and a person can change a prompt with a pull request too.
- **This replaces [9qk2vh](9qk2vh-the-entry-scripts-leave-policy-is-the-apps-code-and-every-prompt-is-an-app-prompt.md)
  (2) and (6)** — where the texts are kept, and "the DB is the only copy". Its other decisions stand: text is data and
  policy is code (5), the placeholder rule (7), the length (8), and admins editing on the shared screen (9).

## 1. Context

**Why the texts went into the DB (2026-10-04).** 9qk2vh wanted two things: a change to a text reaches the next call
without a deploy, and there is only one copy. It weighed three alternatives: TypeScript, the shared memory list, and a
fallback copy in code. Keeping the files in the repository and editing them on the screen was not one of them. The
remark it cited ("리포 안에 들어있는 컨텍스트는 … 관리 가능해야해") meant a text kept in the repository *and* manageable on
the screen (#1249).

**What the DB cost.**
- A code change that adds or removes a `{{placeholder}}` needed a migration to lay a fitting revision on top
  (9qk2vh §4).
- A prompt's history could not be read alongside the code's.
- A save had no review. A wrong one broke its calls until an admin reverted it.
- The trigger: quvi #1905's ledger update wrote long explanations and ADR coordinates into the ledger's rows (cleaned
  up in #1245). The fix was one sentence in `gateway.version-diff.merge.system`, and it could not go through a pull
  request because the text was only in the DB.

**What prod held (measured 2026-10-13, read-only, through control-plane's `qplay_trace.py`).** 72 rows for 72 keys,
all at revision 1 and `created_by = migration`. No save had been made on the screen since the table was created, and
every row's md5 equals its text in `server/drizzle/0045_seed_app_prompts.sql`. Seven rows are docmill's keys, which the
catalog had retired ([c8j8ua](c8j8ua-docmill-is-an-mcp-server-a-conversation-picks.md)).

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) History carried over | **Nothing to carry**: the files start from the current texts | measured 2026-10-13 | Every row was the seed, so the seed migration in git already holds the whole history |
| (2) Layout | **One file per key, `prompts/<key>.md`** | decided 2026-10-13 | Offered with `server/prompts/` and one bundled file. Per file, blame and history are the prompt's own, and two saves on different keys do not collide |
| (3) A save | **A commit straight to `main`** | decided 2026-10-13 | Offered with "a pull request per save": a save would then wait for a merge, and 9qk2vh's "from the next call" would no longer hold. The ledger already commits straight to `main` |
| (4) The table | **Dropped** | decided 2026-10-13 | Offered with "kept read-only". Measured equal to the seed (1), so it holds nothing that git does not |
| (5) The screen's history and revert | **Removed; the sheet links to the file and its commit history on GitHub** | decided 2026-10-13 | Offered with "show git's history and revert from the screen". This is what the ledger's screen did |
| (6) The retired docmill keys | Not carried | arbitrary | No code reads them, and their text is in the seed migration |
| (7) Who the commit is | Author = the admin who saved; committer = the automation App | arbitrary | Unlike a ledger update, a save is that person's act. The App is the identity with write access to this repository |
| (8) The base of a save | The blob the screen showed. If the file has moved since, GitHub refuses (409) and the save is refused | arbitrary | It replaces the "text arrives with the list" guard the revisions had (`app_prompt.md` §5) |
| (9) A file that does not fit the code | The call fails, naming the key and commit | arbitrary | A pull request can commit a text the screen would have refused. Without this, a missing placeholder would reach claude without its material, silently |

- **Where.** `GatewayProperties.appPrompts` names the repository (`daquv-core/q-play`), the branch (`main`) and the
  directory (`prompts`). The repository's CI ignores `**/*.md` on push and on pull requests, so a prompt commit deploys
  nothing. The image's copy of `prompts/` is never read.
- **Reading.** First, the commit that last touched the directory. The directory's listing is kept per commit and each
  blob's text per its sha; neither can go stale. So a read costs one GitHub call when nothing moved. A text is its file
  trimmed, as a save trims what it writes.

## 3. Alternatives

- **Keep the DB and mirror each save into git.** Rejected: two copies, and the second one would not be what calls read.
- **Read the image's copy and deploy on change.** Rejected: a save would need a deploy. That is the condition 9qk2vh
  set out to remove.
- **A pull request per save.** Rejected in (3).
- **Replay every DB revision as its own commit.** There were none past the seed (1).

## 4. Consequences

- **The calls depend on GitHub.** If the directory cannot be read, the call that renders the prompt fails, just as a
  review fails when it cannot read the ledger. The screen says so in its section and lists nothing.
- **A pull request that changes only `prompts/` runs no CI** (`**/*.md` is ignored). The placeholder check runs at
  call time (9) and in the server's tests on the next code change. A key added in code needs its file in the same pull
  request, or the file test fails.
- **A dev instance reads and writes `main`'s prompts.** A save made from dev is a real commit, as a ledger update from
  dev already is.
- **`server/drizzle/0045_seed_app_prompts.sql` remains as applied history.** Tests read `prompts/` instead.
