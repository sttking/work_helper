# yc96gh. A person approves every drawn utterance on a fresh answer, and every decision is kept — Decision Record

⚠️ **Partially superseded by ADR [r63vn8](r63vn8-a-decision-node-judges-each-chat-turn-as-it-answers.md)** (2026-12-02) — §2's judgement made by the harvest (one LLM call over many sentences with a written reason, in batches with a limit on calls and waiting turns, SQ-I44) and its reading on from a read point with a book of askers (SQ-I42): a Decision Node now rates each turn as it answers, with no reason, and harvest reads the whole window. The three gates and their order, the person's approval on a fresh answer, the kept decisions, the ledger and the harvest window still hold.


> Date: 2026-11-10
> Decision: harvest no longer fills the draw by itself. A chosen sentence passes **three gates in a fixed order** —
> judged for how worth asking it is, checked for duplicates against the pool, verified by a fresh run whose final answer
> is kept — and becomes a **candidate**; **only a person-approved candidate is drawn**. The person, anyone who may edit the
> Semantic Layer, decides looking at that answer, not only at the question. A follow-up that leans on earlier turns is
> rewritten into a standalone sentence and stands only as such a candidate. Every decision is kept with seven ticked review
> checks, a comment and what the person was shown, so how people decide can be written down and an agent can later be
> tried beside them. A scheduled harvest runs only inside a window the operator sets.
> Rejected: drawing on computed evidence alone (distinct askers, a verify that returns rows) — it shows a sentence is
> common and answers, not that its answer is good or typical of the business; popularity as the only way in — a
> question that tests an idea is often asked once and is among the best; showing the person only the question — a good
> question can answer badly; building the reviewing agent now — there are no criteria and no labelled decisions to
> build it on; reusing the Suggestions queue — a Suggestion is an edit applied on a Branch (SG-I2) and Starter
> Questions are not versioned, so no approver or maintainer is involved; a deployment-wide on/off flag instead of a
> person — it decides nothing about any sentence; leaving follow-ups out — people keep one session open all day, so
> many of the sharpest questions are follow-ups; harvesting at any hour — the deployment has one LLM, shared with the
> people asking questions.
> 영향 도메인: starter_question

## 1. Context

[x7hqwt](x7hqwt-starter-questions-draw-from-this-deployments-own-chat-turns.md) let harvest fill the draw with no one
curating, because a person approving every sentence would not be staffed after a deployment is handed over. Two things
changed the weighing:

- What harvest can compute does not settle the question that matters on a first screen. Several distinct people asked a
  sentence and a fresh run returned rows: that says it is common and runs. It does not say the answer is right, useful
  or typical of this business. A sentence a customer would not want shown (a code-mapping lookup, in the case that
  started this) passes every computed check.
- People keep one session open all day, so many questions are follow-ups. The first design dropped them because they
  read only after earlier turns.
- Counting askers cannot find the best questions. A question that checks a suspicion and tests its likely cause in
  one go is typically asked once, by one person. A rule that needs several askers drops it, and the queue would fill
  with plain lookups.
- The way people judge that is not written down anywhere. An agent cannot be asked to review by criteria nobody has
  stated, and there is no record to test it against.

## 2. Decision

- **Harvest leaves candidates; it never decides** (SQ-I29, SQ-A6). The queue has a safety limit of 20.
- **Three gates, cheapest first** (SQ-I37): the judgement (SQ-I35), the duplicate check against the pool of pinned
  questions, Gold utterances and every candidate in any state (SQ-I36), and the verify run (SQ-I28). The judgement is
  a second way into the gates for a simple question asked by few (SQ-I24); a compound one needs no asker count
  (SQ-I25).
- **A follow-up is rewritten into a standalone sentence** by the existing rewrite node from the earlier turns of its
  session, a second reading rejecting an invented constraint, and it goes through the gates as a candidate marked as
  rewritten, with its conversation kept (SQ-I39). The product composes this sentence, so it stands only on a person's
  approval and the person sees the conversation.
- **The judgement is given examples of good questions of the Universe**: those an operator keeps and the candidates
  approved so far (SQ-I35, SQ-C6). The product seed carries none: examples are a deployment's own business.
- **The verify run covers every candidate and its final answer, tables and time are kept** (SQ-I28). This widens
  verification from "re-dated or compound" to every candidate: the person needs the answer for each one.
- **A person reviews each candidate with that answer in front of them** (SQ-I33) and approves or rejects (SQ-I30,
  SQ-C7). Anyone who may edit the Semantic Layer can; the Starter Question is not versioned, so no Branch, approver
  or maintainer is involved. Only approved candidates are drawn (SQ-I32); with none approved nothing stands.
- **Pinned Starter Questions and review need the same role, Semantic Layer Editor** (SQ-I4). Adding a pinned sentence is
  the direct path past the gates and the review.
- **A candidate keeps its author, hidden from the reviewer** (SQ-I40). The operators' view of authors lists those whose
  questions were approved most and ranks no one from the bottom (SQ-C8).
- **Every decision is kept with who, when, seven ticked review checks, a comment and what the person was shown**
  (SQ-I34). A rejection must fail at least one check, so reasons are countable; the comment says what checks cannot.
- **A scheduled harvest starts only inside the harvest window the operator sets, and a Universe with no window is not
  harvested on schedule** (SQ-I38). The utterance draw is optional because it costs LLM calls; the deployment's one LLM
  is shared with people asking questions, so harvest goes to after hours and days off.
- **An approved candidate is not verified again** (SQ-I32): that would be an LLM-heavy run per approved sentence on
  every harvest. An operator reconsiders one that stops answering.
- **A drawn sentence may be up to 500 characters** (SQ-I22), shown in two lines and sent whole (SQ-C1): report-building
  requests, among the questions worth drawing, run past 200.
- **Testers are left out by name** (SQ-I41): a Universe lists the users whose turns harvest does not read and who do not
  count as askers, so repeated test questions cannot pass the two-asker line.
- **Harvest reads on from where it stopped and keeps a ledger** (SQ-I42): who asked each shape is kept so "two people"
  counts across days, and every sentence the LLM chose is kept with each judgement, the prompt version and the model.
  A judged sentence is not sent to the LLM again; its gates are run again with the asker count of now, and what a budget
  or a full queue stopped is taken up by the next harvest. This is what makes reading only what is new safe.
- **The judgement is called in small batches with a limit on calls, and the rest waits** (SQ-I44): a reply for every
  group in one call is long enough to be cut off and fail the harvest; and once harvest reads only what is new, what a
  limit left unseen has to be kept or it is lost.
- **A person marks whether the agent was right to leave a sentence out** (SQ-I43): the first runs have a person check
  the agent's judgement, and the marks, counted per prompt version and model, are what the prompt is changed against
  and the later automatic review is tried against.
- **No agent decides now.** The records are the groundwork; an agent is first tried beside the person (proposing, then
  compared with the person's decision) and only where it agrees is it given any part of the decision. This is out of
  scope of the spec (§6).

## 3. Why

- **A person is the gate that can judge the answer.** The product can count and run; it cannot say "this is a good
  first question for this business". Showing only the question would leave out the half that fails most often: a
  fine question whose answer is empty, wrong or a wall of numbers.
- **Empty is the safe default.** If no one reviews, no sentence is drawn; Gold draw and pinned questions still stand.
  The cost of the gate is review time, which the cap, the evidence on one screen and the ticked checks keep small.
- **Reading the question is what finds the good ones.** Popularity ranks what is common; only something that reads the
  question can tell a sharp one from a plain one. It does so before the costly run, so a poor question costs no
  verify run.
- **Recording is what makes the later agent possible.** Criteria come from decisions made the same way each time; ticked
  checks can be counted where a free note cannot. The same records measure harvest itself: the approval rate is its
  precision.

## 4. Consequences

- **`starter_question.md`** — Vocabulary: candidate, awaiting, approved, rejected, review, approve, reject, reconsider,
  judge, check duplicates, rewrite, follow-up, author, pool, gate, harvest window, review check, ledger, excluded user.
  SQ-I4, SQ-I20, SQ-I21,
  SQ-I22, SQ-I24, SQ-I25, SQ-I26, SQ-I28, SQ-I29, SQ-I30, SQ-I31, SQ-A6 and §6 change; SQ-I32 to SQ-I44, SQ-C7 and SQ-C8
  are new; SQ-C6 becomes the settings and review contract. Open question: how many decided candidates before a person is listed.
- **`auth_and_roles.md`** — AR-C10: Starter Question writes need Semantic Layer Editor; Announcement writes stay at the
  operator floor.
- The answer shown for review is customer data produced under the Operator's access. It goes only to people who may edit
  the Semantic Layer (SQ-I33).

## Appendix

### Changelog
- **2026-11-10** — Written.
- **2026-11-10** — Added testers left out, the read point with the ledger, and marks on what the agent left out.
- **2026-11-10** — Added batches of the judgement and the waiting list.
