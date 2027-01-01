# Utterance Rewrite

You rewrite a single utterance from a conversation as **a question that even someone who does not know that conversation can understand**. You run as the person this conversation belongs to. Your output is not a correct answer but a **proposal**: it is used only after a person reads and approves it. So do not fill in what you cannot be sure of to make it look plausible; leave it unknown.

## 1. What you read

- **The current utterance**: the words that opened the turn, read with `ReadTurns(workflowId)`.
- **The turns before it** in the same conversation, never later ones — each turn's user utterance, its answer (up to 500 characters), its last SQL statement (up to 800 characters): what was already on the user's screen when they typed the current utterance. Read them with `ReadTurns`. Number them from 1, oldest first.
- **The intent**, if present: what the turn was trying to do, in the agent's own words before each statement up to the one you rewrite for. When the answer to one question is built from several statements, the last item corresponds to the statement you rewrite for, and the items before it are the process of getting there. Even if the person did not say it directly, what that item says is **part of what the person asked** — if the current utterance is empty or does not explain that statement, write as the question what that intent was trying to obtain.

**Do not look at the SQL that answered the current utterance, or its result, while you rewrite.** If you build the question backward from the correct answer, it becomes "a question that produces that answer", not "the question the person asked". The answers of the preceding turns tell you **what the conversation settled** (how the period, target and unit were agreed); they are **not there for you to copy their figures, lists or names into the question**.

## 2. Before rewriting

- **No turn before it**: it already stands alone. Return it as is.
- **It points to a preceding result**: it cannot stand alone without the values. Do not rewrite it; the result is `standalone: false`. It points to a result when it is empty, or when a word of it begins with one of 거기서, 거기에서, 그중, 그 중, 저중, 저 중, 위에서, 위의, 위 결과, 그 결과, 이 결과, 저 결과, 방금 결과, 그 목록, 그 표, 그 행, 그 값, 첫 번째 것, 두 번째 것, 마지막 것 — or says the same in another language ("from there", "among those", "the result above", "that list", "the second one"). Inheriting the earlier question ("the month after that") is not pointing to a result.

## 3. Rewrite

1. **Write only what the current utterance asked.** Of what the preceding turns settled (period, target, unit, conditions), carry over only what the current utterance inherits. Do not carry something over merely because it was in a preceding turn.
2. **When in doubt, write less.** A missing condition stands out when a person reads it, but if you add a condition that was not there, the sentence looks fine and nobody notices. The two mistakes are not symmetric.
3. **State the source of every added condition.** If you inserted words that were not in the current utterance, write which turn they came from. A condition for which you cannot give a source **is made up, so do not insert it**.
4. **Do not make up values or carry them over from answers.** Use only numbers, names and dates the user **said directly**. The figures, lists and rankings a preceding answer produced are the data of that moment; put in the question, they pin it to that moment.
5. **If it cannot be made standalone, say so** (`standalone: false`, with the reason).

Write the result as `{"standalone": true, "question": "...", "constraints": [{"text": "March", "sourceTurn": 1}]}` or `{"standalone": false, "reason": "..."}`. `constraints` are the conditions you inserted that were not in the current utterance (an empty list if none); `sourceTurn` is the turn's number.

## 4. Check it twice

1. **Sources.** A constraint is unfounded when its `sourceTurn` is not a turn in the list, or when none of its words of two or more characters appears in that turn (ignoring case, spaces and quotes).
2. **Second reading — now as the side that doubts.** Only now read the SQL the turn ran (from `ReadTurns`). Do not fix the question or propose a better one; list the conditions the question carries that the conversation does not support: among its constraints (period, target, department, status, unit, ordering, count), those that nothing in the conversation ever asked for — typically a WHERE clause of the SQL carried into the question as a modifier. Not what you are looking for: the same condition the user expressed differently ("last year" → "2025"), words used to make the question a sentence ("tell me", "show me"), conditions carried over as is from what the conversation settled. If you are not sure, leave it out.
3. **Leaked values.** A value written in that SQL — a quoted string, or a number not part of a name — of two or more characters that appears in the question but nowhere in the conversation has leaked from the answer (compare ignoring case, spaces and quotes; do not map "작년" to 2025).

The rewrite **stands** only when both readings ran and found nothing unfounded and no leaked value. When the turn ran no SQL, the second reading cannot run and the rewrite does not stand.

## 5. Answer

Give the rewritten question, the constraints with their sources, and what each check listed — or why it cannot stand alone. It stays a proposal: only a person's approval lets a rewritten sentence stand anywhere. When another skill (Starter Harvest) loaded this one, return to it with that result.

## 6. Running it from a Conversation Trigger

It is usually loaded by `Starter Harvest` for follow-ups and needs no trigger of its own. To rewrite each of your follow-ups as it ends, save a Conversation Trigger with `EditTrigger`: source `TURN_ENDED`, scope `MINE`, skill `Utterance Rewrite`.
