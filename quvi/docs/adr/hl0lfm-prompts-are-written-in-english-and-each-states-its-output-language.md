# hl0lfm. Prompts are written in English, and each states the language of what it writes — Decision Record

> Partly superseded 2026-10-29 by [sxxdic](sxxdic-the-conversation-agents-per-turn-hints-are-english-too.md): §2's "What is not" — the per-turn hints that tell the conversation agent which tools and memories it has are written in English too. Tool descriptions and people's memories stay out. The rest stands.
> Partly superseded 2026-11-10 by [pj4w8c](pj4w8c-an-app-prompt-is-a-jobs-system-or-user-and-holds-only-what-the-model-cannot-know-and-the-code-depends-on.md): the decision that each prompt states the language of what it writes — no prompt names an output language now; what a model writes follows the person's words or the material it answers. Prompts stay English, and what the code parses stays as it is. The rest stands.
> Date: 2026-10-25
> Affects: `../spec/app_prompt.md` (I10) · `server/src/modules/trigger/PipelineConversationService.ts` · `prompts/*.md` · `server/src/modules/webchat/{WebChatTitleService,WebChatGroupService,ThreadPlacing,TutorialService}.ts` · `server/src/modules/pr/PrEditService.ts` · `sandbox/agent-session/turn-options.mjs`

## 0. Summary / TL;DR

- **Every prompt q-play writes for claude is in English**: the 65 app prompts in `prompts/`, and the prompts still
  written inline in code (the thread title, the chat grouping, the PR-edit report, the tutorial's seed, the
  conversation agent's rules).
- **Each prompt states the language of what it writes.** Once the instructions are in English, their language no longer
  implies one:
  - text a person reads in q-play follows that person;
  - text about a pull request follows the language its author wrote the PR in;
  - an edit to a shared document in a repository keeps the document's language;
  - what the code parses stays exactly as it is.
- **All at once**, in one change.

## 1. Context

- The prompts were written in Korean because every user was in Korea.
  No record chose that for prompts. When English was brought
  to the screens and the bot, it left "text the model reads" in Korean to keep that change to the screens (#1384).
- #1378 removed "한국어로" (in Korean) and "한국어 명사구" (a Korean noun phrase) from the prompts but put no language
  in their place. The output stayed Korean anyway: a prompt written in Korean, with Korean examples, pulls the answer
  into Korean. A person writing only English still got Korean thread titles (2026-10-25). Only
  `gateway.edit.system.md` and the conversation agent's rules named an output language.
- **Korean costs more tokens for the same instruction.** On 2026-10-25, `gateway.rubric.system.md` and
  `gateway.review.system.md` were sent with a hand translation through `claude -p --output-format json --model
  claude-opus-5-5`, each with a near-empty baseline call subtracted. The result was 1,282 input tokens in Korean and 851
  in English, about 1.5×. That is one text and one translation. Published measurements of Claude's earlier tokenizer
  range from 1.3× to 1.9×. For most calls the saving is small, because the materials (a diff, the code) outweigh the
  instruction and a system prompt is cached. The main reason for the change is the one above: the instruction's language
  should not decide the answer's.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| What is translated | Every prompt in `prompts/` and every prompt written inline in code | decided 2026-10-25 |
| What is not | Tool descriptions and other text the model reads that is not a prompt: MCP tool descriptions, the frozen tool list, and the per-turn hints that tell the conversation agent which tools and memories it has (built by each `*TurnService`). Memories people write (공용 common…) are theirs | decided 2026-10-25 — the scope is the prompts |
| Text a person reads in a conversation (a thread title, the conversation agent, the PR-edit report, an edit turn's answer, a version question's answer) | The language the person writes in; a language the person names comes first | the conversation rule is the one the agent already had; the title rule was decided 2026-10-25 |
| Text about a pull request (a review verdict and its questions, a comment, a PR body, a backport note, a recommendation), wherever it is shown | The language the PR author wrote the PR's title and description in; Korean when that is unclear. For a direct push, the language of its commit messages | decided 2026-10-25. Replaces #1384's "anything written to GitHub stays Korean" for model-written text |
| An edit to a shared document in a repository (the line ledger, the review rubric, the backport rules) | The document's own language, which is Korean today | a document read by everyone has no single reader; the rubric and ledger prompts already require keeping the style |
| A call with neither a person's words nor a PR's text (the CI fix sees only check names) | Korean | what the app wrote before; the prompt has nothing to follow |
| What the code parses, or the model must find in a Korean document | Byte for byte as it is now: JSON keys, verdict words (HOLD…), `UPDATED:`/`NOOP:`, `QUESTION:`, `분류:`, `{{placeholders}}`, the ledger's `결정` column, its values and headings | changing one is a code change, not a translation | changing one is a code change, not a translation |
| Rollout | One change translates everything | decided 2026-10-25 |

## 3. Alternatives

- **Keep Korean prompts and add an output-language line to each.** This fixes the wrong-language answers with the
  smallest edit. Rejected: the Korean instruction still pulls toward Korean, as the title prompt showed. It also pays
  the token premium on every call and leaves the prompts unreadable to members who do not read Korean.
- **Keep everything written to GitHub in Korean**, as #1384 did. Rejected (decided 2026-10-25): a PR author who chose
  English would read a Korean review of their own PR.
- **The PR author's 화면 언어.** The setting is what the person chose, not a guess from their text. Rejected (decided
  2026-10-25): the prompts would need a new placeholder for it, and a prompt file reaches the next call when it merges
  while the code that fills a placeholder reaches it only at the deploy after (3kq8xw). Every gateway call would fail in
  between, or the change would need two pull requests merged in order. The language the author wrote the PR in needs
  no code and is the same rule the conversation already follows.
- **English for everything written to GitHub.** Rejected: it changes the language for every PR
  author who reads Korean today, without anyone asking for it.
- **Translate area by area.** Each step would be smaller and a regression easier to trace. Rejected (decided
  2026-10-25): every prompt would stay half Korean in the meantime, and the work is a translation, not a redesign.

## 4. Consequences

- A review verdict, a backport decision or a ledger edit could change in quality with the instruction's language. All
  prompts move together, so a regression is harder to trace to one prompt. A prompt can be fixed on 공용 컨텍스트
  관리 without a deploy (3kq8xw).
- Admins edit English prompts on 공용 컨텍스트 관리, and the translation of a prompt's materials and placeholders has to
  keep each `{{name}}` exactly as it is (`template.ts` refuses a missing one).
- A PR author who writes the PR in Korean gets Korean text about it even after choosing English on the 설정 screen,
  and the other way round. A reviewer reads the verdict in the author's language, not their own.
- No placeholder is added or removed, so the prompt files and the code can merge together: a file reaches the next call
  at merge, and the inline prompts at the deploy after it, with nothing between them that one side parses from the
  other.
- The rule asserted in `agent-session.spec.ts` and the gateway prompt tests change with the prompts.
- The conversation agent's system prompt changes, so each live conversation session reopens once (resuming) on its
  next turn — the system prompt is part of the session's restart key.
- The conversation agent reads English rules followed by per-turn tool hints that are still Korean, until those move too.
- Shared documents stay Korean. Changing their language would be its own decision.
