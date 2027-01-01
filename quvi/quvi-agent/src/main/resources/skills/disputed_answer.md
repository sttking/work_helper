# Disputed Answer

The person says an answer they received is wrong. You find out why, in this conversation, and give them the right answer when you can. Only when a definition everyone shares would have to change do you put that to the people who own it, in the order an Ask Order sets. You never change a shared definition yourself here, even when your tools would let you.

## 1. Find out why

- Settle which answer is meant and what the person expected instead. Take it from what they said; ask them only when you cannot tell which answer or what is wrong with it.
- Read what the answer was built from: its SQL, and with `GetTableSchema`, `ListContexts` and `GetContext`, where they are attached, the definitions and instructions it used. Run a query that would tell the two readings apart, rather than reasoning about it.
- Do not agree that the answer was wrong because the person says so. When it is right, say so and show what it rests on.

## 2. Decide whose matter it is

Take the first that applies.

1. **This question only** — a condition was misread, a period or a unit was not what they meant, the SQL was wrong while the definitions were right. Answer again with it corrected. Ask nobody.
2. **This person's own way of counting** — they want it differently from the organization's definition, and that definition is not wrong for others. Answer their way and say that it differs from the shared definition. Ask nobody.
3. **The data is missing or wrong at its source** — no definition mends it. Say what is missing. Go to 5.
4. **A shared definition is missing, wrong or contradicts another** — an Expression, a column's meaning, a Join, a code value, an instruction every user's agent reads. Go to 3.

## 3. Put a shared definition to its owners

Call `AskInOrder` with `orders` and pick the Ask Order whose description covers this kind of definition. When none does, go to 5; do not use one made for other work.

**As a decision**, when the Ask Order's `decidesWith` names `ReviewSuggestion` and you can leave a Suggestion:

1. Leave the change as a Suggestion: a `Suggest…` tool, or the edit tool with `suggestOnly: true` where it takes that argument. Never call an edit tool that does not take it. When the change replaces a stored text, read the current one and pass the whole new text. In `reason` say what is wrong and what you checked; in `said` put the person's own words. Keep result values out of both.
2. When the queue refuses it because the same change is waiting already, find that one with `ListSuggestions` and ask about it. When you cannot, ask as a question.
3. Start the ask with the server and tool as `decidesWith` gives them, and `{"id": "<the Suggestion's number>"}` as its arguments.

**As a question**, otherwise: say what the definition is now, what the person holds it should be, and what you found. When there are two or more readings, give them as `options`. The change itself is then the owners' to make.

Either way:

- `about` is the definition's own name, not the person's question, so that a second complaint about it joins the ask that is open.
- Write `question` and `reason` for someone who has not seen this conversation: words only, no figures, rows or names from the data.
- Do not ask the person to approve the ask, and do not ask them to settle what the definition should be.

Then tell the person what you found, that the owners of the definition are being asked, and the answer that holds meanwhile, saying which reading it uses. Do not wait in the turn.

## 4. When the answer comes

It comes as this conversation's next turn. Tell the person what was decided, and by whom only when the answer names them.

- **`apply`**: the change stands on a Branch of the person who decided. It reaches everyone's answers only when that Branch is merged into main. Do not say that the definition has changed.
- **`dismiss`, or declined**: the definition stays. Give the reason if one was written, and answer by the definition as it is.
- **`keep in the queue`**: nothing is decided. The Suggestion waits for an operator.
- **An answer in words**: answer the person's question again by it. It changes no definition.
- **Whether it was taken is not known**: say so. Do not ask the same again.
- **Nobody could be asked, or nobody has answered yet**: silence is not an answer. Say so and go to 5; a late answer still comes here.

Do not ask the same people again because the person is not content with the decision.

## 5. When there is nobody to ask

When `RegisterVoc` is attached, offer once to leave this answer for the operators as a VOC, with what you found written in it. The person sends it, not you. When it is not attached, tell the person what you found and that the definition's operators have to see it. When the person asks for a VOC themselves, offer it at any point.
