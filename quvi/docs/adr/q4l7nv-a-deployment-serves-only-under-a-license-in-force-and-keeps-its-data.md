# q4l7nv. A deployment serves only under a license in force, keeps its data when it stops, and the license replaces the API Key's deployment gate — Decision Record

> Date: 2026-12-17
> Decision: From v4.0 the contract term reaches a deployment as a signed license (deployment name, last day, note) in `QUVI_LICENSE`. quvi-data and quvi-agent always start, database migration included; one gate in front of every entrance and the scheduled-job pool refuse service while there is no license in force — none, a wrong one, or one whose last day (Asia/Seoul, server clock) has ended — and the database is left as it is. It replaces the per-deployment API Key gate of the MCP OAuth door (ADR m8qx2c, decision 3).
> Rejected: refusing to start — the database could not be migrated or upgraded and the status path could not say why; stopping only builds made after the last day (this record's first draft, 2026-12-17) — a term sold with an end must stop being usable at the end; deleting, encrypting or locking data at expiry — the data is the customer's and must stay movable; binding to an address, host or database — breaks on the first redundancy, DR or domain change; a check per controller or per tool — a new endpoint would miss it; a license file path beside the variable — one way in is enough; keeping the API Key gate beside the license — it counted hashed rows a DBA can write, and a data-MCP-only customer would hold two credentials for one term; a separate signing key — a message prefix already separates licenses from API Keys.
> 영향 도메인: deployment.md · auth_and_roles.md · mcp_server_forward.md · config_binding.md · tui.md · secret_at_rest.md

## 1. Context

Until v3.x the only thing that carried a customer's contract term into an air-gapped deployment was the API Key: its signed exp, and the MCP OAuth door that issued and accepted tokens only while an ACTIVE key with an unexpired stored expiry existed (ADR m8qx2c, decision 3). That door could not recompute a signature: keys are stored as hashes, so it counted rows, and a row a DBA wrote opened it. A customer who bought only the data MCP (quvi-data) has no platform notification to warn anyone. The supplier side issues licenses from control-plane (control-plane `adr/l4c9sv`, issue #10931); this record is QUVI's side.

The CTO first decided that only builds made after the last day would refuse to start, and then, after talking with the business side, reversed it: "keep the database alive so it can be migrated, but past the term it must not work — a license sold with a term must stop being usable at its end", and "the app starts normally; one gate in front of every entrance checks the expiry and refuses service, answering every API and MCP call with the refusal".

## 2. Decision

- **What is read**: `QUVI_LICENSE`, one variable in the deployment's `.env`; quvi-data and quvi-agent read the same value. Nothing goes into the database.
- **When it is checked**: the signature at startup; the last day on every request and every scheduled run, against the server clock, never below the latest time the process has seen.
- **Where it stops**: a servlet filter ahead of authentication answers everything but the status paths with the refusal (REST `403`; an MCP `tools/call` as an error tool result; any other MCP request as a JSON-RPC error; OAuth issuance and acceptance behind it too). The scheduler every `@Scheduled` job runs on skips each run; schedulers outside it are listed by a test, and those that open work on their own ask the same question.
- **What it leaves**: the database, untouched — no delete, no encryption, no lock. Startup migration runs as always. A new license and a restart resume service.
- **What is shown**: a startup line; the status paths (`status` always, fields when there is a license); from 30 days before the last day a daily log line and a line with the days left in a System Admin's MCP `instructions`.
- **A development build** — one CI did not stamp with a commit — serves without a license, with a warning; it still refuses a wrong one.

## 3. Why

A term that is sold has to end, and the only thing that reaches an air-gapped deployment is its build and its `.env`. Stopping service rather than startup keeps the database in reach — the customer can migrate, upgrade, or move it — and keeps the status path up to say why. A single gate in front of every entrance is the one place a new endpoint cannot bypass; the scheduler is the one place requestless work starts.

Missing a renewal is now an outage, so the warning matters as much as the stop: it goes where a data-MCP-only customer will see it — the log and the MCP connection of a System Admin — not to the platform's notifications.

The clock is the server's because nothing else exists in an air gap. Holding the latest time seen stops turning the clock back on a running process, not across a restart; a persisted mark would live in the customer's database or files and be just as resettable. The development-build exception exists because developers and test runs have no license and cannot sign one; stripping the commit from a build is a way past it, as is changing the build at all, and none of those can be stopped by software on the customer's machine. They are contract matters, which is why the deployment name is shown wherever an administrator looks.

## 4. Consequences

- **`deployment.md`** — DEP-D23 (serving only under a license in force), DEP-A6 (the clock), DEP-C4 and DEP-D14 (the license on the status paths).
- **`auth_and_roles.md`** — AR-I3: the supplier boundary has a license per deployment beside the API Key; the per-deployment key gate and its accepted shadow are gone, replaced by the shadow that the machine is the customer's. AR-A2 follows.
- **`mcp_server_forward.md`** — MSF-IA5 measures the boundary by the license; MSF-IC4 adds the System Admin's license line.
- **`config_binding.md`** — CB-A1 notes the license is still L1.
- **`tui.md`** · **`secret_at_rest.md`** — the gate's mentions are removed.
- **Every v4.0 deployment, internal servers included, needs a license in `QUVI_LICENSE` before it runs a CI-built v4.0 image**, or it serves nothing.

## Appendix

### Changelog
- **2026-12-17** — Written; the same day, the "only builds after the last day refuse to start" draft was replaced by serving only under a license in force (CTO decision on #10931).
