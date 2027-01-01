# x8k3vn. The agent sandbox is removed — SQL and the system's functions do the analysis — Decision Record

⚠️ **Partially superseded by ADR [z3n8qe](z3n8qe-file-tools-become-one-shell-interpreter-over-the-session-workspace.md)** (2026-12-10) — §2.2's removal of `Bash` and §3's "nothing in quvi runs a command or code on behalf of a model": the Orchestrator and QuviBot have `Bash` again, as an interpreter inside quvi over the session workspace, not a sidecar. The sidecar's removal (§2.1), the workspace (§2.3), the skills' paths (§2.4) and analysis by SQL and the system's functions (§2.5) stay.

> Date: 2026-11-01
> Status: adopted — product owner's decision
> Decision: the `agent-sandbox` sidecar, the Orchestrator's `Bash` tool and the quvi code that called them are removed.
>   Analysis is what the data agent computes in SQL, calling the system's functions only for what the engine cannot
>   compute (FED-I21). A page the agent makes is shown in the Canvas, and csv or xlsx comes from `SaveResultToFile`.
> Rejected: keeping the sidecar for the leftover cases; a per-account container (the open question of DEP-D5, gone with it).
> Relation: replaces [n7pq4w](n7pq4w-python-analysis-runs-as-a-tool-in-the-agent-sandbox.md) and
>   [r5wq2k](r5wq2k-the-orchestrators-workspace-lives-in-the-agent-sandbox-and-bash-runs-in-it.md) in full.
>   Follows [q4zt8n](q4zt8n-computation-on-a-stored-result-is-a-table-function-in-assembly-sql.md), whose functions the
>   analysis now rests on.
> Domains: nl2sql_runtime (I18) · deployment (D5) · agent_custom_context (the product skills 「데이터 분석·예측」·「보고서·차트 만들기」)

## 1. Context

The sandbox was kept for what SQL could not do. Going through what it did, almost none of it is left:

| What `Bash` did | Where it goes |
|---|---|
| factors, probability, breakdown of a change, tests | assembly SQL with the system's functions (FED-I21: distribution functions, `LOGISTIC_FIT`) |
| charts and images | the agent writes HTML/CSS/JS and opens it in the Canvas (`OpenInCanvas`); no sandbox stands there |
| csv and xlsx | `SaveResultToFile`; docx and pptx are `WriteFile` |
| open the page it made in Chromium to look at it | gone — the user sees the page in the Canvas |
| a shell with no stated purpose | not a reason to run a second image with Chromium and a Python stack beside quvi |
| clustering, time-series models, Cox, ARIMA | not done by SQL today; a function is added when a request shows up (the way `LOGISTIC_FIT` was), and until then the Orchestrator says it cannot |

What stayed cost something every deployment that took it paid: a second image to build, ship and air-gap, a root
container switching uid per account, a shared volume, a memory limit of its own, and a tool whose every call could
change files that could not be recovered.

## 2. Decision

1. **The sidecar goes.** `agent-sandbox/`, the compose service `agent-sandbox`, its profile `with-agent-sandbox`, the
   network `agent-sandbox-net` and its entry in `.github/images.json` are removed, with `QUVI_AGENT_SANDBOX_URL` and
   `quvi.agent-sandbox.url`.
2. **`Bash` goes.** `BashHandler`, `BashArgs`, `AgentSandboxClient`, `ToolName.BASH`, the tool and its group in the seed
   manifest. A deployment that took the tool is cleaned at startup: a `quvi_tool` row with no manifest entry and no
   handler is made inactive and taken off the node's wiring (`SeedLoader`).
3. **The workspace stays.** Uploads, `outputs/`, the plan and the download chips are quvi's own files. The compose
   volume keeps its name `agent-workspace`, so an existing deployment keeps its files; only its comment changed.
4. **The product skills lose the path.** 「데이터 분석·예측」 has no compute branch: lookup (`AskData`, which computes
   too) or presentation. What SQL and the functions cannot compute is told to the user as such. 「보고서·차트 만들기」
   loses the step that looked at the page in Chromium.
5. **A new method is a function, not a sandbox.** When a request for a method shows up that SQL cannot express, it
   is added the way FED-I21 says: only the part the engine lacks, as rows the agent's SQL then reads.

## 3. Consequences

- A deployment with the sidecar up can take it down after the quvi it runs against is this version; the volume stays.
- Nothing in quvi runs a command or code on behalf of a model any more, which also retires the uid-per-account
  isolation and its limits (r5wq2k §5).
- The cases in the table's last row now end in "cannot". Whether that costs customers is not measured here; it is
  the first thing to look at if requests for them appear.
