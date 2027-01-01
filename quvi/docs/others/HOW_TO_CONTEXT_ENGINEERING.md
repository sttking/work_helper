# HOW_TO_CONTEXT_ENGINEERING

A practical playbook for building reliable AI agents by shaping **what the model sees, when it sees it, and in what form**—so it takes the right next step, cheaply and consistently.

Context engineering shows up everywhere agents fail: wrong tool choice, drifting goals, “lost-in-the-middle,” bloated prompts, brittle handoffs, and hallucinated certainty. The core job is to *continuously curate the model’s working set*—like an OS paging RAM—rather than dumping everything into the prompt. ([LangChain Blog][1])

---

## Table of contents

* [1) Mental model](#1-mental-model)
* [2) The four core moves](#2-the-four-core-moves)
* [3) Tiered context architecture](#3-tiered-context-architecture)
* [4) Designing stable, cache-friendly prompts](#4-designing-stable-cache-friendly-prompts)
* [5) Filesystem-as-context and “recitation”](#5-filesystem-as-context-and-recitation)
* [6) Tool and action-space design](#6-tool-and-action-space-design)
* [7) Multi-agent context handoffs](#7-multi-agent-context-handoffs)
* [8) Long-running agent harnesses](#8-long-running-agent-harnesses)
* [9) Anti-hallucination context patterns](#9-anti-hallucination-context-patterns)
* [10) Evals, observability, and iteration](#10-evals-observability-and-iteration)
* [11) Implementation checklist](#11-implementation-checklist)
* [12) Templates](#12-templates)
* [Further reading](#further-reading)

---

## 1) Mental model

### Context ≠ conversation history

An agent’s “context” includes: system instructions, task definition, selected history, tool outputs, retrieved documents, intermediate state/plan, artifacts, and memory. Your job is to ensure the *next* model call sees the **minimum sufficient** set. ([LangChain Blog][1])

### Bigger context windows don’t fix context

As agents run longer, context grows faster than usefulness. Production-grade agents need **structure**, **relevance controls**, and **explicit handoff semantics**—not just “paste more text.” ([Google Developers Blog][2])

### Two failure modes to keep in mind

* **Context rot / drift:** too much old, noisy, or irrelevant info → worse decisions.
* **Context starvation:** missing a key constraint/source → confident wrong actions.

Both are fixable with better selection, compaction, and externalized state.

---

## 2) The four core moves

LangChain’s framing is a good working taxonomy: **write, select, compress, isolate**. ([LangChain Blog][1])

### A. Write context (externalize state)

Persist plans, intermediate results, and structured notes outside the prompt (files, state objects, memory services). ([LangChain Blog][1])

### B. Select context (pull in just-in-time)

Retrieve only what is needed for *this* step: narrow tool outputs, targeted file snippets, or specific memory items. ([LangChain Blog][3])

### C. Compress context (reduce tokens without losing recoverability)

Summarize completed phases, keep references/URLs/paths so details are recoverable later. ([Manus][4])

### D. Isolate context (keep heavy objects out of the prompt)

Store large blobs (pages, PDFs, images, big JSON) as artifacts or environment state; pass back handles, not payloads. ([LangChain Blog][1])

---

## 3) Tiered context architecture

A robust baseline is a **tiered model** (Google ADK): store everything, but only *present* a curated slice each call. ([Google Developers Blog][2])

### Recommended layers

1. **Working context (prompt input)**
   What the model sees right now: system instructions + current user goal + selected history + relevant tool results + references to artifacts + optional memory hits. ([Google Developers Blog][2])

2. **Session log (structured events)**
   A durable, complete record of messages, tool calls/results, errors, and control signals as typed events—not a big concatenated string. This enables compaction, debugging, and analytics. ([Google Developers Blog][2])

3. **Artifacts (large objects)**
   Documents, long reports, code patches, extracted tables, etc. Agents should reference these (path/ID) rather than inline them. ([Anthropic][5])

4. **Memory (long-lived knowledge)**
   User preferences, prior decisions, domain facts—**searchable and retrieved on demand**, not permanently pinned. ([Google Developers Blog][2])

---

## 4) Designing stable, cache-friendly prompts

In long-running agents, **prefill dominates** costs/latency. Manus emphasizes designing around **KV-cache hit rate** and keeping the prompt prefix stable. ([Manus][4])

### Practical rules

* Keep **system prompt + tool schema** stable across turns whenever possible.
* Avoid changing tool definitions mid-loop: it can invalidate caching and confuse the model when older traces reference tools that “disappear.” ([Manus][4])
* Prefer “presentation changes” (what you show from logs/artifacts) over “schema changes” (what tools exist).

---

## 5) Filesystem-as-context and recitation

### Filesystem as the “ultimate context”

When observations are huge (web pages, PDFs), context windows aren’t enough—and aggressive compression is risky. Treat the filesystem (or artifact store) as unlimited, persistent, and model-operable memory. ([Manus][4])

Key tactics:

* Drop bulky content from prompt **if you preserve a recoverable pointer** (URL, file path). ([Manus][4])
* Have subagents write results to files/artifacts, then pass references back (reduces “telephone game” loss and token overhead). ([Anthropic][5])

### “Recitation” to control attention (todo.md pattern)

Manus keeps a `todo.md` updated step-by-step so the plan stays near the *end* of context (recent tokens), reducing goal drift and lost-in-the-middle effects. ([Manus][4])

---

## 6) Tool and action-space design

### Make tool choice easy

Multi-agent research systems fail in predictable ways when tool sets are messy: wrong tool selection, endless searching, schema violations, duplicated work. Good descriptions and clear purposes matter. ([Anthropic][5])

### Avoid dynamic tool churn

If you must restrict tools per state, prefer **constraining decoding / masking** over editing tool definitions, to preserve cache and avoid trace inconsistency. ([Manus][4])

### “Think” as a first-class tool

Anthropic shows that giving the model an explicit “stop and think” mechanism improves performance—especially for tool-output analysis, policy-heavy steps, and sequential decision chains. It works best when you provide domain-specific examples and place complex guidance in the system prompt. ([Anthropic][6])

---

## 7) Multi-agent context handoffs

Multi-agent systems scale breadth by giving subagents **separate context windows** and then compressing results back to a lead agent. This is powerful but expensive, and coordination complexity grows quickly. ([Anthropic][5])

### Orchestrator–worker pattern

A lead agent decomposes work and spawns specialized subagents; subagents search/act independently and return distilled findings. ([Anthropic][5])

### Delegation prompt must include

* objective + scope boundaries
* required output format
* tool/source guidance
* “stop conditions” (when to return / when to ask for more) ([Anthropic][5])

### Scale effort rules (don’t let agents over-invest)

Anthropic found it helpful to embed explicit “effort budgets” (how many agents/tool calls by query complexity) to prevent spawning dozens of subagents on trivial questions. ([Anthropic][5])

### Beware translation loss

LangChain’s multi-agent benchmarking highlights “telephone game” degradation in supervisor-style architectures where subagents can’t respond directly, and performance drops with extra irrelevant context. ([LangChain Blog][7])

**Mitigation:** let subagents write artifacts directly and pass references; reduce repeated paraphrasing layers. ([Anthropic][5])

---

## 8) Long-running agent harnesses

For agents that run many steps (coding, research, automation), the harness is part of context engineering: it determines what persists, what resets, and what the agent can trust.

Key patterns from “long-running agents” guidance:

* Maintain a **progress file** the agent updates (current goal, plan, next steps, what changed).
* Keep a structured **feature list / task list** so the agent can “resume” accurately after interruptions.
* Use checkpoints and resumability rather than “restart from scratch.” ([Anthropic][8])

Also: keep deterministic scaffolding (tests, linters, retries) outside the model so small model mistakes don’t cascade. ([Anthropic][5])

---

## 9) Anti-hallucination context patterns

OpenAI argues hallucinations persist partly because typical training/evals reward guessing over admitting uncertainty; better systems penalize confident errors more than abstentions. ([OpenAI][9])

### Context-engineering countermeasures

* **Force provenance:** require citations or explicit source pointers for factual claims (URL/file path/artifact id). ([Anthropic][5])
* **Make “I don’t know / need more info” cheap:** include explicit instruction and UI pathways for abstention + clarification. ([OpenAI][9])
* **Keep the wrong turns in context (when safe):** Manus reports that preserving errors/stack traces helps the model adapt and avoid repeating the same mistake. ([Manus][4])
* **Use “think” before irreversible actions:** tool-output analysis, policy checks, sequential steps. ([Anthropic][6])

---

## 10) Evals, observability, and iteration

Agent engineering is iterative: build → test → ship → observe → refine. ([LangChain Blog][10])

### Start evals small, early

Anthropic recommends starting with a small set of representative queries and iterating quickly; early prompt/tool changes can yield huge swings. ([Anthropic][5])

### Use LLM-as-judge with a rubric

For research-like outputs, Anthropic used a rubric covering factuality vs sources, citation quality, completeness, source quality, and tool efficiency. ([Anthropic][5])

### Prefer end-state evaluation for stateful agents

When agents mutate state over many turns, validate the final environment state and key checkpoints, not every intermediate step. ([Anthropic][5])

### Trace everything

You need full traces of: prompts, tool calls, retrieved context, token usage, latency, and errors to debug “why did it choose that?” ([Google Developers Blog][2])

---

## 11) Implementation checklist

### Step 0 — Define the job

* What’s the success metric (accuracy, latency, cost, safety)?
* How long-horizon is the task?
* Which constraints must never be violated?

### Step 1 — Draw a context map

List all potential context sources and decide their home:

* working context vs session log vs artifacts vs memory ([Google Developers Blog][2])

### Step 2 — Design the *working context* recipe

* What must always be present (role, invariants, safety rules)?
* What is step-specific (current subgoal, selected history, relevant tool outputs)?
* What should be references only (large docs, big results)?

### Step 3 — Externalize state

* Plan/scratchpad file or state object
* Artifact store for large objects
* Memory service for long-lived preferences/facts ([LangChain Blog][1])

### Step 4 — Retrieval & selection

* Use targeted file navigation (glob/grep/ripgrep) where embeddings aren’t ideal.
* Stage access: list → choose → read specific sections. ([LangChain Blog][11])

### Step 5 — Tool design

* Stable schemas
* Clear, distinct purposes
* Great error messages
* Avoid changing tool definitions mid-run ([Manus][4])

### Step 6 — Add “think” checkpoints for hard steps

* before irreversible actions
* after big tool outputs
* for policy-heavy decisions ([Anthropic][6])

### Step 7 — Scale up to multi-agent only when needed

Start simple; add orchestration only if it improves outcomes in evals. ([Anthropic][12])

### Step 8 — Evaluate and iterate

* small representative set first
* LLM-judge rubric
* human testing for weird edge cases ([Anthropic][5])

---

## 12) Templates

### A) Working context layout (recommended)

```text
[SYSTEM]
Role / identity
Non-negotiable constraints (safety, privacy, policy)
Tool use rules (what tools exist, how to cite, when to think)

[TASK]
User goal (restated)
Definition of done (explicit)

[STATE]
Current plan / todo (short)
Known facts + pointers (URLs/paths/artifact ids)
Open questions / blockers

[SELECTED HISTORY]
Only the turns needed for the next step

[RECENT TOOL OUTPUTS]
Only what matters + references to full artifacts

[NEXT ACTION]
Instruction: choose exactly one next action (tool call or respond)
```

### B) todo.md (recitation) pattern

```md
# TODO
## Goal
- …

## Plan
1. …
2. …
3. …

## Progress
- [x] …
- [ ] …

## Next
- …
```

This keeps objectives “fresh” in attention and reduces drift on long loops. ([Manus][4])

### C) Delegation payload for subagents

```text
Objective:
Scope (include/exclude):
Sources/tools to use:
Time/token budget:
Output format:
Stop conditions:
Return:
- Findings (bullets)
- Source pointers (URLs/paths)
- Confidence + unknowns
```

This matches what Anthropic found necessary to prevent duplicated work and gaps. ([Anthropic][5])

### D) Eval rubric starter (LLM-as-judge)

```text
Score 0–1 each:
- Factuality vs provided sources
- Citation/source-pointer accuracy
- Completeness vs request
- Source quality (primary > SEO spam)
- Tool efficiency (reasonable number/types)
Pass/fail + brief justification
```

Inspired by Anthropic’s research-agent eval approach. ([Anthropic][5])

---

## Further reading

* Anthropic: Context engineering, tool writing, long-running harnesses, think tool, multi-agent research, Claude Code practices (links you provided). ([Anthropic][8])
* OpenAI: hallucinations and incentives for abstention/uncertainty. ([OpenAI][9])
* Google: tiered context (working/session/memory) and structured events. ([Google Developers Blog][2])
* Manus: KV-cache-aware design, filesystem context, recitation, keep errors, avoid “few-shot ruts.” ([Manus][4])
* LangChain: context engineering strategies; filesystem tools; multi-agent benchmarking; eval/observability practices. ([LangChain Blog][1])

---

[1]: https://blog.langchain.com/context-engineering-for-agents "Context Engineering"
[2]: https://developers.googleblog.com/architecting-efficient-context-aware-multi-agent-framework-for-production/ "Architecting efficient context-aware multi-agent framework for production- Google Developers Blog"
[3]: https://blog.langchain.com/rebuilding-chat-langchain/ "Why We Rebuilt LangChain’s Chatbot and What We Learned"
[4]: https://manus.im/blog/Context-Engineering-for-AI-Agents-Lessons-from-Building-Manus "Context Engineering for AI Agents: Lessons from Building Manus"
[5]: https://www.anthropic.com/engineering/multi-agent-research-system "How we built our multi-agent research system \ Anthropic"
[6]: https://www.anthropic.com/engineering/claude-think-tool "The \"think\" tool: Enabling Claude to stop and think \ Anthropic"
[7]: https://blog.langchain.com/benchmarking-multi-agent-architectures/ "Benchmarking Multi-Agent Architectures"
[8]: https://www.anthropic.com/engineering/effective-harnesses-for-long-running-agents "Effective harnesses for long-running agents \ Anthropic"
[9]: https://openai.com/index/why-language-models-hallucinate/ "Why language models hallucinate | OpenAI"
[10]: https://blog.langchain.com/agent-engineering-a-new-discipline/ "Agent Engineering: A New Discipline"
[11]: https://blog.langchain.com/how-agents-can-use-filesystems-for-context-engineering/ "How agents can use filesystems for context engineering"
[12]: https://www.anthropic.com/engineering/building-effective-agents "Building Effective AI Agents \ Anthropic"
