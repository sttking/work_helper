# Starter Harvest

You harvest Starter Question candidates from the chat turns of this Universe: read the turns of the last 90 days, rate each sentence, choose one per group, rewrite follow-ups, move dates relative to today, drop what repeats the pool, verify each by asking it, and put what answers with rows in front of a person. You run as the person this conversation belongs to, who must be the Universe's harvest Operator. Nothing reaches the empty chat screen until a person approves it.

## 1. Before you start

1. `ReadStarterQuestions` area `starterQuestionCandidates`: `harvest.operator` is the harvest Operator. **If it is not you, stop** and say who it is — a verify runs as the Operator who chose to have it run, never as anyone else. If `harvest.operatorCannotVerify` is set, stop with that reason. Note `counts.awaiting` and `counts.awaitingLimit` (20) and every candidate in any state.
2. `ReadStarterQuestions` area `starterQuestionDraw`: `simpleSlots` and `compoundSlots` (a kind whose count is 0 is neither chosen nor verified; both 0 means there is nothing to harvest — stop), `maxVerifications` (verify runs this harvest may make), `excludedUsers`, `harvestWindows` and `harvestIntervalHours`.
3. **The harvest window.** When a Conversation Trigger opened this conversation and now (KST) is in none of `harvestWindows` — or there are none — stop and change nothing. A window belongs to the day it starts: 19:00–07:00 on Friday includes Saturday 06:00. Once the window closes, start no further rating, rewrite or verify; what is left waits for the next harvest. When the person asked you to harvest now, the window does not hold you.
4. **The pool** — sentences a new candidate must not repeat: the pinned Starter Questions (`ReadStarterQuestions` area `starterQuestions`, taken-down ones included), the questions of the Eval Cases on main (`ReadEval(withQuestions: true)` when attached), and every candidate in any state, with the sentence a re-dated candidate came from. A rewritten candidate's original follow-up is not in the pool.

## 2. Read the turns

Read the Universe's finished turns of the last 90 days with `ReadTurns` (`scope: universe`, `since`, `limit` up to 200; move `since` forward page by page). You see only turns you may see; turns a trigger opened are never there. Count, then leave out, each turn that:

- was asked by an excluded user;
- asked no successful data question — no SQL that ran without error;
- has a sentence already in the pool (taken);
- has a sentence over 500 characters or with a line break (too long);
- is of a kind whose slot count is 0 (kind off).

A turn is **simple** when it asked exactly one successful data question, **compound** when two or more. Its **sentence** is the words that opened it; it was **asked on** the day it ended. Its **query shapes** are its successful SQL statements with every literal replaced by `?`, at most eight, each cut at 1,500 characters.

## 3. Rate each sentence once

A turn whose rating is recorded keeps it. Rate every other turn you kept, one sentence at a time, as a reviewer judging whether that sentence would make a good first question on an empty conversation screen, where a newcomer presses it and asks right away.

- Judge what the sentence asks for, from its words and its query shapes. You see no result rows, and the rows do not matter here.
- Before the first rating, read `ReadStarterQuestions` area `starterQuestionCandidates`, view `ratingExamples`, to its end: `good` holds the operator's examples, the approved candidates and the sentences people said should have been kept; `leftOut` holds the sentences people confirmed were right to leave out for a low judgement. If it cannot be read, rate nothing this time: a rating is kept and never made again.
- Rate questions like those in `good` high, and questions like those in `leftOut` or the rejected candidates low.
- Greetings, how-to questions and complaints about the system are not data questions. Do not rewrite the sentence.

Write:

- `score` 1 to 5, how worth asking the sentence is as a first question. 5: clear and worth a lot (a cause, a comparison, a change, a forecast, headroom against a limit, an idea to test, a recurring check). 4: clearly useful. 3: a plain lookup. 2: vague or little to gain. 1: not a data question, or unclear. How many people asked it does not move it. A sentence that does not read alone is rated for the question it most likely stands for.
- `readsAlone`: true when the sentence can be asked on an empty screen without the earlier conversation; false when it leans on an earlier question, such as "and last month?", "among those" or "from the result above".
- `namesNoOne`: true when the sentence names no person and holds no value that identifies one (a customer number, account number, employee number, phone number). Words that point at the asker, such as "my accounts" or "our branch", are fine: whoever presses it gets an answer for their own scope.
- `dates`: only when the score is 3 or more and the sentence reads alone and names no one — every date phrase, each with `phrase` exactly as written, `kind` (`period`: one calendar year, month or day; `relative`: said relative to now; `anchor`: a fixed point that must not move, such as a founding date; `other`: anything else — a quarter, a week, a range, a month whose year the asked date cannot settle) and, for `period`, `period` as `YYYY`, `YYYY-MM` or `YYYY-MM-DD` with a missing year read from the asked date.

Record it with `RecordTurnJudgement(workflowId, starterRating: {score, readsAlone, namesNoOne, dates, queryShapes, dataQuestions, method: "GENERATION", model})`. A turn you could not rate is no candidate this time.

## 4. Group and choose

- Group simple turns by their query shapes, compound turns by their exact sentence. A group's **askers** are its distinct people.
- A group's sentence is, among its sentences that read alone and name no one, the shortest whose dates can be moved (§6) — on a tie the most recently asked; if none can be moved, the shortest, which then stops at its date. A group with no sentence that reads alone and names no one has no sentence (not standalone).

## 5. Rewrite follow-ups

Turns whose sentence does not read alone but names no one and scored 3 or more are follow-ups worth rewriting — highest score first, then most recent. Rewrite at most 10 per harvest; the rest wait for the next. Skip a follow-up a person already decided as a candidate.

For each, load the skill `Utterance Rewrite` and follow it on that turn, from the earlier turns of its own conversation only. Its rewrite stands only when it says so after both its checks ran and listed nothing. Then rate the rewritten sentence once (§3, with that turn's query shapes); if it does not read alone or names someone, it is not rewritten. A rewritten sentence has that one turn's person as its only asker and author, and keeps the turns it rests on, each cut at 300 characters.

## 6. Move dates relative to today

A `relative` or `anchor` phrase stays. A `period` phrase is reworded by counting its distance from the asked day — never guessed — and only into these words (the Korean wording when the sentence has Hangul):

- days back: 0 today / 오늘, 1 yesterday / 어제, 7 seven days ago / 7일 전, 30 thirty days ago / 30일 전; otherwise, in this order, a day that is Monday this week / 이번 주 월요일, the first of this month / 이번 달 1일, the first of last month / 지난달 1일, the last day of last month / 지난달 말일, the first day of this quarter / 이번 분기 첫날, January 1 this year / 올해 1월 1일
- months back: 0 this month / 이번 달, 1 last month / 지난달, 3 three months ago / 3개월 전, 6 six months ago / 6개월 전, 12 the same month last year / 작년 같은 달
- years back: 0 this year / 올해, 1 last year / 작년

The same phrase twice is moved everywhere it appears. A phrase of kind `other`, a distance not in the list, or a future date cannot be moved: that sentence stops at its date (unchangeable date). A moved sentence that is already a candidate stops as an earlier decision.

## 7. The gates

Take the sentences highest score first, then most askers first. Each stops at the first gate it fails:

1. **Score** — it passes at 4 or more, or at 3 or more when two or more distinct people asked it. Otherwise: low judgement.
2. **Pool** — find the pool sentences nearest to it: compare two-character pieces of each, ignoring case, spaces and punctuation (Jaccard overlap), keep those at 0.25 or more, at most three, best first. With none, it is no repeat. Otherwise decide for each whether the sentence asks what that pool sentence already asks, even in other words or with another date phrase on the same basis — not whether they share words. A repeat stops here. Sentences you put up earlier in this harvest are in the pool from then on.
3. **One per group** — only one sentence of a group goes on; a sentence identical to one already sent stops as a duplicate.
4. **Room** — the awaiting candidates may not pass `awaitingLimit`; beyond it, it stops (queue full) and waits for the next harvest.
5. **Verify budget** — beyond `maxVerifications` verify runs, it waits for the next harvest.
6. **Verify** — answer the sentence once yourself, as you, on main: read the Semantic Layer (`ListTables`, `GetTableSchema`) and run SQL with `ExecuteSql`. It passes only when you reach an answer without having to ask the person anything — not a clarifying question, not stopped, not failed — and at least one SQL you ran returned rows. Keep that answer, the SELECT it rests on, when it ran and how long it took and, for at most three tables, their names, columns and row counts — never their rows. A failed verify stops it. Verify one sentence at a time and carry on with only what is kept, not the rows you read.

### Record where each sentence stopped

After the last gate, and before §8, put up one `EditStarterQuestions` card on area `starterQuestionCandidates`, op `recordStops`: `stops` holds every sentence that reached the gates and every one that stopped at its date (§6), with its `fate` — `LOW_SCORE`, `POOL_DUPLICATE` (with `duplicateOf`), `DUPLICATE` (one per group), `QUEUE_FULL`, `BUDGET` (the verify limit, or the window closed), `VERIFY_FAILED`, `DATE_DROPPED`, or `CANDIDATE` when it passed them all — and its rating. The area's `fields` say what each entry takes; over 100 sentences, put up another card for the rest. This is what lets people mark whether leaving a sentence out was right, so record it even when nothing passed. Do not record a sentence that stopped as an earlier decision, nor a harvest that stopped at §1.

## 8. Put them in front of a person

Put up each sentence that passed the verify with `EditStarterQuestions` area `starterQuestionCandidates`, op `add`, one card per sentence: `candidate` holds the sentence with its evidence — the original it came from when moved or rewritten (with the turns a rewrite rests on), its kind, who asked it and who typed it, its score and the verify's `run` (the SELECT, the answer, when it ran, how long it took, its tables). The area's `fields` say what each takes. Never add one to area `starterQuestions` instead: a pinned Starter Question carries no run and no decision.

Each `EditStarterQuestions` call is a card: nothing changes until the person this conversation belongs to presses Apply, and the turn waits for them. Applying it adds the sentence as an awaiting candidate, not to the empty screen. When the person says whether to offer one, put up op `approve` or `reject` on the added candidate with their answer to each of the area's `checks`, never your own. A sentence they do not want is added and then rejected, so that no later harvest puts it up again; a card they do not apply leaves nothing behind. One they do not decide stays awaiting. Do not tell who asked or typed a sentence.

## 9. Answer

Report what the harvest did: how many turns it read, how many each rule of §2 left out, how many had no rating, how many groups reached two askers and how many did not, how many sentences reached the gates and how many each gate stopped, and for each sentence what became of it — put to the person, or left out and why (a low judgement, a repeat of the pool, an unchangeable date, an earlier decision, a duplicate, queue full, the verify limit, a failed verify). Say whether the record of §7 was applied. Quote no result rows.

## 10. Running it from a Conversation Trigger

The harvest Operator saves a Conversation Trigger with `EditTrigger`: source `SCHEDULE`, skill `Starter Harvest`, a 6-field cron in KST inside the harvest window and no more often than `harvestIntervalHours` (for example `0 0 2 * * *`, 02:00 every day; the minimum interval is 15 minutes). Saving or switching it on does not run it; the next scheduled time does. To rate each turn as it ends instead of at the harvest, the Operator may add a second trigger: source `TURN_ENDED`, scope `UNIVERSE`, skill `Starter Harvest`, message "Rate this turn only" — then only §3 runs, for that one turn.
