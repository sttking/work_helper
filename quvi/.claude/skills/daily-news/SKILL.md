---
name: daily-news
description: >
  Approval queue for research documents (docs/research/) discovered and drafted overnight —
  read each summary and approve or reject it, one at a time.
  Use when: "daily news", "daily check", "데일리 체크", "오늘 뭐 들어왔어", "큐 시작", "다음 거",
  "트렌드 체크", "승인 큐", "오늘의 논문", "daily 시작", "이 논문만 볼래", "그 논문 먼저"
---
# daily-news — Approval Queue

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

The nightly run ([NIGHTLY_RUN.md](../../../docs/research/NIGHTLY_RUN.md), a scheduled
conversation) and this skill are two halves of one workflow.
The night **writes**; the user **reads** through this skill in the morning.

| | Who | What |
|---|---|---|
| Night, first | the nightly run | `competitor-sync` — the competitor reads the day's judgments lean on, in a PR against `main` when it changed something |
| Night, then | the nightly run, checkpointed by `docs/research/scripts/daily_check.sh` | discover → curate → draft CORE/KEEP + cache the source → `daily_check/_staged/<DATE>/` → publish the queue |
| Day (this skill) | the user | read each draft and **approve → registered / reject → discarded**, on a branch that ends in one PR |

**The nightly stage never touches `catalog.json`.** A draft is registered nowhere and has
no graph edges, so a rejection is a file deletion plus one tombstone line — it never
unwinds a neighbouring document the reader has not looked at.

> **This skill overrides auto mode.**
> After putting up an item's prompt (Step 3.5) you **must** wait for the user's judgment. This
> confirmation requirement outranks any "execute immediately" instruction. Until the user
> judges, move no file, write no catalog entry, leave no tombstone.

> **The queue asks for exactly one thing: the judgment — and asks it as a pick, not a prompt.**
> Every item ends with an `AskUserQuestion` whose options are the verdicts (Step 3.5). The
> user clicks; they never type "approve", never answer "shall I continue?", never get asked
> "what do you make of this?" or "what should we take from it?". That last kind of question
> turns recognition work into generative work — and then it competes for attention against
> the more important questions the user already holds, and loses. Producing implications is
> not this queue's job.

## Queue

`daily_check/_staged/` — drafts by date. They live on the state branch `research-daily-queue`,
and `daily_check/` is this checkout's worktree of it — the run that staged them may have been
somewhere else, in a sandbox that no longer exists. So a session **starts with `--pull`
and ends with `--push`**.

**What a judgment produces reaches `main` only through a PR.** The documents, `catalog.json`,
`removed.json`, the census and the AGENTS.md bullets are written on a working branch
`research/daily-news-<YYMMDD>`, and the session ends in one PR against `main`; `--approve` and
`--reject` refuse on any other branch. Each judgment is also recorded in `daily_check/_judged.json`
on the state branch, which the night's gate reads, so an item judged today is not offered again
while its PR waits. `--prune` keeps those records until `origin/main` holds what they decided.

**Never read or write the queue directly.** Always through the script:

```bash
python3 docs/research/scripts/pop_daily_queue.py                     # pop the next item → read
python3 docs/research/scripts/pop_daily_queue.py --peek              # display without changing state
python3 docs/research/scripts/pop_daily_queue.py --find "title words" # title → key, state unchanged
python3 docs/research/scripts/pop_daily_queue.py --key <key>         # pop this item, whatever its place in the order
python3 docs/research/scripts/pop_daily_queue.py --status
python3 docs/research/scripts/pop_daily_queue.py --reset             # everything back to pending
python3 docs/research/scripts/pop_daily_queue.py --approve <key>
python3 docs/research/scripts/pop_daily_queue.py --reject  <key> -r "reason"
python3 docs/research/scripts/pop_daily_queue.py --prune             # queue empty → clear the night's files, settle judged records (local; --push publishes it)
python3 docs/research/scripts/pop_daily_queue.py --pull              # take the queue from origin
python3 docs/research/scripts/pop_daily_queue.py --push              # publish this checkout's judgments
```

Sort order is **CORE→KEEP, then date**. The verdict is the only curate output the queue
ranks on — how many thinking-note sections an item claims to touch is not a rank, because a
rank on it rewards claiming more.
The point is that stopping early loses only the tail. Whatever is left over **carries into
the next session** — there is no auto-pass. Dressing up unread material as "seen" is worse
than a backlog.

## Command → action

The judgment normally arrives as a pick from the Step 3.5 prompt. Typed input maps the same way:

| User picks / says | Action |
|---|---|
| "daily check" / "start" / "next" | pop → display → prompt (Step 1–3.5) |
| names a document by title ("only that one", "that one first") | [Picked items](#picked-items) |
| **Approve** / "ok" / "take it" | `--approve` (Step 4), then the next item — no "continue?" |
| **Reject** / "drop it" / "not interested" | write the reason yourself → `--reject` (Step 5), then the next item |
| **Stop** / "done" | Step 7 (session wrap-up) |
| anything else (a question, typed via Other) | answer from the cached source, **stay on the same item**, re-prompt (Step 6) |
| "status" / "how many left" | `--status`, then re-prompt |

## Workflow

### Step 1. Pop

Once, at the start of the session:

```bash
python3 docs/research/scripts/pop_daily_queue.py --pull
python3 docs/research/scripts/research_pr.py start daily-news   # research/daily-news-<YYMMDD>, or the branch of the open daily-news PR
```

A new sandbox has no git identity, and the PR commit and `--push` fail without one. When `git config user.email`
is empty, set `user.name` and `user.email` in this clone to the person the session acts as, as
[NIGHTLY_RUN.md](../../../docs/research/NIGHTLY_RUN.md) asks of the night.

While an earlier daily-news PR is still open, `start` checks its branch out and today's judgments
are added to it — one open daily-news PR at a time, so two never edit the same `catalog.json` lines.
Then, per item, `python3 docs/research/scripts/pop_daily_queue.py`. On `{"done": true}` go to Step 7.

#### Picked items

When the user names what they want to see, show that and nothing else:

1. `--find "<words of the title>"` for each title. One match is the item. With several, ask which one, listing the
   titles. With none, say it is not in the queue; do not offer a similar one in its place.
2. `--key <key>` in place of the plain pop, then Steps 2–5 as usual. The three options stay, but their descriptions say
   what follows here: the next picked item, or the wrap-up after the last one. **Stop** leaves the item in the queue.
3. After the last picked item go to Step 7. Do not pop the rest of the queue: it stays pending, in its usual order.
   Only when the user asked for "that one **first**" does the session go on with the plain pop.

### Step 2. Read

In the pop result: `draft` is the document body, `progression` is the proposed lineage (for Step 7, not for display),
`source_cache` is the path to the cached source. `rationale` is curate's reasoning and is
**not displayed** — it is there for Step 6 if the user asks why the item was staged.
The pop result may also carry `summary_ko`, a one-line Korean summary the night writes; it is
not displayed. **Do not open the source cache yet** — only when the user asks (Step 6).

### Step 3. Display

These two things only:

1. title · category · verdict · difficulty · number remaining
2. **the Abstract/Summary verbatim** (do not re-summarize the summary, in Korean or otherwise —
   this is what the user came to read)

Not curate's rationale, not the lineage, not the notes it might touch — the same gate as
[add Step 6](../research-add/SKILL.md#step-6-the-gate--show-the-summary-take-the-judgment): the user
judges what the material is, not a case made for it. Add no opinion.

**The display is the body of the Step 3.5 prompt, not a text message before it.** The
terminal folds assistant text that precedes a tool call in the same turn into a one-line
summary, so a display emitted as prose never reaches the user — they see the pick with no
material to judge. Put the two items above into the `question` field of the
`AskUserQuestion` call itself; the dialog renders them in full. Emit nothing about the item
as plain text — the confirmation line from Step 4/5 for the *previous* item is the only prose
in the turn.

### Step 3.5. Prompt for the judgment

Call `AskUserQuestion` with one single-select question. Fixed shape, every item:

- question, in this order, blank-line separated · header `판정`:
  1. `**<title>** · <category> · <verdict> · <difficulty> · 남은 항목 <N>`
  2. `Abstract: <the Abstract/Summary verbatim>`
- options, in this order, **no "(Recommended)" on any of them** — the queue holds no opinion:
  1. **Approve** — "카테고리로 이동 + 카탈로그 등록. 바로 다음 항목."
  2. **Reject** — "초안·캐시 삭제 + tombstone. 이유는 알아서 기록. 바로 다음 항목."
  3. **Stop** — "여기서 세션 마무리 (lineage 배선·census·검증 → PR 여부 확인). 남은 건 다음 세션으로."

A question about the source comes in through the built-in *Other* field — that is Step 6.

The prompt replaces the typed round-trip, not the wait: nothing moves until the pick lands.
**Never chain a second question after Approve** ("continue?", "next?") — continuing is the
default and Stop is on every prompt.

### Step 4. Approve

```bash
python3 docs/research/scripts/pop_daily_queue.py --approve <key>
```
The document moves into its category directory, is registered in the catalog, and the night's
five curate values (`difficulty` · `theme_fit` · `rigor_or_depth` · `novelty` · `verdict`, carried
in the meta) are written to Tier 3 in the same call — `add` alone leaves Tier 3 null, which is
how a daily verdict gets stranded in the report ([add Step 7](../research-add/SKILL.md#step-7-update-catalog)).
The result's `curate` field says what happened; a `CURATE SKIPPED`/`CURATE FAILED` there means
run `build_catalog.py curate` by hand before moving on. On failure of the catalog add the move
is rolled back — never leave a document sitting in a category with no catalog entry.
Collect the approved paths in a session list. **Do not wire lineage here** (Step 7 does it in
one batch). Print one confirmation line and immediately pop the next item — then the Step 3.5
prompt, which carries the display. Do not ask whether to continue.

### Step 5. Reject

The reason is **not asked**. The pick is the judgment; the reason is your write-up of it, so
do not put a second prompt up after Reject. Write it yourself:

- Read how similar documents were rejected before — `removed.json` entries on the same
  topic or category (`grep` the title's key terms), and the neighbouring documents the draft's
  `progression` names. Reuse their vocabulary: **off-axis** (a subject QUVI and the flywheel
  do not work on), **already held** (an existing document or note has it sharper), **thin**
  (too little novelty or rigor, a blog-level rehash).
- Pick the label that the draft and those precedents most plausibly support, then **extend it
  with the item-specific substance** (what axis, which existing document, what was thin) —
  the tombstone is read by people who did not see the queue.
- Ask only when you genuinely cannot tell why this item was rejected — it fits no label, or
  the precedents point both ways. Then one `AskUserQuestion` (header `이유`, question
  `<title> — reject 이유?`, options off-axis / already held / thin plus the built-in *Other*),
  and nothing more. Never ask as a formality.
- A reason you inferred is a guess about the user's mind: say which label you chose in the
  one confirmation line, so a wrong guess is one correction away.

The user judges in Korean; **the reason you pass is English.** `removed.json` is a shared
ledger several people read, and `build_catalog.py` refuses a Hangul `--reason` outright.
Translate the judgment — keep its substance, do not soften it into a category label.

```bash
python3 docs/research/scripts/pop_daily_queue.py --reject <key> -r "off-axis — …"
```
The draft and its cached source are deleted and a tombstone lands in `removed.json`. The
tombstone matches on url as well as title, so the nightly dedup gate blocks a re-appearance even
though the document was never in the catalog. Print one confirmation line and immediately pop
the next item — then the Step 3.5 prompt, which carries the display. Do not ask whether to
continue.

Rejection reasons become the material for fixing the curate prompt once a few weeks of them
accumulate. The gate has to *train* the filter rather than replace it — that is how 25 items
a night eventually becomes 10.

### Step 6. Answering questions

If the user asks for more, **read the source** and answer. Never characterize what the
source says without reading it.

Where the source lives depends on the medium, and you have to know the difference:

- **Web / blog** — `source_cache` is the full body (up to 17KB measured). Read it. URLs rot
  and the cache does not, so here the cache is the only copy.
- **arXiv paper** — `source_cache` is the arXiv API entry (abstract + metadata, 1.5–3KB),
  i.e. **substantially the same text as the draft's `## Abstract`.** It cannot answer a
  question that goes beyond the abstract. For those, fetch the PDF at `url` on the spot and
  read it (`.claude/skills/read-pdf/SKILL.md`). arXiv is permanent, so there is no reason to
  pre-fetch; downloading 55 PDFs a night is 55 PDFs nobody will open.

After answering, put the Step 3.5 prompt up again, display and all — the answer itself is
prose before a tool call and folds the same way, so anything the user must keep goes into the
question body too. The item does not move. If `source_cache`
is `null`, say so and re-fetch from the URL.

### Step 7. Session wrap-up

If nothing was approved, show `--status`, then steps 4–6 below — step 4 only when something was rejected, since its tombstones are a change to `removed.json` — and stop.

Otherwise, in this order:

1. **Wire lineage** — hand the whole approved set to
   `.claude/skills/research-progression/SKILL.md` in one batch. Procedure:
   [reference.md](reference.md) → "Wiring approved documents".
2. **Refresh the line census** — order matters. The second line overwrites the "yesterday"
   the delta compares against.
   ```bash
   python3 docs/research/scripts/progression_drift.py --census-delta
   python3 docs/research/scripts/progression_drift.py --write-census
   ```
   Show the user the `ENTERED DENSE` lines — candidates attaching to those lines get demoted
   two steps starting tomorrow, so that is the shape of tomorrow's queue.
3. **Verify** —
   ```bash
   python3 docs/research/scripts/build_catalog.py check
   python3 docs/research/scripts/validate_catalog.py
   python3 docs/research/scripts/check_doc_budget.py
   ```
4. **Open the PR** — the session's documents, `catalog.json`, `removed.json`, the AGENTS.md
   bullets and the census, in one commit on the working branch and one PR against `main`. The
   PR is the user's, so ask for it: put up one `AskUserQuestion` (header `PR`, options **PR** —
   commit, push the branch and open the PR (or add to the open one), then steps 5–6 — and
   **Hold** — leave the tree uncommitted and the queue unpublished) whose question carries
   approved N / rejected M / remaining K and what steps 1–3 did. It is the one question the
   session asks after the judgments. On PR, do this whole step in one go:
   ```bash
   python3 docs/research/scripts/research_pr.py open daily-news \
     --title "docs(research): daily-news <YYMMDD>" --body-file <summary.md>
   ```
   The body lists the approved documents (path, verdict) and the rejected titles with their
   reasons. Put the PR's URL in the answer. **Never end the turn with the tree uncommitted and no
   prompt up**: a conversation's sandbox can end with the turn, and the session's documents,
   tombstones and edges go with it. Nothing in this skill pushes `main`.
5. **Clear the night's files** — only when the queue is empty (K = 0):
   ```bash
   python3 docs/research/scripts/pop_daily_queue.py --prune
   ```
   Once every draft is judged, `_raw/`, `_candidates/` and the drafts are not read again and go;
   the reports `daily_check/<DATE>.md` stay on the state branch as the nights' record. A judged
   record stays until `origin/main` holds its document or tombstone — the PR from step 4 is
   usually still open, and dropping the record would let the next night offer the item again —
   unless gh says its PR was closed unmerged. This is local only until step 6. The script pulls
   first and refuses while any draft is pending in any checkout or `daily_check.sh` is running.
   With K > 0 skip this — the backlog carries over.
6. **Publish the queue, last** — `python3 docs/research/scripts/pop_daily_queue.py --push`. Until
   it runs, a judged draft is gone from the queue only in this checkout, and the judged records
   are unknown to the night's gate. It goes after the PR is open, so a record never points at a
   branch that origin does not have. After a `--prune` this is also what restarts the state branch
   from a single commit on origin. If the user is holding the PR in step 4, say the queue is
   unpublished and leave it.
