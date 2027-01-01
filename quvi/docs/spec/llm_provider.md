# LLM Provider (OpenAI family) — Business Intent

> ID prefix: LLM
> Related: `egress_transport.md`
>   (TLS trust, transport); ADR `0032` (why the core is extracted, not inherited; measured backends);
>   `orchestrator_adapter.md` (quring's self-run loop that calls these providers); `secret_at_rest.md`.

## 1. Purpose / Why

quring's agent (quring-agent) sends requests to several LLM providers through one abstraction. **vllm, vertex and openrouter**
speak the *OpenAI Chat Completions* wire (the OpenAI-compatible family), and **gpt** speaks OpenAI's
*Responses API*; they share how an operator URL is read and differ only in wire (claude and gemini are
outside this spec). Two things here caused incidents: URL assembly differed per provider, so one host
returned 404 under some (a bare host under `modelType=gpt` made every node 404), and the body builders
were ~90% duplicated, scattering vendor differences over two places. This spec settles the accepted URL
input forms, the common core versus real vendor differences (flavor), and how gpt uses the Responses API.

One part reaches past the OpenAI family: the **LLM call policy** (LLM-I12 to LLM-I15), which says which
failed calls are sent again, how long they wait and how many calls go out at once, for every provider
including claude and gemini. It is here because every provider's call passes the same transport. Under
concurrent use a provider answered 429 and, with retries off by default, that one refusal was the user's
failed answer; a fixed 30-second wait then made every retry arrive together. How much retrying a served LLM
tolerates differs per deployment, so the operator edits the policy and it takes effect without a restart.

The agent chooses the model by registration (LLM-I24 to LLM-I28): its deployment registers the providers and
models it pays for, a person's Groups only narrow them, and the person chooses among what is left. Several
providers stand at once, cloud and in-house side by side.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| normalize | Rewrite an operator URL into a standard endpoint by a URL mode (LLM-C1). |
| send | Send a request on a wire to an endpoint. |
| build | Assemble a request body. |
| carry | Put a field or header into a request. |
| omit | Leave a field out of a request. |
| echo | Put a response item back, unparsed and in its place, in the next request. |
| probe | Send a model one image to learn whether it accepts images. |
| record | Keep a probe's answer in process memory. |
| read | Answer from the record whether a model takes images, without waiting on the model. |
| return | Hand a parsed response to the caller as a normal response. |
| fail | Raise an error instead of a normal result. |
| signal compaction | Raise the context-overflow signal; the caller compacts and retries, as for other providers. |
| retry | Send a failed call again, after a wait. |
| wait | Hold a call, without failing it, until a concurrency slot is free. |
| register | Add, change or delete a provider or a model in the deployment's list, or make a model its default. |
| choose | Name, as a person, the model a conversation or the person's account answers with. |
| answer with | Send a turn's calls to a model. |
| seal | Encrypt a secret with the deployment's at-rest key before it is stored (SEC-I4). |

### Other terms

- **OpenAI-compatible provider**: a provider speaking the Chat Completions wire (`POST …/v1/chat/completions`,
  body with `messages`/`tools`/`response_format` …): vllm, vertex(-endpoint), openrouter.
- **gpt**: the provider speaking the Responses API wire (`POST …/v1/responses`, body with
  `instructions`/`input`/`tools`/`text` …), i.e. OpenAI itself. `gpt` and `openai` are the same provider;
  only the credentials key is `openai`.
- **reasoning item**: an output item of `type:"reasoning"` in a Responses API response. It carries the
  reasoning summary (`summary`) and the encrypted reasoning (`encrypted_content`).
- **thinking field**: the field beside `content` in which a Chat Completions response carries the model's thinking
  as plain text: `reasoning` or `reasoning_content`, depending on the server.
- **structured thinking sequence**: the list beside the thinking field in which OpenRouter carries the model's thinking
  as items (plain text with its signature, a summary, or encrypted thinking): `reasoning_details`.
- **common core**: the request body parts whose form is identical across the OpenAI-compatible family:
  message assembly, tools/tool_choice/parallel_tool_calls, response_format (json_schema), stream/stream_options, model.
- **flavor**: a real vendor difference inside the family. Its axis is "wire format plus the extension flags
  needed", not the label (gpt/vllm), because a provider label need not match the real backend 1:1 (LLM-A7).
- **bare host / `…/v1` / full endpoint**: the three common URL input forms: `https://h`, `https://h/v1`,
  `https://h/v1/chat/completions` or `…/v1/responses`.
- **error key**: what a failed LLM call is counted under for retrying: an HTTP status among 408, 425, 429 and
  500–599, `5xx` (a 5xx with no count of its own), `connection` (refused, reset, DNS failure or cut off
  mid-response) or `timeout` (connect, request, read or stream timeout).
- **LLM call policy**: the deployment's retry count per error key, the first and longest retry wait, and the
  concurrency cap. One per deployment, edited by System Admin.
- **registered model**: a model name on a registered provider — the provider holds the kind
  (`modelType`), the URL and the credentials; the model holds the name the request carries, the name people
  pick it by, and optionally its output cap and context window.
- **open model**: a registered model a person may choose: every registered model, unless some of
  the person's Groups name a model list — then only the models every such list allows.
- **default model**: the registered model a System Admin made the deployment's default, otherwise
  the first one registered. A person's default model is the deployment's when it is open to them, otherwise
  the first open model in the order registered.
- **account default model**: the open model a person keeps on their account for new conversations.

## 3. Invariants

#### LLM-I1 · An OpenAI-family URL converges to the provider's standard endpoint whatever its input form
- **Applies to**: the URL of a Chat Completions provider or gpt
- **Rule**: whether the operator enters a bare host, `…/v1` or a full endpoint, a Chat Completions
  provider sends to `…/v1/chat/completions` and gpt to `…/v1/responses`. Normalization is idempotent: a
  standard URL stays as it is.
- **See**: LLM-C1
- **Why**: operators had to remember how much URL each provider wanted, and a missed branch was POSTed
  as-is and returned 404, which happened. This takes that load to zero.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiUrlNormalizer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I2 · The end of an operator URL is read only as a base; the provider picks the wire
- **Applies to**: an operator URL ending in another wire's path
- **Rule**: a Chat Completions provider given `…/v1/responses` sends to `…/v1/chat/completions`, and gpt
  given `…/v1/chat/completions` sends to `…/v1/responses`.
- **Why**: one wrong segment must not take every node down, and switching provider needs no URL rewrite.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiUrlNormalizer.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I3 · The Chat Completions common core is built in one place
- **Applies to**: every Chat Completions request body
- **Rule**: one builder builds messages, tools, tool_choice, parallel_tool_calls, response_format and
  stream; nothing of it is duplicated per provider. A provider's builder is a thin delegation that adds
  only its own flavor.
- **Why**: ~90% duplication drifts, fixing one wire on one side only; the core, fixed once, fixes the family.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I4 · Providers differ only along the named flavor axes
- **Applies to**: differences between request bodies of the OpenAI-compatible family
- **Rule**: they are limited to four axes, and everything else is common: ① the output-token cap field
  name ② temperature versus reasoning_effort ③ how reasoning/thinking is controlled ④ auth scheme. Image is
  not an axis: the whole family carries the same `image_url` block, and the model, not the provider,
  decides whether it is accepted (LLM-I11).
- **Also**: Decoding Rules are not a flavor axis. They ride only on a vllm call whose model server has been found to
  run the decoding processor (DR-I3, DR-I9), as one opaque extra argument (DR-C1).
- **See**: LLM-C4
- **Why**: unnamed, new quirks pile up anywhere; with the boundary fixed, a new provider asks only "which axis".

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I5 · Convergence to chat/completions is limited to the Chat Completions wire
- **Applies to**: an endpoint derived from the operator base URL
- **Evaluation**: first matching row, top to bottom

| # | Condition | normalize |
|---|---|---|
| 1 | the call goes out on the Chat Completions wire | to `…/v1/chat/completions` |
| 2 | a vLLM model-metadata lookup | to its own `…/v1/models`, by the same base rule (LLM-C1) |
| 3 | otherwise | never to chat/completions (gpt's Responses API, claude, gemini) |

- **Why**: the operator's input reduces to a base, on which chat and metadata take their own paths: `…/v1`
  gives `/v1/chat/completions` and `/v1/models`, never `…/v1/v1/models`. Forcing chat/completions onto
  another wire breaks it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiUrlNormalizer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I6 · With several layers, provider choice and URL normalization apply only to the final effective value
- **Applies to**: a model setting that comes from more than one layer: the registered model, a node's own setting, the person's choice
- **Rule**: which layer a value came from changes no rule of this spec.
- **Why**: a value's origin is who decides; the wire is what goes out. Normalizing per layer copies the
  rule per layer and lets one copy drift. Deciding before merging sends a personally switched provider out
  with an earlier layer's URL rule, the 404 LLM-I1 prevents. A provider-switching value must bring its
  endpoint (the credential store knows auth, not addresses), and that pair can be checked only after merging.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmConfigFactory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/NodeLlmConfigFactory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I7 · Every gpt call goes out on the Responses API
- **Applies to**: every gpt call, with or without tools, streamed or not
- **Rule**: send on the Responses API. An OpenAI-compatible server that speaks only Chat Completions (a
  gateway, self-hosted) is attached as `modelType=vllm`.
- **Why**: some current OpenAI models refuse tool calling on Chat Completions, or accept it only with
  reasoning off, and the agent needs tools; every model OpenAI serves accepts Responses. A wire per
  model would make the agent chase model-name lists.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/LlmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I8 · gpt calls leave no conversation state on the server; reasoning continues through the history
- **Applies to**: every gpt request
- **Rule**:
  - the request carries `store:false` and the whole history every time
  - a request that sets an effort also lists `reasoning.encrypted_content` in `include`; the provider returns
    the encrypted reasoning only when asked
  - a response's output items (reasoning items' `encrypted_content`, an assistant message's `phase`)
    stay with that assistant turn in the order received and are echoed in place in the next request
  - a turn reloaded from a persisted conversation echoes them the same way, unless the turn that kept them
    masked something or the request goes to another model than the one that produced them; then it
    continues from text and tool calls alone
  - pitfall: moving reasoning items to the front or reordering them parts them from the items they
    preceded, and it is refused
- **Why**: the agent holds the history, so no server state is needed, and omitting `store` keeps the response
  at the provider for at least 30 days. As the server remembers nothing, the agent must send the encrypted
  reasoning back or reasoning breaks during the tool loop. The model also keeps earlier turns' reasoning
  while the history is only appended to, so a reloaded turn without its items is a changed prefix: the
  prompt cache misses from that message on and the model redoes the reasoning. Encrypted reasoning cannot
  be masked, so a turn that masked something carries only its masked text. It belongs to the model that
  produced it, and the node's model can change between turns.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviBotSessionStore` · `StoredMessages` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptResponseParser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/ResponsesOutputItems.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I9 · The operator's `headers` in a provider's key-file entry go on every request to that provider
- **Applies to**: every request to the provider (main call, stream, model list, token count); the one
  rule here that also reaches claude and gemini
- **Evaluation**: first matching row, top to bottom

| # | Condition | carry |
|---|---|---|
| 1 | the provider is vertex and the header is `Authorization` | the Google Cloud access token (LLM-A3) |
| 1a | the entry authenticates per request (LLM-I19) and the header is one that authentication sets | the per-request value |
| 2 | the client builds a header of the same name, compared case-insensitively | the operator value in its place |
| 3 | otherwise | the operator header |

- **Also**:
  - when the provider changes (a node's or the person's setting), carry only the new provider entry's
    headers. Pitfall: carrying the previous ones sends one gateway's key to another provider.
  - a header whose value is `{cache_key}` carries the request's cache routing key instead (LLM-I21).
- **Why**: a customer's in-house gateway before the LLM demands its own auth and tenant headers, named
  per deployment; official APIs switch account separation and beta features by header. The values are
  usually secret, so they sit in the credentials file.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/CustomHeaders.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/NodeLlmConfigFactory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I10 · A Chat Completions body passes the provider entry's `body` adjustment before it goes out
- **Applies to**: each top-level field of a Chat Completions body, for the main call and `/tokenize`
  alike, and of the decoding processor probe (DR-I9); never gpt, claude or gemini bodies
- **If all**:
  - the provider entry's `body` gives that field the value `null`
- **Then**: omit the field
- **Otherwise**: a field the entry gives another value is carried with that value, added or replaced
  whole (nested objects are not merged); a field the entry does not name is left as built
- **Also**: pitfall: an unadjusted `/tokenize` feeds the template other input than the main call, and
  the output-cap calculation drifts; an unadjusted probe can find a decoding processor that the main call, its
  `vllm_xargs` dropped by the entry, never reaches.
- **Why**: a gateway validating against the OpenAI schema refuses the whole request over vLLM extension
  fields the agent carries (`chat_template_kwargs` …), some not switchable by setting; one place to drop and
  replace beats a switch per field. Official APIs own the schema, so the agent carries nothing they refuse.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/BodyOverrides.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I11 · Whether a model accepts images is learned by sending it one image, not from the provider type
- **When**: a model is probed: the first time it is about to be shown an image
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the image request is refused with 400, 404, 413, 415 or 422 | refuses images |
| 2 | it fails for a reason unrelated to the image: timeout, 5xx, authentication, rate limit | nothing; probe again at the next image |
| 3 | it fails with any other status | decide: refuses images / nothing |
| 4 | otherwise | accepts images |

- **Also**: the answer lives in process memory only, keyed by provider type, URL and model name. Pitfall:
  the first probe blocks, so probe only where an image is actually shown; probing at every turn start
  makes image-less conversations wait one call on their first turn.
- **Why**: one vLLM or Vertex hosts vision and text-only models, and `--served-model-name` names models
  freely, so no name table can tell; model-list APIs rarely report input formats.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/LlmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ImageInputSupport.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I20 · Whether a model takes images is read without waiting; an unknown model reads as no and is probed in the background
- **Applies to**: a reader that must answer before anyone commits an image, such as offering image attachment
- **Evaluation**: first matching row, top to bottom

| # | Condition | Read | Probe |
|---|---|---|---|
| 1 | LLM-I11 has recorded an answer for the model | that answer | no |
| 2 | a probe of the model is already running | no | no |
| 3 | a probe of the model failed for a reason unrelated to the image less than a minute ago | no | no |
| 4 | otherwise | no | yes, in the background |

- **Also**: a reader that is about to show an image (LLM-I11) keeps its own rule and may block on the probe; the one
  minute is arbitrary (ADR xf47ps)
- **Why**: such a reader cannot wait on a model, and offering images on a guess turns a missing capability into a refusal
  after the person has attached them; one probe at a time and a minute's rest bound the cost of a model server that is
  down to one tiny call per minute and model.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/LlmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ImageInputSupport.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I21 · Requests of one conversation carry one cache routing key
- **Applies to**: every request an agent node sends
- **Rule**:
  - the key is one per conversation (`sessionId`), or one per turn (`workflowId`) when there is no conversation; every
    node of the conversation sends the same key
  - the key is a hash of that id, never the id itself
  - gpt sends it as `prompt_cache_key`
  - a header in the provider entry (LLM-I9) whose value is exactly `{cache_key}` carries it, on every provider whose
    requests go over HTTP; a request with no key carries no such header, never the placeholder itself
  - a request outside a node (a probe) carries no key
- **Why**: the conversation is sent append-only so its prefix stays cached (CV-I6), but a cache lives on one machine.
  With several vllm replicas behind a router, the next request of the same conversation can land on another replica and
  compute the whole prefix again; a router pins requests by a header (vLLM's router reads a session header), and the agent is
  the only one that knows which requests belong together. OpenAI routes by prefix alone unless given a key, and newer
  models match the cache more reliably with one. One key per conversation, not per node: the key only chooses the
  machine, and the provider still matches each node's own prefix. The id is internal and leaves the agent, so a hash keeps
  requests together without telling the provider which conversation it is. The header name differs per router, so the
  operator names it in the existing `headers` instead of a new field; a fixed value there would put every request on one
  machine.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/CustomHeaders.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I12 · A failed LLM call is retried as its error key says, and only if waiting can fix it
- **Applies to**: every LLM call a node makes, on every provider
- **Evaluation**: first matching row, top to bottom

| # | Condition | retry |
|---|---|---|
| 1 | the turn was cancelled, the input overflows the context window, or the provider answered 401 or 403 | no, whatever any count says |
| 2 | the provider answered 408, 425, 429 or 500–599 | up to the count of that status; a 5xx with no count of its own takes the `5xx` count; none set: no |
| 3 | the connection was refused, reset or cut off mid-response, or the host name did not resolve | up to the `connection` count |
| 4 | the call timed out (connect, request, read or stream) | up to the `timeout` count |
| 5 | otherwise | no |

- **Also**: row 5 covers any other status, a TLS certificate refusal and a failure outside the LLM call. The
  count compares with the retries this call has already made, so a 429 followed by a 503 stops at
  the 503's count. The wait before the n-th retry is the first wait doubled n−1 times, cut at the longest
  wait, then spread between its half and its whole. A provider's `Retry-After` (seconds or an HTTP date) is
  followed when longer, but never past the longest wait. A streamed call whose fragments already reached the
  person is not retried. The Gemini SDK path never sees `Retry-After`, so it waits by the doubling alone.
  Pitfall: a larger count makes the user wait that much longer on a 429 or 5xx; a timeout retry doubles the
  worst wait, which is why its product default is 0.
- **Why**: a 429 or 5xx under load passes if the call comes back later, and calls that failed together must not
  come back together, or they meet the same limit again. A wrong key, a wrong request or a cancelled turn fails
  the same way every time, and an overflow needs compaction (signal compaction), not repetition.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmErrorTaxonomy.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmRetryPolicy.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I13 · A call's retry policy is the deployment's; a call that must not wait may lower it
- **Applies to**: the retry counts and waits a call uses
- **Rule**: the LLM call policy holds a count per error key and the first and longest wait. A call that must not
  wait may carry its own count: it replaces the count of every key but `timeout` and only ever lowers `timeout`'s
  (0 = no retry for that call); it leaves the waits alone. Saving refuses a key of an error that is never retried
  (LLM-I12 row 1 and row 5) and values out of range: counts 0–10, first wait 0–60,000 ms, longest wait
  0–600,000 ms and not below the first, concurrency cap 0–1,000. A blank deployment count means that error
  is not retried. The product defaults:

  | Item | Default |
  |---|---|
  | 429 | 3 |
  | 408 | 1 |
  | 500, 502, 503, 504, `5xx` | 2 each |
  | `connection` | 2 |
  | `timeout` | 0 |
  | first wait · longest wait | 2,000 ms · 60,000 ms |
  | concurrency cap | 32 |

- **Also**: the retry is attached to tool-calling nodes; the other single-call nodes do not retry, since their
  failure lets the turn go on without their result.
- **Why**: how much retrying a served LLM tolerates is a property of that server, so it belongs to the
  deployment; an override exists for the call that must not wait.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmRetryOverride.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmRetryPolicy.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/LlmCallPolicyService.java`
- **Tests**: `VersionSettingsOnVersionAxisTest`
<!-- /generated -->

#### LLM-I14 · A changed LLM call policy takes effect without a restart
- **Applies to**: saving the LLM call policy
- **Rule**: every call reads the policy when it starts. An instance keeps what it read for at most 10
  seconds; saving clears it on the saving instance at once, and other instances follow within those 10
  seconds. The concurrency cap changes in place: calls already out finish, and new calls wait until fewer
  than the new cap are out. A call already retrying keeps the policy it started with. When the stored policy cannot be read, calls go
  on with the last policy read, or the product defaults.
- **Why**: the policy is tuned against a live server, so a restart per attempt would make tuning a deployment
  event; reading the store on every call would put a database read in front of every LLM call. A policy
  that cannot be read must not stop answers.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmCallGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/LlmCallPolicyService.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I15 · Concurrent LLM calls are capped per instance; calls over the cap wait
- **Applies to**: every LLM call leaving an instance
- **Rule**: the cap counts every provider, node and user of one instance together; 0 means no cap. A call
  over the cap waits, never fails, and a cancelled turn stops its wait. A slot is held for one HTTP exchange,
  a whole stream included, and never during a retry wait.
- **Why**: a burst of calls is what makes a provider answer 429; queueing them before they leave lowers the
  burst itself. Holding a slot through a retry wait would let waiting calls block the slots and lower
  throughput.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmCallGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiSdkDelegate.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I16 · A claude request asks for prompt caching: the fixed head always, the conversation as far as the next request carries it
- **Applies to**: every claude Messages API request built from a system prompt and messages, and every openrouter
  request to an Anthropic model (`anthropic/…`), which OpenRouter passes on in Anthropic's form
- **Evaluation**: first matching row, top to bottom — the conversation's breakpoint follows how far the next request
  carries this one as sent

| # | Condition | carry |
|---|---|---|
| 1 | the next request carries the whole conversation: a tool-loop call, whose turn stores its exchange as sent | the automatic conversation breakpoint, which follows the end of the conversation |
| 2 | the next turn carries only the earlier turns' exchanges and continues this turn's exchange rebuilt | a conversation breakpoint on the last assistant message of those exchanges; none when there are none |
| 3 | otherwise | no conversation breakpoint |

- **Also**: whatever the row, the system prompt goes as one text block that ends with a cache breakpoint (5-minute TTL);
  the tools render before it, so the two are cached together.
- **Why**: Anthropic caches only what a request asks for, so without a marker every step of a tool loop paid full price
  for the tools, system prompt and history it re-sends, and every session turn paid it again for the earlier turns it
  continues. The system breakpoint is a read point that survives whatever happens in the messages. What decides the
  conversation's breakpoint is whether the next request reads that prefix back, not whether the call carries tools: a
  one-shot call in a session is continued by the next turn too. A turn that rebuilds its own exchange never has its own
  prompt read back while the earlier exchanges are — a breakpoint after them is where the next turn's automatic
  lookback finds them. A tail nothing reads back would only pay the write premium (1.25×). The
  5-minute TTL is refreshed by every read; the 1-hour one costs a 2× write and pays only when turns are more than five
  minutes apart. Other model families behind openrouter cache on their own and do not get the fields.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I17 · A claude request carries only the fields the model's generation accepts
- **Applies to**: every claude Messages API request
- **Rule**:
  - an adaptive-only model (Opus 4.7 and later, Sonnet 5 and later, every Fable and Mythos) gets no temperature and
    never `budget_tokens`; a thinking budget **or** an effort turns thinking on as `adaptive`
  - any other model keeps its form: `budget_tokens` when a thinking budget is set, temperature when the call does not
    think
  - a call that thinks never forces a tool: a forced tool choice (`any`, a named tool) is sent as `auto`
  - a call thinks when the request turns thinking on, **or** the model thinks with thinking left out (Opus 5 and later,
    Sonnet 5 and later, every Fable and Mythos); Opus 4.7 and 4.8 do not
  - generations are read from the model id's family and version, so a later version of a family follows the rule of
    the versions before it; an id whose family or version cannot be read keeps the other models' form
- **Why**: each field outside its generation is refused with 400, so the whole call fails rather than one setting
  being ignored. A thinking call cannot be forced to a tool, so a forced choice would fail the call
  rather than force anything.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeModels.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I22 · A gemini request asks for thinking only in a way the model's generation takes
- **Applies to**: every gemini request (both paths) with no effort level, or effort none — thinking off when the
  thinking budget is 0
- **Rule**:
  - the first try is chosen by the model name's `gemini-<number>`: Gemini 3 and later never get a thinking budget of
    0 and get the lowest level instead — `MINIMAL` for Gemini 3 outside the pro models, `LOW` for Gemini 3 pro and
    for Gemini 4 and later; Gemini 2 and earlier, and a name that does not tell the generation, keep the budget of 0
  - when that request is refused with 400, it is sent once more at `LOW`. If that succeeds, every later off request
    for the same model (provider, address and name) goes out at `LOW` until the instance restarts; if it fails too,
    that failure is the call's and nothing is kept
  - only a 400 is retried this way — a context overflow and every other status follow LLM-I12 alone
  - a request that asks for thinking on without an effort level (a thinking budget above or below 0) carries no
    thinking budget for Gemini 4 and later: it turns thinking on and the model thinks at its own level
- **Why**: these generations cannot turn thinking off, and each refuses a different way of asking with 400:
  gemini-3.5-flash-lite and the 3.x pro models refuse the budget of 0 ("This model only works in thinking mode"),
  while the pro models and every Gemini 4 model refuse `MINIMAL`; `LOW` is taken by all of them (measured
  2026-12-01 on ten 3.x and 4 models). The whole call fails rather than the choice being ignored, so an operator who
  picks none gets no answer. The model list says only whether a model thinks, not which levels it takes, so the
  name gives a first try and the refusal corrects it — a new model needs no code change. The refusal is told by
  its status, not its wording: gemini-3.5-flash-lite refuses the budget with a bare "invalid argument". A 400 for
  another reason is sent twice, and the retry's failure keeps nothing, so no wrong level is learned.
  Gemini 4 refuses a thinking budget of any size (Vertex documentation), and a budget has no fixed match among the
  levels, so the size is dropped rather than guessed into a level.
  Pitfall: the chat still offers none for these models; it reaches them as the lowest level, not as off.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiThinkingConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiThinkingOff.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I23 · top-p and top-k go out only when a layer set them, and only to providers that take them
- **Applies to**: top-p and top-k, each on its own, of every LLM call after its layers are applied (LLM-I6)
- **Evaluation**: first matching row, top to bottom

| # | Condition | Carry |
|---|---|---|
| 1 | no layer set the value, **and** LLM-A5 does not fill it (a vllm family whose model recommends different sampling with reasoning off, on a request with reasoning off) | no |
| 2 | the provider is vllm, vertex, vertex-endpoint **or** openrouter | yes, as `top_p` / `top_k` |
| 3 | the provider is gemini (both paths) | yes, as `topP` / `topK` in the generation config |
| 4 | otherwise | no |

- **See**: LLM-A5 (the reasoning-off sampling of a vllm family)
- **Why**: they exist to tune open models one node at a time. With no value set,
  vLLM uses the model's own recommended sampling, which ships with the model and often sets top-k (Qwen3 recommends
  one), so a product default would replace the vendor's tuning on every deployment. The server cannot tell the
  model's recommendation for reasoning off from the one for reasoning on, so the family whose model card gives
  different values for off gets them from LLM-A5; they are still the vendor's values, not a product default.
  gpt has no top-k and its reasoning models refuse top-p; claude refuses sampling fields on the generations and
  calls LLM-I17 strips temperature from. The whole call fails with 400 rather than the value being ignored, so
  those providers never get them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmOverride.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/NodeLlmConfigFactory.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiSdkDelegate.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I19 · A provider entry may authenticate per request instead of with a fixed key
- **Applies to**: every request to gpt, claude or vllm (main call, stream, model list, token count, dictation)
  whose credentials entry names a per-request `type`; never vertex (LLM-A3), gemini or openrouter
- **Evaluation**: first matching row, top to bottom

| # | Condition | carry |
|---|---|---|
| 1 | the entry's `type` is `entra_id` (an Azure service principal) | a Bearer access token issued by client credentials for the entry's scope; one token per service principal per instance, reused until five minutes before it expires, then the next request issues a new one |
| 2 | the entry's `type` is `aws_sigv4` (AWS IAM credentials) | an AWS SigV4 signature over the host, the signing time and the session token when there is one, made again for every send including retries; region and signing name come from the request host unless the entry states them |
| 3 | otherwise | the entry's fixed key, as the client builds it |

- **Also**:
  - a token that cannot be issued fails the call before anything is sent to the LLM; a refusal from the token
    endpoint (400, 401, 403) is not retried
  - an entry whose required values are missing counts as an entry with no credentials
  - a changed entry reaches the next request (rotated STS credentials included, LLM-I26)
- **Why**: Azure has a built-in policy that disables key access, so a security-managed customer's key requests get
  401; Bedrock's long-term API keys are for exploration only and its short-term keys expire within 12 hours, while a
  fixed key is sent unchanged until someone replaces it. Both providers keep the gpt, claude and Chat Completions
  wire, so only the auth differs. Signing is done in the agent without a cloud SDK so an air-gapped install carries nothing
  new; a token per instance (not per call) because a client is built per call and would otherwise issue a token for
  every question.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/auth/AwsSigV4Signer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/auth/EntraTokenSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmHttpTransport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmCredentialsLoader.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I24 · On quring a turn answers with the model its conversation chose among the models open to its owner
- **Applies to**: the model a quring-agent conversation's turn answers with, read at every call
- **Evaluation**: first matching row, top to bottom

| # | Condition | answer with |
|---|---|---|
| 1 | no model is registered, **or** none is open to the conversation's owner | none — the turn fails, saying no model is open |
| 2 | the conversation chose a registered model open to its owner | that model |
| 3 | the conversation chose a registered model no longer open to its owner | the owner's default model |
| 4 | the conversation chose a model name the deployment did not register, and no Group of the owner names a model list | the default model's provider, carrying that name |
| 5 | otherwise | the owner's default model |

- **Also**:
  - a new conversation is opened with the model the person chose for it, otherwise with their account default
    model; an open conversation's choice changes only between turns and only by its owner (AGH-C15)
  - choosing a registered model that is not open to the chooser is refused — for a new conversation, an open
    one and the account default alike; a choice that has closed since it was made is kept, answers by row 3,
    and answers again once reopened
  - calls made for nobody in particular (web search, dictation) answer with the deployment's
    default model
  - Agent settings (QRG-I8) asks the person before it changes the deployment's default model
  - a Conversation Trigger's turn is a turn of its owner's conversation (PTG-I2) and answers by the rows above, so
    the work a trigger runs in a person's name (PID-I35) answers with that person's model; with no model open to
    them its turn fails as row 1 says
  - only a System Admin or a holder of `quring.llm.configure` (PID-I40) registers; each registration and each change of the LLM call policy is an Audit Log
    record of who changed which provider, model, default or policy — never the credentials
- **See**: AGH-C15 · LLM-I25 · LLM-I26 · QRG-I8
- **Why**: the deployment pays for each provider and holds its keys, so it decides what exists; a Group decides
  what its members may use (finance only on the in-house model) and can only take away; the person decides what
  answers their question. A choice that silently kept a closed model running would leak past the Group, and one
  that was dropped when closed would be lost when the model reopens. A name chosen without a registration rides
  the default provider as names did before registrations existed, unless a Group's list makes every model outside
  it closed.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### LLM-I25 · A registered provider's credentials are taken once, sealed, and never given back
- **Applies to**: the credentials of a provider quring's deployment registers
- **Rule**: credentials are one entry — a fixed key or a per-request authentication with its `headers` and `body`
  (LLM-I9, LLM-I10, LLM-I19) — given on the screen. The one other way in is the first start over an earlier quvi, which
  reads that quvi's key file once and seals its entries as the providers' credentials (LLM-I27); no environment variable
  carries one in, and once that start has finished no key file is read. They are sealed before they are stored and opened
  only to call that provider. No answer, Audit Log record or log line carries them: the screen is told only whether an
  entry is stored, its authentication kind and its header names. Saving a provider without credentials keeps the stored
  entry; giving one replaces it whole; removing it leaves the provider without credentials.
- **See**: SEC-I4 · LLM-I27
- **Why**: quring is administered from its screen, with no host file for an operator to place, so the key reaches it
  through the screen. A deployment that moves over from an earlier quvi would otherwise have its keys typed in again; the
  move reads the old file once, at the start where it is still there, and leaves nothing that reads it afterwards. Once
  stored, a key shown again is a key anyone at that screen can copy, and the header values of a gateway are usually its
  credentials as well.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### LLM-I26 · A changed registration reaches the next call without a restart; the deployment's settings carry none of it
- **Applies to**: quring's registered providers, models, default model, dictation model and web search choice
- **Rule**: every call reads the registration as the LLM call policy is read (LLM-I14): the saving instance uses a
  change at once and the others within 10 seconds, and a call already out finishes on what it started with. The
  deployment's settings (environment) name no provider, model, output cap, dictation model or web search — the System
  Admin registers them on the screen, and web search is off and dictation is not offered until then. With no model
  registered a turn fails saying that a System Admin registers one in Settings. A web search on a provider other than
  the language model's (WS-I3 row 3) calls a provider of that kind registered on the same screen, at the address and
  with the credentials registered there; it needs no setting of its own.
- **See**: LLM-I14 · LLM-I24 · LLM-I25
- **Why**: a key rotated or a model added must reach running conversations without a restart; the same LLM named in
  the environment and on the screen leaves nobody sure which one answers, and a value spread over environment
  variables cannot be changed or reviewed in one place. Only what truly differs per deployment (addresses, database,
  secrets) stays in the environment.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### LLM-I27 · The first start over an earlier quvi moves its settings once, completely, and never over what a person set
- **Applies to**: the first start of quring on the database of an earlier quvi — the LLM settings (a Universe's model: kind, address and name, from its active main version, else the Universe settings; the models a Universe let people choose, and for whom; a person's own model; the deployment row's context window, key file place and stored call policy; the dictation model; web search; the key file itself), the MCP Server registrations, each Universe's chat screen words
- **Evaluation**: the steps run in this order, each alone

| # | step | moves |
|---|---|---|
| 1 | LLM | each distinct provider (kind and address) and each distinct model on it, once, a Gemini model's name without the `/` it may start with (the earlier quvi called the model its address named, so the slash never showed; quring calls the name); the model of the Universe most people stood in as the default model; the key file's entry for a provider's kind sealed as that provider's credentials (LLM-I25); each model's call settings (LLM-I28) from the setting the Universe that used it had, saved with the model; a person's own model, or their Universe's when it is not the default, as their account default model — only when it was open to that person; the dictation model, web search and the call policy, when the deployment has chosen none; for a web search on a provider that no registered model uses, a provider of that kind at its public address with the file's entry |
| 2 | model lists | what each person could choose before (their Universe's model, or the default model when it has none, the models opened to the whole Universe and those opened to them by name) narrows what the registration would open to everyone: a Group's `MODEL_ALLOWED` list (PID-I31). A Universe whose people share one list gets it on the Group made for that Universe (PID-I33); people whose lists differ get one new Group per list, linked to the Universe and holding exactly those people, because a person who stood in two list-carrying Groups would be left with the models both allow. A person who could choose every registered model gets no list; a person none of whose earlier models could be registered can choose the default model alone, as in a Universe that has no model |
| 3 | MCP Servers | each enabled HTTP registration, by name and address and asking before writes; no credential, because a person's earlier consent belongs to the earlier quvi's OAuth client and each person signs in again (PID-I5); WEBHOOK, STDIO and switched-off registrations are counted and stay behind |
| 4 | screen words | each Universe's empty-screen heading, input hint and footnote in each language (CW-I22), into quring's own place for that Universe |
| 5 | chat surface floors | each Universe's floor for the spots quring has a screen for (SQL editor, SQL steps, result export, image attachment; CW-I13) as that Universe's floor on quring; a spot the earlier Universe left unset keeps its default |

- **Rule**:
  - a step that moved everything, or found nothing to move, is marked; once every step is marked the deployment is marked and nothing runs again, and the key file is not read again. A step that cannot finish — the earlier tables cannot be read, the registration cannot be read when the model lists are worked out, the key file is there but unreadable, a registered server cannot be reached yet, a Universe's Group is not made yet — is not marked and continues alone at the next start; what it moved stays and is not touched again, and a failing step neither stops the start nor the steps after it
  - what a person set on quring is never overwritten: when any provider was registered or changed by a person the LLM step and the model lists carry nothing, when any MCP Server was registered by a person the MCP step carries nothing, a screen word or a chat surface floor already there is kept, and a Group that already has a model list, or that a person deleted, is left as it is
  - a second start changes nothing; a Universe or registration made on the earlier quvi after the first start is not carried
  - the earlier tables are only read, and only for these settings; the secret of an MCP registration is never read
  - with no key file the providers are registered without credentials and a person gives them on the screen; the start finishes
  - only the instance holding the lease runs, the others do not wait, and the start is not held back
  - the log carries counts only — no value, name, id or secret — and the Audit Log one record per area of what it changed
- **Also**: not carried: parallel tool calls (no call asks for it), a person's own call settings beyond their model, a node's own model (quring has no such node), Prospector (a person sets up the `TURN_ENDED` trigger), the earlier Conversation Trigger limits (PTG-A4) and the floors of spots quring has no screen for. The earlier values stay in the earlier quvi's tables; the count of Universes that had Prospector or Trigger limits is logged by the Group first start (PID-A5)
- **See**: LLM-I24 · LLM-I25 · LLM-I26 · PID-A1 · PID-I31 · PID-I33 · PID-A5
- **Why**: a deployment that came with a model, a model list, a server and its screen words and answers "register one in Settings" has lost what its operator set, and a model an earlier list kept narrow would open to everyone the moment it is registered. A one-time move left to hand is forgotten in one deployment out of many, so the move is code that every deployment — one that quring was never deployed on before, and the test server — takes the same way; it reads the earlier tables once, like the earlier conversations (PID-A5), and the mark keeps it from depending on them afterwards. The guards keep a second start from undoing what an operator did on the screen, and the per-step marks let a deployment with one unreachable server still have its models.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/EarlierModelLists.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/ModelListsImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/QuviLlmSettings.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/QuviMcpServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/screentext/QuviScreenTexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/screentext/ScreenTextImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/ChatFloorsImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/EarlierSettingStep.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/EarlierSettingsFirstStart.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/QuviChatFloors.java`
- **Tests**: none
<!-- /generated -->
#### LLM-I28 · A registered model carries its own call settings, and a setting its model family does not take is not sent
- **Applies to**: the temperature, top-p, top-k, thinking budget, verbosity, effort and streaming of a model a System Admin registers on quring
- **Rule**:
  - each setting is optional on the model; a blank one is the product's own (temperature 0.1, thinking budget 0, streaming on, the rest none), so a model registered with none behaves as a model always did
  - a set value is saved with the model as a whole (the screen and a settings card alike); an edit that leaves a setting out clears it, and a card lists only the settings that change
  - a refused value is not saved: temperature outside 0 to 2, top-p not above 0 or above 1, top-k below 1, a thinking budget below -1, a verbosity outside low, medium, high, an effort outside none, low, medium, high
  - the model family's rules win over a set value (LLM-I17, LLM-I22, LLM-I23, LLM-A5, LLM-A8): a value the family or provider refuses is left out of the request and the call goes on without it, never failing for it
  - a conversation's own effort wins over the model's (AGH-C15)
  - a change reaches the next call without a restart (LLM-I26)
- **See**: LLM-I14 (the retry and concurrency policy is the deployment's, not a model's) · LLM-I17 · LLM-I22 · LLM-I23 · LLM-A5 · LLM-A8 · AGH-C15
- **Why**: an operator tuned the earlier quvi's calls one model at a time and a value they set must not vanish; the sampling of an open model is tuned per node, so the place for it is the model. There is no setting for calling several tools at once (no call asks for it), and the retry policy stays one deployment-wide setting.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/LlmModelsArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmModel.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmModels.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmRegistry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/ModelCallSettings.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I29 · A model's output cap left blank is not sent; a saved cap stays below the window; what could not be read is said
- **Applies to**: the output cap and the context window of a registered model, the request of every LLM call, and the line a refused call leaves in the conversation
- **Rule**:
  - a blank output cap is not filled with a product value: a request to gemini, gpt or an OpenAI-compatible provider carries no output-cap field and the model's own default stands. Claude's request cannot go without one, so it carries 32,768 — within what every current Claude model can write — and, like any cap, never more than the room the window leaves
  - a cap is refused at save, with the figures in the reason, when it is not below the context window entered on the same model, below the window the provider has already reported when none was entered, or above the output maximum the provider has already reported (gemini). Nothing is fetched to check; a figure not yet read is not compared
  - a context window left blank that cannot be read from the provider (the lookup failed, or the provider has no lookup) is said on the model in Settings, so the person types it. A gemini model the list has no entry for is asked for on its own before the lookup counts as failed; the connection test records the result
  - a call a provider refused as a wrong request (a 4xx other than 401, 403, 408 and 429) shows the provider's one-line reason beside the status; the body, the request and any key stay out of the conversation
  - the first start over an earlier quvi (LLM-I27) carries an earlier blank cap blank, and an earlier cap not below its window blank too, so the model is still registered
- **See**: LLM-I23 · LLM-I27 · LLM-I28
- **Why**: a product default sent to every model is wrong for some of them — a gateway's gemini model answered 400 to a cap of 19,988,070 against a maximum of 1,048,576, on every call, and the conversation said only "server error (400)" while the reason sat in a server log. The provider knows its model's own default and its own limits; the product knows neither, so it sends what a person stated and says what it could not read.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ProviderReason.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ProviderWindowCache.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/dto/LlmRequest.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmImport.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmRegistry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmSettingsOperations.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/loop/TurnFailures.java`
- **Tests**: none
<!-- /generated -->

#### LLM-I30 · A gemini API key provider calls each model by its registered name; its address names only the server
- **Applies to**: every call of a gemini provider that authenticates with an API key: an answer, streamed or not, a token count, a model lookup, dictation and web search
- **Rule**:
  - the address is accepted as a host, `…/v1beta` or a full `…/models/<model>:generateContent`; a model written in it is never the one called, the registered name takes its place. What stands before `/models/` is kept as written
  - each address of a list of servers is read by the same rule, so the next server is asked for the same model whatever form it is written in
  - one address and one key therefore serve any number of registered models
  - a server that answers the native model list with 404 or 405 is asked for `…/v1/models` instead
  - a registration saved earlier whose address names another model than its registered name is called by the registered name from then on. The registration is not rewritten; every start writes a warning naming the model, its provider and the model in the address, and a name the server does not have fails with the provider's own reason
- **Also**: a Service Account or server-account connection reads no address and has always called by name. Of the other kinds only vertex-endpoint is bound to what its address names, because a dedicated endpoint serves one deployment (LLM-A1); gpt, claude, vllm, openrouter and vertex carry the name in the request
- **See**: LLM-I24 · LLM-I29 · WS-I3 · AGH-I28
- **Why**: a gateway gives one key for many models and the name chooses among them. While the address chose, a second model registered under the provider was answered by the first with only a warning in the connection test, and every further model needed another provider with the key typed in again. Rewriting the earlier registrations to the model that used to answer would undo exactly the second models people had registered, and nothing stored tells those from a mistyped name, so a person decides from the warning.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiHttpDelegate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiUrls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llmsetting/LlmRegistryStartup.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/websearch/GeminiGoogleSearchBackend.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### LLM-C1 · URL normalization modes
- **Applies to**: the URL a request is sent to
- **Evaluation**: first matching row, top to bottom

| # | Condition | normalize |
|---|---|---|
| 1 | `modelType=vertex` (managed) | none (LLM-A2) |
| 2 | a vLLM context-window lookup (`max_model_len`) | model metadata mode: to `…/v1/models` |
| 3 | vertex-endpoint | suffix-ensure mode: append `/chat/completions` idempotently, never insert `/v1` (LLM-A1) |
| 4 | gpt | Responses mode: to `…/v1/responses` |
| 5 | otherwise | full mode (vllm, openrouter): to `…/v1/chat/completions` |

- **Also**:
  - full, model metadata and Responses mode share one base rule: they accept a bare host, `…/v1`,
    `…/v1/chat/completions`, `…/v1/responses` or the full path, drop a trailing slash and are idempotent
  - openrouter's API sits under `/api`, so a bare host does not converge; enter `…/api/v1` or the full path
  - vertex has no `/v1/models` and overrides the lookup to empty, so it never takes model metadata mode
- **Why**: these operators enter only a host or `…/v1`, so the system completes the path; a vertex
  endpoint is already a full path (LLM-A1).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiUrlNormalizer.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C2 · Callers reach the common core through one entry per provider
- **Applies to**: callers of a Chat Completions provider's builder
- **Rule**: every provider's builder has the same entry (a structured request, stream flag included). The
  body it returns is OpenAI-compatible JSON: the common core plus that provider's flavor.
- **See**: LLM-I3
- **Why**: callers stay independent of which flavor answers.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C3 · A tool call's `extra_content` is echoed as received
- **Applies to**: tool calls in Chat Completions responses, streamed or not
- **If all**:
  - the response's tool call carries `extra_content`
- **Then**: echo it, uninterpreted, on the same tool call in the next request
- **Otherwise**: the request has no such key either
- **Why**: where Gemini is exposed on the OpenAI wire (gateways, the Vertex openapi endpoint) its thought
  signature rides here, and Gemini 3 refuses a next step lacking it with 400. Preserving it on one path
  only kills the same model at step two depending on the stream setting.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiStreamAccumulator.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterResponseParser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmResponseParser.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C4 · Flavor values per label
- **Applies to**: Chat Completions bodies of vllm, vertex and openrouter
- **Rule**:

  | Axis | vllm | openrouter |
  |---|---|---|
  | ① token cap field | `max_tokens` | `max_tokens` |
  | ② temperature | always | omitted when effort is set |
  | ③ reasoning/thinking | by model family (LLM-A8); otherwise with effort: flat `reasoning_effort` plus `chat_template_kwargs.enable_thinking` and `thinking` set to effort ≠ none, without: only those two, from the thinking budget | flat `reasoning_effort` |
  | ④ auth scheme | none/custom | Bearer |

  vertex shares the vllm flavor (it inherits the same builder) and differs only in auth and URL, at its own level.
- **See**: LLM-I4, LLM-A4, LLM-A5
- **Why**: a new provider then answers only "which value on which axis".

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C5 · gpt request (Responses API)
- **Applies to**: every gpt request
- **Rule**:

  | agent side | Responses wire |
  |---|---|
  | system prompt | `instructions` |
  | user message | `message` in `input` (`input_text`; an image as `input_image` with a data URL) |
  | assistant text, tool calls | `message` (`output_text`), `function_call` (`call_id`, `name`, `arguments`); attached output items are echoed in order (LLM-I8), arguments from the history |
  | tool result | `function_call_output` (`call_id`, `output`) |
  | tools | `{type:"function", name, description, parameters, strict:false}` |
  | tool_choice | `auto`, `required`, `none`, `{type:"function", name}` |
  | output format | `text.format` = `{type:"json_schema", name, schema, strict:true}` |
  | output cap | `max_output_tokens` |
  | effort | `reasoning.effort` only when set; never `reasoning.summary` (it may require organization verification) |
  | temperature | only when set and effort is absent or none |
  | verbosity | `text.verbosity` only when set |
  | state | `store:false` |
  | include | `["reasoning.encrypted_content"]` only when an effort is set (LLM-I8) |
  | auth | `Authorization: Bearer` only when there is a key |

- **Why**: tools are pinned to `strict:false` to keep argument shapes the same as on Chat Completions;
  omitted, the Responses API tries to make the schema strict, and optional arguments then arrive filled with null.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ToolChoiceMappers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C6 · How a gpt response is read
- **Applies to**: every gpt response, streamed or not
- **Evaluation**: first matching row, top to bottom

| # | Condition | return |
|---|---|---|
| 1 | context overflow (`context_length_exceeded`, "exceeds the context window") | no; signal compaction |
| 2 | `status:"failed"`, a stream `response.failed` or `error` event, or a stream cut off with no terminal event | no; fail, and what arrived so far is not returned |
| 3 | a `refusal` | the refusal text as the answer, not an empty answer; end reason content filter |
| 4 | `status:"incomplete"` with `incomplete_details.reason` `max_output_tokens` | the answer; end reason length |
| 5 | `status:"incomplete"` with reason `content_filter` | the answer; end reason content filter |
| 6 | otherwise | the answer |

- **Also**: `output_text` of a `message` is the answer, a `function_call` is a tool call (its id is
  `call_id`), and the reasoning item's `summary[].text` is thinking. An incomplete (`status:"incomplete"`)
  `function_call` is never returned as a call to execute.
- **Why**: a partial response returned as normal reads as a finished one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmErrorTaxonomy.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptResponseParser.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C7 · gpt stream
- **Applies to**: a streamed gpt call
- **Rule**: delta events flow only as fragments. The final response is the response object the
  terminal event (`response.completed`, `response.incomplete`) carries, read as in LLM-C6.
- **Why**: one reading keeps streamed and non-streamed answers identical.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptStreamAccumulator.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C8 · A claude tool loop sends the model's thinking block back as received
- **Applies to**: a claude request whose assistant message made tool calls and carries a thinking signature or
  redacted thinking, in the tool loop being run (after the last user message), for a response streamed or not
- **Rule**: the assistant turn goes out with `{"type":"thinking","thinking":…,"signature":…}` as its first content
  block, then every `{"type":"redacted_thinking","data":…}` block in the order received, ahead of the text and
  `tool_use` blocks, with the thinking text, signature and data exactly as the response gave them
- **Otherwise**: an assistant turn with neither, and every assistant turn of an earlier turn, goes out with no
  thinking block
- **Why**: with thinking on, the Messages API refuses the next step of a tool loop that lacks the unmodified
  thinking block, or loses the reasoning continuity. Reasoning the provider flagged comes only as encrypted
  `redacted_thinking`, with no text or signature, so a response may carry no other thinking block. An earlier turn's block is not required, and its text may have been
  masked on the way back into the prompt, which no longer matches its signature and is refused with 400.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeResponseParser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/claude/ClaudeStreamAccumulator.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C9 · A Chat Completions assistant message echoes its thinking under the field it came in
- **Applies to**: every assistant message in a Chat Completions request, of the turn being run and of earlier
  turns, for a response streamed or not
- **If all**:
  - the response that produced the message carried non-empty text in a thinking field
- **Then**: echo that text on the same assistant message in every later request, under the same field name
- **Otherwise**: the message carries neither thinking field, so a server that sends no thinking gets the body it got before
- **See**: LLM-C3, LLM-C8
- **Why**: servers differ in what they require, so the echo covers the widest requirement and leaves the rest to the
  model. DeepSeek refuses a request with tools with 400 when any earlier turn's thinking is missing. vLLM hands the
  text to the chat template, which decides how much to draw: Qwen draws every turn by default and only the current
  tool loop with `preserve_thinking` off, and draws an empty thinking slot where none was sent. A template that
  ignores the field draws nothing, so the echo costs it no tokens. The field name is echoed as received because
  servers read only their own: vLLM reads `reasoning`, DeepSeek reads `reasoning_content`. Unlike claude (LLM-C8)
  there is no signature, so thinking that was masked on its way back into the prompt is still accepted.

<!-- generated: spec-links — do not edit -->
- **Code**: `StoredMessages` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiStreamAccumulator.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterResponseParser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmResponseParser.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C10 · A Chat Completions assistant message echoes its structured thinking unchanged
- **Applies to**: every assistant message in a Chat Completions request, for a response streamed or not
- **If all**:
  - the response that produced the message carried a structured thinking sequence
  - the message is not a masked copy of an earlier turn that masked something
- **Then**: echo the sequence on the same assistant message in every later request, unchanged in order and content,
  beside the thinking text of LLM-C9; a sequence that arrived in stream pieces is echoed as the items the pieces make up
- **Otherwise**: the message carries no structured thinking sequence; the thinking text of LLM-C9 still goes
- **See**: LLM-C9
- **Why**: OpenRouter passes the sequence back to the original model, signatures and encrypted thinking included, and
  recommends it over plain text for models that sign or encrypt their thinking. A signature verifies only the text the
  model produced, so a reordered, edited or masked sequence is refused; encrypted thinking cannot be masked at all.
  The masked copy of a turn that masked something therefore drops the sequence and keeps only the masked plain text.
  A turn that masked nothing has a masked copy equal to what was sent, so the sequence stays and the next turn sends
  the same prefix.

<!-- generated: spec-links — do not edit -->
- **Code**: `StoredMessages` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiStreamAccumulator.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterResponseParser.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmResponseParser.java`
- **Tests**: none
<!-- /generated -->

#### LLM-C11 · A gemini model turn echoes its content as received
- **Applies to**: every model turn in a gemini request, of the turn being run and of earlier turns, on either path
  (HTTP or SDK)
- **If all**:
  - the response that produced the turn carried its content (thought parts with their signatures, text, function
    calls)
  - the turn is not a masked copy of an earlier turn that masked something
- **Then**: send that content in the turn's place, unchanged; a content kept from either path is sent on either path
- **Otherwise**: the turn is rebuilt from its thinking, text and function calls
- **See**: LLM-I8
- **Why**: a thought signature binds the parts the model produced, and gemini asks for it back exactly as received to
  keep its reasoning across turns; a rebuilt turn differs from what was sent, so the prompt cache misses from it. The
  content holds the turn's text and arguments as the model wrote them, which a mask would have to change, so a turn
  that masked something is rebuilt from its masked copy.

<!-- generated: spec-links — do not edit -->
- **Code**: `StoredMessages` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gemini/GeminiSdkDelegate.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### LLM-A1 · vertex-endpoint does not take full normalization
- **Applies to**: a vertex-endpoint base URL
- **Rule**: the base is a dedicated endpoint DNS (`…/v1beta1/…/endpoints/{id}`), and inserting `/v1`
  breaks it, so it takes suffix-ensure mode (LLM-C1 row 3). The same "normalization" taking different
  modes per target is deliberate.
- **See**: LLM-I5
- **Why**: for a full-path base the system cannot know where `/v1` belongs.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A2 · vertex managed is outside normalization
- **Applies to**: `modelType=vertex` (managed)
- **Rule**: it ignores the URL and assembles its endpoints/openapi path itself from location and project.
- **Why**: the operator enters no URL, so there is no input form to accept.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A3 · vertex authenticates with a Service Account key file, or with the server's own account when its entry says so
- **Applies to**: every vertex call
- **Evaluation**: first matching row, top to bottom

| # | Condition | carry |
|---|---|---|
| 1 | the entry's `type` is `adc` **and** it names `project` | a Bearer token issued from the server's own account (ADC, Application Default Credentials: the GCE metadata server, Workload Identity or `GOOGLE_APPLICATION_CREDENTIALS`), with the entry's `project` in the URL |
| 2 | the entry names `json_key_file` | a Bearer token issued from that Service Account key file, with the key file's `project_id` in the URL |
| 3 | otherwise | nothing; the entry counts as having no credentials |

- **Also**:
  - every row ends as a one-hour access token carried as Bearer; only issuance differs, not the wire.
  - the server's account is consulted only through row 1. No entry and no missing or unreadable key file falls
    back to it, and there is no deployment switch: the choice is the entry's, like choosing an API key or a key file.
  - the project is never discovered from the metadata server.
  - gemini's entry takes the same `adc` form for its Vertex AI path (gemini is otherwise outside this spec).
- **Why**: the agent mostly runs outside GCP (customer on-prem) where only a key file works, so an entry that does not
  say `adc` behaves as before. A customer whose security governance forbids key files on servers attaches a
  service account to the VM instead; for the agent that is one more way to issue the same token, so it is a form of
  the provider entry, not a deployment setting. The project is stated because there is no key file to read it
  from, and asking the metadata server would make the URL depend on where the agent runs. Pitfall: falling back to
  the server's account when a key file is missing silently picks up whatever account the host has.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/auth/ApplicationDefaultCredentials.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/config/LlmCredentialsLoader.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexCredentialsProvider.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A4 · Auth scheme (④) lives at the client level, not in the common builder
- **Applies to**: flavor axis ④
- **Rule**: it is a flavor axis but a header and transport choice, not body, so the common builder does not build it.
- **Why**: different duties: the builder owns the wire body, the client owns auth, URL and TLS.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/openrouter/OpenRouterClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A5 · vllm carries temperature even with effort, and states the thinking switch alongside effort
- **Applies to**: vllm requests with effort set, for models outside the families of LLM-A8
- **Rule**: for gpt and openrouter effort replaces temperature (gpt keeps it when effort is none); vllm
  carries both, and effort wins over the thinking budget. One exception: when no layer set temperature (the
  product default is in use) and the request makes the model reason (LLM-A8: the family always reasons, or
  the level is not off), vllm leaves temperature out so the server uses the model's own recommended sampling.
  A family that reasons by default (Qwen4, Solar Open, and those whose "on, no level" in LLM-A8 sends
  nothing: DeepSeek-V4, Kimi K3, Nemotron Nano v2, Hunyuan-A13B, Hunyuan Hy4) counts as reasoning when nothing
  is sent. A family whose model
  recommends different sampling with reasoning off (Qwen4: temperature 0.7, top-p 0.8, top-k 20, presence
  penalty 1.5) gets those values when off, each only where no layer set one. vertex always carries it.
- **Why**: open models behind vllm take temperature even while reasoning. The product default (0.1) is near
  greedy, and reasoning models loop on near-greedy sampling until the output cap runs out (Qwen3 forbids greedy
  decoding in thinking mode); a value someone chose still goes out unchanged. `reasoning_effort` reaches
  models that read it as a template variable (Solar and others), and the Qwen family, which reads only
  `enable_thinking`, gets the same on/off even on vLLM versions that do not derive `enable_thinking` from
  effort. Pitfall: folding the two fields into one silently drops one model family's reasoning control.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A6 · Only gpt defends tool-argument serialization with `"{}"`
- **Applies to**: tool-call arguments that fail to serialize
- **Rule**: gpt carries `"{}"`; the Chat Completions flavor fails.
- **Why**: a vendor-specific defense against a failure observed on the gpt path, not generalized to the family.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/OpenAiChatRequestBuilder.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A7 · Label is not backend
- **Applies to**: the `modelType` label
- **Rule**: `modelType=vllm` is not 1:1 with the backend: a non-vLLM OpenAI-compatible gateway (Vertex AI
  MaaS gateway and others) speaking Chat Completions is attached as vllm. A flavor is read by the wire
  extensions needed, not the label. Conversely, `modelType=gpt` names only Responses API endpoints (LLM-I7).
- **Why**: several backends sit on the same OpenAI-compatible wire (ADR 0032).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/LlmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/gpt/GptClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

#### LLM-A8 · vllm sends the reasoning level in the fields the model family reads, chosen by model name
- **Applies to**: vllm requests (not vertex); the first family whose name pattern the model name contains
  wins. When the name matches none, the model's `root` from the vLLM model list — recorded whenever that list
  was fetched for the context window — is read the same way; otherwise the default row
- **Rule**: the operator's level is effort when set; otherwise a thinking budget of 0 means off, above 0
  means on at the model's own level, below 0 means send nothing. Each family gets only the fields below
  (`ctk` = `chat_template_kwargs`, `effort` = flat `reasoning_effort`; "—" = nothing).

  | Family (name has) | off / none | low | medium | high | on, no level |
  |---|---|---|---|---|---|
  | always-reasoning checkpoints (`thinking` as a name part) | — | — | — | — | — |
  | gpt-oss | effort low | low | medium | high | — |
  | GLM-5.3 | effort low | low | high | high | — |
  | GLM-5.2 | ctk switch off | switch on + effort high | same | same | switch on |
  | Qwen3.8 | ctk switch off | switch on + effort low | + medium | + xhigh | switch on |
  | Qwen4 (`qwen4`, `qwen-4`) | ctk `reasoning_effort` off | ctk `reasoning_effort` low | high | xhigh | high |
  | DeepSeek-V4 | effort none | low | high | xhigh | — |
  | Kimi K3 | effort none | low | high | max | — |
  | Mistral Small 4, Medium 3.5 | effort none | high | high | high | high |
  | Solar Open | effort low | high | high | high | high |
  | Solar Pro 4 (also `solar-4-pro`) | — | effort low | medium | high | medium |
  | MiniMax-M3 | ctk `thinking_mode` disabled | enabled | enabled | enabled | enabled |
  | Kanana-2 | ctk `thinking_mode` no_think | think | think | think | think |
  | HyperCLOVA X (`hyperclova`, `hcx`) | ctk `skip_reasoning` true | `force_reasoning` true, `skip_reasoning` false | same | same | same |
  | Nemotron Nano v2 (`nemotron-nano-…b-v2`) | `/no_think` first in the system prompt | — | — | — | — |
  | Hunyuan-A13B | `/no_think` before every user message | — | — | — | — |
  | Hunyuan Hy3 (`hy3`) | — (off by default) | effort low | high | high | high |
  | Hunyuan Hy4 (`hy4`) | ctk `reasoning_effort` no_think | effort high | high | high | — |
  | Command A (`command-a`) | ctk `reasoning` false | true | true | true | true |
  | default | ctk switch off (+ effort none when chosen) | switch on + effort as chosen | same | same | switch on |

  The "ctk switch" is `enable_thinking` and `thinking` together, with the same value. A prompt flag goes on
  every user message, not only the last, so the next request repeats the earlier turns exactly.
- **Why**: the same setting reads opposite ways per family, and a value or key a model does not expect fails
  quietly or loudly. A template refuses an effort it does not list with 400 (gpt-oss none, Qwen3.8 high,
  DeepSeek-V4.1 medium, Kimi K3 medium). GLM-5.3 always reasons and reads anything but low and high, none
  included, as max. Solar Open reads low as off and no value or none as on. vLLM drops a template key the
  template does not read, but the reasoning parser still reads `enable_thinking`: when the parser and the
  template disagree, the reasoning leaks into the answer or the whole answer lands in reasoning (Kimi
  K2-Thinking, Qwen3 Thinking-2507 with the switch off; DeepSeek-V3.1, which reads only `thinking`, with
  `enable_thinking` on). So the default row states both switch names with one value — `enable_thinking` for
  the Qwen3, EXAONE 4, K-EXAONE, A.X K, Gemma 4, GLM-4.x to 5.1, Granite 4.2 and Nemotron 3 families and
  `thinking` for DeepSeek-V3.1/V3.2, Kimi K2.5/K2.6, Granite 3.2 and Holo2 — and always-reasoning checkpoints
  get no switch at all. The name is read because nothing else on the wire tells the family; `root` covers a
  served name that hides it (`--served-model-name llm`), and only when the name says nothing — a name that
  matches is the operator's own word. A request before the first list fetch, a `root` that is a bare local
  path, or a provider without a model list (gateways) gets the default row, and the operator's provider `body` adjustment (LLM-I10) still applies
  last. vertex keeps `enable_thinking` alone because whether its gateway takes the rest is unverified.
  Nemotron Nano v2 and Hunyuan-A13B read no request field for reasoning, only a flag in the prompt; Hy4 takes
  `no_think` only as a template value, which top-level `reasoning_effort` cannot carry (vLLM accepts seven
  values), and refuses none, low and medium.
  Qwen4's encoder takes off, low, high and xhigh and nothing else, reasons at high when given nothing, and
  refuses `enable_thinking` that contradicts the effort; its server parser reads off only from the template
  value, so every level goes there and the switch is never sent.
  Pitfall: a model whose server runs a parser that disagrees with its template (EXAONE 4.0 under the
  `deepseek_r1` parser) still splits wrongly — that is the server's setting, not the request.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/ModelRoots.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmReasoningFamily.java` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vllm/VllmRequestBuilder.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Merging the gpt body into the common core**: Responses items differ in structure; only the URL base
  rule is shared (LLM-I1, LLM-I2).
- **claude and gemini**: their wire is not OpenAI Chat Completions, so they are outside this family. The LLM
  call policy (LLM-I12 to LLM-I15) and how a gemini address is read (LLM-I30) are the exceptions.
- **Chat Completions response parsing**: the representation (vLLM's, as is) and the reasoning-field
  fallback have converged and are managed separately; the `extra_content` echo is LLM-C3, gpt responses LLM-C6.
- **Egress TLS and transport policy**: `egress_transport.md`, ADR 0019.
- **Secret storage and the at-rest key**: `secret_at_rest.md`.
- **What a Group narrows and who sets it**: `quring_identity.md`; this spec only reads the models a person's
  Groups leave open (LLM-I24).

## Appendix

### Open questions

- **LLM-I11 row 3 — does a status in neither list (e.g. 405, 409) mean the model refuses images?**
  "refuses images": only the named unrelated failures are asked again. "nothing": only the five statuses
  mean refusal. Today the code records nothing for any status outside the five. A 413 or a 400 that
  reads as context overflow is a refusal by row 1.
