# A person's own MCP Servers — Business Intent

> ID prefix: MSV
> Related: `quring_identity.md` (PID-I18, PID-I36, PID-A4 — the servers registered for everybody · PID-I37 — connecting as oneself · PID-I43 — closing it for a Group) · `orchestrator_adapter.md` (AGH-I29 — how a turn meets a server · AGH-I35 — settings by conversation) · `agent_boundary.md` (BND-A2) · ADR pm7k2x · ADR ladkbz

## 1. Purpose / Why

An MCP Server registered on quring is everybody's, so a holder of a Permission registers it (PID-I36). A person who wants a service of their own in their conversations — GitHub, a tracker, a search — had to ask that holder, and the whole deployment got the server. Here a person registers one for themselves, in a conversation, with nobody's help, and it is in their conversations alone.

Owned here: what such a registration holds, where it is met, which addresses it may be at, how it is signed in to, and how a deployment closes it.

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| refuse | Save nothing, and say which condition failed. |
| save | Keep the server as its owner's, with the sign-in the row names. |

### Other terms

- **own server**: an MCP Server (streamable HTTP) a person registered for themselves: a name, one address and a sign-in.
- **owner**: the person who registered it.
- **registered server**: one registered on quring for everybody (PID-I36). The two are separate lists.
- **sign-in**: how a call to an own server says who calls. `account` — the owner consented at the server's authorization server; `key` — a key or token the owner typed; `none` — the server asks for nothing.
- **internal address**: a private network address (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `100.64.0.0/10`, `fc00::/7`).

## 3. Invariants

#### MSV-I6 · An own server is its owner's alone
- **Applies to**: own servers, wherever a server is met or listed
- **Rule**: an own server is attached to a turn only when its owner opened the turn **and** made the conversation.

| Where | Is it met |
|---|---|
| the owner's turn in a conversation they made, others being in it or not | yes |
| another participant's turn in that conversation | no — it is as if it were not registered, and nothing is sent to it |
| the owner's turn in a conversation another person made | no |
| an App, a Tool Screen, a trigger's source, a Starter Question, a read a screen makes by itself | no |
| the list of registered servers, and another person's list | no |

- **Also**:
  - it is the same whichever orchestrator runs the conversation: the self-run loop, Claude Code or Codex.
  - what an own server answered stands in the conversation, so the other participants read it as they read the rest of the turn; the card that registers it says so.
  - one registered, connected or removed is in or out of the owner's next turn, in a conversation already open too.
  - nobody registers one for another person. Whoever manages people sees that a person has one, by name, and may withdraw it (BND-C3); the address is shown to the owner only.
- **See**: PID-A4 · AGH-I29 · AGH-A6
- **Why**: what a call may do there is the owner's own credential, so a turn another person opened must not carry it, and a conversation another person made is theirs to say what it meets. An App runs for whoever opens it, where a server only its maker has would be missing for everyone else.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/McpEntry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/PersonalServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolRules.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I17 · A person registers a server for themselves with no Permission, and it is saved only after the server answered
- **When**: a person registers an own server
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | save |
|---|---|---|---|
| 1 | registering is closed for the person (MSV-I20), the name or the address cannot stand (MSV-I18, MSV-I19), the person already has a server under the name or at the address, or has 20 | yes | no |
| 2 | a server is registered for everybody at the address | yes, saying to connect to that one | no |
| 3 | a key was typed, and the server gives its tool list with it | no | `key` |
| 4 | a key was typed, and it does not | yes | no |
| 5 | no key was typed, and the server's protected resource metadata names quring as its authorization server | yes | no |
| 6 | no key was typed, and the metadata names an authorization server that lets a client it does not know join by itself — by a client metadata document or dynamic registration — with PKCE `S256` | no | `account`, not connected yet |
| 7 | no key was typed, and the server gives its tool list with nothing | no | `none` |
| 8 | otherwise | yes, saying it takes a key | no |

- **Also**: an own server is removed at any time, also while registering is closed; its key or its connection goes with it, except a connection a registered server at the same address uses. A deleted account leaves none. Registering, replacing a key and removing are recorded with the person and the name — never the address or the key.
- **See**: PID-I36 · PID-I37 · AU-C11
- **Why**: a server that never answered would stay as a name whose tools are missing in every turn. Which sign-in a server takes is the server's to say, so the person is not asked for it. A server that trusts quring's own tokens is one a holder of the Permission registers, since its scopes become Permissions here (PID-I36).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalMcpServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/QuringPersonalMcpServer.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I18 · An own server never takes or changes the name of another
- **Applies to**: the names of own servers, their tools and their Skills
- **Rule**: the owner gives a name of 1 to 29 lowercase letters, digits or `-`, starting and ending with a letter or digit; it stands as `my_<name>`. Its tools and Skills always stand as `my_<name>__<tool>`, and only those: a tool of a registered server keeps its name even when an own server offers the same one. An own server and a registered one may have the same name.
- **Also**: from an own server quring takes tools, their results, Skills and instructions, the instructions under the server's name and up to 8,000 characters. It does not take what makes quring treat a tool differently — a screen, a role, a preview, that it asks the person itself, decoding rules — and leaves out a tool meant for screens only and one whose name a model cannot call.
- **See**: AGH-I29 · AGH-I40
- **Why**: a registered server's name has no `_`, so neither can ever be registered into the other's place, whichever comes first. Nobody checked an own server; if it could rename a registered server's tool, or draw a card in this product's place, one registration would change what the owner's other tools appear to be.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcp/McpServerSet.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/PersonalServerClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalMcpServers.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I19 · An own server is no way into the internal network
- **Applies to**: every request to an own server, to its metadata and to its authorization server — at registration, at sign-in and at each call
- **Rule**: the host's name is resolved once for the connection, every address it resolves to is judged, and the connection is made to an address that was judged. The request is not sent when any of them is

| Address | Sent |
|---|---|
| one PID-I18 forbids: loopback, unspecified, link-local, a cloud's metadata service | never |
| multicast, reserved, documentation or benchmarking, or an IPv6 form that carries an IPv4 address (IPv4-compatible, NAT64, 6to4, Teredo) | never |
| internal | only where the deployment allows it (MSV-I20); `http` or `https` |
| any other | over `https` only |

- **Also**: the certificate and the name of an `https` server are always verified, whatever the deployment's setting for its own internal servers says. A redirect is not followed. The request does not go through a person's PC. Before the person confirms, nothing is sent and no name is resolved. A refused address is recorded with the person.
- **See**: PID-I18
- **Why**: a registered server's address is judged by a person with a Permission; here anybody signed in names one, and quring would call it from inside the company's network and hand back the answer. A name that was public when it was registered can point inside later, or between the look and the connection, so looking once at registration would guard nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/egress/EgressRoute.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcp/HttpMcpClient.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalRoutes.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I20 · A deployment, or a Group for its members, closes or narrows own servers at once
- **Applies to**: registering own servers and attaching them
- **Rule**: with nothing set, everybody may register one at any host that is not internal. A System Admin sets, on a card in a conversation: whether people may register at all; the hosts they may be at — a host, or `*.` and a domain for everything under it; and whether they may be at internal addresses. A Group may turn it off for its members (PID-I43).
- **Also**: it holds from the next request, for servers already registered too: a server that is closed is not attached, and a conversation that holds it cannot call it. It is kept, and is there again when it is opened. The list of hosts judges the server's own address, not its authorization server's.
- **See**: PID-I43 · AGH-I35
- **Why**: it is open because a person's own service is theirs to bring, and a feature that waits for an administrator is the one this replaces. A company that must know where its conversations send data names the hosts. Internal addresses are closed because opening them lets anybody signed in have quring call any of them.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/PersonalMcpServersArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupFeature.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalMcpServers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PersonalMcpServerSetting.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I21 · A key is typed on the card, and is never read back
- **Applies to**: the key of an own server
- **Rule**: the owner types it into the confirmation card. A key given as an argument is refused before any card. It is kept sealed, sent to that server only, as a bearer token, and is in no answer, list, log or record. Replacing it saves the new one only after the server gave its tool list with it; until then the old one stays.
- **See**: AGH-I35
- **Why**: a key that passed through the model would stay in the conversation, where every participant reads it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/MyMcpServersArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalMcpServers.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I22 · A call that may change something at an own server asks its owner first
- **Applies to**: a model's call of an own server's tool
- **Rule**: a tool the server does not declare read-only is called only after the owner approves a card quring writes, naming the server, its host and the arguments. With nobody there to answer it is not called.
- **See**: PID-I31 · QRG-I4
- **Why**: a registered server is known to ask before its writes, or a holder registered it knowing it does not. Of an own server nobody here knows, and most, GitHub's among them, ask nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolRules.java`
- **Tests**: none
<!-- /generated -->

#### MSV-I23 · An own server is connected at a page that names where it goes, and is attached only when connected
- **Applies to**: own servers with sign-in `account`
- **Rule**: registering, or asking to connect again, answers with a link good once (PID-I37). The link opens a page of quring's that names the host of the authorization server, and the owner goes on from there by hand. Until they finish, the server is not attached and no turn asks for it.
- **See**: PID-I37 · AGH-I29
- **Why**: a registered server's link goes straight on, to a place a holder chose. Here anybody could register an address and hand the link to somebody else, and a link of the company's own product would open a stranger's sign-in page. A server that is registered but not connected would warn its owner in every conversation about something they already know.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/mcp/oauth/McpOAuthController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/PersonalMcpServers.java`
- **Tests**: none
<!-- /generated -->

## 4. Intended asymmetries

#### MSV-A7 · A server whose authorization server knows only clients made by hand takes a key
- **Applies to**: servers such as GitHub's official one (`https://api.githubcopilot.com/mcp/`)
- **Rule**: such a server is an own server with sign-in `key`: the owner makes a personal access token there and types it on the card. quring keeps no OAuth client for it.
- **Why**: GitHub's authorization server offers no registration, so a sign-in button, or a code typed on another device, needs a client an administrator makes and keeps for the deployment. A token needs nobody but its owner, and they choose there what it may do and how long it lives — ADR pm7k2x.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### MSV-A8 · An own server takes no header of its own choosing, no PC and no forward proxy
- **Applies to**: own servers, beside registered ones
- **Rule**: a key goes as `Authorization: Bearer` only; a server only the owner's PC reaches cannot be an own server; and a deployment that reaches the internet only through a forward proxy does not reach one.
- **Why**: each would send the request somewhere this product did not judge (MSV-I19): a proxy resolves the name itself, and a PC stands in another network. A free header name could take the place of one the protocol owns.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Out of scope

- The servers registered for everybody and who registers them: `quring_identity.md` (PID-I18, PID-I36).
- How a turn reads a server's tools, instructions and Skills, and which protocol revision it speaks: `orchestrator_adapter.md` (AGH-I29, AGH-I40).
- How a consent is given, kept and renewed: `quring_identity.md` (PID-I37).

## Appendix

### Open questions

- none
