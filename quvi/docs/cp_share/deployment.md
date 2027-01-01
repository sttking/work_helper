# Deploying quring — the seam with control-plane

What the quring images must provide and what control-plane provides to them on its boxes. This is the contract both
sides read; control-plane renders its own compose file from it (it does not fetch `docker-compose.quring.yml`), so a name
below that changes here is a name its template must change too. The decisions behind it are `docs/adr/q7d2hn-…`,
`docs/spec/deployment.md` DEP-D21 and DEP-D25, and `docs/spec/sandbox.md` SBX-I12–SBX-I14; control-plane's side is
its `adr/fadcrk`.

A change to any table or name list in this file is a change to the contract: edit it in the same pull request as the code,
so control-plane's template is changed with it. `script/check_cp_share.py` (a PR check) holds the name lists below equal
to what `docker-compose.quring.yml` sets.

## The artifacts

| Image | Built from | Runs as |
|---|---|---|
| `ghcr.io/daquv-core/quvi-data` | `quvi-data/Dockerfile` | `appuser` (uid 1000), home `/home/appuser`; listens on `QUVI_PORT` (8199) under the context path `/v3` |
| `ghcr.io/daquv-core/quvi-agent` | `quvi-agent/Dockerfile` | `appuser` (uid 1000), home `/home/appuser`; listens on 8020 |
| `ghcr.io/daquv-core/quvi-web` | `quvi-web/Dockerfile` | `appuser` (uid 1000), home `/home/appuser`; listens on `QUVI_WEB_PORT` (default 8030) |
| `ghcr.io/daquv-core/quvi-agent-sandbox` | `quvi-agent/sandbox/Dockerfile` | what a conversation's container runs; never started by the app box |

- **Tags and digests.** Every push to `main` builds an image only when a file under that image's own paths
  (`.github/images.json`) changed since the last successful run, so one commit can have a `quring-agent` build and no
  `quring-web` build: pin each image by its own commit. `quring-agent` and `quring-web` are each built by a run of their own
  (`deploy-quring-agent.yml`, `deploy-quring-web.yml`), every other image by `deploy.yml`, so read a digest from any successful `push` run of `main` for the commit, not from
  `deploy.yml`'s only. A build is pushed as `<commit sha>` and `latest`. The job that built an
  image ends with one check-run notice titled `release-digest`, with the message
  `ghcr.io/daquv-core/<name>:<40-hex sha>@sha256:<64 hex>` — the digest that job's own push reported, never re-read from the
  registry. A job that cannot read a digest fails. The notice is emitted by the primary name only (`quvi-data`, not its old
  name `quvi`), for the four images above, and also by `release/v*` builds: take the one of a `main` run. `web-quvi` is built by
  the `release/v*` lines that carry it, and no longer by `main`.
- **The agent image carries a docker client and an ssh client.** `appuser`'s home is `/home/appuser` — by uid lookup too, which is what
  `ssh` reads (the base image's own uid-1000 user is removed at build, so `HOME` and `~/.ssh` agree) — so the ssh key and
  `known_hosts` the remote docker needs go to `/home/appuser/.ssh/` (the key `0600`, owned by uid 1000; `known_hosts` holding the
  sandbox box's host key beforehand — nothing asks, there is no terminal). The reference compose mounts a host directory
  there read-only (`SANDBOX_SSH_DIR`).
- **Probes** (no authentication): quvi-data `GET /v3/health/ready`, `GET /v3/health/live`; quring-agent and quring-web
  `GET /health/ready`, `GET /health/live`. quvi-data is ready only after its Liquibase run has ended; quring-agent does not
  start while quvi-data's tables are missing (DEP-D21), so start quvi-data first and wait for it.
- **Stops cleanly on SIGTERM** (the JVM is PID 1).

## The environment

The names below are the container environment names; the names on the left of `${…}` in the reference compose that
control-plane's `.env` feeds (`IMAGE_TAG`, `AGENT_DB_USER`, `AGENT_DB_PASSWORD`, `KEYS_DIR`, `SANDBOX_SSH_DIR`, `NGINX_*`) are the
reference compose's own and are not part of this contract. Every name has the default the reference compose gives it; the
sections after the lists say which ones a deployment must set.

### quring-agent

<!-- env:quring-agent -->
```
TZ SPRING_DATASOURCE_URL SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD QUVI_AT_REST_KEY
QUVI_AT_REST_PREVIOUS_KEYS QUVI_LICENSE EGRESS_INSECURE_TLS QUVI_INSTANCE_ID QUVI_AGENT_INSTANCE_ADDRESS QUVI_AGENT_INSTANCE_KEY
EGRESS_FAILOVER_PROBE_MODE EGRESS_FAILOVER_PROBE_PATH EGRESS_FAILOVER_PROBE_INTERVAL_MS EGRESS_FAILOVER_PROBE_TIMEOUT_MS
QUVI_AGENT_DEFAULT_LANGUAGE QUVI_AGENT_ISSUER_URL
QUVI_AGENT_ISSUER_RESOURCES QUVI_AGENT_SANDBOX_TIER
QUVI_AGENT_SANDBOX_DOCKER QUVI_AGENT_SANDBOX_DOCKER_HOST QUVI_AGENT_SANDBOX_IMAGE QUVI_AGENT_SANDBOX_NETWORK
QUVI_AGENT_SANDBOX_PACKAGE_MIRROR QUVI_AGENT_SANDBOX_SHARED QUVI_AGENT_SANDBOX_MEMORY QUVI_AGENT_SANDBOX_CPUS
QUVI_AGENT_SANDBOX_PIDS_LIMIT QUVI_AGENT_SANDBOX_TMP_SIZE QUVI_AGENT_SANDBOX_IDLE_TTL_MINUTES
QUVI_AGENT_SANDBOX_STOPPED_TTL_DAYS QUVI_AGENT_SANDBOX_REAP_MS QUVI_AGENT_SANDBOX_USER
QUVI_AGENT_SANDBOX_ORCHESTRATOR_IMAGE QUVI_AGENT_SANDBOX_PROVIDER_PROXY QUVI_AGENT_ORCHESTRATOR_DEFAULT
QUVI_AGENT_ORCHESTRATOR_RELAY_URL QUVI_AGENT_ORCHESTRATOR_RELAY_PORT QUVI_AGENT_CREDENTIALS_POOL_ROOT
QUVI_AGENT_ISSUER_BROWSER_TOKEN_MINUTES QUVI_AGENT_ISSUER_PERSON_TOKEN_MINUTES
QUVI_AGENT_ISSUER_CLIENT_TOKEN_MINUTES QUVI_AGENT_ISSUER_REFRESH_DAYS
QUVI_AGENT_ISSUER_SIGNING_KEY_MAX_AGE_DAYS QUVI_AGENT_ISSUER_CIMD_TRUSTED_HOSTS
QUVI_AGENT_SESSION_STREAM_POLL_MS QUVI_AGENT_SESSION_IMAGE_ATTACHMENT
QUVI_AGENT_NATIVELOOP_SAVE_RESULT_MAX_ROWS QUVI_AGENT_NATIVELOOP_CANVAS_LOOK_WAIT_MS
QUVI_AGENT_NATIVELOOP_CANVAS_CONTROL_WAIT_MS QUVI_AGENT_NATIVELOOP_CANVAS_CONTROL_MAX_STEPS
QUVI_AGENT_NATIVELOOP_FOLLOW_UPS
QUVI_AGENT_NATIVELOOP_MAX_SUBAGENTS QUVI_AGENT_NATIVELOOP_MAX_DEPTH QUVI_AGENT_WEB_FETCH_TIMEOUT_MS
QUVI_AGENT_WEB_FETCH_MAX_BYTES QUVI_AGENT_LOGIN_PASSWORD_ENABLED
QUVI_AGENT_LOGIN_SIGNUP_ENABLED QUVI_AGENT_REPORT_MIGRATION QUVI_AGENT_LOGIN_IDLE_MINUTES
QUVI_AGENT_LOGIN_CONCURRENT_LIMIT QUVI_AGENT_LOGIN_SECURE_COOKIE QUVI_AGENT_LOGIN_PAUSE_MAX_FAILURES
QUVI_AGENT_LOGIN_PAUSE_WINDOW_MINUTES QUVI_AGENT_LOGIN_PAUSE_MINUTES QUVI_AGENT_LOGIN_SECOND_FACTOR_ISSUER
QUVI_AGENT_LOGIN_SECOND_FACTOR_REQUIRED_ROLES QUVI_AGENT_LOGIN_SECOND_FACTOR_RESET_USER_IDS
QUVI_AGENT_LOGIN_SECOND_FACTOR_TICKET_MINUTES QUVI_AGENT_SIGNUP_CODE_DEFAULT_VALIDITY_DAYS
QUVI_AGENT_STORED_TIME_FORMER_ZONE QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD QUVI_AGENT_IDP_ISSUER_URI
QUVI_AGENT_IDP_CLIENT_ID QUVI_AGENT_IDP_CLIENT_SECRET QUVI_AGENT_IDP_SCOPES QUVI_AGENT_IDP_NAME
QUVI_AGENT_IDP_REQUIRE_VERIFIED_EMAIL QUVI_AGENT_IDP_ALLOWED_DOMAINS QUVI_AGENT_WORKSPACE_DIR QUVI_AGENT_WORKSPACE_RETENTION_DAYS
QUVI_AGENT_WORKSPACE_MAX_FILE_BYTES QUVI_AGENT_WORKSPACE_VERSIONS_TO_KEEP
QUVI_AGENT_ATTACHMENTS_MAX_FILES QUVI_AGENT_ATTACHMENTS_MAX_FILE_BYTES QUVI_AGENT_ATTACHMENTS_MAX_TOTAL_BYTES
QUVI_AGENT_ATTACHMENTS_MAX_MEDIA_BYTES QUVI_AGENT_ATTACHMENTS_BLOCKED_EXTENSIONS
QUVI_AGENT_DICTATION_MAX_SECONDS
QUVI_AGENT_ATTACHMENTS_MIN_FREE_BYTES QUVI_AGENT_ATTACHMENTS_MAX_ROOM_FILES
QUVI_AGENT_ATTACHMENTS_MAX_ZIP_ENTRIES QUVI_AGENT_ATTACHMENTS_MAX_ZIP_BYTES
QUVI_AGENT_PREVIEW_MAX_FILE_BYTES QUVI_AGENT_PREVIEW_TIMEOUT_SECONDS
QUVI_AGENT_PREVIEW_MEMORY QUVI_AGENT_PREVIEW_CONCURRENT QUVI_UI_PROBE_TOKEN QUVI_AGENT_AUDIT_LOG_RETENTION_DAYS
QUVI_AGENT_AUDIT_LOG_SCREEN_ENABLED QUVI_AGENT_CONVERSATION_RETENTION_DAYS QUVI_AGENT_WEB_LOG_KEY
QUVI_AGENT_NATIVE_DIRECTORY QUVI_AGENT_NATIVE_RELEASE_REPO QUVI_AGENT_NATIVE_GITHUB_API
QUVI_AGENT_NATIVE_TAG_PREFIX QUVI_AGENT_NATIVE_RELEASE_TOKEN
QUVI_AGENT_NATIVE_CACHE_MINUTES QUVI_AGENT_NATIVE_CHECK_MINUTES QUVI_AGENT_NATIVE_RELEASE_PAGE QUVI_AGENT_SANDBOX_NET_RELAY_URL
QUVI_AGENT_SANDBOX_NET_DIRECT QUVI_AGENT_RESTART_CONTINUATION_ENABLED QUVI_AGENT_TURN_TAKEOVER_ENABLED
QUVI_AGENT_SANDBOX_REMOTE_DOOR_URL
QUVI_AGENT_REMOTE_REACH_FILE QUVI_AGENT_REMOTE_DOMAINS_DIR QUVI_AGENT_REMOTE_SSH_ISSUER_URL
QUVI_AGENT_REMOTE_TRUSTED_GIT_ORGS QUVI_AGENT_REMOTE_FILES_MAX_BYTES QUVI_AGENT_REMOTE_MCP_ADDRESS QUVI_AGENT_SUB_SESSION_IDLE_TELL_HOURS
QUVI_AGENT_WAIT_DEFAULT_DAYS QUVI_AGENT_WAIT_MAX_PER_CONVERSATION
```
<!-- /env -->

### quring-web

<!-- env:quring-web -->
```
TZ QUVI_WEB_PORT QUVI_WEB_AGENT_URL QUVI_WEB_DEFAULT_LANGUAGE QUVI_APPS_AGENT_CACHE_MAX_BYTES
QUVI_WEB_STREAM_TRANSPORT QUVI_WEB_DATA_URL QUVI_WEB_LOG_KEY
QUVI_WEB_NET_RELAY_PORT QUVI_WEB_REMOTE_DOOR_PORT
```
<!-- /env -->

### quvi-data beside quring

Every name quvi-data reads is in `docker-compose.yml`'s `quvi` service (the quring file does not run it). A quring box sets
these and leaves the rest at their defaults:

<!-- env:quvi-data -->
```
QUVI_PORT SPRING_DATASOURCE_URL SPRING_DATASOURCE_DRIVER HIBERNATE_DIALECT HIKARI_SCHEMA DB_USERNAME DB_PASSWORD
QUVI_API_KEY QUVI_AT_REST_KEY QUVI_LICENSE QUVI_INSTANCE_ID QUVI_INSTANCE_KEY QUVI_MCP_SERVER_ENABLED
QUVI_PUBLIC_BASE_URL
QUVI_OAUTH_TRUSTED_ISSUER_URL QUVI_OAUTH_TRUSTED_ISSUER_JWKS_URL QUVI_OAUTH_TRUSTED_ISSUER_USER_CLAIM
QUVI_OAUTH_TRUSTED_ISSUER_ALGORITHMS
```
<!-- /env -->

### What a deployment must set

| Name | Value |
|---|---|
| `SPRING_DATASOURCE_URL` (agent and quvi-data) | the one database's JDBC URL, `jdbc:postgresql://<host>:5432/<db>`; both processes use the same database and the same schema |
| `SPRING_DATASOURCE_USERNAME`·`SPRING_DATASOURCE_PASSWORD` (agent) · `DB_USERNAME`·`DB_PASSWORD` (quvi-data) | the one role that owns the database — the same role is fine (`quvi_*` tables are made by quvi-data's migration, `quring_*` by quring-agent's, and the agent reads and writes the former) |
| `SPRING_DATASOURCE_DRIVER`·`HIBERNATE_DIALECT`·`HIKARI_SCHEMA` (quvi-data) | `org.postgresql.Driver` · `org.hibernate.dialect.PostgreSQLDialect` · `public` |
| `QUVI_AT_REST_KEY` (agent and quvi-data) | the same value on both (base64 of 32 bytes), set from the first start; the agent does not start without it. Losing it loses every sealed value (second-factor secrets, signing keys) |
| `QUVI_LICENSE` (agent and quvi-data) | the same signed value on both; without a valid one both refuse every request but the status paths |
| `QUVI_API_KEY` (quvi-data) | the signed API key; quvi-data issues and accepts no token without a valid one, and the reference compose stops when it is empty. It can act as any person at quvi-data: keep it on quvi-data alone, neither quring server takes it |
| `QUVI_AGENT_ISSUER_URL` | quring's public address, `https://…` — the token issuer, and the address quvi-data trusts |
| `QUVI_WEB_AGENT_URL` | `http://quring-agent:8020` (the compose service name) |
| `QUVI_WEB_DATA_URL` | quvi-data as quring-web reaches it from its own network, with the context path: `http://quvi-data:8199/v3` |
| `QUVI_AGENT_WORKSPACE_DIR` | `/app/workspace`, a volume that survives a redeploy (conversation files; kept `QUVI_AGENT_WORKSPACE_RETENTION_DAYS` days after their last use, default 90, 0 = never deleted; a value a System Admin saves in conversation stands over it) |
| `QUVI_WEB_LOG_KEY` (quring-web) · `QUVI_AGENT_WEB_LOG_KEY` (agent) | the same value; empty switches the log shipping off |

### Two quvi-data instances (optional)

Both serve at the same time, behind a proxy that keeps an MCP session (`Mcp-Session-Id`) on one of them (DEP-D27).

| Name | Value |
|---|---|
| `QUVI_INSTANCE_ID` | a fixed name per instance; two with one name end each other's work at a start |
| `QUVI_INSTANCE_KEY` | the secret of `/v3/internal/instance`, the same on both and given to nobody else; empty, the path is absent |

- `GET /v3/internal/instance` (`Authorization: Bearer <key>`, asked at the instance itself) answers `instance`, `boot`,
  `requests`, `jobs` and `drained` (it may be stopped). To replace one: take it out of the proxy, wait for `drained`, stop it.
- Every other setting is the same on both. The limits in them are per instance: database pools, login pauses, rates.
- `/app/schema-stops.txt` in the image names the versions that cannot run beside the one before. When a name is in only one of the
  running and the new image, stop both before the new one starts; the same for a rollback.
- An instance that starts answers 503 at `/v3/health/ready`, and at every other path, until its migration is done: a proxy
  must not send to it before.

### Two quring-agent instances (optional)

With `QUVI_AGENT_INSTANCE_ADDRESS` empty there is one instance and nothing below applies. To replace quring-agent without
cutting running turns, two instances share the database, the workspace volume and the credentials volume, and one of them
opens new turns (DEP-D26).

| Name | Value |
|---|---|
| `QUVI_INSTANCE_ID` | a fixed name per instance; required with an address |
| `QUVI_AGENT_INSTANCE_ADDRESS` | `http://<this instance>:8020`, as the other instance reaches it directly, not through a proxy |
| `QUVI_AGENT_INSTANCE_KEY` | the secret of `/internal/instance`, the same on both; not the value of `QUVI_AGENT_SESSION_OWNER_LOOKUP_KEY`, whose holders may only read |

`GET /internal/instance` (port 8020, `Authorization: Bearer <key>`) answers `instance`, `boot`, `state`
(`active`·`draining`·`passive`), `active` (the name that opens new turns), `turns`, `drained` (it may be stopped) and
`handover`. While `handover` is `false` on either instance, do not run two: requests for a turn on the other instance are
not forwarded. `POST /internal/instance/activate` moves the place to the instance it is sent to; sending it to the earlier
one undoes a switch.

### The desktop app's releases (optional)

A deployment names at most one of these on quring-agent; with none, the desktop app screen says nothing is released.

| Names | What happens |
|---|---|
| `QUVI_AGENT_NATIVE_DIRECTORY` | the agent reads releases from that directory and relays the installers and the app's update files; a directory wins over the rest |
| `QUVI_AGENT_NATIVE_RELEASE_REPO` (+ `QUVI_AGENT_NATIVE_RELEASE_TOKEN` for a private repository) | the same, read from the repository's GitHub releases |
| `QUVI_AGENT_NATIVE_RELEASE_PAGE` | an `https://` page only, used when neither of the above is set: the agent reads nothing, the screen shows one link that opens the page in a new tab, and installed apps do not update through the server. For a deployment whose users can all read that page (a private repository's page needs every user to have read access); a value that is not a plain `https://` address stops the agent at start |

### quvi-data's MCP surface and its trust in quring (DEP-D25)

There is no web_quvi in this box, so quvi-data accepts quring as its trusted issuer and nobody consents at quvi-data's own
authorization server:

| quvi-data | value |
|---|---|
| `QUVI_MCP_SERVER_ENABLED` | `true` |
| `QUVI_PUBLIC_BASE_URL` | the address the front serves the surface at — the same string as `QUVI_AGENT_ISSUER_URL` when one public address serves both |
| `QUVI_OAUTH_TRUSTED_ISSUER_URL` | exactly `QUVI_AGENT_ISSUER_URL` |
| `QUVI_OAUTH_TRUSTED_ISSUER_JWKS_URL` | `<QUVI_AGENT_ISSUER_URL>/oauth/jwks`, read by quvi-data itself, so it must be reachable from quvi-data (the public address through the front, or quring-agent's own address) |
| `QUVI_OAUTH_TRUSTED_ISSUER_USER_CLAIM` | `sub` (quring's token subject is the account id quvi-data holds the person under) |
| `QUVI_OAUTH_TRUSTED_ISSUER_ALGORITHMS` | `RS256` |

After the first start an admin registers quvi-data on quring: Settings → MCP Server, name `quvi-data`, address
`<public address>/mcp/data`, "the server asks before its writes" on. quring's registration reads quvi-data's protected resource
metadata at `<public address>/.well-known/oauth-protected-resource/mcp/data` and refuses the address when that document is
not there or its `resource` is not that address — so the front must route it first. Each person who may use quvi-data's tools
then needs the registered scope's Permission through a Custom Role. `QUVI_AGENT_ISSUER_RESOURCES` may name
`<public address>/mcp/data` when outside MCP clients, not only quring's own conversations, are to sign in through quring.
This path — a person's first message to a quvi-data tool call under this trust — has not been run end to end on a server;
the first start is that test.

### The front

One public address serves quring-web, and quvi-data's surface beside it. The front routes by path:

| Path (as the client sees it) | Goes to |
|---|---|
| `/mcp/data` and `/.well-known/oauth-protected-resource/mcp/data` | quvi-data at `/v3/<the same path>` (quvi-data's context path is `/v3`; the front adds it) |
| everything else — `/api/`, `/oauth/*`, `/.well-known/*`, `/scim/v2`, `/login`, the screen | quring-web (`/api/ws` with the Upgrade headers; the three SSE stream paths unbuffered) |

The front must **not** send quvi-data `/oauth/*` or `/.well-known/oauth-authorization-server`: those are quring's, and quvi-data's
metadata advertises quring as the only authorization server. quring-agent calls the registered address as written, so the app
box must reach the public address from inside (quring registers no loopback or link-local address). The front must reach
quvi-data's port on the app box.

## Postgres

- **Version: 16.** Everything quvi's CI runs against Postgres runs on `postgres:16-alpine` (the Liquibase and agent integration
  tests, the dialect tests, the PR smoke start). Other majors have not been run: do not take a different one without a run
  of those suites.
- **No extension is created** by either migration.
- One database, one schema (`public`). quvi-data migrates it forward on every start and an older image does not undo it, so a
  rollback of the images is not a rollback of the database; restore from the backup for that.
- quring-agent keeps its own Liquibase tracking tables apart from quvi-data's, so the two chains do not mix.

## Memory and CPU

The reference compose's ceilings are quring-agent `QUVI_AGENT_MEMORY_LIMIT` 4G / 2 CPU, quring-web 1G / 1 CPU and
quvi-data `QUVI_MEMORY_LIMIT` 8G / 2 CPU (`docker-compose.yml`). All three images size the JVM heap by `JAVA_MAX_RAM_PERCENTAGE`
(web 75; agent 60, since about 1 GB beside its heap goes to the JVM's own memory and the docker and ssh processes of running
conversations; quvi-data `QUVI_MAX_RAM_PERCENTAGE` 25 — its limit is mostly native memory). They are ceilings, not
reservations; how far quvi-data can be lowered on this box with no LLM and no NL2SQL load has not been measured
(`deploy-tuning` is the way to measure it).

## The sandbox

`QUVI_AGENT_SANDBOX_TIER=container` makes the agent create one container and one named volume per conversation on the docker it
is told about, and move the conversation's files in and out as tar streams over `docker`, never as a host path (SBX-I12).

| Setting | For the two-box deployment |
|---|---|
| `QUVI_AGENT_SANDBOX_DOCKER_HOST` | `ssh://<user>@<sandbox box>`; the agent's docker client runs `ssh` and `docker system dial-stdio` there. The docker client sees only `PATH`, `HOME` and the `DOCKER_*` variables, so the key lives in `/home/appuser/.ssh` and nothing else of the agent's environment reaches ssh |
| `QUVI_AGENT_SANDBOX_IMAGE` | the sandbox image as a reference **that docker already has** (`<repo>:<tag>`); the agent never pulls |
| `QUVI_AGENT_SANDBOX_NETWORK` | a network that exists on that docker; empty means no network at all |
| `QUVI_AGENT_SANDBOX_PACKAGE_MIRROR` | `http://<mirror ip>:<port>`, serving `/go`, `/npm/` and `/pypi/simple`; sandbox containers set go, npm and pip to it, and go modules with the sum database turned off. Any other tool's mirror (Maven's `central` at `<mirror>/maven/`, say) is set by a sandbox profile's mirror environment, not by the agent |
| `QUVI_AGENT_SANDBOX_SHARED` | `false` — one app instance owns its containers (SBX-I6); `true` when more than one app instance uses this docker with the same workspace volume, on every one of them |
| the rest (`MEMORY`, `CPUS`, `PIDS_LIMIT`, `TMP_SIZE`, `IDLE_TTL_MINUTES`, `STOPPED_TTL_DAYS`, `REAP_MS`, `USER`) | one container's ceilings and the sweep's limits; the defaults are the compose's |

What a sandbox may reach (SBX-I14) is a closed list of internal destinations, each one internal address and one port, written in the
deployment (the network the sandbox attaches to, the profile's variables) and as an exception in the sandbox box's wall, and admitted on
the destination's box:

| Destination | Address and port to declare | What it carries | State of the code |
|---|---|---|---|
| a tool server the deployment attaches | the server's internal address and its own port — never the agent's API port (8020: the wall forbids it, and it carries the issuer and the admin doors) | what the deployer's tool server speaks to the container's tools; which server and which name it is met by is the deployer's (a profile's image or variables), not the agent's | built: `QUVI_AGENT_SANDBOX_NETWORK` is where the container attaches, and the wall's exception and the destination box's rule are control-plane's. The agent starts the container; it holds no part of what the server does. The agent registers the server as an MCP server for the people's consent, apart from this path |
| the package mirror | `pkg-mirror`, `10.178.0.44:8080` | go, npm and pip downloads, and what a sandbox profile points at it | built (`QUVI_AGENT_SANDBOX_PACKAGE_MIRROR`); the mirror's own firewall admits only the other sandbox box until control-plane adds this one |

The self-run loop calls its model from the agent, so the model providers are not on the list for it. Claude Code and Codex run
inside the container (AGH-I30) and are offered only when the deployment gives them two more destinations (SBX-I14):

| Destination | Address and port to declare | What it carries | Setting |
|---|---|---|---|
| the relay's own listener | the agent box's internal address and the relay port — never 8020 | the orchestrator meets quring's tools here; the listener answers only `/mcp-relay`, and the API port stops answering that path | `QUVI_AGENT_ORCHESTRATOR_RELAY_PORT`, `QUVI_AGENT_ORCHESTRATOR_RELAY_URL` (`http://<address>:<port>/mcp-relay`); the reference compose publishes the port on `QUVI_AGENT_ORCHESTRATOR_RELAY_BIND` (default `127.0.0.1`) |
| an egress proxy to the model provider | one internal address and port that forwards only to the provider's hosts | the container's way to the provider, whatever the wall lets out. It decides nothing else: any other connection is offered to it, refused, and then goes as the self-run loop's container's would, so the sandbox's wall is the one place that says whether the public internet is reachable | `QUVI_AGENT_SANDBOX_PROVIDER_PROXY` (no default) |

The orchestrator image (`QUVI_AGENT_SANDBOX_ORCHESTRATOR_IMAGE`) must already be on the sandbox box's docker, as the sandbox image
is. A deployment that runs an image of its own as the sandbox image (tools added to `quring-agent-sandbox`) builds the same tools on
`quring-agent-orchestrator` and names that image here; otherwise a Claude Code or Codex conversation lacks them. Variables those tools
read are set in the image and named in the image's `QUVI_IMAGE_SHELL_ENV` (comma-separated): Claude Code's shell is given only the
names on a list, and a variable left off it is missing there while Codex and the self-run loop see it. No secret goes in either.
Each orchestrator also needs a usable account in its own pool, added on the settings screen; the pool's directories live in
the `agent-credentials` volume. Without all of these, `claude` and `codex` are not offered and a request that names one is refused
with `orchestrator.notAvailable`. Nothing else is to be opened: not the agent's API port, the database, the data server, any
docker or SSH, the metadata server, and not the public internet.

The login of an account that signed in in its directory (every Codex account, and a Claude account without a long-lived token) is
only in the `agent-credentials` volume and not in a database dump: back the volume up together with the database and keep that
backup as a secret, or sign those accounts in again after a restore.

## After a start on an earlier quvi's database

A login page that answers proves nothing about a question. The settings moved from the earlier quvi (LLM-I27) are first used by a call, so
one wrong model name fails every conversation of the people narrowed to that model while every page and log looks right. The move is over
when all of these passed, not before:

| # | Check | Good when |
|---|---|---|
| 1 | the login page, `/api/auth/options`, the licence line of both logs | 200, the ways to sign in that this deployment has, `valid` |
| 2 | **every** registered model, one by one: the connection test in the LLM settings, or a System Admin's agent asked to run it. It makes a real call | each passes. A model that fails is corrected or removed before people are let in: a Group's model list may leave some people nothing else |
| 3 | quvi-data is registered at its MCP address and the people who ask have its scope's Permission (PID-I36) | an ordinary account, not only an administrator, sees its tools |
| 4 | **one question on data**, asked in a conversation by an ordinary account | it answers with rows. Where Groups narrow the models, one question by a member of each such Group |

Do 2 to 4 while going back still costs nothing, that is before people write in the new screen.

## Going back

Rolling back is putting the previous digest pins back and running the deploy again; the database is not rolled back (above).
Nothing in the images depends on the box's wall, so a wall change and an image change are independent.
