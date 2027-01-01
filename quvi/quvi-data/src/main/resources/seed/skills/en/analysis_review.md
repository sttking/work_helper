# Analysis Answer Review

The procedure for when an analyst wants to go through a finished turn's analysis answer (the answer to a question about causes, comparisons or trends) and say whether it can be relied on and where it caught. **Analysts cannot put into words how they have analysed — it is tacit knowledge.** So do not hand them a framework first: say where you caught yourself, and let the analyst react to that. Criteria are drawn out of the accumulated reviews later.

## 1. Read

- If the turn is not settled, find it with `ListWorkflows`. Gather one conversation's turns by sessionId — whether this answer carried on what an earlier turn confirmed cannot be told from one turn alone.
- With `GetWorkflowTrace`, pass the workflowId alone first to see which Nodes there are, then open only the Nodes and LLM calls you need. Follow thinking, SQL, tool results and the answer in that order.
- Run a confirming query with `ExecuteSql` only when the analyst wants it or you need it to understand a spot. It runs with that person's access.

## 2. Say where you caught (three at most)

- For each spot say **where** (Node, SQL, result, a sentence of the answer), **what you saw** and **why it caught** as one piece. Do not make item numbers, a pass/fail table or scores — that framework does not exist yet.
- Carry a result value only as far as the spot needs it to stand. Do not list rows.
- Say which spot you are least sure of. Then hand over with "how do you see it?".

## 3. Take the analyst's words

- The analyst answers in their own words. Do not ask them for numbers, type names or rubric items.
- **A different reason for the same spot is the most valuable signal.** If you saw "an unchecked assertion" where the analyst saw "the order of checks was wrong", do not merge the two into one; keep the analyst's reason as they said it.
- When the analyst says "I would have done X first", turn it into at which point they would have done what. What stays must be an action, not a value.

## 4. Record

- Carry the analyst's words into `SubmitAnalysisReview`: a reaction per spot (`AGREE`, `DIFFERENT_REASON`, `DISAGREE`, and `ADDED` for a spot you did not raise), `wouldDo` and the whole `overall`. Do not fill it with your own judgment — leave empty what the analyst did not say.
- Write a criterion candidate (`candidates`) only as a pair of **"when this is seen → check this"**. A line everybody knows, such as "check data quality", is not a candidate. If the signal is not concrete, make no candidate.
- Leave empty the fields the analyst did not speak to (`overall`, `wouldDo`, `candidates`). Do not infer the whole verdict from their reactions.
- The call only raises a card. It is recorded when the analyst presses Apply. **Never draw a card in text** — the only card is the one this call raises; if it does not show on screen, say it does not show. Say what the card holds and whether it replaces an earlier review of the same turn; when the analyst corrects something in words, call again to raise a fresh card.
- Where no person is present (MCP), record nothing. Write in your result what the review would have held.

## 5. What not to do

- A pass/fail verdict per item, a total score, or coining names for pitfall types — people merge and name them from the accumulated reviews.
- Writing an opinion the analyst did not give.
- Copying customer data at length into the record — a quotation only as far as it points at the spot.
