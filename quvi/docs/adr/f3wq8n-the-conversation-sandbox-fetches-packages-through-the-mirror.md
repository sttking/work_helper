# f3wq8n. The conversation sandbox fetches packages through the mirror, and uv's project commands do not — Decision Record

> Date: 2026-10-04
> Affects: `claude_agent_harness.md` I19 · `server/src/config/env.ts` (`QPLAY_SANDBOX_PACKAGE_MIRROR`) ·
> `server/src/modules/orchestrator/OrchestratorSandboxService.ts` · `sandbox/entrypoint.sh` · `../cp_share/deployment.md` · #789

## 0. Summary / TL;DR

A new app setting, `QPLAY_SANDBOX_PACKAGE_MIRROR`, holds the base URL of control-plane's package pull-through cache
(`pkg-mirror`). Empty, the default, leaves the sandboxes as they were. Set, each
conversation sandbox gets `GOPROXY=<base>/go,direct` and `npm_config_registry=<base>/npm/` as container env, and
the image's entrypoint writes three system-wide settings files from `QPLAY_PACKAGE_MIRROR`: uv's `[pip]` table,
`/etc/pip.conf`, and a mirror of `central` in Maven's global `settings.xml`. uv's project commands (`uv lock`, `uv add`,
`uv sync`) still use PyPI. A sandbox made with a different setting is replaced at its next turn, and its volume
is kept.

## 1. Context

- #789 B is live: `pkg-mirror` at `http://10.178.0.44:8080` is a read-only nginx `proxy_cache` for `/go`, `/npm/`,
  `/maven` (Maven Central) and `/pypi/simple`. The sandbox network's firewall lets the sandboxes reach it. A first
  build in a fresh sandbox otherwise downloads everything from the public registries again.
- The session daemon and every command the agent runs are started with `docker exec`, which inherits the
  container's env. No profile is sourced, so a setting has to be env or a file the tool reads
  without being asked.
- `uv lock` writes the index URL into `uv.lock` (control-plane measured this on 2026-10-04, on #789). If a lockfile
  written in a sandbox named the mirror, that would break every checkout outside the sandbox network, CI included.
  `uv pip install` leaves no trace in the repository.
- `~/.m2` in the sandbox is the person's volume, so a settings file there would belong to them.

## 2. Decision

1. **The setting is configured.** `QPLAY_SANDBOX_PACKAGE_MIRROR` is a base URL in control-plane's `app.env`. A
   trailing slash is dropped. Empty means off, and then nothing below happens: no env, and the entrypoint removes
   the files.
2. **Go and npm get container env** at `docker run`: `GOPROXY=<base>/go,direct` (the sumdb stays direct, because
   the mirror does not proxy it) and `npm_config_registry=<base>/npm/`. `package-lock.json` keeps its
   `registry.npmjs.org` URLs, and npm fetches them through the configured registry anyway.
3. **uv is pointed at the mirror only through its `[pip]` table**, in the system config (`/etc/uv/uv.toml`; uv
   0.11 on Linux reads `$XDG_CONFIG_DIRS/uv/uv.toml` first, then that path). The `[pip]` table applies only to the
   `uv pip` interface. `UV_DEFAULT_INDEX` / `UV_INDEX_URL` are not set. Measured with uv 0.11.7 on 2026-10-04 (system
   config simulated with `XDG_CONFIG_DIRS`, the index set to a dead address): `uv pip install --dry-run six` went to
   the configured index, and `uv lock`, `uv sync` and `uv add` went to `https://pypi.org/simple`. The lockfile
   recorded `registry = "https://pypi.org/simple"`.
4. **Plain pip** gets `/etc/pip.conf` `[global] index-url`. User and virtualenv settings still override it.
5. **Maven** gets a mirror with id `central`, `mirrorOf central`, in `${maven.home}/conf/settings.xml`. The id is
   `central` on purpose: a repository the mirror replaced goes through mirror selection again under the mirror's own
   id and http URL (`dependency:get`, for one), and under any other id the stock http blocker (`external:http:*`)
   catches it there (measured 2026-10-04: "Blocked mirror for repositories: [pkg-mirror (http://…)]"). An exact id
   match is chosen before any pattern, so `central` maps back to itself. The entrypoint keeps
   the image's original as `settings.xml.stock` and rebuilds the file from it on every start. The mirror is
   inserted after the stock `maven-default-http-blocker`, which wins first, so a remote `http:` repository stays
   blocked as before. The rest of the stock file is kept. Only `central` is mirrored: the cache holds only Maven
   Central, and quvi's pom declares a second repository (`cubrid`, `https://maven.cubrid.org`) that must keep
   resolving directly (§3).
6. **The entrypoint rewrites all of this on every start**, from `QPLAY_PACKAGE_MIRROR`, before it branches between
   the process-serving and the dockerd modes. A sandbox restarted with `docker start` therefore ends up the same
   as a new one. The PR sandbox never sets the variable, so the files stay absent there.
7. **A sandbox made with another setting is replaced at its next turn.** Env is fixed at `docker run`, so the value
   is recorded as the label `qplay.chat.package-mirror` and compared on each turn, as the memory ceiling is
   (ADR qp0173). The volume stays. One exception: a sandbox with background work running keeps its old container
   until that work ends (ADR qp0182).

## 3. Alternatives

- **`UV_DEFAULT_INDEX` / `UV_INDEX_URL` env** (the issue's first table): rejected by 2.3. Every `uv lock` in a
  sandbox would write the mirror's address into the repository.
- **`PIP_INDEX_URL` env** in place of `/etc/pip.conf`: it would work. A file keeps all three settings for the
  `uv pip` and pip installers in one place, and env would take precedence over a repository's own `pip.conf`.
- **`~/.m2/settings.xml`**: it is on the person's volume. A file written there would outlive the setting, and it
  would overwrite one the person keeps there.
- **Baking the URL into the image**: this ties an address that control-plane owns to the image tag, and leaves no
  way to turn it off.
- **`mirrorOf *`** in place of `central`: every repository a build declares would go to a cache that holds only
  Maven Central. quvi's `quvi/pom.xml` declares a second repository, `cubrid` at `https://maven.cubrid.org`, for the
  CUBRID JDBC driver, so its resolution would break in the sandbox. With `central` only, every other repository is
  fetched directly, as before.
- **Leaving running sandboxes alone until the image changes**: the setting would then take effect at some
  unrelated later deploy, not when control-plane sets it.

## 4. Consequences

- npm and Maven have no fallback. While the mirror is down, `npm install` and Maven builds in the conversation
  sandboxes fail until the setting is emptied. Go falls back to `direct`, and pip and `uv pip` fail like npm.
- Only Maven Central is cached. A repository declared beside it, such as quvi's `cubrid`, is fetched directly and
  uncached, as before.
- `uv run`, `uvx`, `uv tool` and uv's project commands do not use the mirror. They go to PyPI as before.
- Turning the setting on, changing it or turning it off replaces every conversation sandbox at its next turn, once.
  This is a cold container start, and the volume is kept.
- The PR sandbox, the edit sandbox, the preview containers and the dojo do not change.
