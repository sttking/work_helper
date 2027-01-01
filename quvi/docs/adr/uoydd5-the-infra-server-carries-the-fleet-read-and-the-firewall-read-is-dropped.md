# uoydd5. The infra server carries the fleet read, and the firewall read is dropped — Decision Record

> Date: 2026-10-03
> Affects: `../spec/claude_agent_harness.md` (I19) · `../spec/quartermaster_console.md` (I4, §6) · `../cp_share/deployment.md` · `server/src/modules/infra-request/` · `server/src/controllers/infra-request-mcp.controller.ts` · `server/src/modules/facts/` · `server/src/controllers/facts-mcp.controller.ts` (deleted) · [j8jdjx](j8jdjx-a-firewall-request-is-completed-in-the-conversation.md) (partly superseded) · q-play #1081, #1066, #577, #749
> Partly superseded 2026-10-05 by [qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md): §2 (6) — `infra` has a third half, `fleet_telemetry`, offered while the fleet node feed is configured, and the server attaches while any half is. The rest stands.

## 0. Summary / TL;DR

The conversation gets one infrastructure server, `infra` at `/mcp-relay/infra`. The `facts` server and its route
are gone.

- `fleet_status` moves from `facts` to `infra`, unchanged.
- `firewall_list` is removed. The rules are control-plane's Terraform code, which a conversation with that
  repository picked reads directly.
- `firewall_request_form` and `firewall_request_status` stay as they were.

Each half is offered on its own condition: `fleet_status` while the fleet projection is configured, the request tools
while the quartermaster window is configured. The server attaches when either is.

## 1. Context

- **Two servers for infrastructure.** `facts` (#577, #749) served `fleet_status` and `firewall_list` from the
  projections control-plane pushes to this box. `infra` (j8jdjx, #1055) served the request card and its status
  through the quartermaster window. j8jdjx kept them apart on purpose (its alternative 4).
- **One was asked for, without what control-plane already holds** (#1081): fold the infrastructure tools
  into quartermaster's, and drop what a conversation can read from the control-plane repository itself. Which tools
  survive was left to this decision.
- **`facts` answered nothing** (#1066). `/mcp-relay/facts` was never added to the raw paths whose body is buffered,
  so every call was refused as unparseable. `/mcp-relay/infra` is buffered.
- **What the control-plane repository holds** (measured on its `main`, `d6e9ab5`, 2026-10-03):
  - The firewall rules, as code: the `google_compute_firewall` resources in `terraform/gcp/*.tf`. Almost every port,
    source and target is a literal; one rule's source ranges come from a variable whose values are not committed.
  - Not the applied state. Terraform state is a local file on control-plane's box and is not committed. The firewall
    projection is rendered from it, nightly.
  - Not the fleet reading. Lifecycle state is control-plane's hourly `gcloud compute instances list`, pushed to this
    box and never committed. Terraform state has no time stamp for it and misses machines created
    outside Terraform. The conversation sandbox has no GCP credential and cannot reach the metadata server.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The server | One, `infra` at `/mcp-relay/infra`; `facts` and `/mcp-relay/facts` are removed | decided 2026-10-03 (#1081) | `infra` is quartermaster's window in this app; there is no other quartermaster MCP |
| (2) `fleet_status` | Kept, moved to `infra` with the same reading, constraints, and no arguments | measured: the reading is not in the control-plane repository | Nothing else in a conversation can say which machines exist and in what state |
| (3) `firewall_list` | Removed, with its reader and its parity rows | measured: the rules are in `terraform/gcp/*.tf` | The rule given: do not serve what control-plane's repository holds |
| (4) Firewall questions | The hint points at `terraform/gcp/*.tf` when control-plane is picked, and says the code is declared, not applied | — | A merged change is not applied until an operator applies it |
| (5) The request tools | Unchanged | — | j8jdjx; `quartermaster_console.md` I15 |
| (6) When each half is offered | `fleet_status` while the fleet projection's directory is configured; the request tools while the quartermaster window is configured; the server while either is. A tool not offered is an unknown tool when called | — | Today's conditions, kept: the fleet read never depended on quartermaster, and I4 holds |
| (7) `fleet_status` and quartermaster | The fleet read calls quartermaster not at all, on the same server | — | j8jdjx alternative 4's reason for two servers, kept inside one |
| (8) The name `facts` | Stays reserved for registered servers | arbitrary | A registered server cannot take a retired name |
| (9) #1066 | Superseded: the route it would fix is gone. Its intent is kept as a test that sends `tools/list` and `fleet_status` through the app's own middleware to `/mcp-relay/infra` | — | The facts unit tests handed the handler its body directly, which is how the defect passed |

## 3. Alternatives

- **Keep `firewall_list`.** It answers from applied state, which the code is not. Not chosen: the rule given is
  to drop what the repository holds, and the gap is stated in the hint instead.
- **Remove `fleet_status` too.** Nothing in the repository replaces it; a conversation would lose the only way to
  answer "which machines are running".
- **Fix `/mcp-relay/facts` (#1066), then fold.** Work on a route this decision deletes.
- **Attach `infra` only with quartermaster, as before.** `fleet_status` would then vanish wherever quartermaster
  is not configured. It never depended on quartermaster.
- **A new server name.** Not chosen: `infra` is already quartermaster's, and its name, route and tool names stay.

## 4. Consequences

- A firewall question is answered from control-plane's code, and only where that repository is picked. A rule
  merged but not applied, or a change made outside Terraform, is not visible that way. The nightly projection had
  its own lag; this lag is different, not absent.
- control-plane still places `firewall.json` in `/etc/q-play/facts/`. This app no longer reads it. Whether to stop
  pushing it is control-plane's call; quartermaster still reads its own copy for the bastion check.
- The fleet parity table is fleet only. It gains `fleet/deeply-nested`, which `firewall/deeply-nested` used to
  measure for the shared bounded reader.
- quartermaster's `firewall_projection.py` still says the agent app answers `firewall.list`. That sentence is
  stale; it is left for the next change to that unit, because a change there deploys quartermaster.
- **Open:** the request write path has not been exercised end to end in production (j8jdjx §4). This decision
  ships the same card and status, so its production check can cover it.
