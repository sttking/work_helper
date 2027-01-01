# Every Action Observed: Full-Stack Agent Tracing with Cortex AI Gateway

**Source** Snowflake · 2026-10-19 · [original](https://www.snowflake.com/en/blog/engineering/cortex-ai-gateway-agent-tracing/) · Josh Reini, Sumit Das, Sumit Kumar, Ali Taha
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Observability becomes a property of the routing path: every model or MCP tool call through the gateway is logged server-side as an OpenTelemetry span, so no client can opt out or self-report.
- The gateway adopts the caller's traceparent and parents its inference span under the client's span, so app, coding-agent and gateway spans form one trace without the client changing.
- Cost attribution splits cache reads from fresh input and tags spend by client version; Snowflake reports about 50% early "dark spend" when reconciling its telemetry against provider bills.
