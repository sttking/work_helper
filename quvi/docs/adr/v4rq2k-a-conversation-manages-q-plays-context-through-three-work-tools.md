# v4rq2k. A conversation manages q-play's context through three work tools — Decision Record

> Date: 2026-12-11
> Affects: `../spec/work_tools.md` (I3, §4) · `../spec/quvi_link.md` (I12) · `../spec/app_prompt.md` (I6) · `../spec/pr_gateway.md` (I32) · `server/src/modules/work-tools/{ContextTools,WorkToolRegistry,work-tools.module}.ts`

## 0. Summary / TL;DR

q-play keeps context that its agents read: the shared memories and the person's own, the shared skills and the person's
own, quvi's review rubric and the app prompts. Until now only the screens could change any of it. Three work tools now
cover every kind:

- `context_list` lists the kinds and items this person may touch.
- `context_read` gives an item's text and its base.
- `context_edit` replaces one exact passage or the whole text. It runs only from its pressed card, through that kind's own
  save, as the person who pressed.

Who may touch a kind is its screen's rule. The edit is refused when the item has moved past the base it was read at.

## 1. Context

On 2026-12-10, conversations found gaps in the context twice: the review rubric lacked the line that follows `main`, and it
lacked DL-I20's placement of persisted values. Both times the conversation could only hand the CTO text to paste on a
screen. The CTO's ask: q-play's context should be manageable from the conversation, not through a tool made for one
kind. The first answer, a rubric-only pair of tools, was turned down for that reason.

## 2. Decision

| Decision | Value | Basis |
|---|---|---|
| (1) One tool set over every kind | `kind` names one of `shared_memory`, `my_memory`, `shared_skill`, `my_skill`, `rubric` or `app_prompt`. Each kind is an adapter over its own service, so a new kind adds an entry, not a tool | The CTO, 2026-12-11 |
| (2) Who | Per kind, as its screen: the shared kinds, the rubric and the app prompts are an admin's; one's own memory and skills are the person's | No new permission. The screens' rules hold |
| (3) The write | A card. Its press calls the kind's own save, the screen's path, as the presser. The model's call writes nothing | The work tools' rule (`work_tools.md` I4). A person's press stays the write that quvi_link I12, app_prompt I6 and pr_gateway I32 require |
| (4) The edit's shape | `old` must occur exactly once and is replaced by `new`. Without `old`, `new` is the whole text, which also creates a new item. A skill is edited one file at a time (`path`, default `SKILL.md`). `base` is what `context_read` gave: a revision number, or a blob for an app prompt, or empty for a new item | The card shows the change itself. A passage that is missing or not unique is refused rather than guessed |
| (5) The base | Checked at the call and again at the press for every kind. The rubric and the app prompts also pass it to their own save, which checks it once more | The memory and skill saves take no base. The tool supplies the check |
| (6) Not here | Files in a repository (zones, per-repository rubrics, issue contexts) and the line-divergence ledger. Removing a skill or memory, and reverting | Files change by pull request, and the ledger by its own update. Removal and revert stay on the screens until asked for |

## 3. Alternatives

- **A tool per kind (`gateway_rubric`, …).** The first proposal, turned down: every new kind would need a new tool.
- **A whole new body as the only argument.** The card would show the entire text, and nobody reviews that.
