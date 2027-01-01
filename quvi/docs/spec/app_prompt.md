# App prompt — Business Intent

> ID prefix: PMT

## 1. Purpose / Why

Besides the conversation, the app calls claude on its own: the PR gateway reviews a pull request, answers a version
question, keeps its line ledger, ports a backport and drives its workspaces' edit turns. What claude is told there
lived in shell scripts and TypeScript string literals — a changed sentence took a pull request, a merge and a
deploy, and only a developer saw it (q-play#956).

This domain owns those texts as files in this repository that the app reads from GitHub: each **app prompt** is one
file, edited by admins on 공용 컨텍스트 관리 or by a pull request; a commit reaches the next call without a deploy, and
git keeps history, review and the way back. What each call may do (tools, model, trees read) stays the app's
code (`claude_agent_harness`) — only the words are here.

It also owns how small those texts are. The gateway's calls had grown to dozens of files — a task file per call and a
file per conditional sentence — so what a call told the model was assembled in the reader's head, and its system prompts
said what a capable model does anyway or the sandbox enforces, making the agent worse. An app prompt is a job's two
texts, holding only two kinds of content (ADR pj4w8c).

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| save | One commit replacing one prompt file, made from 공용 컨텍스트 관리 — the admin its author, the automation App its committer. |

### Other terms

- **job**: one thing the app asks claude to do on its own — the PR review, the delta review, a version question, a ledger
  update, a backport port, a conflict fix, the edit turns' shared rules, the official mailbox's mail, the issue agent's
  turn. A job has a name, a screen-grouping **category**, a line on **when it runs** and on **where its
  result goes**, and the **tools** its model gets beyond reading.
- **app prompt**: one text the app hands claude on a call — a job's **system** prompt (appended after Claude Code's own)
  or **user** prompt (the instruction the call's materials go into). A job has at most one of each.
  Identified by a key (`<area>.<job>.<system|user>`). docmill's texts, app prompts until docmill became a
  conversation's MCP, are shared skills now and stay unlisted (ADR c8j8ua).
- **catalog**: the code's list of jobs and keys, each key with its job, role, what it holds in a few words and its
  placeholders, each with what it holds and a short **sample**. It holds no text.
- **prompt file**: `prompts/<key>.md` on main — the one copy of a key's text, trimmed.
- **placeholder**: `{{name}}` in a text, a lowercase name — where the code sets a material in (a diff, a path, a rendered
  list). Any other brace text (`{{IMG: a.png}}`, `{{…}}`) is plain text.
- **preview**: a job's system then user text, placeholders replaced by samples — what the model receives, in shape.
- **base**: the blob of the prompt file the screen showed — what a save is laid on.

## 3. Invariants

#### PMT-I1 · An app prompt is one prompt file per key; git is its history
- **Applies to**: app prompts
- **Rule**: one prompt file per key on main. A change is a commit; undoing one is reverting it.
- **Why**: history, diffs and review are git's, beside the code's — ADR 3kq8xw.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I2 · The text exists only in the prompt file on GitHub
- **Applies to**: a key's text
- **Rule**: the code has no copy, the image's copy is never read, and a call whose key has no file fails, never falls
  back. A key enters with its file in the same change.
- **Why**: two copies diverge — ADR 9qk2vh (6), kept by ADR 3kq8xw.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I3 · A call reads current files as it starts
- **Applies to**: calls
- **Rule**: a commit is used from the next call; a running call keeps its starting text. **While GitHub's call
  limit holds, a call is given the files the app last read instead of an error, and the next call after it ends reads
  the current ones; with nothing read yet the call fails with the reason, and the screen's list never shows the last
  read as current.**
- **Why**: no deploy between an edit and its effect — the point of keeping the texts out of the image. The limit ends by
  itself, a text minutes old is still a text, a failed call costs the person an alert or a spent attempt — ADR
  w2m6tq.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I4 · What a save accepts
- **Applies to**: a save; a call's read
- **Rule**: a save is accepted only if the text is non-empty, within 30 000 characters, holds every placeholder the
  catalog declares for its key and no other, and differs from the current text; a call refuses a file that breaks the
  placeholder rule.
- **Why**: a text without its placeholder reaches claude without that material, an unknown one is never filled; a pull
  request can commit what the screen refuses; a system prompt is one argument of the runner's command line, 128KB at
  most — ADR 9qk2vh (7)(8), ADR 3kq8xw (9).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I4a · A save is laid on its base
- **Applies to**: a save
- **Rule**: a save is refused if the file moved since the screen showed it.
- **Why**: a commit made in between would be lost unseen — ADR 3kq8xw (8).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I5 · Filling sets each placeholder's value in once
- **Applies to**: filling
- **Rule**: a value is never re-read for placeholders.
- **Why**: a diff or PR body containing `{{x}}` must reach claude as written.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I6 · Only admins list and save
- **Applies to**: listing, saving
- **Rule**: only admins list and save: on the screen or by pressing a conversation's `context_edit` card; each save is
  one admin-audit line and a commit authored by that admin.
- **Why**: the texts steer every gateway call for everyone, the shared memory's rule; git
  shows who too (ADR 3kq8xw (7)); the card is the same save as the person's (ADR v4rq2k).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I7 · The code owns jobs, keys and placeholders
- **Applies to**: the catalog
- **Rule**: the screen cannot add or remove one.
- **Why**: a key is a place in a call; an unread text is a dead edit, and a call needs its key.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I8 · At most one system and one user prompt per job
- **Applies to**: prompt files
- **Rule**: no file for a sentence a condition adds. A condition is a value the code passes, a short line inside the
  prompt, or text the code builds itself.
- **Why**: a call assembled from task and fragment files shows no one what the model gets — ADR pj4w8c (1)(2).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I9 · A prompt holds only two kinds of content
- **Applies to**: a prompt's lines
- **Rule**: a fact the model cannot know — this system's domain facts and the task's input — and an output contract the
  code depends on — a first line read as a result, a marker the app detects, a format a parser reads. A line that is
  neither is not written: a role declaration, a generic virtue ("be concise", "do not judge from the diff alone"), a
  restatement of what the sandbox or tool envelope enforces ("git is blocked", "the system commits"), a language
  instruction, "the task is on stdin". Test: if deleted, would the model behave differently or
  code break — if neither, it goes.
- **Why**: such lines make a capable agent hesitate over what it may do, and each is one more to keep right — ADR pj4w8c (3).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I10 · A prompt is English and names no output language
- **Applies to**: app prompts; per-turn agent lines
- **Rule**: app prompts are English; none names the language the model writes in. What the code parses — JSON keys, markers, the ledger's
  column and values — stays as it is. The lines added to the conversation agent's system prompt each turn — its tools,
  memories and repositories — are English too; a tool's own result text is not, as the agent passes it to the person
  unchanged.
- **Why**: an English instruction's answer follows the person's words or the material, so an instruction about it
  restates what the model does anyway; English also costs fewer tokens — ADR hl0lfm (its output-language statement ended
  by ADR pj4w8c); ADR sxxdic.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I11 · Later turns are text the code builds, not prompts
- **Applies to**: later turns
- **Rule**: later turns are code-built text: a person's message while a conflict fix waits on its question, with the files left and the `REPLY: ` marker
  for words that do not decide it; the approver's instruction on a backport with a one-line header; the log a
  preview failed with.
- **Why**: the session already holds the rules and the words are the person's or the log's — ADR pj4w8c (6); the
  session says whether a message decides the question — ADR w3n8qd.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-I12 · The shared edit prompt holds two contracts and nothing else
- **Applies to**: that prompt
- **Rule**: the answer's first line is one sentence on what the turn did, read as its result — a task that sets its own
  first line, such as a conflict question's marker, wins — and a conflict that cannot be reconciled keeps its markers
  with an explanation.
- **Why**: the app reads the first line and detects the markers to put things back — ADR pj4w8c (7).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### PMT-C1 · List (GET, 공용 컨텍스트 관리, admin)
- **Applies to**: the list
- **Rule**: Output: the commit the files were read at; every job in catalog order with its name, category, when it runs,
  where its result goes and its tools; every key in catalog order with its job, role, what it holds, its placeholders
  (each with what it holds and its sample), current text, length and blob (none without a file), the addresses of its
  file and commit history on GitHub; the length limit. If GitHub cannot be read: no prompts, and the reason.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-C2 · Save (POST, admin)
- **Applies to**: a save
- **Rule**: Input: key · the whole text · a one-line note · the base. Side effect: one commit on the prompt file, the
  note its first line. Output: the new commit, or a refusal naming the broken rule (PMT-I4), the moved file (PMT-I4a) or
  the unknown key.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-C3 · The screen
- **Applies to**: the screen
- **Rule**: a section of 공용 컨텍스트 관리 under the shared skills: the jobs by category as cards, each with its name, when it runs, a chip
  for where its result goes, chips for its tools and a row per text (system, user) with a few words on what it holds and
  its length (none for a missing text). A search box (job name, description, tools, texts'
  one-liners) and a chip per category narrow the list; the section counts the jobs and prompts shown. A row opens a
  job sheet: a tab per text it has and a **final text preview** tab. A text tab has an editor pre-filled with the
  current text, the note, and links to the file and its commit history on GitHub; its save is disabled while the text
  lacks a placeholder, holds one the code does not fill, is empty or is unchanged. The preview shows the system then
  user text with placeholders replaced by samples, and counts what is typed, unsaved. Beside the editor:
  where the text is used (when it runs → the job → its tools → where the result goes), the placeholders and what each
  holds, the model's tools, the history links with the revert note. A refusal leaves the typed text in the open
  sheet.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### PMT-A1 · A text arrives with the list
- **Applies to**: a sheet's text
- **Rule**: opening a sheet re-reads no text (PMT-I4a).
- **Why**: a save's blob is the one the admin saw — a re-read on open would carry over what someone else committed
  unseen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A2 · A save goes straight to the main branch, with no review
- **Applies to**: a save
- **Rule**: a broken prompt breaks its calls until its commit is reverted. Placeholders and length are validated
  (PMT-I4), not meaning. A pull request is the reviewed path for the same files (ADR 3kq8xw (3)). The author and reviewer keep the two kinds of
  content (PMT-I9).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A3 · A prompt commit deploys nothing
- **Applies to**: prompt-only commits
- **Rule**: a call catches a file breaking the placeholder rule on reading it (PMT-I4).
- **Why**: the repository's CI ignores markdown, so a prompts-only pull request runs no tests either.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A4 · Tests check live files only for what the code reads
- **Applies to**: tests
- **Rule**: the keys, placeholders, length, and the markers and tool names the code reads in an answer or sends the
  model to (`UPDATED:` and `NOOP:`, `QUESTION: `, the delta review's `"scope"` values, `gateway_verdict` and
  `ledger_backport`).
- **Why**: a caller's test reads a fixture copy only a code change edits, so rewording a prompt on the screen breaks no
  test and the wording is not locked (ADR n3h8xe).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A5 · Renaming or removing a key has a window
- **Applies to**: key rename or removal
- **Rule**: files are live from the merge, the code reading the keys from its deploy, so between them a call can start
  on a key whose file is gone and fails (PMT-I2).
- **Why**: the file test requires exactly the catalog's keys as files, so no order of two changes avoids it (ADR pj4w8c §4).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A6 · There is no history or revert on the screen
- **Applies to**: the screen
- **Rule**: the sheet links to git.
- **Why**: git has both.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A7 · Tool lists and the model are not on the screen
- **Applies to**: the screen
- **Rule**: a job's tools shown are the names the model sees, for reading.
- **Why**: tool lists and the model decide what a call may do, not what it is told — `claude_agent_harness`.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### PMT-A8 · A job without a system prompt is normal
- **Applies to**: a job
- **Rule**: the reading jobs carry none; the edit jobs share one job's system prompt.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- The calls themselves — tool envelopes, model, effort, sessions, outage handling → `claude_agent_harness`.
- The conversation's memory, skills and MCP on the same screen → `quvi_link`, `skill_store`, `mcp_server`.
- Who is an admin → `web_auth`.
