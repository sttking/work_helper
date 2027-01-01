# Commercial tier — Agentic Mode, and what is sold above the open core

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI Cloud / Enterprise Plus (commercial)
- **Subsystem**: agentic-runtime
- **Doc URL**: https://docs.getwren.ai/cp/overview (with `/cp/guide/agentic/querying/ask`, `/cp/guide/agentic/querying/wren_sql`, `/cp/guide/agentic/knowledge`, `/cp/guide/agentic/skills`, `/cp/guide/security/data-security`, `/cp/guide/byo_llm/overview`, https://www.getwren.ai/pricing, https://www.getwren.ai/en/open-core)
- **Captured at**: 2026-08-20
- **Topics**: Agentic Mode beta, Interactive mode, Classic projects, model picker, effort levels, Wren SQL normalized IR, Knowledge, Skills, Memories, GenBI Apps, Bring Your Own LLM, RLS/CLS, evaluation framework, thread tracing, concurrent-session licensing, air-gapped

## Summary
**This is the commercial tier — the one to hold against `README.md` — and the first capture of it.** The seven `/oss/` snapshots preceding it describe the free half; the commercial docs live on a separate `/cp/` track that the OSS docs do not link into.

The commercial product runs **its own agent loop**. Projects are **Agentic** (recommended) or **Classic**; inside an Agentic project the composer offers **"Agentic mode beta"** — *"The agent plans, runs Skills, reads Knowledge, and writes to Memories on its own"* — or **Interactive mode**, *"guided conversation"* where *"the agent clarifies your intent and confirms steps before running SQL."* The user picks the model in the composer (**`GPT-5.5` / `GPT-5.4` / `GPT-5.2`**) and an effort level from Low to Extra high. **Bring Your Own LLM** — routing *"different parts of the AI pipeline to the models you prefer"* — is an **Enterprise Plus (self-hosted)** feature.

The agent emits **Wren SQL**, *"the normalized SQL representation used inside Wren AI,"* shown to the user by default and then translated to the warehouse's native dialect for execution. The docs are candid that it is an internal representation: *"Wren SQL is specific to Wren AI. While based on standard SQL, copying it directly into another database may fail."*

Context is three surfaces: **Knowledge** (markdown files under six templates — Glossary term, Metric, Rule, Caveat, SQL pattern, Blank), **Skills** (a `.zip` containing a top-level folder with a `SKILL.md`, built-in or user-authored — *and the agent can author them too*, via a **Save as skill** prompt), and **Memories** (private, project-scoped, per person). **GenBI Apps** are agent-built interactive dashboards saved as Artifacts.

**Pricing places the capabilities.** Free ($0 — 2 projects, 2 members, 10 tables/project, 20 monthly credits) already includes *"Agentic & Classic Mode"*. Essential Cloud ($179/mo) adds unlimited projects/members and the embedded API. **Enterprise Cloud ($559/mo) is where governance appears**: *"Row- & Column-level Data Control," "Advanced RBAC & Auditing Logs," "Custom LDAP/AD & OIDC,"* and — **notably — *"Evaluation Framework & Thread Tracing."*** **Enterprise Plus** (contact sales) adds *"Self-hosted in Your Own Cloud or Infra," "On-prem & Air-gapped Deployment," "SSO & SCIM 2.0"* and is **licensed by concurrent sessions** — *"Starts at 10 concurrent sessions," "1 concurrent session supports around 5 active users."*

## Snapshot context
Written after [Open core boundary](260820_open_core_boundary.md) established that the directory's wrenai capture covered only the free tier. That document could name the paid features from the repo README but had no evidence about them; this one is the evidence. It settles three re-scoped reads and overturns one.

## Key Insights

### The runtime, by tier
| | OSS | Cloud (Free → Enterprise) | Enterprise Plus |
|---|---|---|---|
| Who runs the agent loop | the caller's agent — **package ships no LLM dependency** | **Wren's**, model picked in the composer | Wren's, models routed per pipeline stage (BYO LLM) |
| SQL the user sees | the SQL the caller's agent wrote | **Wren SQL** (normalized IR) + native translation | same |
| Governance | dry-plan validation, row limits, structured errors | RLS/CLS, RBAC, audit logs (**Enterprise Cloud**) | + SSO/SCIM, on-prem, **air-gapped** |
| Evaluation | `evals/` — one 20-question A/B script | **"Evaluation Framework & Thread Tracing"** (Enterprise Cloud) | same |
| Licensing | Apache-2.0 | per member + credits | **concurrent sessions** |

### Context is curated by anyone, published without review
Knowledge edits stay *"as local drafts in your browser until you explicitly publish"* — the gate is **visibility, not correctness**. On authorship the docs are explicit: *"Anyone on the project can curate it, and everyone benefits."* **No approval, reviewer, or verification workflow is documented on any of the Knowledge, Skills or Memories pages.** For Skills the offered mitigation is inspection, not process: a *"two-pane file tree + code viewer so you can read every file before trusting it."* And the agent writes into this substrate itself — Memories *"on its own,"* Skills via **Save as skill**.

### Wren SQL is an IR, and it is deliberately user-facing
A normalized representation the agent targets, translated down to the warehouse dialect at execution, surfaced as the artifact the user reviews. Stated benefits are *"standardized syntax"* across sources and *"easier review."*

### Security posture, as documented
*"Queries are routed through Wren Engine with policy enforcement"* and *"Session properties are validated; no SQL injection."* Defense-in-depth is described as warehouse permissions + OIDC identity + project isolation + *"row-level or column-level security where supported"* — the hedge is the vendor's.

## Practical Takeaways
- A vendor with two documentation tracks (`/oss/`, `/cp/`) that do not cross-link will be mis-read by anyone who finds one of them first.
- Placing the evaluation framework at the second-highest paid tier says evaluation is sold as an enterprise-assurance feature, not shipped as a correctness primitive.
- "Licensed by concurrent sessions, not seats" is a pricing shape worth noting for an agent product: it prices *concurrency of inference*, not headcount.

## Related Posts
- [MCP server](260819_mcp_server.md)
- [Agent learning](260819_agent_learning.md)

## Competitive read

Six vendor positions, each with the section that holds the other side. Nothing about the other side is stated here; it is read at the anchor.

**The vendor's own agent loop exists, is in beta, and now that it is visible, two of the directory's earlier reads survive on better evidence and one is overturned.**

(1) **⭐ Overturned: evaluation *is* a per-deployment product artifact at Wren — it is just priced.** [Correctness §(4)](260819_correctness.md) concluded that Wren's evaluation is *"developer tooling for their pipeline, not a per-deployment artifact a customer's operator adjudicates."* That was drawn from `/oss/` and from `evals/` in the repo. **Enterprise Cloud ships *"Evaluation Framework & Thread Tracing."*** The read must be corrected, not re-scoped: the absence was a tier boundary, and this is exactly the failure mode [Open core boundary](260820_open_core_boundary.md) predicted. Whether their framework adjudicates, and by whose authority, is unexamined — the feature name is all the docs give. The question: whether evaluation is an artifact the customer's operator owns and adjudicates, and how it is priced. → `docs/spec/sql_eval.md`, `docs/spec/suggestion.md`.

(2) **⭐ Survives, and is now a claim about the vendor rather than the tier: no promotion gate, anywhere.** *"Anyone on the project can curate it"*; publishing is a browser-draft→publish action with no reviewer; Skills ship with an inspection viewer instead of an approval step; the agent authors both Memories and Skills unattended. **The earlier finding — three vendors absent from the operator-adjudication axis — held on free-tier evidence and now holds on paid-tier evidence at this vendor as well.** This is the strongest surviving axis in the directory. The question: whether machine-authored or user-authored context passes an operator gate before it becomes reusable, and whether the machine may *"judge correctness or declare completion."* → `docs/spec/suggestion.md`.

(3) **Re-scoped and confirmed: Wren owns an agent loop, but not the model — so the accuracy asymmetry is real and better stated.** [MCP server §(1)](260819_mcp_server.md) argued a client-writes-SQL product *"cannot make a portable accuracy claim."* At the paid tier Wren does own the loop, so that sentence needed testing. What the composer shows is a **user-selected `GPT-5.x` plus an effort dial**, and Enterprise Plus sells *routing pipeline stages to your own providers*. Accuracy therefore remains a property of the customer's model choice, not of Wren — and **no accuracy figure, benchmark or eval result appears anywhere in the commercial marketing or docs examined.** The original conclusion stands with its reasoning replaced. The question: whether an accuracy claim about a *shipped configuration* is made at either tier. → `docs/research/AGENTS.md` (Benchmark Anchor).

(4) **Corrected in Wren's favour: the on-prem contrast is gone at the tier that matters.** [MCP server §(4)](260819_mcp_server.md) leaned on *"no bearer-token auth in this version — keep it local"* to argue Wren could not be deployed in a bank. **Enterprise Plus sells on-prem and air-gapped deployment, SSO/SCIM 2.0, RLS/CLS, LDAP/AD/OIDC and audit logs.** Deployability is not the axis. What remains is the *design* difference, and it is narrower and more defensible: Wren enforces policy **inside Wren Engine**. The question: whether permission values and judgment are held in a vendor component or left in the customer's gateway — for a customer who will not let a vendor component hold the policy, that is the only distinction the evidence supports. → `docs/spec/proxy.md`, `docs/spec/access_shaping.md`.

  🔁 **Partly reversed 2026-08-21 — the concession was too wide, and the check was cheap.** Raised by the user: *"has Wren ever actually done air-gap? a container is not enterprise."* Three checks, all against live sources.
  **(a) The BYO LLM provider list is four cloud APIs.** `/cp/guide/byo_llm/overview` (Enterprise Plus, self-hosted) names **OpenAI, Azure OpenAI, Google Vertex AI, AWS Bedrock** — and nothing else. No Ollama, no vLLM, no OpenAI-compatible custom endpoint, no embeddings provider named. Every documented path egresses.
  **(b) There is no deployment documentation at all.** The whole `/cp/` navigation is Getting Started · Connect · Data Security · Collaboration · Integrations · CLI · BYO LLM · Modeling · Evaluation · API · Backup · Privacy — **no install, self-hosted or deployment section**. *"On-prem & Air-gapped Deployment"* exists as **one bullet on the pricing page**, under a contact-sales tier, and `/cp/guide/security/data-security` says nothing about egress or on-prem.
  **(c) The repo puts the local-model path in the retired product line.** On `main` @ `ce9513d6` (2026-08-20) `ollama`/`vllm` appear nowhere but the README's list of paid features. The real self-hosting config is on **`legacy/v1`** — `wren-ai-service/docs/config_examples/config.ollama.yaml`, litellm-based, LLM *and* embedder both pointed at a local `:11434` — i.e. **Classic**, the line cut from `main` in 2026-05 and moved behind the paywall (still patched: `ce9ed54c`, 2026-08-18).
  **What this changes.** *"Deployability is not the axis"* stands for **Denodo** (Ollama on both provider lists, in the repo) and is **not established for Wren**: the product they sell has no documented way to run a model inside the vault, and the one that did is the one they retired. For Denodo the on-prem question is settled on their side; for Wren it is **unresolved, with the burden now on them**.
  **The archive's own rule still binds** — absence in docs is evidence about packaging, never about the company ([Open core boundary](260820_open_core_boundary.md)). Enterprise Plus is contact-sales and *"Advanced LLM Configuration"* could cover a custom endpoint. **Settle it by asking, not by reading** — but do not repeat the blanket concession in the meantime.

(5) **⭐ A genuine architectural bet: Wren SQL is a normalized IR the agent targets, translated to the native dialect at execution and surfaced to the user as the review artifact.** Wren buys cross-source review uniformity and pays a translation layer that its own docs warn is non-portable (*"copying it directly into another database may fail"*). Denodo owns the engine its grammar runs on, so it can carry its own grammar; Wren SQL is translated at execution, so Wren takes the IR bet *without* owning the runtime. And Wren does not merely tolerate a third reader of that grammar, it **elects** one: Wren SQL is *deliberately user-facing*, the artifact the customer reviews. This is the sharper version of the ThoughtSpot/Looker composer question. The question it decides: whether the agent writes a private normalized grammar or each source's native dialect — and who then has to read the grammar: the generating model, whatever adjudicates failures, and the customer's operator. The discriminator is empirical rather than architectural — whether an operator debugging a wrong answer finds one unfamiliar-but-uniform language easier than several familiar-but-varied ones — and nothing in this directory measures it. Worth watching: whether Wren's own failure-adjudication tooling reads Wren SQL or the translated native SQL; the docs do not say which one it sees. → `docs/spec/nl2sql_runtime.md`, `docs/spec/federation.md`.

(6) **Knowledge's six templates (Glossary term / Metric / Rule / Caveat / SQL pattern / Blank), Skills-as-`SKILL.md` as agent-authored reusable procedure, and one asymmetry worth watching: Wren lets the agent write its own Skills and Memories unattended.** An autonomous self-improvement loop, shipping at scale to paying customers. The question: whether an agent may author its own reusable context and procedures without a person in the loop, or only through an interactive operator-facing orchestrator — and whether the durable business-meaning unit is a markdown template or a catalog element. This is the cleanest live external test of that question in this directory, and it should be watched rather than argued. → `docs/spec/agent_custom_context.md`, `docs/spec/agent_ops.md`.
