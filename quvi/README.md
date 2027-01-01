# QUVI

> **Frontier-grade agents in the places that matter — on-prem, air-gapped, behind a closed network.**

QUVI began as a data agent. Building one inside banks and public institutions taught us two things.

**A frontier agent experience is possible there; what is missing is the authorization structure.**
If agents can run a company, they can run the institutions a society depends on — but those institutions sit in banks, public bodies and closed networks, where agents are not allowed to touch anything that matters.
Frontier labs make agents more capable. We work on the other half: **what constraints let a frontier agent work in the places that matter most without losing what makes it capable.**
Take the agent's tools away and it becomes a chatbot; give it a computer-using session and nothing stops it. Most enterprises pick one of those and call it a workaround.
What actually blocks a frontier agent there is that the organization has no way to authorize it action by action, so it cannot hand an agent a database or a server at all.
With Continuous Authorization — the agent acting under the person's own permission, each action authorized when it happens, with no standing privilege of its own — a frontier agent can be given real tools on-prem, in an air gap, behind a closed network.
Our data agent showed it: a frontier data agent experience on the level of Databricks, running in air-gapped banks and the public sector.

**A good door is not enough without the agent.**
We designed QUVI's data MCP for the frontier agents we use inside our own company. The agents enterprises run were not agentic enough to use it as intended.
If we do not build the agent side ourselves, enterprise agent culture will not change. So QUVI ships the whole: the agent, and the authorized doors it works through.

This document says **why the product has the shape it has** and **where it is going**.
What is true now (contracts, invariants) belongs to `docs/spec/`, why it was decided (the narrative) to `docs/adr/`, and the agent working rules to `AGENTS.md`.
Nothing here replaces those three; it explains why they were written the way they were.

---

## What QUVI is

- **The agent** — `quring-agent` (the Orchestrator taken out of the data server) and `quring-web` (its screen), with apps for the screens a person needs.
- **Authorized doors** — MCP servers that give an agent real capability without giving it standing authority:
  - **quvi-data** — data, through `/mcp/data`: Access Rules and Masking decided on every call, and a person approves every write. The rest of this document is mostly about it.
  - **quvi-desktop** — the desktop app's MCP: servers, commands and files, only through the person's own device, account and approval.
- **One rule across them** — the agent acts as the person; every action is authorized when it happens; a person and an agent are different subjects, and every record says which one acted.

## Where it is deployed

**On-prem.**
It is not a single SaaS but a product delivered to heterogeneous customers, many of them network-separated or air-gapped (`docs/spec/deployment.md`).
This is not a choice of delivery method but **a premise that constrains the whole design**, and most of the philosophy below follows from it.

- We cannot observe it after deployment — no session replay, no funnels, no A/B tests.
- It runs inside someone else's network, someone else's DBMS and someone else's edge devices.
- Once shipped, taking something back is expensive.

## quvi-data

> **A data analysis agent that needs no data migration, deploys fast and is easy to run.**

Each of the three phrases names **something we do not ask of the customer**: loading data (no migration), standing infrastructure (fast to deploy), and a private grammar to learn (easy to run).
All three follow from one premise: we run inside someone else's infrastructure, and **we own no execution engine** (see "What sets it apart" below).

In this part, "QUVI" means quvi-data, the data server; elsewhere it means the whole.

### Where quvi-data is going

**What we want is a society that runs on data science** — institutions, and one day nations, deciding on a correct analysis of the data they already produce.
What makes that look impossible is that a society's data is born scattered and stays that way.
New sources appear faster than anyone can integrate them, some seams are drawn by law, jurisdiction and privacy, and what the data means keeps shifting.
Bringing everything into one platform first — the bet of the leading data platforms — breaks at exactly that scale: a nation cannot, and should not, put its data in one place.
Our bet is the opposite: analyze data correctly where it lives, under a boundary that holds the authority and ties every statement to a person.
The hard problems this sets are meaning that differs from source to source, history the sources overwrite, and telling cause from correlation.
It begins inside one organization.

A company accumulates data from the day it starts, and soon wants to analyze it.
Today people do that work in a fixed order: a data engineer designs the warehouse and the pipelines, someone writes down what the data means, and an analyst asks questions on top.
The building comes before the asking.

QUVI's direction is to reverse that order. The customer does not build; the customer asks.
QUVI answers from the data where it already lives. When the same question keeps coming back, it keeps the result and reuses it; when a source cannot take the load, it makes a copy; when a query is slow, it fixes it.
Data infrastructure is then not designed in advance — it appears as questions accumulate.
For that, QUVI has to learn the company's data on its own from the start — what is where and what it means — and revise that understanding when the company changes.
It speaks up when a metric turns, and it takes from people what the data does not hold, such as targets and assumptions.

There is one exception: history.
A computation can always be run again later, but a past that the source has overwritten cannot be produced later.
So QUVI finds out from the start which tables overwrite their past, and keeps snapshots of them before anyone asks.

Working this way, QUVI creates and changes far more than it does today, and its authority has to grow with that.
Given to the model that writes the SQL, that authority would turn one model mistake into an incident across the company's data.
So the wider the work gets, the more firmly the authority stays outside the model: QUVI's deterministic boundary holds the database accounts, it judges every statement the model writes, and a person approves anything that cannot be undone (see "QUVI holds the database accounts, and does not trust the caller" below).
When QUVI does create something in a customer database, it creates only what was approved, only in the place the customer set aside, and in a form the customer can always list and remove.

Today QUVI does the asking side of this — it answers, shows its evidence and fixes definitions. The building side begins with the Pipeline, which takes data from where it is published and loads it into a DB Source on a schedule.
With it, two sentences further down already read differently: an approved Pipeline creates tables in the analysis-target database, within what that DB Source's account may write, and an approved definition runs with no one to ask. The third — that the history layer belongs to a warehouse — is true today and is the one that changes as QUVI goes this way.

### What sets it apart

The definition says *what it is*; this section says *where it differs*.
There are three differences, and all three follow from the premise above.
Each item of the philosophy below grounds one of them.

**We do not ask the customer to move data.**
One family of products says that analysis starts by loading everything into a warehouse or lakehouse.
For them both accuracy and performance come from their own storage, so migration is not an incidental cost but a premise of the architecture.
We do not make that demand: sources stay where they are, each source receives a partial query, and only the filtered slices are joined in an embedded engine (see "We do not gather data in one place" below).
This is possible because what we sell is an agent, not storage; the moment we demand loading, we become something else.

So the ground we stand on is **data that does not move** — operational databases, warehouses in old dialects and ISV product schemas that stay outside cloud data platforms because of regulation, the risk of touching core systems, the cost of moving, or because an ISV owns the schema.
We do not call it "legacy". That word means a bridge market that disappears once migration is done, and these databases do *not* move.
A platform earns when data enters its storage, so it cannot say "you don't have to move it" without cutting its own revenue.

But what reading in place replaces is the **derived layer**, not the **history layer**.
Aggregates, conformed dimensions and business-rule transformations — anything that can be recomputed from sources that still exist — it replaces; slowly changing dimensions, point-in-time snapshots and state the source has already overwritten, it cannot. What no longer exists cannot be read in place.
For a customer who needs history, a warehouse is not an alternative but a requirement, and if we sold the agent by having them tear out the history layer, we sold it wrong.

**We do not ask for anything heavy to deploy.**
Deployment burden is the largest entry cost after migration, and at a network-separated customer it decides whether adoption is possible at all.
So **we do not add infrastructure that must stay up all the time.**

- **No vendor-specific code.** It must run on whichever commercial DBMS it is attached to (see "We do not assume others' infrastructure" below).
- **No external vector DB.** Catalog search and Code Mapping run in memory with the Java standard library only. Catalog cardinality is small enough that vector DB infrastructure does not pay for itself, and an external dependency is a cost in an air gap by itself (`docs/spec/semantic_layer_retrieval.md` I2, `docs/spec/code_mapping.md`).
- **No standing federation server.** We do not bring in Trino/Spark/StarRocks/Doris/Ray. If the customer already runs an engine, we only delegate to it as a JDBC backend (`docs/spec/federation.md` §6).
- **The shipped forms are light and several.** One source produces a compose image, an air-gap image bundle, a host JVM jar and a servlet WAR (`docs/spec/deployment.md`).

Document search adds no new infrastructure either — QUVI does not hold the text, which stays in the customer's RDB; what QUVI holds is the name and description written for each Document (in its own database) and a search index it can rebuild from them at any time (`docs/spec/document.md`). The price Documents pay is in "Documents are an aid to NL2SQL" below.

**There is no private grammar to learn.**
A product that does not move data usually puts an intermediate representation (IR) in between — the agent writes in the vendor's grammar, and the system compiles it to each source's dialect.
We did that too (SMQ), and dropped it (`docs/adr/0001-smq-deprecation.md`).
The first reason was not an expressiveness ceiling but **the burden of running it**.
With one private grammar in place, the readers and writers of it are not only the LLM that generates SQL — our own agent that judges failures has to read it, and the customer's staff who review the Semantic Layer and debug wrong answers have to learn it.
SQL is a common language models have learned at scale and a private grammar is not, so the same model could not judge as well there as it does in SQL.
*"I know SQL, but I've never seen this"* became a barrier to adoption and operation as it stood.

So the criterion is not model performance — it is **how many parties must read and write the grammar, and whether they can carry it**.
A vendor that owns its execution engine can carry its own grammar, because the runtime it runs on is its own.
We do not own one. Keeping a grammar without owning the runtime puts the whole burden on the customer and on our agent.

### Who calls quvi-data

QUVI goes out in two forms — with the screens of a business intelligence solution, or as QUVI MCP sitting between a business solution and its users when that solution moves to MCP.
We do not expect the first to last. Its direct competitors are ChatGPT, Gemini and Claude and the on-prem orchestrators enterprises stand up inside, and using an orchestrator's screen and QUVI's screen side by side does not last.

What remains is MCP middleware. The existing query APIs built for screens are not flexible and cannot take advanced analysis.
So QUVI MCP sits next to the solution's MCP, and when the existing queries fall short, the orchestrator writes SQL itself (`ExecuteSql` and others) or hands the question to a sub-agent (`AskData`).
The Orchestrator inside QUVI gets data through the same door as outside ones, and that door's identity is not a claim by whoever holds a key but a token the person consented to (`docs/spec/mcp_server_forward.md`, `docs/adr/m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md`).
What QUVI returns through that door is SQL and its rows. Writing the answer as prose is the calling orchestrator's job, and in QUVI's own chat the Orchestrator's — deciding whether a question is one to call QUVI for is also on that side (`docs/adr/ivxzbl-quvi-does-not-write-the-answer.md`).

**quvi-data is a door any agent may use; QUVI's own agent is one of them.**
We once built neither an orchestrator nor an agent sandbox, and left the user relationship to the layer above.
The agents enterprises ran were not agentic enough to use the door as intended, so QUVI now ships its own agent (see the top of this document).
That changes who stands in front of the door, not the door: quring-agent reaches quvi-data under the same MCP contract and with the same person's token as any outside orchestrator, and quvi-data keeps no branch for it.
The moat stays behind MCP — the permission boundary, dialect coverage and a living Semantic Layer.
Moving from analysis to execution is settled in the same place. Two policies bind a write.
**Who may read and write what in which database (access policy) is enforced by QUVI** — a statement that is not read-only runs only when that DB Source has writes switched on and a person has seen and approved the statement's Query Breakdown, and then as that person. With no one to ask, it does not run (`docs/spec/sql_execution.md` SX-C6, `docs/adr/ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md`) — except a Pipeline's run, whose definition a System Admin approved once and which then runs on its schedule with no one present (`docs/spec/pipeline.md` DP-I1, DP-A1).
**Limits, approvals and business rules (business policy) live in the business system** — QUVI keeps no copy of them and calls the tool of the system that holds the policy (`docs/adr/0007-action-seam-mcp-thin-waist.md`). What ties analysis and execution into one loop is the orchestrator that holds both QUVI's tools and the customer's action tools.

**What we tell the customer is a boundary, not a model** — *"Leave the database you run as it is, put QUVI in front of it, and any agent queries within the boundary you allow."*
We do not name a model. A large part of this customer base cannot use public chat models or uses them under restriction, and "it works with GPT" ends at "GPT is banned here". What makes "any agent" true is the MCP surface.
We call it "safe" only for what QUVI enforces — a statement that is not read-only runs only when a person approves that statement, every statement carries a person and that person's permission, permission fragments are attached outside the agent loop, and Masking is decided by who looks.
Which model the rows go to is not QUVI's decision. Saying that half as well is what keeps the claim standing in a security review.

**QUVI holds the database accounts, and does not trust the caller.**
The direction is to give no database account of its own to any person, any agent or any app whose shape changes often.
Credentials stay inside QUVI (`docs/spec/secret_at_rest.md`), and every statement is judged again whoever sends it — whose authority it runs under (that person, or the Operator where no person is present), what it may see (Access Rule, Masking), and whether it may pass at all (the read-only judgment, Guard Rule, a person's approval).
Callers are not sorted into people, agents and apps but read on three axes — **whose authority** (a person / the Operator), **what wrote the statement** (a person / code fixed and reviewed at deployment / a model at run time), and **whether a person is there at that moment**.
Each control sits on one axis: Access Rule, Masking and the executing subject on the first; the read-only judgment, Guard Rule and approval on the second; and not running when there is no one to ask on the third. Distrusting the statement a model wrote is the starting point.

**An app whose SQL changes faster than it can be reviewed reaches the database through QUVI, without an account.**
A core business system is deployed with fixed, reviewed SQL and its own business policy, so it keeps its own account.
If reports, internal tools and agent tools that a model makes and often changes each held an account, those would be the holes in the boundary.
The archetype of such an app is the Data Endpoint — a capability issued inside the boundary, holding named, typed parameters and a Saved SQL.
A report is an app that draws that capability for a person inside QUVI's screen; for outside agents and apps the same capability is a tool called over MCP. SQL a person saved to look at often and SQL an agent saved to use often are the same thing, and already live in one place (Saved SQL).
A report's iframe is not a sandbox an agent works in — an app a person looks at runs there, it cannot reach outside, and it receives data only through its parent screen (`docs/spec/report.md` CR-I5, CR-I6).

**So what a report can draw is the width of the boundary.**
A report takes no outside code — CSP, network separation, supply chain. An app that needs a library or asset QUVI does not hold is built outside QUVI, holding its own account.
So the set of libraries a report carries is not decoration but the width of the boundary.
A Data Endpoint holding a write is approved by a person when it is made and confirmed again on every call, and the rows it changes cannot exceed that DB Source's result row cap (`docs/adr/kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md`). The subject of an app called with no person behind it, and assets and WASM, are not decided yet — they will be decided when a request comes (`report.md` Open questions).

### Product philosophy

**Accuracy comes from the Semantic Layer, not from the model.**
The agent takes a curated catalog as context and writes SQL directly in the target dialect.
There is no intermediate IR and no system-owned composer.
So the product improves not through "a stronger model" but through **the catalog's descriptions getting better**, and the loop in which operators fix them is part of the product (`docs/spec/semantic_layer.md`, `docs/spec/mcp_server_forward.md`).
That weight is onboarding friction, and it is also what we sell — the reason it does not sell self-serve, and the reason a person on the ground earns their keep.

**An agent runs that loop — it operates QUVI's agents through the operator tools.**
Fixing the Semantic Layer, context and prompts the query agent reads, running tests and comparing with the last run, and reading traces and logs to find causes — this operating work is done by the agent through the operator tools, not by people on screens (`docs/spec/mcp_server_forward.md`).
So a screen does only what the tools do — anything a screen can do, the agent can do with a tool (`docs/spec/ui_ux.md` UX-I20).
An agent operating and a person judging do not collide — the agent changes things only on its own Branch, only a person's merge reaches main, and the context it loads itself is changed under the same rule. What a person puts in is knowledge and judgment, not labour (`docs/adr/0106-no-autonomous-loop-tacit-knowledge-outside-workspace.md`, `docs/adr/7tnv2r-what-a-person-puts-in-is-knowledge-not-labour.md`).

**The Semantic Layer is not an ontology, not a knowledge graph, and not a classic BI semantic layer.**
It is a schema graph dressed in descriptions, consumed as controlled LLM context.
The deterministic formal structure the strong definitions of those three categories demand — an ontology's axioms, a knowledge graph's entity traversal, a BI semantic layer's compilation engine — was left out on purpose and filled with an LLM and descriptions.
Traversal along join paths happens not at retrieval but when the agent writes SQL, and rows do not enter the graph; they stay in the source.
Deterministic engines remain only where an LLM's flexibility does harm — Code Mapping, which turns values into codes, is one (`docs/spec/code_mapping.md`).

**We fix rather than prevent — and reverse when measurement says so.**
An IR that makes errors structurally impossible and a loop in which the agent fixes its own SQL cannot go together.
When execution fails, what the agent sees is SQL, not the IR, and to fix it the agent has to touch SQL — at which point the control the IR gave is gone.
Split by work, the answer is the same — reported figures with legal force want a versioned fixed query, not a metric the agent assembles, and long-tail exploration wants raw SQL. Composition through an IR wins only in the narrow band between them.
This is not doctrine. If our eval says reverting to a deterministic composer is more accurate, we revert.
The same principle applies to judges — what is learned is writing SQL, and the judge at a place where optimization pressure lands stays deterministic. A learned judge is admitted only where nothing adapts to it.

**We do not gather data in one place.**
Even when a question spans several backends, we do not merge them into a lakehouse in advance.
Each source receives a partial query, and only the filtered slices are brought back and joined in an embedded engine.
The reason to join is not that the data is large but that **the dialects differ and no common engine can evaluate both sides**, so a narrow substrate is enough, not a heavy distributed engine.
We bet on the seams that do not disappear as storage consolidates — the operational ledger and the analytical store (split by consistency regimes), structured and unstructured data (normalization does not melt them together), and jurisdictional boundaries (split by law). Joins between warehouses are what consolidation eats, so we do not bet on them.
The reason the join runs inside that substrate is not performance either — the one writing statements is an agent, not a person, so the system must be able to read, judge and send back a statement before it runs (`docs/spec/federation.md`).

**We do not move prose; we only give it a name and a description so it can be found.**
Domain knowledge the catalog does not hold — term definitions, business rules, consultation records, meeting minutes — is prose that already sits in the customer's RDB. We do not ingest the originals or pile up rewritten summaries. An LLM writes a name and a description once per Document, and the agent finds candidates by that name and description and reads the chosen Documents by name (`docs/spec/document.md`).
What we hold is only each Document's name and description; the text is fetched from the customer database when it is read.

**Documents are an aid to NL2SQL — so the exceptions to the philosophy above come only from Documents.**
QUVI specializes in structured data. Document search is not a feature selling unstructured search; it fills the places where the knowledge an answer needs lies outside the structured schema and SQL alone cannot reach it. All it does is let a DBMS without LLM functions find prose columns by meaning.
The direction follows from what we sell — had we specialized in unstructured search, we would aim for *"any unstructured store plugs in easily"*. We did not take that road. So **the only entrance for Documents is one SELECT pointing at the customer's RDB** — an operator registers a Document Query, and each row of its result becomes a Document (`docs/spec/document.md`). We ask for no new store and ask nobody to bring the originals over.

The Document Index is not the main analysis base but an attachment beside it. So the cost of the LLM call that writes each Document's name and description, and of the periodic reconciliation, is paid only for customers who chose to use Documents.
**That cost does not reach the analysis-target RDB** — we create nothing there and ask nobody to move anything.

**We leave no trace in the customer's environment.**
QUVI creates nothing in the analysis-target database for its own functions — no table, no view, no function — except what an approved Pipeline loads, and only within what that DB Source's account may write.
The writes there are people's: a System Admin switches writes on for that DB Source (off by default); in a conversation only statements a person approved one by one run, as that person, and a Pipeline runs only the definition a System Admin approved.
The execution gate enforces the read-only judgment regardless of transport, and there is no path by which a statement that is not read-only passes unapproved (`docs/spec/sql_execution.md` SX-C3, SX-C6).
This is the point engineers misread first, and the answer to *"what will QUVI create in our database"* is "nothing, except the Pipeline tables you approved" — each listed from the moment it is created, and droppable at any time (`docs/spec/pipeline.md` DP-I2, DP-I4).

**Permissions are ours only in shape; the values and the judgment are the customer's.**
Who may see which rows we do not know and do not need to know.
QUVI makes room in the SQL where a permission fragment goes, and a filler on the customer side supplies the values (`docs/spec/access_shaping.md`, `docs/spec/proxy.md`).
If it is not filled, it closes rather than opens.

**Verification is not an add-on but the second half of the answer.**
A result table alone cannot tell whether the query was right, and raw SQL is not a means of verification for non-developers.
So the executed SQL is broken down into a query-criteria table a person can read and attached to the result (`docs/spec/query_breakdown.md`), and when Code Mapping substituted values, what was replaced with what is disclosed (`docs/spec/code_mapping.md`).
An answer that is accurate but cannot be trusted is not done by our standard.

**We do not quietly shrink.**
What we cannot do is refused, not replaced by a plausibly smaller answer.
A refusal comes not from "if it's conservatively large" but only at the measured floor the infrastructure truly cannot bear (`docs/spec/federation.md`); context overflow is blocked at registration, not silently cut when loaded (`docs/spec/agent_custom_context.md`); and a cell the breakdown table could not fill is shown empty under its original name (`docs/spec/query_breakdown.md`).
The worst failure of this product is not an error but **an answer that runs fine and is plausibly wrong**.

**Operators judge the right answer.**
Gold SQL is the answer distribution the system must converge to, and registering it means an operator judges, one by one, the Suggestions conversations leave behind (`docs/spec/suggestion.md`).
Scoring is deterministic by result-set equivalence, and answer prose is not scored — the orchestrator writes the answer, and what regression locks is that answer's ingredient, the data recipe (`docs/spec/sql_eval.md`, `docs/spec/eval_infrastructure.md`).
That **each deployment has an answer contract the customer owns** — not a benchmark rank — is the defensible asset.
Binding sources at question time is not ours alone and is public. It holds only on top of a versioned definition layer and a contracted answer set; without them it is a polite swamp. So we do not coin a new category name to plant a flag; we claim this requirement.

**We deploy once, into a place we cannot observe.**
So verification must finish *before* deployment (staging gate → tag → export), and bets we are not sure of go in a form that is cheap to remove later (`AGENTS.md` Coding Conventions).
For the same reason, every configurable surface is a permanent support debt — we do not make something configurable to end an argument.

**We do not assume others' infrastructure.**
It must run on any commercial DBMS, so we write no vendor-specific code, use no HTTP method a customer edge may block, and reference no CDN from the front end.
Details are in `AGENTS.md`.
But what we sell is not "every DBMS always green" — maintenance for a dialect no customer is on produces no value.
The cost is tied only to **being ready to detect**: when a request for a particular DBMS comes, we expose where it would break in that dialect *before* deployment (`docs/spec/multidialect_db_verification.md`).

## Where to read

| What you want to know | Document |
|---|---|
| Module responsibilities, call flow | `AGENTS.md` §Architecture |
| What is true now (domain contracts) | `docs/spec/` — topology between domains in `docs/spec/AGENTS.md` |
| Which door a new capability goes out through (API, tool, screen, slash) | `docs/spec/ui_ux.md` |
| Why it was decided | `docs/adr/` |
| What forms ship to customers, runtime topology | `docs/spec/deployment.md`, tuning `/deploy-tuning` |
| Agent working rules, coding conventions | `AGENTS.md` (`CLAUDE.md` imports it) |
