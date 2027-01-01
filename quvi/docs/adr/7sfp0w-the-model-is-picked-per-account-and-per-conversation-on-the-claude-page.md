# 7sfp0w. The model is picked per account and per conversation on the Claude page — Decision Record

> Date: 2026-10-04
> Affects: `../spec/claude_agent_harness.md` I17 · `../spec/fleet_watch.md` C4 · `../spec/conversation_model.md` I17b · `../cp_share/deployment.md` · `server/src/modules/claude/` · `server/src/bin/claude-p.ts` · `web/src/islands/claude-auth.tsx`

## 0. Summary / TL;DR

The model every Claude call runs with is no longer one box variable (`QPLAY_CLAUDE_MODEL`). An admin picks it on the
Claude 사용량 page: per account, from the list that account itself gives, and per conversation session, one or many
ticked at once, as sessions are moved between accounts. The account's model travels with the slot to every call; a
conversation's own pick wins over it.

## 1. Context

I17 fixed the model in q-play rather than in an account's `settings.json`, and the one place it was fixed was the box
variable `QPLAY_CLAUDE_MODEL` (default `default`, the plan's own). Changing it meant changing the box's environment
and restarting the app, it was one value for every account and every conversation, and nothing showed what it was. It was asked that
the model be picked where the accounts and the sessions already are managed — the Claude 사용량 page, which moves
sessions between accounts one or many at once (2026-10-04, in conversation: "환경변수로 통일하는 거 … 'claude 사용량'
화면에서 … model도 골랐으면 해", then "세션골라서 한번에 옮기는 것도").

The shape chosen (2026-10-04): an account default plus a per-session pick, and the box variable removed, with
the thread title and the PR-of-the-month judgement following the account's model too.

## 2. Decision

1. `claude_account.model` (default `default`) is the account's model. The slot carries it, and the slot's env hands it
   to every child as `AMAAQ_CLAUDE_MODEL` beside `CLAUDE_CONFIG_DIR` — so every path that takes a slot (I18) runs with
   the slot's model without choosing one: the entry scripts, the edit sandbox's `pr.sh`, the one-shot calls.
2. `chat_session.claude_model` (null = the account's) is a conversation's own pick. The turn env states
   `session pick ?? slot model ?? default`; the agent session reopens between turns when it changed (its restart key
   already holds the model), so a change reaches a running session at its next turn and nothing is replaced.
3. The list to pick from is asked of the account: the headless runner's list mode (`claude-p --supported-models`) opens
   a session that is sent no message and returns `supportedModels()`. It is asked per slot when the management opens
   and kept nowhere. A pick the account's list does not name is refused — for an account, and per session (that session
   is skipped and named, as a refused move is). `default` needs no list.
4. `QPLAY_CLAUDE_MODEL` is removed; nothing on a box chooses the model. Docmill keeps its own value
   (`DocmillProperties.model`), which was never the box variable.

## 3. Alternatives

- **Keep the box variable as a fallback under the page's values.** Offered; removing it was chosen — two sources
  of one value is what I17 set out to avoid.
- **Per account only, or per session only.** Offered; per account alone cannot make one costly conversation cheaper,
  per session alone leaves every other call (gateway, titles) on the plan's default.
- **Keep the list in the app (a fixed list, or one cached with a lifetime).** A fixed list drifts from what each plan
  allows; a cache needs a lifetime nobody decided. Asking costs one short process per account and no tokens — measured
  2026-10-04 in a sandbox: the list mode answered with an empty, logged-out configuration directory.
- **Pass the model to the scripts as an argument instead of `AMAAQ_CLAUDE_MODEL`.** The scripts already take their
  policy as env (`QPLAY_EFFORT`, `QPLAY_WEB_ENABLED`); the variable is the server's channel to its children, not a
  setting, and no box sets it.

## 4. Consequences

- The incident lever "set `QPLAY_CLAUDE_MODEL` on the box" is gone; the same is done on the page, without a deploy.
- A session's pick stays when I17 moves it to another account; if that account's plan does not offer the model, its
  turns fail until an admin changes the pick. Not handled here.
- A gateway workspace has no pick of its own — it is not on the page; its edit turns run with its slot's model.
- The list mode's timeout (60 s) is arbitrary.
