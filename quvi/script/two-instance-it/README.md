# Two quring-agent instances on a real docker

What a blue-green switch on one server (control-plane#974) must not break, checked with two agents over one PostgreSQL,
an nginx whose upstream is changed by a reload, and a docker daemon of their own for the conversations' containers.
On a runner: the workflow `two-instance-it.yml`, by hand on any branch.

Unit tests use a fake docker and one process; this is the part they cannot reach.

```
python3 script/two-instance-it/run.py --agent-image ghcr.io/daquv-core/quvi-agent:latest
```

Needs a docker daemon that allows a privileged container, `docker compose`, Python 3.10+, about 8 GB of memory and 5 GB of
disk. It publishes no port, names everything after its own compose project and removes it at the end.
`--jar quvi-agent/target/quvi-agent-*.jar.original` runs the classes built here inside that image, as long as the
libraries are the same. `--image-cache VOLUME` keeps the sandbox image in a volume of yours between runs.

| Check | What it does |
|---|---|
| 1 | a turn under way when the switch comes ends on the old instance, and a stream opened before goes on |
| 2 | words, an answer, a card, a tool stop and an interrupt sent after the switch reach the old instance; never two running turns in one conversation |
| 3 | a trigger due at the switch fires once, on the new instance |
| 4 | the next turn uses the container the old instance made |
| 4 | a long drain: a turn that outlasts the idle limit and many stale limits and sweeps, while other turns run on the new instance, still runs a command, waits on a card and ends |
| 5 | the old instance is stopped with turns in it (the cap, or a person in a hurry): each is cut and continued once, after the old process is gone |
| 9 | rows holding coded values that only a newer version knows (enum columns, text codes, a saved JSON object) are stored after the switch: a turn on the old instance keeps its tools and ends, the new one works too, and the rows are left as they were |
| 6 | the owner is killed: the cut is recorded after the stale limit and continued once |

With `--old-image`, only this: the previous version runs a whole turn, takes a new one and restarts on the schema the new
one migrated. A published image refuses to serve without a License, so both images are built without a commit stamp.

The model is `llm/fake_llm.py`, which plays the steps written in the message, so the native loop runs without an account.
The real Claude Code and the real Codex run in their containers, against `llm/fake_anthropic.py` and `llm/fake_codex.py`, which play
the same steps as their providers; no person's login is used, and Codex signs in with a key instead of a ChatGPT login.
Not played: a question Codex asks. Production drives docker over ssh on another box;
here it is TCP on the project's own network.

`switcher.py --switcher DIR --agent-image IMAGE` runs the same two agents under control-plane's own switcher. DIR holds its
`quring-slot` and `front-nginx.conf.j2`. It checks the first turning on, a deploy with turns under way, `back`, a deploy that
waits for the drain, `cut`, and going back to one container and on again. With `--before-image`
the single container runs that version, and a last step pins it while the slots stay on, then goes forward again (needs the
`quring-slot` of control-plane#1185 or later). Without `--before-image` that step is left out. It does not run the ansible role.

`--rest` instead lets conversations of Claude Code and Codex go after a minute without words and takes them up again: in the same
session, with background work under way (not let go), with their account changed in between, on the other instance, and after their
container stopped.

`--hours N` instead keeps one turn under way for N hours on the instance that drains.

`IT_CAP_S`, `IT_STALE_MS` and `IT_IDLE_TTL_MINUTES` change the shortened limits. On an image without
`/internal/instance` only the checks that need no switch run, and the others print `NOT RUN`.
