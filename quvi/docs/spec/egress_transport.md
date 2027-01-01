# Egress Transport (outbound toward customers) — Business Intent

> ID prefix: ET
> Related: ADR [`0019`](../adr/0019-single-egress-transport.md) (single egress transport on
>   java.net.http, two flags merged into one), built on the langqv absorption ADR `0018`.

## 1. Purpose / Why

quvi-data and quring's agent call HTTPS endpoints the customer provides: SQL Proxy (proxy transport gateway), in-network
LLM gateway/vLLM, MCP server, MCP OAuth, Webhook. In air-gap on-prem deployments their certificates come
from an in-house CA or are self-signed, so the JVM default trust list (cacerts) lacks the CA and the
TLS handshake fails (`PKIX path building failed`). The server is trusted; quvi-data lacks the material
(the in-house CA) to prove its identity. When outbound calls are spread over several HTTP
stacks, a policy set in one place ("skip verification" or "trust the CA") never reaches the others;
that is the root pain. This spec settles that customer-boundary outbound passes one TLS trust policy
(and, except the LLM's, one transport), where skip applies, and how hostname checks differ by stack.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| flag off | Default. Every egress endpoint is verified. |
| flag on | The deployment turned skip on (ET-C1); ET-I3 decides which endpoints are skipped. |

### Actions

| Action | Meaning |
|---|---|
| verify | Check the server certificate chain against the trust list (cacerts). |
| skip | Do not verify the server certificate chain: giving verification up, deliberately; the air-gap substitute for CA-import (ET-C3). |
| check hostname | Confirm the URL hostname matches the certificate's name. Separate from verify; self-signed certificates usually fail it too. |
| probe | Ask a listed server whether it is alive: any non-server-error HTTP answer, only 200 in `strict` mode, or a bare connection in `tcp` mode. |

### Other terms

- **egress**: outbound HTTP from quvi-data that crosses the external/customer boundary. Internal
  east-west traffic that ends inside the docker net or at quvi-data itself is not egress.
- **customer-boundary endpoint**: an HTTPS server inside customer infra: SQL Proxy, in-network LLM
  gateway/vLLM/vertex-endpoint, MCP server, MCP OAuth.
- **in-network LLM provider**: vLLM, in-house gateway, vertex-endpoint; hostnames no public CA issues for.
- **public-CA cloud provider**: claude, gpt, gemini, openrouter; public internet, public CA.

## 3. Invariants

#### ET-I1 · TLS trust for customer-boundary outbound is decided at one policy point
- **Applies to**: quvi-side egress (SQL Proxy, MCP, OAuth, a Pipeline's HTTP source) and the LLM path
- **Rule**: all share one trust decision and one trust-all implementation; no per-stack wiring.
- **Why**: a skip set in one stack never reaches another, so no consistent policy is possible;
  one point sets the customer-facing egress policy once.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `EgressTls#trustAllContext` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java`
- **Tests**: none
<!-- /generated -->

#### ET-I2 · Skip is switched on and off by one global flag
- **Applies to**: every deployment
- **Rule**: one environment-wide flag decides skip; the default is verify (flag off). There are no
  separate quvi-side and LLM-side flags, and one entry: the property `app.egress.insecure-tls`. Code
  never reads the environment for it; the env name only feeds that property through yml.
- **See**: ET-C1 (the flag)
- **Why**: one switch sets egress trust for a whole air-gap deployment. With two entries (a property
  for one call path, an env read for another) a deployment that cannot set env, such as a WAR on a
  WAS, could open one path and not the other.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `EgressTls#insecureEnabled` · `EgressTlsConfig` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: `EgressTlsSingleEntryTest`
<!-- /generated -->

#### ET-I3 · Skip applies only to in-network endpoints
- **Applies to**: one egress call
- **Evaluation**: first matching row, top to bottom

| # | Condition | skip |
|---|---|---|
| 1 | flag off | no |
| 2 | the target is a public-CA cloud provider | no, whatever the flag |
| 3 | the target is an in-network LLM provider | yes |
| 4 | the target is a quvi-side customer-boundary endpoint (SQL Proxy, MCP server, MCP OAuth, the deployment approval endpoint) | decide: yes, every such endpoint / yes, only when it is inside customer infra |
| 5 | otherwise | no |

- **Why**: skip gives verification up. A public-CA path can prove identity, so there is no reason
  to skip it, and the unverified range stays bounded for the day the air gap breaks. One flag
  acting differently by target is an intended asymmetry.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/AudioTranscriptionClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: `EndpointHealthProbeTlsTest` · `McpClientMetadataDocumentsTlsTest` · `McpEventClientWebhookTlsTest` · `WebhookSenderTlsTest`
<!-- /generated -->

#### ET-I4 · Skip is never a JVM-global trust-all
- **Applies to**: how skip is implemented
- **Rule**: no JVM-wide override of SSL trust. Skip is confined to the egress path.
- **Why**: a global override leaves every TLS connection of the JVM unverified (external calls
  included, where they exist), an uncontrollable range, and some stacks (reactor-netty) ignore it.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `EgressTls#trustAllContext` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java`
- **Tests**: none
<!-- /generated -->

#### ET-I5 · On java.net.http, skip does not turn hostname checks off
- **Applies to**: the java.net.http path with flag on
- **Rule**: with the chain skipped, a hostname that differs from the certificate's name still fails,
  so passing self-signed endpoints also needs check hostname off. That is only a JVM-wide system
  property, read once when the JDK loads the class, so turning it off reliably takes a deployment
  JVM argument; setting it at runtime is best-effort (the app sets it at startup when the flag is on,
  before any egress client exists, which is all a WAR without entrypoint can do).
- **See**: ET-C2 (the argument)
- **Why**: skip means different things per stack; without knowing it, "skip is on, why does it
  still fail" follows.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressTls#applyHostnameBestEffort`
- **Tests**: none
<!-- /generated -->

#### ET-I6 · An endpoint with several servers listed goes to the first one believed alive
- **Applies to**: every address quvi-data or quring's agent calls on its own initiative: the LLM address, the SQL Proxy address, an MCP server endpoint, the key address of the trusted token issuer, and the host of a direct DB Source (JDBC, and the BigQuery endpoint)
- **Rule**: an address field may list several servers, separated by commas or spaces, in priority order. quvi-data sends
  each call to the first listed server it believes alive; when it believes none is alive it still tries them in order,
  so a wrong belief never stops the service. quvi-data only chooses among the servers the operator listed and never adds
  one; the operator lists servers of one zone only. A field that lists one server behaves as it always did and is
  never probed. What identifies a server rather than reaches it (the resource named in an MCP token request, an
  issuer name) is always the first listed server.
- **Why**: a site may have no load balancer in front of its servers and may not be able to add one. quvi-data is
  deployed anywhere without asking for infrastructure, so the caller itself must reach a live server of a redundant
  pair when the other is down, for every kind of outside connection and not only for the one that asked first.

<!-- generated: spec-links — do not edit -->
- **Code**: `EndpointHealth#order` · `EndpointHealth#resolve` · `McpExternalIssuer#load` · `ProxyService#buildUrl` · `RemoteMcpServer#endpointCandidates` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpEndpoints.java`
- **Tests**: `DbSourceEndpointsTest` · `EndpointHealthTest` · `HttpMcpToolClientFailoverTest` · `ProxyServiceTest`
<!-- /generated -->

#### ET-I7 · A server is believed dead on a failed probe or a call that could not reach it
- **Applies to**: every server listed under ET-I6
- **Rule**: quvi-data probes each listed server periodically: an HTTP answer that is not a server error (5xx) is alive,
  and a server error, or no answer within 2 seconds, is dead. Many servers quvi-data calls have no health path (model
  providers, MCP servers, gateways a customer built) and answer 404 or 401, which proves the server is up; a site
  whose servers do expose one may require 200 instead. A server that does not speak HTTP (a database server) is probed by connecting only.
  A call that could not reach the server (connection refused, connect timeout, name not resolved) or was answered
  502, 503 or 504 also marks it dead; a call that succeeded marks it alive. A read timeout and every other status
  leave the belief as it is. A call that could not reach its server is sent again to the next listed server within
  the same call, whatever its method, because it never ran. A call already in flight when its server dies is not
  resumed on another server: a request fails or is retried by its own retry policy, and a stream ends with an error
  that leaves no connection behind.
- **Why**: only the answer "not reachable" says the server is gone; a slow answer means it is working, and moving
  that call elsewhere would run it twice. Resuming a half-sent stream cannot be made correct, so it is not tried.

<!-- generated: spec-links — do not edit -->
- **Code**: `EndpointHealth#call` · `EndpointHealth#observeFailure` · `EndpointHealth#observeStatus` · `EndpointHealth#probeAll`
- **Tests**: `BigQueryServiceBindingObservationTest` · `DbSourceBindingObservationTest` · `EgressHttpClientCappedObservationTest` · `EndpointHealthTest` · `HttpMcpToolClientFailoverTest`
<!-- /generated -->

#### ET-I8 · A direct DB Source is bound to one listed server and moves when that server is believed dead
- **Applies to**: a direct DB Source whose host lists several servers
- **Rule**: its connections are opened to the first listed server that accepts a connection and answers a validation
  query; a server that cannot be connected to is skipped and believed dead, and one that answers but rejects the
  connection (credentials, database name) is skipped without being believed dead. While it stays bound, a server listed before it that is
  believed alive again takes over for new work, and work already running is not moved. Being connectable does not
  prove a server can serve queries, so a standby that accepts connections but rejects queries is the operator's to
  list or not. A connection test tries every listed server and passes when one answers, naming those that did not.
- **Why**: a connection pool belongs to one server, so moving means opening a pool to the other, not redirecting
  calls. Taking the earlier-listed server back keeps a primary/standby pair in its intended roles.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService` · `ConnectionPoolCache#fingerprintOf` · `DbSourceEndpoints#bindingOf` · `DbSourceEndpoints#openFirst` · `JdbcTemplateResolver#createPool`
- **Tests**: `ConnectionPoolFailbackTest` · `DbSourceEndpointsTest` · `QueryGuardExecutePoolBindingTest`
<!-- /generated -->

## 4. Contracts

#### ET-C1 · The egress skip flag
- **When**: an egress client decides trust
- **If any**:
  - property `app.egress.insecure-tls` is `true`
  - (container) env `EGRESS_INSECURE_TLS` is `true`, which yml maps onto that property
    (`${EGRESS_INSECURE_TLS:false}`)
- **Then**: flag on; skip where ET-I3 allows, for quvi-side egress and in-network LLM providers alike
- **Otherwise**: flag off (any other value, or unset); verify
- **Also**: a deployment without env (WAR) gives the property itself: external yml, `-D` or
  `SPRING_APPLICATION_JSON`. The only places that read the environment directly are the start commands,
  `quvi-data/entrypoint.sh` and the entrypoint of `quvi-agent/Dockerfile`, which have to decide the JVM
  argument of ET-C2 before the JVM exists.
- **Why**: both sides read one decision (ET-I1) through one entry (ET-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressTls#insecureEnabled` · `EgressTlsConfig` · `quvi-agent/Dockerfile` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/egress/EgressTlsConfig.java` · `quvi-data/entrypoint.sh`
- **Tests**: `EgressTlsSingleEntryTest`
<!-- /generated -->

#### ET-C2 · Turning hostname checks off reliably
- **Applies to**: a deployment that must pass self-signed endpoints
- **Rule**: JVM argument `-Djdk.internal.httpclient.disableHostnameVerification=true`. Setting it at
  runtime is not guaranteed (ET-I5). The deployment key lives in the `/deploy-tuning` skill §5.
- **Why**: java.net.http reads the property once at class load.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressTls#applyHostnameBestEffort` · `quvi-data/entrypoint.sh`
- **Tests**: none
<!-- /generated -->

#### ET-C3 · CA-import is the alternative to skip
- **Applies to**: a deployment that wants verify kept on customer-boundary endpoints
- **Rule**: importing the customer's in-house CA into the JVM cacerts makes trust hold with
  verification kept and no code change, since every egress stack shares that cacerts. Its cost is
  obtaining certificates and operating rotation. Skip and CA-import are both options.
- **See**: §6 (PKI is not mandatory)
- **Why**: air-gap customers are not forced to run PKI.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java`
- **Tests**: none
<!-- /generated -->

#### ET-C4 · The failover probe keys
- **When**: a deployment tunes how listed servers are probed
- **If any**:
  - property `app.egress.failover.probe-interval-ms` (default 10 seconds), `probe-timeout-ms` (default 2 seconds)
  - property `app.egress.failover.probe-path` (default `/health`), `probe-mode` (`http` default: not a server error; `strict`: only 200; `tcp`: only connects)
  - (container) the matching `EGRESS_FAILOVER_*` env, which yml maps onto those properties
- **Then**: probe with these values
- **Otherwise**: the defaults; `strict` is for servers that expose a health path, `tcp` for a server that cannot be asked over HTTP
- **Why**: requiring 200 by default would make every server without a health path look dead for good.

<!-- generated: spec-links — do not edit -->
- **Code**: `EndpointHealthConfig` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/egress/EndpointHealthConfig.java`
- **Tests**: `EndpointHealthTest`
<!-- /generated -->

## 5. Intended asymmetries

#### ET-A2 · The LLM path keeps its own HTTP client pool, apart from the egress HTTP client
- **Applies to**: every LLM call, blocking and streaming
- **Rule**: LLM calls do not go through the egress HTTP client's blocking send helper. They use the LLM
  transport's own client pool, because streaming differs in shape from that helper and the blocking calls share
  the provider code with it. They share the one TLS trust policy (ET-I1): TLS converges, only the client and the
  call helper split.
- **Why**: rewriting streaming would touch the provider IP that the absorption chose to preserve
  (ADR 0018/0019).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Mandatory customer CA infra**: CA-import is offered, not forced on air-gap customers (hence skip).
- **Concrete outbound timeout, retry, proxy and connection-pool values**: operations/code.
- **Outside addresses with no redundancy to choose from**: the mail relay, the Webhook URL (it carries its own secret and
  names one outside service), the token endpoints an authorization server's metadata names, public cloud model and
  database endpoints, and quvi-data's own storage database. A site makes those redundant in front of quvi-data.
- **mTLS and client certificates**: skip covers *server* certificates only; quvi-data proving itself is
  separate (see `proxy.md`'s auth header rules).
- **Proxy transport/MCP wire contracts and auth schemes**: `proxy.md`, `mcp_client.md`. This spec
  covers only the transport/TLS layer beneath.

## Appendix

### Open questions

- **ET-I3 row 4 — does skip cover every quvi-side customer-boundary endpoint?** Option "every":
  SQL Proxy, MCP servers and MCP OAuth are customer-boundary by definition, so flag on skips them
  all. Option "only inside customer infra": an MCP server or OAuth endpoint on the public internet
  with a public CA is still verified, matching the cloud LLM rule. Today the code skips every
  quvi-side egress call when the flag is on.
