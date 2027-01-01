# Deployment — Business Intent

> ID prefix: DEP
> Related: `../../README.md` §"어디에 배포되는가", `data_layer.md`, `config_binding.md`, `secret_at_rest.md`,
>   `egress_transport.md`, ADR `0004` · `0006` · `0025` · `0104`.

## 1. Purpose / Why

quvi is not one SaaS but a **product delivered to heterogeneous customers**: internet, registry, SSH,
Docker and air-gap differ, and we cannot reach their environments. So this spec fixes **"what must be
true where we cannot see"** before "how to install".

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| migrating | HTTP is open and startup migration (old data into the new shape) runs. |
| shutting down | shutdown has begun. |

### Actions

| Action | Meaning |
|---|---|
| tag | Put a version tag on the source point that passed staging. |
| ship | Build an artifact from a tag and send it to a deployment server through a channel. |
| refuse | Answer a request with `503` and `Retry-After`. |
| serve | Handle a request. |
| verify | Check an outbound TLS server certificate. |
| skip | Do not verify. |
| start | Bring quvi up on a deployment server. |
| show | Put text on a screen for the person looking at it. |

### Other terms

- **deployment server**: a host, ours or a customer's, where quvi runs. Not reachable from this repo.
- **channel**: one path from the source to a deployment server (DEP-C1).
- **staging**: where quvi is served and verified before shipping. One per site.
- **process**: one running quvi-data, named by the pair of its instance id (DEP-D15) and a boot id drawn anew at each
  start. An owner recorded anywhere is this pair.
- **coordination table**: a table in the shared DB through which processes agree with one another: who is alive,
  who holds what, what changed, what is sent to whom.
- **K1 authoritative state**: wrong if lost or if it differs between processes; lives in the shared DB.
- **K2 derived cache**: rebuilt from the DB; a process drops its copy when the cache's generation number changes.
- **K3 live handle**: cannot leave the process holding it (a running turn, an open connection); the DB records which
  process holds it, and others reach it by a message to that process.
- **K4 per-instance state**: correct only per process (pool, log ring); needs no device, only a stated reason.

## 3. Invariants

### What reaches a deployment server

#### DEP-D1 · A deployment server involves only three things
- **Applies to**: every deployment server
- **Rule**: the built image (or jar/war), that server's compose and its `.env`. The last two normally
  differ from what is committed here; this repo's compose is a reference shape, not a copy. The repository
  root's Maven aggregator only lets the services (quvi-data, web_quvi, quring-agent, quring-web) build together; it is part of no artifact.
  The example wire messages in `contracts/fixtures/` are the only thing the units share: `quring-agent` and `quring-web` each read the same examples in their own tests (no shared code or schema, no module dependency), and only the test stage of their Dockerfiles copies them in.
  The desktop app's shell (`quvi-desktop/`, Electron) is a unit of its own and no image: `.github/workflows/quvi-desktop.yml` typechecks, tests and bundles it only when `quvi-desktop/` changes, nothing builds an image from it, and its release — the `native-v*` tag that builds and publishes the installers — is control-plane's, not this repository's.
  The vLLM plugin (`quvllm-plugin/`, a Python wheel) is another: no image and no Maven module, installed with `pip install --no-index --no-deps` on an air-gapped GPU server, versioned by its own `__version__` (it follows vLLM, an explicit exception to the one product version) and released by its own tag `quvllm-v<version>` — never a `v*` tag, which is the product's. `.github/workflows/quvllm-plugin.yml` tests it only when `quvllm-plugin/` changes and `quvllm-plugin-release.yml` publishes the wheel and `SHA256SUMS` as that tag's Release assets.
- **Why**: port, resource limits, profile and secrets differ per site, so a fault there is first
  suspected as env/compose mismatch or stale image, not code regression.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/Dockerfile` · `quvi-data/entrypoint.sh`
- **Tests**: none
<!-- /generated -->

#### DEP-D2 · There is one source of truth
- **Applies to**: every channel
- **Rule**: all channels come from the same source; only artifact shape and transport differ. Code
  never forks per channel.
- **Why**: with per-channel code, "what did the customer get" has no answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/workflows/release.yml` · `QuviApplication` · `script/deploy/war.sh`
- **Tests**: `WarChannelBuildsCommittedSourceTest`
<!-- /generated -->

#### DEP-D3 · An image fetches nothing from outside while running
- **Applies to**: every image
- **Rule**: dependencies and front-end libraries are in the image: no front-end CDN, and no DuckDB extension is
  loaded at run time.
- **Why**: many deployments are air-gapped; anything fetched at run time fails startup or silently
  loses a feature.

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/images.json`
- **Tests**: none
<!-- /generated -->

#### DEP-D21 · quring runs from its own reference compose, and the customer compose does not know it
- **Applies to**: `docker-compose.quring.yml` and `docker-compose.yml`
- **Rule**: quring-agent and quring-web run from `docker-compose.quring.yml`, a reference shape in the same sense as
  `docker-compose.yml` (DEP-D1) and written the same way: one image tag for both images that stops startup when empty,
  a settings reference block at the top, the names of the secret keys in `x-secrets`, and every value that differs per
  deployment a `${KEY:-default}` placeholder. No deployment's address, person id or password is written in it. Neither
  file reads the other, and changing one changes nothing in the other; quring file names its own compose project,
  so the two share no volume or service even when started from the same directory. They differ in what they run:

| | `docker-compose.yml` | `docker-compose.quring.yml` |
|---|---|---|
| Services that always run | quvi-data | quring-agent, quring-web |
| What the browser attaches to | web_quvi (`with-web`) | quring-web; quring-agent opens no host port (DEP-D20) |
| DB | the site's | the database of the quvi-data beside it, whose people it signs in with their second factors, login sessions and display settings (PID-A1) and whose person-owned custom context it uses (ACC-A8); without those tables of quvi-data's quring-agent does not start |
| At-rest key | optional (SEC-I7) | required; the same key as the quvi-data beside it once that holds one, and quvi-data takes it only after the move (DEP-D24) |
| Issuer address | — | required: quring's public address; without it quring-agent does not start (PID-I1) |
| Data tools | quvi-data itself | the MCP Servers an admin registers on quring (AGH-I29, PID-I36) — a quvi-data run from `docker-compose.yml` among them, reached by its MCP address; quring file names no server, so a first server is registered by the first admin after quring starts, and with none registered a conversation has no MCP tools |
| Session workspace | a volume on quvi-data | a volume on quring-agent |
| Remote servers' sources | — | optional: the reach file and the customer-domain settings directory, each mounted read-only, the certificate issuer's address and the list of trusted git organisations (RD-C8); one left empty is that feature off. The address the remote servers MCP Server is registered at, when it is not the compose file's own. One present and malformed stops quring-agent's start |
| nginx (`with-nginx`) backend | web_quvi | quring-web; its conf is the deployment server's, as in DEP-D10 |

- **Also**:
  - **Cutover check — an `.env` kept as it is reads the same on quring.** A deployment that moves from web_quvi and
    quvi-data to quring in place keeps its `.env`, so quring file reads each login and screen-language setting
    under the name web_quvi and quvi-data read it by when its own name is not set: the new name, then the old one, then the
    default (`QUVI_UI_LANGUAGE`·`QUVI_DEFAULT_UI_LANGUAGE`, `QUVI_PASSWORD_LOGIN_ENABLED`, `WEB_QUVI_SIGNUP_ENABLED`,
    `QUVI_AUTH_LOGIN_PAUSE_*`, `QUVI_AUTH_SECOND_FACTOR_*`, `QUVI_SIGNUP_CODE_DEFAULT_VALIDITY_DAYS`, `QUVI_OIDC_*`). The idle
    time and the concurrent login limit were never in `.env`: quring reads the operator's saved value from the database
    (PID-I9). A setting with no counterpart on quring is read by no one — the cutover lists it, so an operator does not
    find a control that never moves (the per-IP failure limit of web_quvi's login form is one).
  - **Cutover check — the attachment files of earlier conversations are not carried.** quring's session workspace
    is its own volume, empty at the first start, and quring file does not mount quvi-data's. The earlier conversations
    arrive with their attachment chips (PID-A5); a follow-up on one finds no such file in the workspace, which is what any
    conversation past the workspace's retention already shows. Only conversations active within that retention before the
    cutover are affected, and the operator has nothing to copy or mount.
- **See**: DEP-D10 · DEP-D20
- **Why**: a fleet tool deploys from a stored copy of the repository's file and accepts only the keys that file reads
  as `${KEY}`, so quring's shape has to live in the repository with every per-deployment knob open as a
  placeholder; copying it by hand from a server drops what that server lacked. Customer deployments run from
  `docker-compose.yml`, so quring must not reach them through it.

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.quring.yml` · `quvi-agent/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D24 · The at-rest key enters quvi-data after the move to quring, never with it
- **Applies to**: a deployment that runs quring beside a quvi-data that holds no at-rest key, and the change that gives that quvi-data one
- **Rule**:
  - The move needs no key in quvi-data. quring opens the second-factor secrets and recovery code keys a keyless quvi-data stored in the clear (PID-I10), so quvi-data keeps running without a key through the move.
  - Giving quvi-data a key is a change of its own, made after going back to the old screen is given up and announced beforehand. The key is then quring's, with the same value and rotated on both sides together (PID-I10, SEC-I6).
  - That change replaces quvi-data's signing key (MSF-IA7), and the old one is not kept to open what it signed. Every access and refresh token and every client registration of outside MCP clients stops opening, so each person reconnects once, and every result-file link and notification-response link already sent stops opening, so each is asked for again.
  - After the move, a second factor enrolled or re-enrolled on quring is sealed, and a quvi-data without the key cannot open it: that person cannot pass the second factor on the old screen until quvi-data holds quring's key, which brings the invalidation above. Going back is therefore complete only for people who enrolled before the move.
- **See**: MSF-IA7 · PID-I10 · SEC-I7
- **Why**: a key set at the move would cut every outside MCP client and every seven-day link for the sake of a way back that does not need it, and a move that puts quring's issuer on the address MCP clients already hold asks them to reconnect on its own. A signing key kept beside the new one would stay as a credential nobody can delete, because a client registration never expires; the cost of one announced reconnect is smaller than a key held forever.

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.quring.yml` · `docker-compose.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D25 · A quring deployment without web_quvi runs quvi-data that trusts quring's issuer, and the front routes the two apart
- **Applies to**: a deployment that serves quring from one public address with quvi-data beside it and no web_quvi, and the front of that address
- **Rule**:
  - it runs four things: the database, quvi-data, quring-agent and quring-web. quvi-data starts first and migrates the one database, and quring-agent starts only on the tables that migration made (DEP-D21)
  - quvi-data's MCP surface is on, and its public base address is the address the front serves the surface at. quvi-data accepts quring as its trusted external issuer (MSF-IA10): the issuer is quring's public address, written exactly as quring's own issuer setting is; the keys are read from quring's key document; the person is the token's subject; a person with no row is refused, because only quring makes accounts (AR-I30); the algorithm is quring's, RS256. The surface's address (`/mcp/data`) is the audience quring's registration of it asks for
  - no person consents at quvi-data's own authorization server, because the consent screen is web_quvi's and this deployment has none. A registration of quvi-data on quring (PID-I36) is therefore one that trusts quring, called with a token quring mints, and the scope its metadata declares is a Permission no built-in role holds: an Access Admin gives it to the Custom Roles whose people may use quvi-data's tools (PID-I17)
  - the at-rest key is the same on quvi-data and quring-agent from the first start; there is no earlier keyless quvi-data to protect (DEP-D24)
  - the front sends quvi-data's MCP paths and its protected-resource metadata paths to quvi-data and every other path to quring-web (DEP-D20). It never sends quvi-data its authorization paths: `/oauth/*` and the authorization-server metadata belong to quring, whose issuer is the only one the surface advertises. The address a client holds for the surface and the address registered on quring are the same string
- **See**: DEP-D20 · DEP-D21 · DEP-D24 · MSF-IA10 · PID-I36
- **Why**: quvi-data's own sign-in and consent live in web_quvi, so a deployment that does not run it has no place for a person to consent there; trusting quring's issuer moves identity to the one sign-in the deployment has, and quvi-data still reads the person's roles at every call (PID-C1). Routing by path keeps the one public address from giving two servers the same authorization paths, which would send a client to the wrong issuer.

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.quring.yml` · `docker-compose.yml`
- **Tests**: none
<!-- /generated -->

### Shipping order

#### DEP-D4 · Staging verification comes before shipping to a customer
- **Applies to**: every customer shipment
- **Rule**: serve and verify on staging, tag the point that passed, then ship that tag. **The tag
  records the verification; it is not promoted**: the channel builds again from the tag, so the bytes
  that ran on staging are not the bytes shipped.
- **Why**: channel shapes differ, so the same bytes cannot move; the source point is fixed instead.

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/workflows/release.yml` · `script/deploy/war.sh`
- **Tests**: none
<!-- /generated -->

### Runtime shape

#### DEP-D5 · Only quvi-data must run
- **Applies to**: the containers of a deployment
- **Rule**:
  - web_quvi (screens) and nginx (SSL reverse proxy) are optional.
- **Why**: quvi-data alone, with a customer portal consuming only the API, is a normal shape.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DEP-D6 · Browsers attach only to web_quvi, and web_quvi does not attach to the DB
- **Applies to**: hops from the browser
- **Rule**: web_quvi is a client of quvi-data: browser → web_quvi → quvi-data. Only quvi-data receives DB
  coordinates.
- **Why**: exactly one application connects to the canonical store (DL-I13).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DEP-D7 · The browser channel knob takes the same value in both services
- **Applies to**: `QUVI_CHAT_ENABLED` (browser channel on/off)
- **Rule**: web_quvi and quvi-data get the same value.
- **Why**: the screen is web_quvi's and the records live in quvi-data, so one side on shows the screen
  while saving and reading fail.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D22 · quvi-data calls no LLM
- **Applies to**: every quvi-data deployment
- **Rule**:
  - quvi-data starts and serves with no LLM configured, and no LLM call leaves it.
  - its MCP surfaces offer no tool that runs an LLM (MSF-I14).
  - work that needs an LLM is the agent's, not quvi-data's: reading finished turns for Suggestions, the Starter Question
    harvest, and writing a Document's name and description. quvi-data keeps what that work reads and writes: a refresh
    reconciles a Document Query, so its Documents stand and retire, and a Document nobody has written waits unwritten
    instead of failing.
  - reading finished turns for Detection does not run.
  - a write's approval asks with the write breakdown alone (QB-C12).
- **See**: MSF-I14 · DOC-I18
- **Why**: the data surface is a deterministic tool surface. The agent loop, and the work that reads a person's turns,
  belong to the agent that holds those turns and the person's model, whether quring-agent or an outside agent; that agent
  reads the schema, writes the SQL and runs it through these tools.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#ask` · `DocumentIndexService#refresh` · `McpServer#instructionsOf`
- **Tests**: `McpDataSurfaceWithoutLlmBootTest`
<!-- /generated -->

### Multiple instances

#### DEP-D8 · Authoritative mutable state lives only in the one shared DB
- **Applies to**: state across servers
- **Rule**: a VM's local files are caches rebuilt from the DB or request/session-lifetime temporary
  files. "Mutable state held only in that file, unrecoverable if lost" holds only the two kinds of file DEP-A7
  names and the sign-ins DEP-A8 names. **There is no shared object store.** New cross-server state defaults to the shared DB.
- **See**: DEP-A7 · DEP-A8
- **Why**: we cannot choose the customer's L/B or shared storage. One DB dump is a consistent
  snapshot, which also closes backup for everything but those files and sign-ins.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionWorkspaceService`
- **Tests**: `SemanticCacheTtlTest`
<!-- /generated -->

#### DEP-D9 · The HA mode does not change this classification
- **Applies to**: active/active and active/standby
- **Rule**: neither mode changes DEP-D8.
- **Why**: all authoritative state is in the shared DB, so failover overlap does not split it.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionWorkspaceService` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D15 · An operator-set instance id is unique per instance and stable across restarts
- **Applies to**: `QUVI_INSTANCE_ID` (`quvi.instance-id`)
- **Rule**: when set, each quvi-data instance gets its own name that stays the same across restart and container
  recreation (a name the operator assigns per host or slot, never the container id). Startup then ends at once the
  work its name left running before the process came up (CV-I13, TI-I92). Two instances given the same name end each other's
  live work whenever one starts. Unset, the instance falls back to its host name or a new id per boot: owners are still
  recorded, but only the time-based sweep cleans up.
- **Why**: in a container the host name is the container id, which changes on every recreation, and several processes
  on one host share one host name; neither tells "my previous process" apart, so only a name the operator vouches for
  may skip the time check.

<!-- generated: spec-links — do not edit -->
- **Code**: `InstanceIdProvider#isExplicit` · `OrphanedRunSweeper#sweep` · `docker-compose.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D26 · Of two quring-agent instances on one DB, one opens new turns and only the deployment moves that place
- **Applies to**: quring-agent with `QUVI_AGENT_INSTANCE_ADDRESS` set; without it the instance is alone, always opens
  turns and never reads the place
- **Rule**:
  - one DB row names the instance that opens new turns; both read it each time a trigger, a wait, a report to a default
    chat or a continuation is about to open one. The place is held by the instance's name (DEP-D15), so a restart keeps it.
  - the place moves only by `POST /internal/instance/activate` on the instance that is to hold it. A dead holder is not
    replaced by itself. On a DB where none ever held it, the first instance to start takes it.
  - an instance that lost the place finishes the turns it runs and the PC calls it took, those of the other's turns
    too (RD-A10). `GET /internal/instance` says how many of each are left, how many conversations have work of the
    orchestrator's own that will open a turn there by itself when it ends, and whether it can be stopped: with none of
    the three left. It never cuts a turn by itself, and nothing
    in it assumes the drain is short: it may last hours. How long to wait is the deployment's.
  - the same answer's `handover` says whether two may be switched at all: each knows its own address, and the
    conversations' containers are shared. A deployment replaces in place, cutting the turns, unless both say yes.
  - a stopping instance leaves its registry row to the stale limit, so its turns are continued (AGH-I21b) only after its
    process is gone.
  - the path answers only to its own secret, never one given to another service, and is absent (404) when none is set.
- **Why**: a turn has no length limit, so a deployment that recreates the one container cuts every running turn. Two
  instances that both opened turns would run the same conversation twice. Moving the place by itself on a missed
  heartbeat would do that whenever the DB is slow, so a person or the deployment decides.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/coordination/AgentSweep.java` · `quvi-agent/src/main/java/com/daquv/quviagent/coordination/InstanceRegistry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/coordination/InstanceRole.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/InstanceController.java`
- **Tests**: none
<!-- /generated -->

#### DEP-D27 · Two quvi-data instances on one DB serve at once, and each says what it still does
- **Applies to**: more than one quvi-data instance on one database, each with its own name (DEP-D15)
- **Rule**:
  - all of them answer requests and may run any background job; there is no active one. What must run once is held by a
    lease (DEP-D16) or by the row that names the process that runs it, never by there being one process.
  - the front keeps a session on one instance (DEP-A3) and sends it to another only when that one does not answer.
  - `GET /v3/internal/instance` says how many requests this instance is answering, open notification streams left out, how
    many jobs it holds, and `drained`: neither is left. A job counts whether a lease holds it or a row or a register that names
    its process: a Pipeline run and a retrieval auto-tune job, waiting ones included, a Query Guard cycle, and a scheduled
    Code Mapping or Column Profile collection hold no lease. A deployment takes an instance out of the front first and
    stops it when it is drained. How long it waits is the deployment's.
  - the path answers only to its own secret (`QUVI_INSTANCE_KEY`), and is absent (404) when none is set. It is asked at the
    instance itself: through the front nobody knows which one answered.
  - two versions run side by side only when the schema allows it (DL-I28).
- **See**: DEP-D26 (quring-agent, where one of two opens turns) · MSF-I16 (a session's connection goes along)
- **Why**: with one instance each deployment closed the service for as long as a start takes, and a crash did the same.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingAutoCollector#heldHere` · `ColumnProfileAutoCollector#heldHere` · `ExternalApprovalForwarder` · `InFlightRequests` · `InstanceController` · `LeaseService#heldHere` · `McpConnectionManager#followRegistrations` · `PipelineScheduler#heldHere` · `QueryGuardLiveCycleRegistry#heldHere` · `RetrievalAutoTuneJobManager#heldHere`
- **Tests**: `ADeploymentAsksWhatIsLeftTest`
<!-- /generated -->

#### DEP-D16 · Every coordination table declares its kind and how its rows leave
- **Applies to**: coordination tables, and the owner columns of rows a process is running
- **Rule**: each is one kind (K1–K4) and has a path that removes its rows by expiry or by owner:

| Holds | Kind | Rows leave when |
|---|---|---|
| which processes are alive (instance registry) | K1 | the process stops, or another process finds its heartbeat later than the stale limit |
| which instance of quring-agent opens new turns (one row, by instance name) | K1 | never: one row for the deployment, rewritten on a switch |
| who holds a named exclusive area, until when (lease); a fence key has no holder | K1 | the holder releases it, or an hour after it expired; fence keys are a fixed set and stay |
| a signal to one process (instance message) | K3 | the receiving process takes it, or that process is gone |
| an authorization code already exchanged | K1 | ten minutes after the code expires |
| which process runs a turn, an Eval Run or a Query Guard cycle (owner columns) | K3 | with the row |

- **See**: DEP-D17
- **Why**: the kind picks the device: K1 in the shared DB with single-statement claims, K2 a generation number, K3 an
  owner record plus a message to the owner, K4 nothing but a reason. A table nobody sweeps grows for as long as the
  deployment lives, and a row whose owner died is read as held forever.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConversationTriggerFire` · `ConversationTriggerRun` · `InstanceMessage` · `InstanceMessages#departed` · `InstanceRegistry#heartbeat` · `Lease` · `LeaseService#sweep` · `McpOAuthGrantStore#claimCode` · `OAuthCodeUse` · `RegisteredInstance` · `SseConnection` · `quvi-data/src/main/resources/db/changelog/v3.0.1/030-multi-instance.xml` · `quvi-data/src/main/resources/db/changelog/v3.2.6/010-conversation-trigger-run-and-fire.xml`
- **Tests**: none
<!-- /generated -->

#### DEP-D17 · Processes agree in the shared DB, one statement at a time
- **Applies to**: every claim, lease, heartbeat and sweep on a coordination table
- **Rule**:
  - an owner is the pair (instance id, boot id), never the instance id alone.
  - a claim is decided by one statement: a primary-key conflict on insert, a conditional update, or a delete's row
    count. A read never decides who wins.
  - expiry and liveness are judged against the DB's clock inside that statement, never a process clock.
  - a sweep is one delete over a range (by expiry or by owner), never a list of keys.
  - with one live process, no process polls for messages: a single-instance deployment pays a heartbeat and nothing
    else.
  - a message payload longer than its column goes to the split text store (DL-I6); the table records only that it is
    there.
- **Why**: an instance id is shared by two processes on one host when unset, and kept across restarts when set
  (DEP-D15), so only the pair names one process. Read-then-write lets two processes both see "free" and both win.
  Process clocks drift; the DB's clock is one. A key list grows with the backlog it is meant to clear.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConversationTriggerFireRepository` · `ConversationTriggerRunRepository` · `InstanceIdProvider#bootId` · `InstanceMessages#send` · `LeaseRepository` · `LeaseService#tryAcquire` · `RegisteredInstanceRepository` · `WorkflowRepository#takeOver`
- **Tests**: `ALeaseHasOneHolderTest` · `CoordinationTablesHaveOneDoorTest` · `McpOAuthRefreshAcrossInstancesTest` · `QueryGuardStaleSweepYieldsToResumeIntegrationTest` · `WorkflowSubmissionAndTakeOverTest`
<!-- /generated -->

### Boundary hops

#### DEP-D10 · nginx proxies only to the single web_quvi backend; the deployment server injects its conf
- **Applies to**: nginx
- **Rule**: this repo's compose mounts only the SSL certificate directory; no env variable picks the conf.
  Hiding the user screens behind a prefix must cover `/`, `/chat/*`, `/report/*` and the shared static
  `/chat-{css,js}/*` together.
- **Why**: the conf is the deployment server's, not this repo's (DEP-D1).

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig`
- **Tests**: none
<!-- /generated -->

#### DEP-D18 · The TLS terminator in front offers hybrid post-quantum key exchange
- **Applies to**: the TLS terminator in front of web_quvi (the compose `nginx`, or whatever the deployment server
  puts there)
- **Rule**: the browser's TLS ends at the terminator, never in a JVM: web_quvi listens in plain HTTP behind it.
  The terminator is built on OpenSSL 3.5 or later (or a TLS library that offers `X25519MLKEM768`) and pins no
  key-exchange group list that leaves it out. The reference conf sets no `ssl_ecdh_curve`. Each deployment
  confirms it with a probe that offers only that group (`openssl s_client -groups X25519MLKEM768`).
- **Also**: the JVM's own outbound TLS stays on the JDK's groups (DEP-D12); an opt-in provider for it is evaluated,
  not adopted.
- **Why**: web_quvi runs on the customer's Java 17, which offers no hybrid post-quantum group. A connection
  recorded now can be decrypted later once a quantum attacker exists, so key exchange is the urgent class, and the
  terminator is the one place browser traffic gets it without changing the JDK.

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-D19 · App bundles come from the console's own origin unless a deployment names another
- **Applies to**: quring-web, and whatever sits in front of it
- **Rule**: an app runs in a sandboxed frame, and its files are served at an address made from the hash of their
  content. Every response under that address carries the sandbox header set, so a bundle is isolated even when opened
  directly; the address reads no session and sets no cookie. By default the console's own origin serves it. A
  deployment may name an apps origin instead (`quvi.apps.origin`, a bare origin): the screen then loads bundles from
  there and the console's `frame-src` names that origin besides itself (the Canvas page is framed from the console's own
  origin, CW-I26). Answering for that origin is the deployment's — it
  forwards to the same address, or serves the shipped bundle files, and no hop overwrites the response headers. With
  an apps origin named the console is no longer the bundle's own origin, so the bundle's framer list opens to any page
  (`frame-ancestors *`) instead of `'self'`; the sandbox, not the framer, is what isolates it.
  quring-web opens no second host name or port.
  A worker that reads a file somebody made (CNM-I27) is served under `/workers/` with a policy of its own in place of the
  console's: a sandbox without an origin, no network, and WebAssembly, which the console's policy goes on refusing. A hop
  that overwrites that header stops the worker, and the document says it cannot be shown there.
- **Why**: a host name or certificate cannot always be added (air-gap), and the sandbox header gives the isolation
  without one. A second origin is the stronger layer where it can be had, and it costs the deployment, not the build.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/src/main/java/com/daquv/quviweb/apps/AppBundleHeaders.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ConfinedWorkers.java` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ConsoleCspFilter.java`
- **Tests**: none
<!-- /generated -->

#### DEP-D20 · The browser reaches the agent only through quring-web, which carries the request over and keeps nothing of the browser's
- **Applies to**: quring-web, and whatever sits in front of it
- **Rule**: quring's API under `/api/` is answered on the console's own origin, and so are the token issuer's
  outside endpoints (`/oauth/token`, `/oauth/register`, `/oauth/jwks`, `/.well-known/openid-configuration`,
  `/.well-known/oauth-authorization-server`), and so is the SCIM door
  under `/scim/v2` that the customer's IdP calls (PID-C5), and so are quring's own MCP Server `/mcp/quring` and its protected resource
  document (AGH-I41) — the only MCP surface forwarded, the agent's others being reached inside the deployment; `/login` and `/oauth/authorize` are screens of the console.
  Only the SCIM door's requests use PUT, PATCH and DELETE (PID-A3), and those go to the agent with their body,
  `Authorization` and content type as sent. quring-web hands
  each of those requests, of any method, to the agent at `quvi.web.agent-url` and gives the answer back unread, its
  status, redirects and cookies included; a stream goes out as fast as the agent sends it, and ends the agent's request
  when the browser leaves. It makes no session and sets no cookie of its own. The browser's cookies never reach the agent,
  except quring's two sign-in cookies (the session and the IdP round trip), and those only on the sign-in and
  consent paths (`/api/auth/`, `/api/oauth/`) and where the browser hands its sign-in to an installed app
  (`/api/native/login-code`, SHL-C7); everywhere else the person is the access token the screen sends
  (PID-C2) — except `/api/canvas-frames/<token>`, which the agent answers to a token alone, once, and which the console
  gives back with the agent's own `Content-Security-Policy` only (CW-I26). Every other header goes through unchanged;
  only hop-by-hop headers stop at each hop. The front must not buffer a stream (DEP-D11). The request body size, the connect time, the wait for the agent's first answer and the
  silence allowed on a stream are settings, each the value of the same limit on the hop from web_quvi to quvi-data. An agent
  that cannot be reached or does not answer in time is a 502 or a 504 in the contract's error envelope, and readiness
  (DEP-D14) does not depend on the agent. quring-web forwards no path under `/internal/` (the agent's service-to-service doors, SBX-C5), and answers `404` to a path that holds a `.` or `..` segment or a path parameter — decoded once — because the agent would resolve it into a path that quring-web does not forward.
- **Why**: a customer's front ends TLS and sees one backend (DEP-D10); asking it to route `/api/`, the issuer's paths
  or the SCIM door would break the easy deployment. Carrying only the two sign-in cookies, only where the agent reads them, keeps every
  other cookie of the browser's — another application's on the same domain included — away from the agent. A momentary
  agent outage must not make the front drop an instance that still serves the console and the apps, and every instance
  shares the one agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxy.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyHeaders.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxySettings.java`
- **Tests**: none
<!-- /generated -->

#### DEP-D11 · Front-hop buffering is the failure mode of an unterminated stream (SSE)
- **Applies to**: SSE paths
- **Rule**: the app sends `X-Accel-Buffering: no`; a deployment using SSE turns off front-hop buffering
  on that path.
- **Why**: a buffering hop waits for an end the stream never has.
- **See**: SHL-C4

<!-- generated: spec-links — do not edit -->
- **Code**: `McpServerController`
- **Tests**: `McpSseAsksFrontHopsNotToBufferTest`
<!-- /generated -->

#### DEP-D12 · Outbound TLS shares one policy
- **Applies to**: an outbound HTTPS connection
- **Evaluation**: first matching row, top to bottom

| # | Condition | verify |
|---|---|---|
| 1 | a cloud provider on a public CA | yes, whatever the flag |
| 2 | a customer-given HTTPS endpoint (SQL Proxy, LLM gateway) **and** the one skip flag is on | no: skip |
| 3 | otherwise | yes |

- **Also**: adding the customer CA to the trust store is preferred to skipping.
- **Why**: one flag, one policy; a public-CA path proves identity, so never skips.

<!-- generated: spec-links — do not edit -->
- **Code**: `EgressHttpClient` · `EgressTls` · `McpClientMetadataDocuments` · `quvi-agent/src/main/java/com/daquv/quviagent/llm/vertex/VertexClient.java`
- **Tests**: none
<!-- /generated -->

### Startup

#### DEP-D13 · Requests are refused until startup migration ends
- **Applies to**: every request (API, MCP)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | quvi-data is migrating | yes |
| 2 | quvi-data is shutting down (new request) | yes |
| 3 | otherwise | no: serve |

- **Order**: HTTP opens, then migration runs. A WAR runs the same order (migrate → receive), but the
  WAS hands over requests only after app startup, hiding the window. Supplying standard values
  (CTX-C1) is not a migration; it runs after receiving opens.
- **Why**: a request during migration uses unmigrated state: an unmoved Eval Case shows 0 on main, and
  merging a Branch made then deletes it. A late open is retried; that write is irreversible. During
  alignment a request reads the previous standard values, and an overlapping write moving main makes
  one side stop and retry: nothing irreversible. Waiting would 503 everything for minutes where
  isolation units are many.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionAxisMigration` · `ReadinessGateFilter` · `SeedLoader#startSyncAfterReady`
- **Tests**: `ReadinessGateTellsStartingFromShuttingDownTest` · `StartupMigrationGateTest`
<!-- /generated -->

#### DEP-D23 · Without a license in force, a deployment serves nothing, and keeps its data
- **Applies to**: every request to quvi-data and quring-agent, and every job they run without a request
- **Evaluation**: first matching row, top to bottom

| # | Condition | serve |
|---|---|---|
| 1 | `QUVI_LICENSE` is not `QVL1`, its signature does not verify, its `v` is not 1, or this build cannot verify ML-DSA-65 | no |
| 2 | `QUVI_LICENSE` holds a license whose last day (Asia/Seoul) has ended | no |
| 3 | `QUVI_LICENSE` holds a license | yes |
| 4 | no license, and the build carries no commit (a development build) | yes, with a warning at startup |
| 5 | otherwise | no |

- **Refusal**: names why (row 1: the reason; row 2: the last day and the deployment; row 5: that there is no license) and what
  to do: put a license Daquv issued in `QUVI_LICENSE` and restart.
- **Values**: the license is the string Daquv's issuing tool prints (`QVL1.{payload}.{signature}`; the format is the
  issuing tool's, control-plane `adr/l4c9sv`). Both components read the same `QUVI_LICENSE` in the deployment's `.env`;
  nothing goes into the database. The signature is checked once at startup; the last day is compared with the server's
  clock on every request and job, never below the latest time this process has seen.
- **Not serving means**: the app starts as always, database migration included. One gate in front of every entrance
  answers every request except the status paths (DEP-C4) with the refusal: REST with `403` and the message, an MCP
  `tools/call` with a tool result that is an error carrying the message, any other MCP request with a JSON-RPC error
  carrying it; OAuth code and token issuance and acceptance stand behind the same gate. Every scheduled job is skipped.
  Nothing is deleted, encrypted or locked: the database stays as it was, the customer's to move or upgrade. A running
  instance stops serving the moment the last day ends, without a restart; a new license and a restart resume it.
- **Shown**: one startup line (deployment, last day, note, id, status); the status paths (status always, the license's
  fields when there is one); from `NOTICE_DAYS` (30) days before the last day, a daily log line and a line in a System
  Admin's MCP `instructions` with the days left (`mcp_server_forward.md` MSF-IC4); after it, a daily log line of the
  refusal.
- **See**: `auth_and_roles.md` AR-I3 (the supplier boundary it is)
- **Why**: a license with a term has to stop being usable when the term ends, and the term has to reach an air-gapped
  deployment, where only its `.env` does. Stopping service rather than refusing to start keeps the database reachable
  for migration and upgrade, and lets the status path say why. One gate in front of every entrance cannot be missed by a
  new endpoint; a check per controller would be. Each component checks for itself because a customer who bought only
  the data MCP runs quvi-data alone. The license binds to nothing in the deployment (address, host, database): those
  change with redundancy, DR and domains; moving a license is made visible by the name it shows, and is a contract
  matter (ADR q4l7nv).

<!-- generated: spec-links — do not edit -->
- **Code**: `DeploymentLicense#refusal` · `License#read` · `LicenseGateFilter` · `LicenseSchedulingConfig` · `quvi-agent/src/main/java/com/daquv/quviagent/license/LicensedSockets.java`
- **Tests**: `DeploymentLicenseTest` · `LicenseGateFilterTest` · `LicenseStopsEveryScheduleTest` · `LicenseTest` · `McpSecretCardDoorFiltersTest`
<!-- /generated -->

### Status paths

#### DEP-D14 · Each service answers liveness, readiness and version without authentication, and nothing more
- **Applies to**: quvi-data and web_quvi
- **Rule**: each service answers three GETs without authentication: is it alive, can it take requests, which version
  is it (DEP-C4). Ready means startup migration has ended and shutdown has not begun (DEP-D13); while quvi-data is
  migrating, liveness and version stay open. web_quvi is ready only when it takes requests itself **and** quvi-data is
  ready; it asks quvi-data at most once per 2 seconds, waiting at most 2 seconds. Readiness does not measure external
  dependencies (DB). The response carries status, build information and the license's status and fields only (DEP-C4): no DB
  address, path, host, failure reason or dependency state; the reason goes to the log.
- **Why**: a probe closed during migration cannot tell a starting instance from a dead one. A transient dependency
  delay read as not ready makes the front end drop a healthy instance. The paths are open without authentication, so
  they carry nothing an outsider should not see, and a web probe that reached quvi-data on every call would amplify
  anonymous calls onto quvi-data. The build information is the least that answers "what did the customer get" (DEP-D2);
  the license's status and fields (DEP-D23) are the least that answers "whose deployment is this, and why has it
  stopped", and carry nothing the license holder may not read.

<!-- generated: spec-links — do not edit -->
- **Code**: `HealthController` · `ProbePaths` · `ReadinessGateFilter#shouldNotFilter`
- **Tests**: `HealthEndpointsTest`
<!-- /generated -->

## 4. Contracts

#### DEP-C1 · Each channel has its own artifact shape
- **Applies to**: shipped artifacts
- **Rule**: registry image (A) · tag release assets (C): image tar, jar, servlet WAR (quvi-data only; web_quvi
  is Docker only; quring-agent and quring-web are registry images only for now — no release asset). Every artifact a site serves without the registry is a Release asset of the tag; it is
  shipped from outside this repo, and the site serves it with the bundled `script/deploy/load.sh` (tar) or
  `run-jar.sh` (jar). The site's deployment settings pick the channel and are not committed here.
- **Why**: sites differ (DEP-D1).

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/workflows/release.yml` · `script/deploy/load.sh` · `script/deploy/run-jar.sh` · `script/deploy/war.sh`
- **Tests**: none
<!-- /generated -->

#### DEP-C6 · quvi-data also goes out under the names deployments already hold
- **Applies to**: every artifact of quvi-data, and every name a deployment holds for it
- **Rule**:
  - the registry image is pushed as `ghcr.io/daquv-core/quvi-data` and as `ghcr.io/daquv-core/quvi`, the same bytes
    under the same tags, from the same build.
  - what a deployment server already holds keeps its old name: quvi-data's compose service `quvi`, the image the reference
    compose pulls (`ghcr.io/daquv-core/quvi`), the Release asset names (`quvi-<tag>.tar`, `quvi-<tag>.jar`,
    `quvi-<tag>.war`) and the image name inside the tar, the `QUVI_*` environment keys and setting keys, stored table,
    sequence and text keys, and the MCP paths and tool names.
  - the old image name goes out beside the new one until it is stopped on purpose: decide: stop it at a named release line / never.
- **Why**: compose files, fleet profiles and the package and upload tools on deployment servers name the old image and
  keys, and this repo cannot reach them (DEP-D1); a rename that changed them would stop a site at its next restart.

<!-- generated: spec-links — do not edit -->
- **Code**: `.github/images.json` · `.github/workflows/release.yml`
- **Tests**: none
<!-- /generated -->

#### DEP-C2 · Air-gap start never pulls
- **When**: a deployment cannot reach the registry
- **Then**: load the image, then start without pull
- **Otherwise**: —
- **Why**: allowing pull lets a registry failure silently become a stale image.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/deploy/load.sh`
- **Tests**: none
<!-- /generated -->

#### DEP-C3 · Secrets
- **Applies to**: secrets on a deployment server
- **Rule**: `secret_at_rest.md` sets what is protected and how; the deployment applies its operating
  controls (host file permissions, master key custody).
- **Why**: the controls sit with the host.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecretCipher` · `SensitiveAtRestKeyGuard`
- **Tests**: none
<!-- /generated -->

#### DEP-C4 · Status paths
- **Applies to**: the status paths of DEP-D14
- **Rule**:

| Service | Path | Response |
|---|---|---|
| quvi-data (under the `/v3` context path) | `GET /v3/health/live` | `200 {"status":"UP","version":…}`; `503 {"status":"DOWN",…}` when liveness is broken |
| quvi-data | `GET /v3/health/ready` | `200 {"status":"UP",…}`; `503 {"status":"OUT_OF_SERVICE",…}` while migrating or shutting down |
| quvi-data | `GET /v3/version` | `200 {"version":…,"release":…,"commit":…,"commitTime":…,"license":{"status":…,"id":…,"deployment":…,"expires":…,"note":…}}` |
| web_quvi | `GET /health/live` · `/health/ready` · `/version` | the same shapes, without `license`; `ready` is `503` unless quvi-data is ready |
| quring-agent | `GET /health/live` · `/health/ready` · `/info` | `live`·`ready` the same shapes; `/info` is `{"build":{…},"license":{…}}`, `license` as quvi-data's |

  `version` is the product version of the build information, `unknown` when there is none. `commit` (the full hash)
  and `commitTime` (epoch seconds) are present only when CI built it, `release` (the tag) only when CI built it from
  a tag. `license.status` is always there (`valid`, `expired`, `missing`, `invalid`, or `development` for a development
  build serving without one, DEP-D23); `id`, `deployment`, `expires` only with a license, `note` only when it has one. A
  field without a value is left out. These paths stay open while the license refuses service, so they say why. web_quvi's chat part `GET /health/chat` is a different path: it needs
  authentication and tells only whether chat is on.
- **Why**: the front end and monitoring are configured by these exact paths and shapes.

<!-- generated: spec-links — do not edit -->
- **Code**: `HealthController` · `ProbePaths`
- **Tests**: none
<!-- /generated -->

#### DEP-C5 · The sign-in page shows which build is installed
- **Applies to**: the build identifier the sign-in page shows
- **Evaluation**: first matching row, top to bottom

| # | Condition | Show |
|---|---|---|
| 1 | neither web_quvi nor quvi-data has a commit and commit time | nothing |
| 2 | the service with the later commit time was built from a tag | that tag |
| 3 | otherwise | the first 7 characters of that service's commit hash |

- A service without a commit or commit time takes no part, and neither does quvi-data when it does not answer. web_quvi
  reads quvi-data's through quvi-data's version path (DEP-C4), at most once per 2 seconds, waiting at most 2 seconds.
- The commit time only chooses the service; it is not shown.
- **See**: DEP-C4 · DEP-D14
- **Why**: a tag rebuilds only the services that changed since the previous tag, so the two services can carry
  different tags, and the later one is the last release that reached this install. Choosing by commit time rather
  than by comparing tag names keeps one rule when a tag and a hash meet. A build CI did not make (local, preview) has
  nothing true to show, so it shows nothing rather than a version that may be wrong.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DEP-C7 · The license is read by the operator tools as the License screen shows it, with the days left
- **Applies to**: reading this deployment's license with the operator tools (`ReadResources` area `license`)
- **Rule**:
  - It answers the license's status, id, deployment name, last day and note exactly as the status path's `license`
    carries them (DEP-C4), and adds `daysLeft`: the days from today (Asia/Seoul) to the last day, 0 on the last day
    and below 0 after it. A field without a value is left out; without a license only `status` is there.
  - It is read only and open to System Admin alone, as the License screen and the license line of MCP `instructions`
    are (`mcp_server_forward.md` MSF-IC4): replacing the license is theirs, on the deployment server.
  - While the license refuses service the read never reaches it: the gate answers it with the refusal (DEP-D23), which
    already names the last day, the deployment and what to do. The statuses it returns are therefore `valid` and, on a
    development build serving without a license, `development`.
- **See**: DEP-C4 · DEP-D23 · `ui_ux.md` UX-C3
- **Why**: the admin app's License screen has no door to quvi-data but the operator surface, and the status path is
  outside it; reading it as a setting area gives the agent and the screen the same answer under the same role.

<!-- generated: spec-links — do not edit -->
- **Code**: `DeploymentLicense#daysLeft` · `LicenseSettingArea` · `VersionResponse`
- **Tests**: `LicenseSettingAreaTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive guard)

#### DEP-A1 · The two attachment axes still require sticky
- **Applies to**: attachment staging (the web_quvi → quvi-data hop) and chat attachment inbox
- **Rule**: not requiring sticky is the goal, unmet. An L/B deployment without sticky enables it or
  closes attachments. A chat attachment whose staged body cannot be found stops its turn and names the file; it is
  never dropped silently. Resolving it needs a separate design: an enumerable shared registry.
- **Why**: both are an in-memory registry plus VM-local disk, so they resolve only on the uploading instance.

<!-- generated: spec-links — do not edit -->
- **Code**: `ConfigSurface`
- **Tests**: none
<!-- /generated -->

#### DEP-A2 · federation spill files of a question's Query Scope do not require sticky
- **Applies to**: federation spill files of a question's Query Scope, and of one Federation SQL statement run outside a
  question
- **Rule**: no sticky. Remains of an abnormal exit are reclaimed at startup.
- **See**: DEP-A3 (a session's Query Scope)
- **Why**: one question's extraction and assembly finish in one process, not crossing a request boundary.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate` · `FederationSubstrate#close`
- **Tests**: `FederationSubstrateTest`
<!-- /generated -->

#### DEP-A3 · A session's Query Scope requires sticky
- **Applies to**: results an agent SQL outside a question keeps (the operator tools, an MCP session), whose Query Scope is the
  session (FED-C7), and their federation spill files
- **Rule**: an L/B deployment that can send one session's requests to different instances enables session sticky.
  Without it, a later request of that session served by another instance does not find the kept results. Remains of an
  abnormal exit are reclaimed at startup, as in DEP-A2.
- **Why**: the kept results live in one instance's substrate and its spill and stay there across requests until the
  session has gone the set idle time, so a session's keep and the assembly over it cross a request boundary. The session's
  connection does go along to another instance (MSF-I16); its kept results do not. Serving
  them from another instance needs a separate design: re-running the keep on a miss, or a shared store.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSqlService#closeIdleScopes` · `AgentSqlService#sessionScope` · `FederationSubstrate`
- **Tests**: none
<!-- /generated -->

#### DEP-A4 · A rolling deployment that replaces a coordination table keeps locks across versions but not transient data
- **Applies to**: a rolling deployment during which old and new processes use different coordination tables for the
  same thing
- **Rule**: every lease and fence is taken in both the old and the new table, the old one first, until no process
  reads the old table; then the old table goes. Transient data (instance messages, exchanged
  authorization codes) is neither copied nor shared: for that window old and new processes do not see each
  other's.
- **See**: DEP-D16 · DEP-D17
- **Why**: two holders of one lease run the same job twice against customer DBs and LLMs, and two holders of one fence
  lose a write, so locks must exclude across versions. Transient data lives about a minute and a half; missing it
  costs a retried input or a code that can be exchanged once more within its short life, which the window accepts.

<!-- generated: spec-links — do not edit -->
- **Code**: `NamedLock#fence` · `QueryGuardRunService#decideScheduledCycle` · `SchedulerLockService`
- **Tests**: `ALeaseHasOneHolderTest`
<!-- /generated -->

#### DEP-A5 · A file sent with a Notification opens only on the instance that holds the sender's workspace
- **Applies to**: `/files/notified/{token}` — the link a Notification mail carries to the copy of a sent file, kept in
  quvi-data's session workspace under the one who called it (`notification.md`)
- **Rule**: with more than one instance, the link opens only when the opener's request reaches the instance whose
  disk holds that workspace. Served by another instance — another active instance, or the standby after failover —
  it answers as a file that has gone (the opener sees the "changed or removed" page), the same as a file past the
  workspace's retention. Sticky does not fix it: the opener is another person, whose session lands where its own does.
  Opening on every instance is the goal, unmet; it needs a separate design: a shared store for sent files, or handing
  the request to the instance that holds the file.
- **See**: DEP-A1 · DEP-D8
- **Why**: the session workspace is VM-local disk and there is no shared object store (DEP-D8). The sent
  file cannot be rebuilt elsewhere either: it is the copy made under the caller's access and is never re-read.

<!-- generated: spec-links — do not edit -->
- **Code**: `DownloadLinkController#notifiedFile` · `SessionWorkspaceService#resolveExact`
- **Tests**: none
<!-- /generated -->

#### DEP-A6 · The server's clock decides, and turning it back is not fully stopped
- **Applies to**: the expiry comparison of DEP-D23
- **Rule**: an air-gapped deployment has no trusted time source, so the server's clock is read. A running process never
  goes below the latest time it has seen, so turning the clock back while it runs does not lift an expiry; turning it
  back and restarting does. No software on the customer's machine can stop that; it is a contract matter.
- **Why**: a persistent high-water mark would have to be written somewhere the customer controls (the database or a
  file), and can be reset there too; it raises the bar a little at the cost of writing to a database this spec promises
  to leave alone.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DEP-A7 · Room files and the deployment's logo and favicon live only on quring-agent's workspace volume
- **Applies to**: a file a person sent to people in a room, as long as its message is kept (MSG-I2), and the
  deployment's logo and favicon (QRG-I7), until they are replaced or cleared
- **Rule**:
  - they are the accepted exception to DEP-D8: the DB holds their names, the volume their only bytes.
  - a DB dump does not carry them. An operator who must not lose them backs up quring-agent's workspace volume together
    with the DB. With the volume lost or not restored, the messages stay and their files answer as files that are not
    there (MSG-C9); the logo and favicon are set again.
  - a quring-agent instance that does not mount the same volume cannot open what another one received, and sticky does
    not fix it: a room's people land on different instances. Instances on one DB (DEP-D26) mount one workspace volume,
    or accept this.
- **See**: DEP-D8 · DL-I14
- **Why**: binary is not kept in the DB (DL-I14) and there is no shared object store, while a file sent to a person is
  read by someone else, later, so it cannot go with a session.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/workspace/BrandingFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/RoomFiles.java`
- **Tests**: none
<!-- /generated -->

#### DEP-A8 · The sign-in of an orchestrator account lives only on quring-agent's credentials volume
- **Applies to**: an account of the pools that signs in in its directory (AGH-I33): every Codex account, and a Claude
  account without a long-lived token
- **Rule**:
  - it is an accepted exception to DEP-D8: the DB holds the list of accounts and the sealed long-lived token of an
    account that has one, the volume the only copy of a sign-in made in a directory.
  - a DB dump does not carry it. An operator who must not lose it backs up quring-agent's credentials volume together with
    the DB, and keeps that backup as a secret: the sign-ins in it are not sealed. With the volume lost or not restored,
    those accounts stay listed as not signed in, and an orchestrator with no other usable account is not offered until
    one is signed in again. An account with a long-lived token goes on.
  - the orchestrators' own records of conversations are on the same volume and are not part of the exception: a
    conversation whose record is gone goes on from quring's record of it (AGH-I39).
- **See**: DEP-D8 · AGH-C12 · AGH-I33 · AGH-I39
- **Why**: the orchestrator writes and renews its sign-in as a file in the account's directory, and what is lost is
  regained by signing in again.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/credential/OrchestratorAccounts.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Shipping a Release to a site**: done outside this repo.
- **Resource sizing (heap·DuckDB·pool), size limits, post-deploy log checks**: `/deploy-tuning` skill.
- **Setting key layers and their startup log exposure**: `config_binding.md`.

## Appendix

### Open questions

- **DEP-C6 — when does the old image name `ghcr.io/daquv-core/quvi` stop going out?** Compose files, fleet profiles
  and the package and upload tools on deployment servers name it today.
