# e7f3ka. Callers pick the live server themselves — Decision Record

> Date: 2026-11-10
> Decision: quvi chooses among redundant servers listed in an address field by itself: it probes them periodically, sends each call to the first one believed alive, and marks one dead when a call cannot reach it. One shared component serves every outside connection quvi opens on its own initiative: LLM, SQL Proxy, MCP servers, the token issuer's keys, and direct DB Sources (JDBC and the BigQuery endpoint).
> Rejected: wiring only the connection a given site asked about — the next connection would need its own switch, and the product would carry several different failovers; an external load balancer or virtual IP — a site may be unable to add one, and quvi is deployed anywhere without asking for infrastructure; round robin — it spreads load that nobody asked to spread and moves a call to a different server on every try; resuming a stream on another server — cannot be made correct once part of the answer has been sent.
> 영향 도메인: egress_transport, llm_provider, proxy, db_connection, mcp_client

## 1. Context

Some sites run the AI modules (LLM gateway, SQL Proxy) as a redundant pair but cannot put a load balancer or virtual IP in front of them. When one server of the pair is down, quvi keeps calling the same address. The same need exists for every external connection quvi opens, not only these two.

## 2. Decision

- An address field holds one server, as before, or several separated by commas or spaces in priority order. Only fields with several servers are probed.
- One shared component keeps the belief "alive or dead" per server. It probes every listed server periodically (any non-5xx HTTP answer within 2 seconds counts as alive, because model providers, MCP servers and customer-built gateways have no health path; a strict 200-only mode and a TCP-connect mode are options) and takes observations from real calls: not reachable, 502, 503 and 504 mark dead; a success marks alive.
- A call goes to the first listed server believed alive, or to the first when none is. A call in flight is not moved.
- A direct DB Source binds its connection pool to one listed server; the pool is opened to the first server that connects and answers a validation query, and is rebuilt when the preferred server changes. Database servers are probed by connecting only.
- A call that could not reach its server is sent to the next listed server inside the same call; a call already in flight is not moved.
- Not covered, because no redundancy exists to choose from: the mail relay, the Webhook URL, the token endpoints an authorization server names, public cloud endpoints, and quvi's own storage database.

## 3. Why

Asking the site for infrastructure contradicts how quvi is deployed. Putting the belief in one component, fed by the single egress transport and the LLM transport, means a new external connection gains failover by resolving its address through it, not by writing a switch of its own. Priority order with fail-back keeps a call on a stable server, which round robin would not.

## 4. Consequences

- **`egress_transport.md`** — ET-I6, ET-I7, ET-I8 and ET-C4 state the selection rule, the belief rule, the direct DB Source rule and the probe keys.
- **`mcp_client.md`** — an MCP server's endpoint may list several servers; its session is per server, so moving to another server ends in the existing session-expired re-initialise.

## Appendix

### Changelog
- **2026-11-10** — Written.
