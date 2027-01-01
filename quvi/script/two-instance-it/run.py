#!/usr/bin/env python3
"""Two quring-agent instances and a real docker: what a blue-green switch must not break.

Every check reads what a person or an operator could: the product's API, the workflow rows of this run's own throwaway
database, and docker. Needs a docker daemon it may use, `docker compose`, and Python 3.10+; nothing else.

    python3 script/two-instance-it/run.py --agent-image IMAGE [--orchestrator native|claude|codex] [--keep]

Exit code: 0 when every check that ran passed, 1 when one failed. What could not run is printed as NOT RUN with its
reason, never as passed.
"""
import argparse
import contextlib
import base64
import json
import os
import re
import shlex
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.error
import urllib.request
import uuid
import zipfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
A, B = "quring-agent-a", "quring-agent-b"
FORWARDED = "X-Quring-Forwarded-By"
# The two people with a PC: one whose app is of before the handover, one whose app can hold two links.
PC_PEOPLE = ("old-app@example.com", "new-app@example.com")
SITE = "http://quring.invalid"
NAME = {A: "quring-app-agent-a", B: "quring-app-agent-b"}

CAP_S = int(os.environ.get("IT_CAP_S", "15"))
STALE_MS = int(os.environ.get("IT_STALE_MS", "12000"))
IDLE_TTL_MIN = int(os.environ.get("IT_IDLE_TTL_MINUTES", "1"))

# A turn of the old instance that outlasts, while it drains, the idle limit and many stale limits and sweeps.
LONG_S = IDLE_TTL_MIN * 60 + 45

KST = timezone(timedelta(hours=9))


class Failed(AssertionError):
    pass


class NotRun(Exception):
    pass


def check(ok, what):
    if not ok:
        raise Failed(what)


def wait_for(what, fn, timeout=30.0, every=0.4):
    end = time.monotonic() + timeout
    last = None
    while time.monotonic() < end:
        try:
            last = fn()
            if last:
                return last
        except (urllib.error.URLError, OSError) as e:
            last = e
        time.sleep(every)
    raise Failed(f"waited {timeout:.0f}s for: {what} (last: {last!r})")


class DockerStack:
    """The compose project of this run. Only what carries its project name is ever removed."""

    def __init__(self, args):
        self.project = args.project
        self.env = {**os.environ, "IT_SANDBOX_IMAGE": args.sandbox_image, "IT_STALE_MS": str(STALE_MS),
                    "IT_IDLE_TTL_MINUTES": str(IDLE_TTL_MIN), "IT_INSTANCE_KEY": args.key,
                    "IT_ADMIN_PASSWORD": args.password, "IT_AT_REST_KEY": base64.b64encode(os.urandom(32)).decode(),
                    "IT_AGENT_IMAGE": f"{args.project}-agent",
                    "IT_AGENT_IMAGE_A": f"{args.project}-agent" + ("-old" if args.old_image else ""),
                    "IT_DIND_VOLUME": args.image_cache or f"{args.project}_dind",
                    "IT_INSECURE_REGISTRY": args.sandbox_image.split("/")[0]}
        # What a deployment that sets none of them has, when the run is as long as a real drain.
        self.env.update({"IT_STALE_MS": "90000", "IT_IDLE_TTL_MINUTES": "120", "IT_REAP_MS": "300000", "IT_HEARTBEAT_MS": "15000",
                         "IT_SWEEP_MS": "60000"} if args.hours else
                        {"IT_REAP_MS": "5000", "IT_HEARTBEAT_MS": "2000", "IT_SWEEP_MS": "3000"})
        # Production's own unless the run is about rest: then a minute, and containers that outlast it long enough to be looked at.
        self.env.update({"IT_REST_MINUTES": "1", "IT_REST_CHECK_MS": "5000", "IT_IDLE_TTL_MINUTES": "8"} if getattr(args, "rest", False) else
                        {"IT_REST_MINUTES": "15", "IT_REST_CHECK_MS": "60000"})
        self.image_cache = args.image_cache
        # One instance as production runs it now: no address, no key, a docker of its own.
        # Both instances, the whole run: containers that reach the server, and Claude Code beside the server's own loop.
        self.full = not (args.single or args.old_image)
        self.orchestrator_image = args.orchestrator_image
        self.env.update({"IT_SANDBOX_NETWORK": "conversations", "IT_SANDBOX_MEMORY": "1500m", "IT_ORCHESTRATOR_IMAGE": "it-orchestrator",
                         "IT_PROVIDER_PROXY": "http://llm.it.test:8001"} if self.full else
                        {"IT_SANDBOX_NETWORK": "", "IT_SANDBOX_MEMORY": "256m", "IT_ORCHESTRATOR_IMAGE": "", "IT_PROVIDER_PROXY": ""})
        self.env.update({"IT_ID_A": "quring-app-agent", "IT_ADDRESS_A": "", "IT_SHARED": "false", "IT_INSTANCE_KEY": ""}
                        if args.single else
                        {"IT_ID_A": NAME[A], "IT_ADDRESS_A": f"http://{A}:8020", "IT_SHARED": "true"})
        self.agent_image, self.jar, self.old_image = args.agent_image, args.jar, args.old_image
        self.file = HERE / "docker-compose.yml"
        self.ips = {}
        self.front = None

    def docker(self, *args, ok=True, timeout=300, input=None):
        done = subprocess.run(["docker", *args], capture_output=True, text=True, timeout=timeout, env=self.env, input=input)
        if ok and done.returncode != 0:
            raise RuntimeError(f"docker {' '.join(args[:6])}: {done.stderr.strip()[-600:]}")
        return done.stdout.strip()

    def compose(self, *args, **kw):
        return self.docker("compose", "-p", self.project, "--project-directory", str(HERE), "-f", str(self.file), *args, **kw)

    def up(self):
        with tempfile.TemporaryDirectory() as context:
            shutil.copytree(ROOT / "quvi-agent/src/test/resources/db", f"{context}/fixture/db")
            os.mkdir(f"{context}/overlay")
            Path(f"{context}/fixture/ssh-reach.json").write_text(json.dumps({"people": {who: [
                {"host": "box", "address": "192.0.2.1", "port": 22, "user": "it", "route": "vpn", "tier": 2}] for who in PC_PEOPLE}}))
            if self.jar:
                self._overlay(f"{context}/overlay/app.jar")
            subprocess.run(["chmod", "-R", "a+rX", context], check=True)
            for tag, image in {self.env["IT_AGENT_IMAGE"]: self.agent_image,
                               self.env["IT_AGENT_IMAGE_A"]: self.old_image or self.agent_image}.items():
                self.docker("build", "-q", "-t", tag, "--build-arg", f"AGENT_IMAGE={image}",
                            "-f", str(HERE / "agent/Dockerfile"), context)
        subprocess.run(["sh", str(HERE / "llm/tls.sh"), str(HERE / "llm/tls")], check=True)
        self.compose("up", "-d", "--build", "--wait", "dind", "db")
        # A run that was stopped by force may have left its containers in a kept image cache.
        self._empty_dind()
        if not self.inner("images", "-q", self.env["IT_SANDBOX_IMAGE"]):
            self._bring_image(self.env["IT_SANDBOX_IMAGE"])
        if self.full:
            # Not dind's own: each container listens on a port of its own loopback for its proxy, as in a deployment.
            self.inner("network", "create", "conversations", ok=False)
            self._bring_image(self.orchestrator_image)
            # Claude Code and Codex trust the authority of the script that plays their providers.
            self.docker("cp", str(HERE / "llm/tls/ca.pem"), f"{self._id('dind')}:/ca.pem")
            self.docker("exec", "-i", self._id("dind"), "sh", "-c", "mkdir -p /it && cp /ca.pem /it/ && cat > /it/Dockerfile"
                        " && docker build -q -t it-orchestrator /it", timeout=600, input=(
                            f"FROM {self.orchestrator_image}\nCOPY --chmod=644 ca.pem /it-ca.pem\nENV NODE_EXTRA_CA_CERTS=/it-ca.pem SSL_CERT_FILE=/it-ca.pem\n"))
            # The first start reads hundreds of megabytes of programs from the disk of a busy runner.
            began = time.monotonic()
            self.inner("run", "--rm", "it-orchestrator", "sh", "-c",
                       "cat $(find /opt/quring /usr/local/bin -type f -size +1M) | wc -c; node --version", timeout=600)
            print(f"the orchestrator image read once in {time.monotonic() - began:.0f}s", flush=True)
        self.compose("up", "-d", "--build", "llm", *self.first())
        if self.full:
            # Seen from where the conversations' containers are; a turn of Claude Code ends at once when its proxy is not there.
            def seen(*what):
                return self.docker("exec", self._id("dind"), "sh", "-c", "docker run --rm --network conversations --entrypoint bash it-orchestrator -c "
                                   + shlex.quote("; ".join(what)) + " 2>&1", ok=False)
            try:
                wait_for("the providers' port", lambda: seen("exec 3<>/dev/tcp/llm.it.test/8001 && echo yes").endswith("yes"), 40, 1)
            except Failed:
                llm = self.url("llm", 8001).removeprefix("http://").split(":")[0]
                print(seen("cat /etc/resolv.conf", "getent hosts llm.it.test", f"timeout 5 bash -c 'exec 3<>/dev/tcp/{llm}/8001' && echo by-address"), flush=True)
                print(self.inner("network", "inspect", "conversations", ok=False)[:1500], self.docker(
                    "exec", self._id("dind"), "sh", "-c", "cat /etc/resolv.conf; nslookup llm; iptables -t nat -S | head -40", ok=False), flush=True)
                raise

    def first(self):
        """The agent that is started first, last in the list, and what stands before it."""
        return "nginx", A

    def _overlay(self, target):
        """The image's own app.jar with this build's classes in place of its own; the libraries stay the image's."""
        box = self.docker("create", self.agent_image)
        try:
            self.docker("cp", f"{box}:/app/app.jar", target + ".base")
        finally:
            self.docker("rm", box)
        with zipfile.ZipFile(target + ".base") as base, zipfile.ZipFile(self.jar) as built, \
                zipfile.ZipFile(target, "w") as out:
            # Libraries stay stored, as they came: Spring Boot opens a nested jar only when it is not compressed. The
            # directory entry itself is what it looks the classes up by.
            for item in base.infolist():
                if item.filename == "BOOT-INF/classes/" or not item.filename.startswith("BOOT-INF/classes/"):
                    out.writestr(item, base.read(item))
            for name in built.namelist():
                if not name.startswith("META-INF/MANIFEST"):
                    out.writestr("BOOT-INF/classes/" + name, built.read(name), zipfile.ZIP_DEFLATED)
        os.remove(target + ".base")

    @contextlib.contextmanager
    def docker_away(self, how):
        """The agent cannot reach the conversations' docker, whose containers go on: its name is unknown, or it refuses."""
        dind = self._id("dind")
        if how == "refuses":
            rule = ["INPUT", "!", "-i", "lo", "-p", "tcp", "--dport", "2375", "-j", "REJECT", "--reject-with", "tcp-reset"]
            self.docker("exec", dind, "iptables", "-I", *rule)
        else:
            network = self.docker("inspect", "-f", "{{range $n, $_ := .NetworkSettings.Networks}}{{$n}}{{end}}", dind)
            self.docker("network", "disconnect", network, dind)
        try:
            yield
        finally:
            if how == "refuses":
                self.docker("exec", dind, "iptables", "-D", *rule)
            else:
                self.docker("network", "connect", "--alias", "dind", network, dind)

    def inner(self, *args, **kw):
        """docker of the conversations' containers."""
        return self.docker("exec", self._id("dind"), "docker", *args, **kw)

    def _bring_image(self, image):
        try:
            self.inner("pull", "-q", image, timeout=900)
        except RuntimeError:
            # A private registry: the host's docker holds the login, the inner one does not.
            # Built here, from this branch: no registry has it.
            if not self.docker("images", "-q", image):
                self.docker("pull", "-q", image, timeout=900)
            with subprocess.Popen(["docker", "save", image], stdout=subprocess.PIPE, env=self.env) as saved:
                subprocess.run(["docker", "exec", "-i", self._id("dind"), "docker", "load", "-q"], stdin=saved.stdout,
                               stdout=subprocess.DEVNULL, check=True, timeout=900, env=self.env)
            check(self.inner("images", "-q", image), f"{image} is in the inner docker")

    def _empty_dind(self):
        for box in self.inner("ps", "-aq").split():
            self.inner("rm", "-f", box)
        self.inner("volume", "prune", "-af")

    def start(self, service):
        self.compose("up", "-d", "--no-deps", service)
        self.ips.pop(service, None)

    def replace(self, service, image):
        """A deploy as it is now: the container is made again from another image."""
        self.env["IT_AGENT_IMAGE_A"] = image
        self.start(service)

    def _id(self, service):
        return self.compose("ps", "-a", "-q", service)

    def url(self, service, port=8020):
        if service not in self.ips:
            self.ips[service] = self.docker(
                "inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", self._id(service))
        return f"http://{self.ips[service]}:{port}"

    def llm_url(self):
        return "http://llm:8000/v1"

    def send_front_to(self, service):
        """What the switcher does: one upstream, chosen by it, and a reload that leaves open connections on the old one."""
        conf = "map $http_upgrade $connection_upgrade { default upgrade; '' ''; }\n"
        conf += "".join(f"server {{ listen {p}; client_max_body_size 0; location / {{ proxy_pass http://{service}:{p};"
                       " proxy_http_version 1.1; proxy_set_header Host $http_host; proxy_buffering off;"
                       " proxy_set_header Upgrade $http_upgrade; proxy_set_header Connection $connection_upgrade;"
                       " proxy_read_timeout 1h; } }\n" for p in (8020, 8021))
        nginx = self._id("nginx")
        self.docker("exec", "-i", nginx, "sh", "-c", "cat > /etc/nginx/conf.d/default.conf", input=conf)
        self.docker("exec", nginx, "nginx", "-s", "reload")
        self.front = self.url("nginx")
        time.sleep(0.5)

    def stop(self, service):
        self.compose("stop", service)

    def kill(self, service):
        self.docker("kill", "-s", "KILL", self._id(service))

    def pause(self, service):
        self.docker("pause", self._id(service))

    def unpause(self, service):
        self.docker("unpause", self._id(service))

    def read(self, session, name):
        return self.inner("exec", self.container(session)["id"], "cat", f"/work/{name}")

    def processes(self, box=None):
        """{pid: command line} in a conversation's container, or in the first agent's."""
        read = 'for d in /proc/[0-9]*; do printf "%s " "${d##*/}"; tr "\\0\\n" "  " < "$d/cmdline"; echo; done 2>/dev/null; true'
        out = self.inner("exec", box, "sh", "-c", read) if box else self.docker("exec", self._id(A), "sh", "-c", read)
        return {pid: line for pid, _, line in (x.partition(" ") for x in out.splitlines()) if line.strip()}

    def sql(self, statement):
        out = self.docker("exec", "-i", self._id("db"), "psql", "-U", "postgres", "-d", "agent", "-v", "ON_ERROR_STOP=1", "-qAtF", "\x1f",
                          input=statement)
        return [line.split("\x1f") for line in out.splitlines()]

    def container(self, session):
        ids = self.inner("ps", "-aq", "--no-trunc", "--filter", f"label=quring.agent.sandbox.session={session}").split()
        if not ids:
            return None
        seen = json.loads(self.inner("inspect", ids[0]))[0]
        return {"id": ids[0], "running": seen["State"]["Running"], "started": seen["State"]["StartedAt"], "count": len(ids)}

    def dump(self):
        for service in ("llm", A, B):
            print(f"----- {service} log (tail)", flush=True)
            print(self.compose("logs", "--no-color", "--tail", "700", service, ok=False)[-90000:], flush=True)

    def down(self):
        if self.image_cache:
            self._empty_dind()
            self.compose("rm", "-sfv", "dind", ok=False)
            # Removed by `down -v` otherwise: it is named in the file.
            self.compose("down", "--remove-orphans", "--rmi", "local", ok=False)
            for name in ("agent-workspace", "agent-credentials"):
                self.docker("volume", "rm", f"{self.project}_{name}", ok=False)
        else:
            self.compose("down", "-v", "--remove-orphans", "--rmi", "local", ok=False)
        self.docker("image", "rm", self.env["IT_AGENT_IMAGE"], self.env["IT_AGENT_IMAGE_A"], ok=False)


class Api:
    def __init__(self, stack, args):
        self.stack, self.args = stack, args
        self.token = None
        self.sessions = []

    def call(self, method, path, body=None, base=None, headers=None, timeout=60):
        data = None if body is None else json.dumps(body).encode()
        h = {"Content-Type": "application/json", **(headers or {})}
        if self.token and "Authorization" not in h:
            h["Authorization"] = f"Bearer {self.token}"
        request = urllib.request.Request((base or self.stack.front) + path, data=data, method=method, headers=h)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as r:
                raw, status, got = r.read(), r.status, r.headers
        except urllib.error.HTTPError as e:
            raw, status, got = e.read(), e.code, e.headers
        try:
            return status, json.loads(raw) if raw else None, got
        except ValueError:
            return status, raw.decode(errors="replace"), got

    def ok(self, method, path, body=None, **kw):
        status, answer, _ = self.call(method, path, body, **kw)
        check(status in (200, 204), f"{method} {path} answered {status}: {str(answer)[:300]}")
        return answer

    def as_new_person(self, name):
        """Another person of the deployment, signed in."""
        issued = self.ok("POST", "/api/admin/users", {"id": name, "name": name})
        other = Api(self.stack, self.args)
        other.sign_in(name, issued["password"])
        return other

    def sign_in(self, user="it-admin", password=None):
        password = password or self.args.password
        step, cookie = None, None
        for _ in range(4):
            if step is None:
                status, answer, got = self.call("POST", "/api/auth/login", {"loginId": user, "password": password})
            elif step["status"] == "changePassword":
                password = "It-" + uuid.uuid4().hex
                status, answer, got = self.call("POST", "/api/auth/password", {"ticket": step["ticket"], "password": password})
            else:
                break
            check(status == 200, f"sign-in answered {status}: {answer}")
            step = answer
            for line in got.get_all("Set-Cookie") or []:
                if line.startswith("quvi_login="):
                    cookie = line.split(";")[0]
            if step["status"] == "signedIn":
                break
        check(cookie, f"signed in: {step}")
        self.cookie, self.password = cookie, password
        self.token = self.ok("POST", "/api/auth/token", headers={"Cookie": cookie})["accessToken"]

    def register_model(self):
        saved = self.ok("POST", "/api/admin/llm/providers", {"name": "script", "modelType": "vllm",
                        "url": self.stack.llm_url(), "credentials": {"api_key": "none"}})
        self.ok("POST", "/api/admin/llm/models", {"providerId": saved["providers"][0]["id"], "name": "script",
                "modelName": "script", "maxTokens": 4096, "contextWindowTokens": 200000})
        if self.stack.full:
            self.ok("POST", "/api/admin/claude-accounts", {"name": "script", "token": "sk-ant-oat01-played-by-a-script"})
            self.ok("POST", "/api/admin/codex-accounts", {"name": "script-codex"})
            self.stack.docker("exec", "-i", self.stack._id(self.stack.first()[-1]), "sh", "-c", "cat > /app/credentials/.codex-script-codex/auth.json",
                              input=json.dumps({"auth_mode": "apikey", "OPENAI_API_KEY": "sk-played-by-a-script"}))

    def open(self, plan, base=None, orchestrator=None):
        body = {"firstMessage": "PLAN " + json.dumps(plan, ensure_ascii=False), "clientRequestId": uuid.uuid4().hex,
                "orchestrator": orchestrator or self.args.orchestrator}
        session = self.ok("POST", "/api/sessions", body, base=base)["id"]
        self.sessions.append(session)
        return session

    def say(self, session, text, **kw):
        return self.ok("POST", f"/api/sessions/{session}/messages", {"text": text, "clientRequestId": uuid.uuid4().hex}, **kw)

    def entries(self, session, **kw):
        return self.ok("GET", f"/api/sessions/{session}/entries?limit=200", **kw)["entries"]

    def entry(self, session, kind, test=lambda e: True):
        found = [e for e in self.entries(session) if e.get("type") == kind and test(e)]
        return found[-1] if found else None

    def turns(self, session):
        """(workflow id, status, owner instance, interrupted reason), oldest first."""
        check(re.fullmatch(r"[\w-]+", session), session)
        return [tuple(r) for r in self.stack.sql(
            "SELECT workflow_id, workflow_status, coalesce(owner_instance,''), coalesce(interrupted_reason,'')"
            f" FROM quring_workflow WHERE session_id = '{session}' AND parent_workflow_id IS NULL ORDER BY workflow_seq;")]

    def instance(self, service):
        status, body, _ = self.call("GET", "/internal/instance", base=self.stack.url(service),
                                    headers={"Authorization": f"Bearer {self.args.key}"})
        return body if status == 200 else None

    def activate(self, service):
        said = self.ok("POST", "/internal/instance/activate", base=self.stack.url(service),
                       headers={"Authorization": f"Bearer {self.args.key}"})
        self.activated_at = datetime.now(KST)
        return said


class Socket(threading.Thread):
    """One WebSocket through the front, each text frame handed to `heard`, and how it was closed."""

    def __init__(self, url, path, headers):
        super().__init__(daemon=True)
        host, port = url.removeprefix("http://").split(":")
        self.sock = socket.create_connection((host, int(port)), timeout=10)
        self.sock.sendall((f"GET {path} HTTP/1.1\r\nHost: {host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                           f"Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\n"
                           + "".join(f"{k}: {v}\r\n" for k, v in headers.items()) + "\r\n").encode())
        self.stream = self.sock.makefile("rb")
        status = self.stream.readline().decode()
        check(" 101 " in status, f"the app's socket opened: {status}")
        while self.stream.readline().strip():
            pass
        self.sock.settimeout(None)
        self.closed = None

    def _send(self, op, data):
        mask = os.urandom(4)
        size = bytes([0x80 | len(data)]) if len(data) < 126 else b"\xfe" + len(data).to_bytes(2, "big")
        self.sock.sendall(bytes([0x80 | op]) + size + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

    def heard(self, said):
        raise NotImplementedError

    def run(self):
        try:
            while True:
                op, size = self.stream.read(2)
                size &= 0x7F
                if size > 125:
                    size = int.from_bytes(self.stream.read(2 if size == 126 else 8), "big")
                data = self.stream.read(size)
                if op & 15 == 8:
                    self.closed = int.from_bytes(data[:2], "big")
                    self._send(8, data)
                    break
                if op & 15 == 9:
                    self._send(10, data)
                elif op & 15 == 1:
                    self.heard(json.loads(data))
        except (OSError, ValueError):
            pass
        self.closed = self.closed or 1006
        self.sock.close()
        self.heard({"type": "closed"})


class Link(Socket):
    """One desktop app socket: what it was told, and how it was closed."""

    def __init__(self, url, cookie, handover, beside, tell):
        super().__init__(url, "/native/relay", {"Origin": SITE, "Cookie": cookie})
        self.tell, self.instance = tell, None
        hello = {"type": "hello", "device": "it-pc", "version": "9.9.9"}
        self._send(1, json.dumps({**hello, **({"handover": True} if handover else {}), **({"beside": True} if beside else {})}).encode())
        self.start()
        wait_for("ready", lambda: self.instance or self.closed, 10)
        check(self.instance, f"the app is linked: {self.closed}")

    def heard(self, said):
        if said["type"] == "ready":
            self.instance = said.get("instance") or "the only one"
        self.tell(self, said)

    def close(self):
        self.sock.shutdown(socket.SHUT_RDWR)


class PhoneLink(Socket):
    def __init__(self, phone):
        super().__init__(phone.api.stack.front, "/native/phone?every=45", {"Authorization": f"Bearer {phone.key}"})
        self.phone = phone
        self.start()

    def heard(self, said):
        self.phone.told(self, said)


class Phone:
    """A person's phone with the app on it: registered once, linked again a moment after each cut, and it answers what it gets."""

    def __init__(self, api):
        self.api, self.key = api, uuid.uuid4().hex + uuid.uuid4().hex
        self.got, self.closed, self.faults, self.on = [], [], [], True
        api.ok("POST", "/api/auth/phone", {"platform": "android", "key": self.key, "name": "it-phone", "canShow": True},
               headers={"Cookie": api.cookie, "Origin": SITE, "Authorization": ""})
        self.link = PhoneLink(self)

    def told(self, link, said):
        if said["type"] == "notice":
            self.got.append((said["id"], said["kind"], said["path"]))
            link._send(1, json.dumps({"type": "received", "id": said["id"], "outcome": "shown"}).encode())
        elif said["type"] == "beat":
            link._send(1, b'{"type":"beat"}')
        elif said["type"] == "closed":
            self.closed.append(link.closed)
            if self.on:
                threading.Timer(1, self._again).start()

    def _again(self):
        try:
            self.link = PhoneLink(self)
        except (OSError, Failed) as e:
            self.faults.append(str(e))
            if self.on:
                threading.Timer(2, self._again).start()

    def off(self):
        """Out of reach, until `back`."""
        self.on = False
        self.link.sock.shutdown(socket.SHUT_RDWR)

    def back(self):
        self.on = True
        self._again()


class Pc(threading.Thread):
    """A person's PC with the desktop app on it. It keeps files, and runs `hold N` by waiting that long."""

    def __init__(self, api, handover):
        super().__init__(daemon=True)
        self.api, self.handover = api, handover
        self.files, self.ran, self.faults, self.holding = {}, [], [], []
        self.links, self.told, self.taken = [], [], set()
        # Links whose server said it is being replaced, kept until it closes them; and those let go here.
        self.kept, self.dropped = [], []
        self.over = threading.Event()
        self._link()
        self.start()

    def _link(self):
        self.links.append(Link(self.api.stack.front, self.api.cookie, self.handover, bool(self.kept), self._told))

    def _again(self):
        try:
            if not self.over.is_set():
                self._link()
        except (OSError, Failed):
            self._later()

    def _later(self):
        """An installed app comes back after about this long."""
        threading.Timer(5, self._again).start()

    def _told(self, link, said):
        """As the app does (quvi-desktop/src/main/relay/link.ts): one link is kept beside the new one, and none twice to one server."""
        self.told.append((link.instance, said["type"]))
        if said["type"] == "draining":
            if any(x.instance == link.instance for x in self.kept):
                self.dropped.append(link)
                link.close()
                self._later()
            else:
                self.kept.append(link)
                threading.Thread(target=self._again, daemon=True).start()
        elif said["type"] == "closed":
            if link in self.kept:
                self.kept.remove(link)
            elif link not in self.dropped:
                self._later()

    def on(self):
        return [x.instance for x in self.links if not x.closed]

    def _call(self, method, path, body=None):
        headers = {"Cookie": self.api.cookie, "Origin": SITE, "Authorization": "", "x-quring-relay-caps": "remote,ask-fleet,secret"}
        return self.api.call(method, path, body, headers=headers)

    def run(self):
        while not self.over.wait(0.5):
            try:
                status, waiting, _ = self._call("GET", "/relay/pending")
                for call in waiting if status == 200 else []:
                    if call["id"] not in self.taken:
                        self.taken.add(call["id"])
                        threading.Thread(target=self._take, args=(call,), daemon=True).start()
            except OSError as e:
                self.faults.append(f"pending: {e}")

    def _take(self, call):
        try:
            status, said, _ = self._call("POST", f"/relay/{call['id']}/decision", {"approve": True, "device": "it-pc"})
            if status != 200 or not said["ok"]:
                self.faults.append(f"decision {status} {said}")
                return
            args, answer = call["args"], {"ok": True, "exitCode": 0, "stdout": ""}
            if call["tool"] == "remote_push":
                status, content, _ = self._call("GET", f"/relay/{call['id']}/content")
                if status != 200:
                    self.faults.append(f"content {status} {content}")
                self.files[args["path"]] = str(content)
            elif call["tool"] == "remote_pull":
                answer["contentBase64"] = base64.b64encode(self.files[args["path"]].encode()).decode()
            else:
                words = args["command"].split()
                if words[0] == "hold":
                    self.holding.append(call["id"])
                    time.sleep(int(words[1]))
                self.ran.append(args["command"])
                answer["stdout"] = f"pc-did-{words[-1]}\n"
            status, said, _ = self._call("POST", f"/relay/{call['id']}/result", answer)
            if status != 200:
                self.faults.append(f"result {status} {said}")
        except Exception as e:
            self.faults.append(f"{call['tool']}: {type(e).__name__} {e}")


class Watch(threading.Thread):
    """Samples how many turns of one conversation run at once, for the whole run."""

    def __init__(self, stack):
        super().__init__(daemon=True)
        self.stack, self.worst, self.samples, self.over = stack, {}, 0, threading.Event()

    def run(self):
        while not self.over.wait(0.5):
            try:
                rows = self.stack.sql("SELECT session_id, count(*) FROM quring_workflow WHERE workflow_status = 'running'"
                                      " AND parent_workflow_id IS NULL GROUP BY session_id;")
            except Exception:
                continue
            self.samples += 1
            for session, n in rows:
                self.worst[session] = max(self.worst.get(session, 0), int(n))


class Stream(threading.Thread):
    """The screen's event stream, opened before a switch and never opened again."""

    def __init__(self, api, session):
        super().__init__(daemon=True)
        self.api, self.session, self.at, self.ended, self.lines = api, session, [], None, []

    def run(self):
        request = urllib.request.Request(f"{self.api.stack.front}/api/sessions/{self.session}/stream",
                                         headers={"Authorization": f"Bearer {self.api.token}", "Accept": "text/event-stream"})
        try:
            with urllib.request.urlopen(request, timeout=120) as r:
                for line in r:
                    if line.startswith(b"data:"):
                        self.at.append(time.monotonic())
                        self.lines.append(line.decode(errors="replace")[:300])
        except Exception as e:
            self.ended = repr(e)
        self.ended = self.ended or "closed"


def bash(command, seconds=None):
    args = {"command": command}
    if seconds:
        args["timeoutSeconds"] = seconds
    return {"tool": "Bash", "args": args}


class Run:
    def __init__(self, stack, api, args):
        self.stack, self.api, self.args = stack, api, args
        self.results = []
        self.has_contract = False
        self.hidden_at = None

    def step(self, name, fn, known=None):
        """known: why this one is expected to fail; its failure is shown apart and does not fail the run."""
        started = time.monotonic()
        try:
            note = fn() or ""
            self.results.append(("PASS", name, note))
        except NotRun as e:
            self.results.append(("NOT RUN", name, str(e)))
        except Exception as e:
            if not isinstance(e, Failed):
                traceback.print_exc()
            self.results.append(("KNOWN" if known else "FAIL", name, f"{type(e).__name__}: {e}" + (f" ({known})" if known else "")))
        status, _, note = self.results[-1]
        print(f"[{time.monotonic() - started:5.1f}s] {status:7} {name}" + (f" - {note}" if note else ""), flush=True)
        # As each one ends: a run that is cut later still shows what it had.
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
                f.write(f"- **{status}** {name}" + (f": {str(note)[:300]}" if note else "") + "\n")

    # ----- the stack

    def ready(self, service, timeout=300):
        wait_for(f"{service} /health/ready", lambda: self.api.call(
            "GET", "/health/ready", base=self.stack.url(service), timeout=3)[0] == 200, timeout, 1)

    def boot(self):
        self.stack.up()
        self.ready(A)
        self.stack.send_front_to(A)
        self.api.sign_in()
        self.api.register_model()
        self.stack.start(B)
        self.ready(B)
        a, b = self.api.instance(A), self.api.instance(B)
        self.has_contract = bool(a and b)
        if not self.has_contract:
            return "both ready; this image has no /internal/instance"
        check((a["state"], b["state"]) == ("active", "passive"), f"first active, second passive: {a} {b}")
        check(b["drained"] is True and a["drained"] is False, f"drained only where nothing is served: {a} {b}")
        check(a.get("handover") is True and b.get("handover") is True, f"both may be switched: {a} {b}")

    def contract(self):
        if not self.has_contract:
            raise NotRun("this image has no /internal/instance")

    def running_on(self, session, service, n=1):
        turns = self.api.turns(session)
        return len(turns) == n and turns[-1][1:3] == ("running", NAME[service])

    def ended(self, session, n=1, status="completed", timeout=60):
        def done():
            turns = self.api.turns(session)
            return turns if len(turns) >= n and all(t[1] != "running" for t in turns) else None
        turns = wait_for(f"{session}: {n} turn(s) ended", done, timeout)
        check(len(turns) == n, f"{n} turn(s) expected: {turns}")
        check(turns[-1][1] == status, f"the last turn {status}: {turns}")
        return turns

    def saw(self, session, words, api=None):
        """The last command ran, and answered these words to the model."""
        api = api or self.api
        ran = [e for e in api.entries(session) if e["type"] == "toolCall"][-1]
        final = [e for e in api.entries(session) if e["type"] == "agentMessage"][-1]
        check(ran["state"] == "ok" and words in final["text"].split("| saw:")[-1].replace("\\n", " "), f"{words!r} from {ran}: {final['text'][-400:]}")

    def one_turn(self):
        s = self.api.open([bash("echo one > outputs/one.txt; cat outputs/one.txt"), {"text": "done", "secs": 1}])
        turns = self.ended(s)
        tool = self.api.entry(s, "toolCall", lambda e: e["name"] == "Bash")
        check(tool and tool["state"] == "ok", f"the command ran in a container: {tool}")
        check(self.stack.container(s), "the conversation has a container")
        return f"turn on {turns[0][2]}"

    def switch(self, to, gap=0):
        """gap: seconds in which the front still leads to the old one, which already knows that it is being replaced."""
        self.api.activate(to)
        time.sleep(gap)
        self.stack.send_front_to(to)

    # ----- the switch, with every kind of turn under way

    def before_switch(self):
        self.contract()
        api = self.api
        self.kept = api.open([bash(f"sleep 3; echo {i}") for i in range(8)] + [{"text": "kept to the end", "secs": 4}])
        # Ends when the words have reached it, however long the switch takes.
        self.words = api.open([bash("until [ -e go ]; do sleep 0.5; done; echo slept", 300)])
        self.halt = api.open([{"text": "never said", "secs": 90}])
        self.tool = api.open([bash("sleep 120; echo late", 200), {"text": "after the tool", "secs": 0}])
        self.asked = api.open([{"tool": "AskUserQuestion", "args": {"questions": [
            {"header": "Pick", "question": "Which one?", "options": [{"label": "left"}, {"label": "right"}]}]}}])
        self.card = api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": "later", "source": "ONCE",
                                                               "afterMinutes": 600, "message": "PLAN []"}}])
        self.made = api.open([bash("echo from-the-old > outputs/made.txt"), {"text": "made", "secs": 0}])
        # Longer than the idle limit, so only being busy keeps its container.
        self.long = api.open([bash(f"sleep {LONG_S}; echo survived > outputs/survived.txt", 400), bash("echo second > outputs/second.txt"),
                              {"tool": "EditTrigger", "args": {"op": "create", "name": "from-the-long-drain", "source": "ONCE",
                                                               "afterMinutes": 600, "message": "PLAN []"}},
                              {"text": "the long one is done", "secs": 1}])
        # Its container stands idle past the limit in the middle of the turn, while the model thinks.
        self.quiet = api.open([bash("echo early > outputs/early.txt"),
                               {**bash("cat outputs/early.txt"), "secs": LONG_S - 20}, {"text": "quiet done", "secs": 0}])
        # Hidden from the new one while it runs: quiet for longer than the three minutes after which a removal is carried out.
        self.hidden = api.open([bash("sleep 200; echo first >> outputs/hidden.txt", 400), bash("echo after the removal was put off"),
                                {"text": "hidden done", "secs": 10}])
        # Hidden as a person does it: the request goes on to the old one, which leaves the container to the idle sweep.
        self.left = api.open([bash("sleep 60; echo stayed > outputs/left.txt"), {"text": "left done", "secs": 0}])
        self.idle = api.open([{"text": "idle", "secs": 0}])
        # Goes on only after a newer version has stored values this one does not know.
        self.unread = api.open([bash("until [ -e go ]; do sleep 0.5; done; echo seen", 300),
                                {"tool": "WaitFor", "args": {"operation": "start", "waitsFor": "later",
                                                             "at": (datetime.now(KST) + timedelta(days=30)).isoformat(timespec="seconds")}},
                                {"tool": "ListTriggers", "args": {}}, bash("echo after"), {"text": "unread done", "secs": 0}])
        self.sub_sessions_open()
        self.ended(self.made)
        self.ended(self.idle)
        wait_for("question open", lambda: api.entry(self.asked, "question", lambda e: e["state"] == "open"))
        wait_for("card waiting", lambda: api.entry(self.card, "confirmation", lambda e: e["state"] == "waiting"))
        for s in (self.kept, self.words, self.halt, self.tool, self.long, self.hidden, self.left, self.unread):
            wait_for(f"{s} running on a", lambda s=s: self.running_on(s, A))
        self.long_box = wait_for("container of the long turn", lambda: self.stack.container(self.long))
        self.hidden_box = wait_for("container of the hidden turn", lambda: self.stack.container(self.hidden))
        self.left_box = wait_for("container of the turn left alone", lambda: self.stack.container(self.left))
        self.made_box = self.stack.container(self.made)
        # Due at the moment of the switch.
        due = datetime.now(KST) + timedelta(seconds=9)
        planner = api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": "at-the-switch", "source": "ONCE",
                                                             "fireAt": due.strftime("%Y-%m-%dT%H:%M:%S"),
                                                             "message": 'PLAN [{"text": "fired", "secs": 1}]'}}])
        card = wait_for("trigger card", lambda: api.entry(planner, "confirmation", lambda e: e["state"] == "waiting"))
        api.ok("POST", f"/api/sessions/{planner}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        self.stream = Stream(api, self.kept)
        self.stream.start()
        wait_for("the stream speaks", lambda: self.stream.at)
        time.sleep(max(0.0, (due - datetime.now(KST)).total_seconds() - 0.3))

    def sub_sessions_open(self):
        """The default chat hands work to three sessions, which are under way on the old instance at the switch."""
        api = self.api
        listed = api.ok("GET", "/api/sessions")["items"]
        self.chat = next((x["id"] for x in listed if x.get("defaultChat")), None)
        check(self.chat, "the person has a default chat")
        work = {"sub-words": [bash("sleep 45; echo slept", 200)], "sub-stop": [{"text": "never said", "secs": 200}],
                "sub-ask": [{"tool": "AskUserQuestion", "args": {"questions": [{"header": "Pick", "question": "Which one?"}]}}]}
        api.say(self.chat, "PLAN " + json.dumps([{"tool": "EditSessions", "args": {
            "operation": "open", "title": title, "task": title, "goal": "SUBPLAN " + json.dumps(plan)}} for title, plan in work.items()]
            + [{"text": "handed over", "secs": 0}]))
        # Its first turn only: the news of a question may already have opened the next.
        wait_for("the work is handed over", lambda: [t[1] for t in api.turns(self.chat)][:1] == ["completed"], 60)
        subs = {x.get("task") or x["title"]: x["id"] for x in api.ok("GET", f"/api/sessions/{self.chat}/sub-sessions")["items"]}
        check(set(work) <= set(subs), f"three sessions opened: {subs} {api.entry(self.chat, 'toolCall')}")
        self.subs = {title: subs[title] for title in work}
        for title, s in self.subs.items():
            wait_for(f"{title} running", lambda s=s: self.running_on(s, A))
        wait_for("its question", lambda: api.entry(self.subs["sub-ask"], "question", lambda e: e["state"] == "open"))

    def chat_reaches_sub_sessions(self):
        """The default chat's own turn runs on the new instance; the sessions it speaks to still run on the old one."""
        self.contract()
        api, subs = self.api, self.subs
        question = api.entry(subs["sub-ask"], "question")
        api.say(self.chat, "PLAN " + json.dumps([
            {"tool": "EditSessions", "args": {"operation": "say", "sessionId": subs["sub-words"], "text": "and the columns"}},
            {"tool": "EditSessions", "args": {"operation": "answer", "sessionId": subs["sub-ask"], "questionId": question["id"],
                                              "answers": ["this one"]}},
            {"tool": "EditSessions", "args": {"operation": "stop", "sessionId": subs["sub-stop"]}},
            {"text": "told them", "secs": 0}]))
        card = wait_for("the stop card", lambda: api.entry(self.chat, "confirmation", lambda e: e["state"] == "waiting"))
        spoke = self.api.turns(self.chat)[-1]
        check(spoke[2] == NAME[B], f"the chat's turn runs on the new one: {spoke}")
        api.ok("POST", f"/api/sessions/{self.chat}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        calls = [e for e in api.entries(self.chat) if e["type"] == "toolCall" and e["name"] == "EditSessions"][-3:]
        states = [c["state"] for c in calls]
        stopped = self.ended(subs["sub-stop"], status="interrupted", timeout=20)
        answered = self.ended(subs["sub-ask"], timeout=20)
        worded = self.ended(subs["sub-words"], timeout=70)
        for turns in (stopped, answered, worded):
            check(turns[0][2] == NAME[A], f"on the old one: {turns}")
        check(api.entry(subs["sub-ask"], "question")["state"] == "answered", f"the question reads answered: {states}")
        final = api.entry(subs["sub-words"], "agentMessage")
        check(final and "and the columns" in final["text"], f"the running turn heard the words: {final} {states}")

    def do_switch(self):
        self.contract()
        api = self.api
        api.activate(B)
        a, b = api.instance(A), api.instance(B)
        check((a["state"], b["state"]) == ("draining", "active"), f"{a} {b}")
        check(a["turns"] >= 6 and a["drained"] is False, f"the old one counts its turns: {a}")
        # The proxy still sends to the old one: a new turn asked there must stand on the new one.
        api.say(self.idle, 'PLAN [{"text": "in the gap", "secs": 0}]', base=self.stack.url(A))
        self.stack.send_front_to(B)
        self.switched = time.monotonic()
        turns = self.ended(self.idle, 2)
        check(turns[-1][2] == NAME[B], f"a turn asked of the old one in the gap runs on the new one: {turns}")
        return f"{a['turns']} turns left on the old one"

    def values_of_a_newer_version(self):
        """Both instances run one image, so what a newer one would store is written by hand: names no version knows."""
        self.contract()
        check(self.running_on(self.unread, A), "its turn still runs on the old one")
        person = self.stack.sql(f"SELECT user_id FROM quring_workflow WHERE session_id = '{self.unread}';")[0][0]
        self.stack.sql(f"""
            INSERT INTO quring_group (group_id, group_nm, source_cd, created_by, created_at, updated_by, updated_at)
              VALUES (71, 'later', 'QURING', 'it', now(), 'it', now()), (72, 'later source', 'LATER', 'it', now(), 'it', now());
            INSERT INTO quring_group_member (group_id, user_id, source_cd, added_by, added_at)
              VALUES (71, '{person}', 'DIRECT', 'it', now()), (71, '{person}', 'LATER', 'it', now()), (72, '{person}', 'LATER', 'it', now());
            INSERT INTO quring_group_restriction (group_id, kind_cd, restriction_value)
              VALUES (71, 'LATER', 'a-later-server'), (72, 'LATER', 'another-later-server');
            INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)
              VALUES (7100001, '{person}', 'LATER', 'LATER', 'it', now());
            INSERT INTO quring_trigger (trigger_id, owner_id, trigger_nm, source_kind, enabled, enabled_at, next_fire_at,
                                        failure_count, read_failure_count, created_at, updated_at)
              VALUES (71, '{person}', 'later', 'LATER', 1, now(), now(), 0, 0, now(), now());
            INSERT INTO quring_trigger_fire (fire_id, trigger_id, event_key, fire_status, fired_at)
              VALUES (71, 71, 'later', 'LATER', now());
            INSERT INTO quring_mcp_server (server_nm, address, auth_mode, registered_by, registered_at)
              VALUES ('it-later', 'http://it-later.invalid/mcp', 'LATER', 'it', now());
            INSERT INTO quring_session_wait (wait_id, session_id, user_id, waits_for, source_server, call_tool, call_arguments,
                                             value_path, wanted_values, poll_minutes, next_read_at, wait_status, created_at)
              VALUES ('it-later', '{self.unread}', '{person}', 'later', '$later', 'later', '{{}}', '/x', '[]', 1, now(), 'waiting', now());
            INSERT INTO quring_text_store (entity_type, entity_id, field_name, seq, content)
              VALUES ('loopTuning', 'deployment', 'body', 0, '{{"cellOfALaterVersion": 1}}');""")
        self.stack.inner("exec", self.stack.container(self.unread)["id"], "touch", "/work/go")
        turns = self.ended(self.unread, timeout=90)
        check(turns[0][2] == NAME[A], f"on the old one: {turns}")
        states = [(e["name"], e["state"]) for e in self.api.entries(self.unread) if e["type"] == "toolCall"]
        used = [name for name, _ in states]
        check(all(state == "ok" for _, state in states) and "WaitFor" in used and "ListTriggers" in used
              and used.count("Bash") == 2, f"every tool worked: {states}")
        after = self.api.open([bash("echo on the new one"), {"text": "up", "secs": 0}])
        check(self.ended(after)[0][2] == NAME[B], "and the new one works on the same rows")
        kept = self.stack.sql("SELECT (SELECT count(*) FROM quring_group_restriction WHERE kind_cd = 'LATER'),"
                              " (SELECT count(*) FROM quvi_user_role WHERE role_cd = 'LATER'),"
                              " (SELECT count(*) FROM quring_trigger WHERE source_kind = 'LATER' AND enabled = 1),"
                              " (SELECT count(*) FROM quring_session_wait WHERE wait_id = 'it-later' AND wait_status = 'waiting');")
        check(kept == [["2", "1", "1", "1"]], f"what the newer version stored is as it was: {kept}")
        self.stack.sql("""DELETE FROM quring_trigger_fire WHERE trigger_id = 71; DELETE FROM quring_trigger WHERE trigger_id = 71;
            DELETE FROM quvi_user_role WHERE user_role_id = 7100001; DELETE FROM quring_group_restriction WHERE group_id IN (71, 72);
            DELETE FROM quring_group_member WHERE group_id IN (71, 72); DELETE FROM quring_group WHERE group_id IN (71, 72);
            DELETE FROM quring_mcp_server WHERE server_nm = 'it-later'; DELETE FROM quring_session_wait WHERE wait_id = 'it-later';
            DELETE FROM quring_text_store WHERE entity_type = 'loopTuning' AND entity_id = 'deployment';""")

    def hide_on_the_new(self):
        self.contract()
        check(self.running_on(self.hidden, A), "its turn still runs on the old one")
        self.api.ok("POST", f"/api/sessions/{self.left}/delete", {})
        # Taken by the new one itself, as when the turn begins on the old one just after the new one looked: the header says
        # that the request was already sent on.
        self.api.ok("POST", f"/api/sessions/{self.hidden}/delete", {}, base=self.stack.url(B), headers={FORWARDED: NAME[A]})
        self.hidden_at = time.monotonic()
        row = self.stack.sql(f"SELECT state FROM quring_sandbox WHERE session_id = '{self.hidden}';")
        check(row == [["DISCARDING"]] and self.stack.container(self.hidden), f"the removal waits for the turn: {row}")

    def hidden_turn_ends(self):
        """The removal that was put off cuts no command of the turn, and the turn's next command does not call it off."""
        self.contract()
        check(self.hidden_at, "it was hidden")
        left = self.ended(self.left, timeout=90)
        box = self.stack.container(self.left)
        steps = self.stack.sql(f"SELECT node_status FROM quring_node WHERE workflow_id = '{left[0][0]}';")
        check(left[0][2] == NAME[A] and steps and all(state == "completed" for state, in steps)
              and box["started"] == self.left_box["started"], f"the turn hidden by its person went on on the old one: {left} {steps} {box}")
        turns = self.ended(self.hidden, timeout=240)
        ran = time.monotonic() - self.hidden_at
        check(turns[0][2] == NAME[A] and ran > 180, f"its turn went on {ran:.0f}s on the old one: {turns}")
        states = self.stack.sql("SELECT node_name, node_status FROM quring_node"
                                f" WHERE workflow_id = '{turns[0][0]}' ORDER BY node_seq;")
        check(states and all(state == "completed" for _, state in states), f"every step of it: {states}")
        box = self.stack.container(self.hidden)
        check(box and box["started"] == self.hidden_box["started"], f"in its first container to the end: {self.hidden_box} {box}")
        row = self.stack.sql(f"SELECT state FROM quring_sandbox WHERE session_id = '{self.hidden}';")
        check(row == [["DISCARDING"]], f"still to be removed: {row}")
        return f"{ran:.0f}s after it was hidden; {states}"

    def hidden_is_removed(self):
        self.contract()
        check(self.hidden_at, "it was hidden")
        wait_for("its container and row removed", lambda: self.stack.container(self.hidden) is None and not self.stack.sql(
            f"SELECT state FROM quring_sandbox WHERE session_id = '{self.hidden}';"), 240, 3)

    def acts_reach_the_old(self):
        self.contract()
        api = self.api
        said = api.say(self.words, "also count the rows")
        check(said["mode"] == "joined", f"the words join the running turn: {said}")
        self.stack.inner("exec", wait_for("its container", lambda: self.stack.container(self.words))["id"], "touch", "/work/go")
        question = api.entry(self.asked, "question")
        api.ok("POST", f"/api/sessions/{self.asked}/answers", {"questionId": question["id"], "answer": "left",
               "answers": [{"selected": ["left"]}]})
        card = api.entry(self.card, "confirmation")
        api.ok("POST", f"/api/sessions/{self.card}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        node = wait_for("the long tool", lambda: api.entry(self.tool, "toolCall", lambda e: e["state"] == "run"))
        api.ok("POST", f"/api/sessions/{self.tool}/nodes/{node['id']}/stop", {})
        api.ok("POST", f"/api/sessions/{self.halt}/interrupt", {})

        halted = self.ended(self.halt, status="interrupted", timeout=15)
        answered = self.ended(self.asked, timeout=20)
        decided = self.ended(self.card, timeout=20)
        stopped = self.ended(self.tool, timeout=20)
        worded = self.ended(self.words, timeout=60)
        for turns in (halted, answered, decided, stopped, worded):
            check(turns[0][2] == NAME[A], f"on the old one: {turns}")
        check(api.entry(self.asked, "question")["state"] == "answered", "the question reads answered")
        check(api.entry(self.card, "confirmation")["state"] in ("approved", "done"), "the card reads approved")
        check(self.stack.sql("SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'later';") == [["1"]],
              "the approved write was done once")
        check(api.entry(self.tool, "toolCall")["stopReason"] == "person", "the tool reads stopped by the person")
        final = api.entry(self.words, "agentMessage")
        check(final and "also count the rows" in final["text"], f"the running turn heard the words: {final}")

    def trigger_once(self):
        self.contract()

        def fires():
            return self.stack.sql(
                "SELECT f.fire_status, w.owner_instance, w.workflow_status, f.session_id,"
                " to_char(w.workflow_start, 'YYYY-MM-DD\"T\"HH24:MI:SS.US') FROM quring_trigger_fire f"
                " JOIN quring_trigger t ON t.trigger_id = f.trigger_id"
                " LEFT JOIN quring_workflow w ON w.workflow_id = f.workflow_id WHERE t.trigger_nm = 'at-the-switch';")
        wait_for("the trigger fired and its turn ended", lambda: fires() and fires()[0][2] == "completed", 40)
        time.sleep(5)  # two more ticks of both instances
        rows = fires()
        self.api.sessions.extend(r[3] for r in rows if r[3])
        check(len(rows) == 1, f"fired once: {rows}")
        # It is due while the new one is being activated: until that is done the old one may still open it.
        opened = datetime.fromisoformat(rows[0][4]).replace(tzinfo=KST)
        check(rows[0][1] == NAME[B] or opened <= self.api.activated_at, f"its turn runs on the one that was active: {rows}, {self.api.activated_at}")
        return f"on {rows[0][1]}"

    def kept_to_the_end(self):
        self.contract()
        turns = self.ended(self.kept, timeout=90)
        check(turns[0][2] == NAME[A], f"the turn ended where it began: {turns}")
        entries = self.api.entries(self.kept)
        tools = [e for e in entries if e["type"] == "toolCall" and e["name"] == "Bash"]
        check(len(tools) == 8 and all(t["state"] == "ok" for t in tools), f"every step is there: {[t['state'] for t in tools]}")
        after = [t for t in self.stream.at if t > self.switched + 1]
        check(after, f"the screen's open stream went on after the switch ({self.stream.ended})")
        check(any("kept to the end" in line or "workflow.completed" in line for line in self.stream.lines),
              f"the open stream saw the end: {self.stream.lines[-3:]}")
        return f"{len(after)} events on the open stream after the switch"

    def container_passes_over(self):
        self.contract()
        self.api.say(self.made, 'PLAN [{"tool": "Bash", "args": {"command": "cat made.txt outputs/made.txt 2>/dev/null; true"}}]')
        turns = self.ended(self.made, 2)
        check(turns[1][2] == NAME[B], f"the next turn runs on the new one: {turns}")
        box = self.stack.container(self.made)
        check(box["id"] == self.made_box["id"] and box["count"] == 1, "in the container the old one made")
        self.saw(self.made, "from-the-old")

    def rollback(self):
        self.contract()
        check(self.running_on(self.long, A), "the long turn still runs on the old one")
        self.switch(A)
        a, b = self.api.instance(A), self.api.instance(B)
        check(a["state"] == "active" and b["state"] in ("draining", "passive"), f"{a} {b}")
        self.api.say(self.idle, 'PLAN [{"text": "rolled back", "secs": 0}]')
        turns = self.ended(self.idle, 3)
        check(turns[-1][2] == NAME[A], f"new turns stand on the old one again: {turns}")
        self.switch(B)

    def long_drain(self):
        self.contract()
        api, others = self.api, 0
        # The new instance goes on with its own work, sweeps and all, while the old one drains.
        while self.running_on(self.long, A) and not api.entry(self.long, "confirmation"):
            s = api.open([bash("echo other"), {"text": "other", "secs": 0}])
            check(self.ended(s)[0][2] == NAME[B], "other turns run on the new one")
            others += 1
            time.sleep(4)
        card = api.entry(self.long, "confirmation", lambda e: e["state"] == "waiting")
        check(card, f"the old turn reached its card: {api.turns(self.long)}")
        api.ok("POST", f"/api/sessions/{self.long}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        turns = self.ended(self.long)
        check(turns[0][2] == NAME[A], f"on the old one: {turns}")
        commands = [e for e in api.entries(self.long) if e["type"] == "toolCall" and e["name"] == "Bash"]
        check([c["state"] for c in commands] == ["ok", "ok"] and self.stack.read(self.long, "outputs/survived.txt") == "survived",
              f"both commands ran to their end: {commands}")
        check(self.stack.sql("SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'from-the-long-drain';") == [["1"]],
              "the approved write was done once")
        box = self.stack.container(self.long)
        check(box and box["id"] == self.long_box["id"] and box["started"] == self.long_box["started"],
              f"its container was not stopped on the way: {self.long_box} {box}")
        quiet = self.ended(self.quiet)
        check(quiet[0][2] == NAME[A], f"{quiet}")
        self.saw(self.quiet, "early")
        return (f"{LONG_S}s command = {LONG_S / (IDLE_TTL_MIN * 60):.2f}x idle limit, {LONG_S * 1000 / STALE_MS:.0f}x stale limit,"
                f" {LONG_S / 3:.0f} sweeps; {others} other turns on the new one")

    def drains_empty(self):
        self.contract()
        a = wait_for("the old one drained", lambda: (lambda i: i if i and i["drained"] else None)(self.api.instance(A)), 40)
        check(a["state"] == "passive" and a["turns"] == 0, f"{a}")

    # ----- the person's PC

    def with_a_box(self, api):
        """A conversation of this person's with the box attached, its first turn over."""
        s = api.open([{"text": "ready", "secs": 0}])
        self.ended(s)
        added = api.ok("POST", f"/api/sessions/{s}/remote-dirs", {"alias": "box", "host": "box", "dir": "/srv"})
        check(added.get("ok") is not False, f"the box is attached: {added}")
        return s

    def pc_passes_over(self, who, handover, old, new):
        """The app is linked to the old instance only when the switch comes; turns of both go on using the PC."""
        self.contract()
        api = self.api.as_new_person(who)
        check(self.api.instance(old)["state"] == "active", "the switch goes from the active one")
        pc = Pc(api, handover)
        try:
            check(pc.on() == [NAME[old]], f"linked to the old one: {pc.on()}")
            long, short = self.with_a_box(api), self.with_a_box(api)
            api.say(long, "PLAN " + json.dumps([bash("ssh box hold 40 first", 200), bash("ssh box echo second"),
                                                bash("echo kept > a.txt && scp a.txt box:b.txt && scp box:b.txt c.txt && cat c.txt"),
                                                {"text": "all of it", "secs": 0}]))
            wait_for("the PC runs the first command", lambda: pc.holding or pc.faults, 40)
            check(pc.holding, f"{pc.faults}")
            # Longer than the time between two looks at the links, so the second link reaches the old one first.
            self.switch(new, gap=6 if handover else 0)
            began = time.monotonic()
            api.say(short, "PLAN " + json.dumps([bash("ssh box echo third"), bash("ssh box hold 5 fourth"),
                                                 bash("echo moved > d.txt && scp d.txt box:e.txt && scp box:e.txt f.txt && cat f.txt"),
                                                 {"text": "all of it", "secs": 0}]))
            turns = self.ended(short, 2, timeout=60)
            check(turns[1][2] == NAME[new], f"the new turn runs on the new one: {turns}")
            self.saw(short, "moved", api)
            gap = time.monotonic() - began
            check("hold 40 first" not in pc.ran, f"while the old one's command still ran on the PC: {pc.ran}")
            state = self.api.instance(old)
            check(state["calls"] >= 1 and not state["drained"], f"the old one counts the call it took: {state}")
            turns = self.ended(long, 2, timeout=90)
            check(turns[1][2] == NAME[old], f"the old turn stays on the old one: {turns}")
            self.saw(long, "kept", api)
            check(sorted(pc.ran) == ["echo second", "echo third", "hold 40 first", "hold 5 fourth"], f"each ran once: {pc.ran}")
            wait_for("the app is on the new one alone", lambda: pc.on() == [NAME[new]] or print(f"      linked to {pc.on()}", flush=True), 40, 4)
            check(pc.links[0].closed == 1012, f"let go as a restart does: {pc.links[0].closed}")
            check(((NAME[old], "draining") in pc.told) is handover, f"told only when it can hold two: {pc.told}")
            wait_for("the old one drained", lambda: self.api.instance(old)["drained"], 40)
            api.say(short, "PLAN " + json.dumps([bash("ssh box echo fifth"), {"text": "again", "secs": 0}]))
            self.ended(short, 3)
            self.saw(short, "pc-did-fifth", api)
            check(not pc.faults, f"nothing was refused to the app: {pc.faults}")
            return f"the new turn's commands and files took {gap:.0f}s through the old one's link; told {[t for _, t in pc.told]}"
        finally:
            pc.over.set()

    def phone_passes_over(self, old, new):
        """What ends on the old one, on the new one and while the phone is away: each rings it once."""
        self.contract()
        api = self.api.as_new_person("phone@example.com")
        check(self.api.instance(old)["state"] == "active", "the switch goes from the active one")
        phone = Phone(api)
        try:
            def rang(s):
                return [g for g in phone.got if g[2] == f"/session/{s}"]
            first = api.open([{"text": "before the switch", "secs": 0}])
            wait_for("the phone rings before the switch", lambda: rang(first), 40)
            late = api.open([{"text": "ends on the old one", "secs": 25}])
            wait_for("it runs on the old one", lambda: self.running_on(late, old))
            self.switch(new)
            began = time.monotonic()
            wait_for("the old one lets the phone go", lambda: 1012 in phone.closed, 60)
            moved = time.monotonic() - began
            young = api.open([{"text": "on the new one", "secs": 0}])
            check(self.ended(young)[0][2] == NAME[new] and self.ended(late)[0][2] == NAME[old], "a turn ended on each")
            wait_for("both ring", lambda: rang(young) and rang(late), 40)
            phone.off()
            away = api.open([{"text": "while the phone was away", "secs": 0}])
            self.ended(away)
            time.sleep(12)  # past the time in which news is not looked at again
            check(not rang(away), "nothing reached a phone that was away")
            phone.back()
            wait_for("it hears of it when it is back", lambda: rang(away), 20)
            time.sleep(8)  # several looks of both instances
            check(sorted(g[2] for g in phone.got) == sorted(f"/session/{s}" for s in (first, late, young, away)),
                  f"each once, nothing else: {phone.got}")
            wait_for("the old one drained", lambda: self.api.instance(old)["drained"], 40)
            return f"let go {moved:.0f}s after the switch; closed {phone.closed}; {len(phone.faults)} refused"
        finally:
            phone.on = False

    # ----- Claude Code: the real one, its model a script

    def claude_passes_over(self, old, new):
        """Turns that Claude Code runs in its container go on for the old instance; the next one asks for the same session of the new."""
        self.contract()
        api = self.api
        check(api.instance(old)["state"] == "active", "the switch goes from the active one")

        def claude(*plan):
            return api.open(list(plan), orchestrator="claude")
        idle = claude(bash("echo from-the-old > outputs/made.txt; cat outputs/made.txt"), {"text": "made", "secs": 0})
        began = time.monotonic()
        self.ended(idle, timeout=300)
        print(f"the first turn of Claude Code took {time.monotonic() - began:.0f}s", flush=True)
        self.saw(idle, "from-the-old")
        box = self.stack.container(idle)
        write = {"tool": "EditTrigger", "args": {"op": "create", "name": "claude-after-the-switch", "source": "ONCE",
                                                 "afterMinutes": 600, "message": "PLAN []"}}
        works = claude(*[bash(f"sleep 5; echo {i}") for i in range(5)], write, bash("echo last-one"))
        halt = claude({"text": "never said", "secs": 120})
        asked = claude({"tool": "AskUserQuestion", "args": {"questions": [
            {"header": "Pick", "question": "Which one?", "options": [{"label": "left"}, {"label": "right"}]}]}})
        later = claude({"tool": "Bash", "args": {"command": "sleep 45; echo the-background-ended", "run_in_background": True}},
                       {"text": "left it running", "secs": 0})
        question = wait_for("its question", lambda: api.entry(asked, "question", lambda e: e["state"] == "open"), 60)
        self.ended(later, timeout=60)
        for s in (works, halt):
            wait_for(f"{s} running on the old one", lambda s=s: self.running_on(s, old), 60)
        wait_for("its first command", lambda: api.entry(works, "toolCall"), 60)
        self.switch(new)
        state = api.instance(old)
        check(state["turns"] >= 3 and state["background"] >= 1 and not state["drained"], f"turns and background work counted: {state}")
        api.say(works, "and the columns")
        api.ok("POST", f"/api/sessions/{asked}/answers", {"questionId": question["id"], "answer": "left",
               "answers": [{"selected": ["left"]}]})
        api.ok("POST", f"/api/sessions/{halt}/interrupt", {})
        self.ended(halt, status="interrupted", timeout=30)
        self.ended(asked, timeout=60)
        check(api.entry(asked, "question")["state"] == "answered", "the question reads answered")
        # Its call of a tool goes from the container to the proxy, so to the new one, and on to the one that runs the turn.
        card = wait_for("its card", lambda: api.entry(works, "confirmation", lambda e: e["state"] == "waiting"), 90)
        api.ok("POST", f"/api/sessions/{works}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        turns = self.ended(works, timeout=60)
        check(turns[0][2] == NAME[old], f"on the old one to its end: {turns}")
        self.saw(works, "last-one")
        check("and the columns" in api.entry(works, "agentMessage")["text"], f"it heard the words: {api.entry(works, 'agentMessage')}")
        check(self.stack.sql("SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'claude-after-the-switch';") == [["1"]],
              "the approved write was done once")
        api.say(idle, "PLAN " + json.dumps([bash("cat outputs/made.txt"), {"text": "again", "secs": 0}]))
        turns = self.ended(idle, 2, timeout=90)
        check(turns[1][2] == NAME[new], f"the next turn runs on the new one: {turns}")
        self.saw(idle, "from-the-old")
        after = self.stack.container(idle)
        check(after["id"] == box["id"] and after["count"] == 1, f"in the same container: {box} {after}")
        turns = self.ended(later, 2, timeout=90)
        check(turns[1][2] == NAME[old], f"the turn its background work opened ran where the session is held: {turns}")
        wait_for("the old one drained", lambda: api.instance(old)["drained"], 60)
        return f"{state['turns']} turns and {state['background']} background at the switch"

    def codex_passes_over(self, old, new):
        """The same for Codex, but for a question and background work, which its script does not play."""
        self.contract()
        api = self.api
        check(api.instance(old)["state"] == "active", "the switch goes from the active one")

        def codex(*plan):
            return api.open(list(plan), orchestrator="codex")
        idle = codex(bash("echo from-the-old > outputs/made.txt; cat outputs/made.txt"), {"text": "made", "secs": 0})
        self.ended(idle, timeout=300)
        self.saw(idle, "from-the-old")
        box = self.stack.container(idle)
        write = {"tool": "EditTrigger", "args": {"op": "create", "name": "codex-after-the-switch", "source": "ONCE",
                                                 "afterMinutes": 600, "message": "PLAN []"}}
        works = codex(*[bash(f"sleep 5; echo {i} >> outputs/steps.txt; echo {i}") for i in range(5)], write, bash("echo last-one"))
        halt = codex({"text": "never said", "secs": 120})
        for s in (works, halt):
            wait_for(f"{s} running on the old one", lambda s=s: self.running_on(s, old), 60)
        wait_for("its first command", lambda: api.entry(works, "toolCall"), 60)
        self.switch(new)
        state = api.instance(old)
        check(state["turns"] >= 2 and not state["drained"], f"turns counted: {state}")
        api.say(works, "and the columns")
        api.ok("POST", f"/api/sessions/{halt}/interrupt", {})
        self.ended(halt, status="interrupted", timeout=30)
        card = wait_for("its card", lambda: api.entry(works, "confirmation", lambda e: e["state"] == "waiting"), 90)
        api.ok("POST", f"/api/sessions/{works}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        turns = self.ended(works, timeout=60)
        check(turns[0][2] == NAME[old], f"on the old one to its end: {turns}")
        self.saw(works, "last-one")
        check("and the columns" in api.entry(works, "agentMessage")["text"], f"it heard the words: {api.entry(works, 'agentMessage')}")
        check(self.stack.read(works, "outputs/steps.txt").split() == list("01234"), "each command ran once, in order")
        check(self.stack.sql("SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'codex-after-the-switch';") == [["1"]],
              "the approved write was done once")
        api.say(idle, "PLAN " + json.dumps([bash("cat outputs/made.txt"), {"text": "again", "secs": 0}]))
        turns = self.ended(idle, 2, timeout=90)
        check(turns[1][2] == NAME[new], f"the next turn runs on the new one: {turns}")
        self.saw(idle, "from-the-old")
        after = self.stack.container(idle)
        check(after["id"] == box["id"] and after["count"] == 1, f"in the same container: {box} {after}")
        wait_for("the old one drained", lambda: api.instance(old)["drained"], 60)
        return f"{state['turns']} turns at the switch"

    def cut_with_its_process(self, kind, old, new):
        """The old instance is stopped with a turn of Claude Code or Codex in it, whose process lives on in the container."""
        self.contract()
        api = self.api
        cut = {"a command": api.open([bash("echo x >> outputs/writes.txt; sleep 300", 400)], orchestrator=kind),
               "the model": api.open([{"text": "never said", "secs": 300}], orchestrator=kind)}
        for s in cut.values():
            wait_for("running on the old one", lambda s=s: self.running_on(s, old), 60)
        wait_for("the command runs", lambda: api.entry(cut["a command"], "toolCall"), 60)
        # A turn runs before its process asks the model, which takes many seconds on a busy machine: what is cut here is a turn the model is in. The
        # step before this one asks for the same words, for 120 seconds.
        asked = re.compile(rf'\{{"{kind}": .*"step": \{{"text": "never said", "secs": 300\b')
        wait_for("the model is asked", lambda: asked.search(self.stack.compose("logs", "--no-color", "llm")), 120)
        self.switch(new)
        self.stack.stop(old)
        notes = {what: self.continued_once(s, new, ("restarted", "owner_lost"), settle=0) for what, s in cut.items()}
        time.sleep(10)
        for what, s in cut.items():
            check(len(api.turns(s)) == 2, f"{what}: continued once: {api.turns(s)}")
        lines = self.stack.read(cut["a command"], "outputs/writes.txt").split()
        check(lines == ["x"], f"the command was not run again by itself: {lines}")
        self.stack.start(old)
        self.ready(old)
        return "; ".join(f"{what}: {note}" for what, note in notes.items())

    # ----- a turn that does not end in time, and an instance that dies

    def continued_once(self, session, on, reasons, settle=10):
        def cut():
            turns = self.api.turns(session)
            return turns if turns[0][1] == "interrupted" else None
        first = wait_for("the cut recorded", cut, STALE_MS / 1000 + 30)
        check(first[0][3] in reasons, f"cut for {reasons}: {first}")
        wait_for("continued", lambda: len(self.api.turns(session)) >= 2, 30)
        turns = self.ended(session, 2, timeout=40)
        time.sleep(settle)  # more sweeps
        turns = self.api.turns(session)
        check(len(turns) == 2, f"continued once: {turns}")
        check(turns[1][2] == NAME[on], f"on the one that is left: {turns}")
        return f"reason {first[0][3]}"

    def cut_by_stop(self):
        """The same whether the cap passed or a person hurried: the old instance is stopped with turns in it."""
        self.contract()
        api = self.api
        cut = {"a command": api.open([bash("echo x >> outputs/writes.txt; sleep 300", 400)]),
               "the model": api.open([{"text": "never said", "secs": 300}]),
               "a card": api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": "never", "source": "ONCE",
                                                                    "afterMinutes": 600, "message": "PLAN []"}}])}
        for s in cut.values():
            wait_for("running on b", lambda s=s: self.running_on(s, B))
        wait_for("card waiting", lambda: api.entry(cut["a card"], "confirmation", lambda e: e["state"] == "waiting"))
        self.switch(A)
        time.sleep(CAP_S)
        b = api.instance(B)
        check(b["state"] == "draining" and b["turns"] == 3 and not b["drained"], f"still busy at the cap: {b}")
        self.stack.stop(B)
        early = {what: len(api.turns(s)) for what, s in cut.items()}
        check(set(early.values()) == {1}, f"none was continued before the old process had ended: {early}")
        notes = {what: self.continued_once(s, A, ("restarted", "owner_lost"), settle=0) for what, s in cut.items()}
        time.sleep(10)  # three more sweeps
        for what, s in cut.items():
            turns = api.turns(s)
            check(len(turns) == 2, f"{what}: continued once: {turns}")
        check(self.stack.sql("SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'never';") == [["0"]],
              "the card nobody approved wrote nothing")
        return "; ".join(f"{what}: {note}" for what, note in notes.items())

    def owner_frozen(self):
        """The old process stands still past the stale limit, its turn is taken over, and then it wakes."""
        self.contract()
        api = self.api
        self.stack.start(B)
        self.ready(B)
        check(api.instance(B)["state"] == "passive", "back as the idle side")
        s = api.open([bash("echo one >> outputs/writes.txt; sleep 8"), bash("echo two >> outputs/writes.txt"),
                      bash("sleep 1; echo three >> outputs/writes.txt"), {"text": "the frozen one went on", "secs": 0}])
        wait_for("running on a", lambda: self.running_on(s, A) and api.entry(
            s, "toolCall", lambda e: e["name"] == "Bash" and e["state"] == "run"))

        def first_line():
            try:
                return self.stack.container(s) and self.stack.read(s, "outputs/writes.txt").split() == ["one"]
            except RuntimeError:
                return False  # the container is there, the file not yet
        # The step reads as running before its container is made, which takes seconds on a busy machine.
        wait_for("its command wrote the first line", first_line)
        self.switch(B)
        self.stack.pause(A)
        try:
            note = self.continued_once(s, B, ("owner_lost",), settle=0)
        finally:
            self.stack.unpause(A)
        wait_for("the woken one lets its turn go", lambda: api.instance(A)["drained"], 40)
        time.sleep(8)
        turns = api.turns(s)
        lines = self.stack.read(s, "outputs/writes.txt").split()
        check(lines == ["one"], f"the woken one wrote nothing more: {lines}")
        said = [e["text"] for e in api.entries(s) if e["type"] == "agentMessage"]
        check(not any("went on" in t for t in said), f"nor said anything: {said}")
        check(len(turns) == 2 and turns[1][1] == "completed", f"the turn that took over is whole: {turns}")
        check(turns[0][1] == "interrupted", f"and the cut one still reads cut: {turns}")
        return note

    def owner_killed(self):
        if self.has_contract:
            self.stack.start(B)
            self.ready(B)
            self.api.activate(A)
        self.stack.send_front_to(A)
        s = self.api.open([bash("sleep 300", 400)])
        wait_for("running on a", lambda: self.running_on(s, A))
        if self.has_contract:
            self.api.activate(B)
        self.stack.send_front_to(B)
        self.stack.kill(A)
        return self.continued_once(s, B, ("owner_lost",))

    def schema_overlap(self):
        """The previous version goes on through the new one's migration, a whole turn and a new one."""
        api = self.api
        s = api.open([bash(f"sleep 8; echo before-{i}") for i in range(8)] + [
            {"tool": "AskUserQuestion", "args": {"questions": [{"header": "Pick", "question": "Which one?"}]}},
            {"tool": "EditTrigger", "args": {"op": "create", "name": "old-version", "source": "ONCE", "afterMinutes": 600,
                                             "message": "PLAN []"}}, {"text": "whole", "secs": 2}])
        wait_for("running", lambda: self.running_on(s, A))
        before = int(self.stack.sql("SELECT count(*) FROM quring_databasechangelog;")[0][0])
        self.stack.start(B)
        self.ready(B)
        added = int(self.stack.sql("SELECT count(*) FROM quring_databasechangelog;")[0][0]) - before
        question = wait_for("question", lambda: api.entry(s, "question", lambda e: e["state"] == "open"), 90)
        api.ok("POST", f"/api/sessions/{s}/answers", {"questionId": question["id"], "answer": "this"})
        card = wait_for("card", lambda: api.entry(s, "confirmation", lambda e: e["state"] == "waiting"))
        api.ok("POST", f"/api/sessions/{s}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        self.ended(s)
        api.say(s, "PLAN " + json.dumps([bash("echo again"), {"text": "again", "secs": 0}]))
        turns = self.ended(s, 2)
        check(all(t[2] == NAME[A] for t in turns), f"on the old version: {turns}")
        states = [e["state"] for e in api.entries(s) if e["type"] == "toolCall" and e["name"] == "Bash"]
        check(states == ["ok"] * 9, f"every command: {states}")
        # A crash of the old version in the overlap: it must still stand on the migrated schema.
        self.stack.stop(A)
        self.stack.start(A)
        self.ready(A)
        self.stack.send_front_to(A)
        after = api.open([bash("echo restarted"), {"text": "up", "secs": 0}])
        check(self.ended(after)[0][2] == NAME[A], "the old version starts and serves on the new schema")
        return f"{added} changesets applied by the new version"

    def boot_old(self):
        self.stack.up()
        self.ready(A)
        self.stack.send_front_to(A)
        self.api.sign_in()
        self.api.register_model()

    def never_two(self, watch):
        two = {s: n for s, n in watch.worst.items() if n > 1}
        check(not two, f"a conversation ran two turns at once: {two}")
        check(watch.samples > 10, f"{watch.samples} samples only")
        return f"{watch.samples} samples, {len(watch.worst)} conversations"

    def processes(self, session):
        return self.stack.inner("exec", self.stack.container(session)["id"], "sh", "-c",
                                "cat /proc/[0-9]*/cmdline 2>/dev/null | tr '\\0' ' '", ok=False)

    def another_person_speaks(self, name="it-second"):
        """What the person before left running is gone when another person speaks next; the files stay."""
        api = self.api
        s = api.open([bash("echo mine > outputs/first.txt; nohup sleep 98765 > /dev/null 2>&1 & echo left"),
                      {"text": "left one running", "secs": 0}])
        self.ended(s)
        check("98765" in self.processes(s), "the first person's process runs on after the turn")
        before = self.stack.container(s)
        other = api.as_new_person(name)
        api.ok("POST", f"/api/sessions/{s}/members", {"kind": "person", "personId": name, "name": name})
        agent = next(m["name"] for m in api.ok("GET", f"/api/sessions/{s}")["members"] if m["kind"] == "agent")
        # On the native loop the files and the commands are the maker's alone, so the other person's turn only speaks.
        said = other.say(s, f"@{agent} PLAN " + json.dumps([{"text": "answered the second", "secs": 3}]))
        check(said["mode"] == "started", f"the second person's turn opened: {said}")
        self.ended(s, 2)
        final = [e for e in other.entries(s) if e["type"] == "agentMessage"][-1]
        check("answered the second" in final["text"], f"and answered: {final}")
        between = self.stack.container(s)
        check(between and between["id"] == before["id"] and not between["running"], f"the container was stopped for it: {between}")
        api.say(s, f"@{agent} PLAN " + json.dumps([bash("cat /work/outputs/first.txt; echo two > outputs/second.txt"),
                                                   {"text": "back", "secs": 0}]))
        self.ended(s, 3)
        self.saw(s, "mine")
        after = self.stack.container(s)
        check(after["running"] and after["id"] == before["id"] and after["started"] != before["started"], f"started again: {after}")
        there = self.processes(s)
        check(there.strip() and "98765" not in there, f"the process the first person left is gone: {there[:300]}")
        check(self.stack.read(s, "outputs/second.txt") == "two", "and files are written as before")
        return "same container and files, stopped before the second person's turn, the process left running is gone"

    def ordinary(self, session=None):
        """An ordinary turn; with a session, the next turn of it, which must find the file of the first."""
        if session is None:
            session = self.api.open([bash("echo kept > outputs/kept.txt; cat /work/outputs/kept.txt"), {"text": "ok", "secs": 1}])
            self.ended(session)
        else:
            n = len(self.api.turns(session))
            self.api.say(session, "PLAN " + json.dumps([bash("cat /work/outputs/kept.txt"), {"text": "ok", "secs": 0}]))
            self.ended(session, n + 1)
        self.saw(session, "kept")
        return session

    def through(self, change):
        """A turn is under way while the only instance is replaced or restarted: cut, and continued once."""
        s = self.api.open([bash("sleep 300", 400)])
        wait_for("running", lambda: self.api.turns(s)[-1][1] == "running" and self.api.entry(
            s, "toolCall", lambda e: e["name"] == "Bash" and e["state"] == "run"))
        change()
        self.ready(A)
        self.stack.send_front_to(A)
        wait_for("cut and continued", lambda: len(self.api.turns(s)) >= 2, 60)
        self.ended(s, 2)
        time.sleep(10)  # more sweeps
        turns = self.api.turns(s)
        check(len(turns) == 2 and turns[0][1] == "interrupted", f"continued once: {turns}")
        return f"reason {turns[0][3]}"

    def idle_stop(self):
        wait_for("the idle container stops", lambda: not self.stack.container(self.kept)["running"], IDLE_TTL_MIN * 60 + 45, 2)
        self.ordinary(self.kept)
        check(self.stack.container(self.kept)["running"], "and runs again")

    def stop_fails(self, how, idle_too=True):
        """The container cannot be stopped: another person's turn does not start, and the idle stop is done later."""
        def state(session):
            return self.stack.sql(f"SELECT state FROM quring_sandbox WHERE session_id = '{session}';")
        api, name = self.api, f"it-{how}"
        shared, idle = self.ordinary(), self.ordinary()
        other = api.as_new_person(name)
        api.ok("POST", f"/api/sessions/{shared}/members", {"kind": "person", "personId": name, "name": name})
        agent = next(m["name"] for m in api.ok("GET", f"/api/sessions/{shared}")["members"] if m["kind"] == "agent")
        words = f"@{agent} PLAN " + json.dumps([{"text": "answered the second", "secs": 0}])
        wrong = []
        with self.stack.docker_away(how):
            status, answer, _ = other.call("POST", f"/api/sessions/{shared}/messages",
                                           {"text": words, "clientRequestId": uuid.uuid4().hex}, timeout=120)
            refused = status >= 400 and "sandboxUnavailable" in str(answer)
            if not refused:
                wrong.append(f"the second person is not refused: {status} {answer}, while the container runs:"
                             f" {self.stack.container(shared)['running']}")
            if idle_too:
                time.sleep(IDLE_TTL_MIN * 60 + 25)  # past the idle limit, and several sweeps that fail
                if not self.stack.container(idle)["running"] or state(idle) != [["RUNNING"]]:
                    wrong.append(f"the row and the idle container differ: {state(idle)} {self.stack.container(idle)}")
        check(not wrong, "; ".join(wrong))
        if idle_too:
            wait_for("the idle container stops once docker answers", lambda: not self.stack.container(idle)["running"], 60, 2)
            wait_for("its row says stopped", lambda: state(idle) == [["STOPPED"]], 15)
        self.ordinary(idle)
        other.say(shared, words)
        self.ended(shared, 2)
        return f"refused with {status}" + ("; stopped when docker answered again" if idle_too else "")

    def box_kept(self, session, before):
        after = self.stack.container(session)
        check(after and after["running"] and (after["id"], after["started"]) == (before["id"], before["started"]),
              f"its container was neither stopped nor removed: {before} {after}")

    def open_long(self):
        """Turns whose one command runs past the idle limit, and conversations for the removal of long-stopped containers."""
        api = self.api
        self.long = api.open([bash(f"echo first > outputs/first.txt; sleep {LONG_S}; echo survived > outputs/survived.txt", 400),
                              bash("cat /work/outputs/first.txt /work/outputs/survived.txt"), {"text": "long done", "secs": 0}])
        self.hidden = api.open([bash(f"echo first > outputs/first.txt; sleep {LONG_S}; echo survived > outputs/survived.txt", 400),
                                bash("cat /work/outputs/first.txt /work/outputs/survived.txt"), {"text": "hidden done", "secs": 3}])
        for s in (self.long, self.hidden):
            wait_for("its command runs", lambda s=s: api.entry(s, "toolCall", lambda e: e["name"] == "Bash" and e["state"] == "run")
                     and self.stack.container(s))
        self.long_box, self.hidden_box = self.stack.container(self.long), self.stack.container(self.hidden)
        api.ok("POST", f"/api/sessions/{self.hidden}/delete", {})
        self.hidden_at = time.monotonic()
        self.old = [self.ordinary() for _ in range(6)]

    def long_command(self):
        turns = self.ended(self.long, timeout=LONG_S + 40)
        self.box_kept(self.long, self.long_box)
        self.saw(self.long, "first survived")
        check(len(turns) == 1, f"{turns}")
        return f"{LONG_S}s command = {LONG_S / (IDLE_TTL_MIN * 60):.2f}x idle limit, {LONG_S // 5} sweeps"

    def deleted_while_running(self):
        turns = self.ended(self.hidden, timeout=LONG_S + 40)
        self.box_kept(self.hidden, self.hidden_box)
        nodes = self.stack.sql(f"SELECT node_name, node_status FROM quring_node WHERE workflow_id = '{turns[0][0]}' ORDER BY node_seq;")
        check(nodes and all(n[1] == "completed" for n in nodes), f"every step of it: {nodes}")
        check(self.stack.read(self.hidden, "outputs/survived.txt") == "survived", "its command ran to the end")
        return f"{time.monotonic() - self.hidden_at:.0f}s after it was deleted"

    def long_stopped(self):
        """Stopped longer than the limit: removed, unless a turn starts it again, at any moment of the sweep's five seconds."""
        def row(session):
            return self.stack.sql(f"SELECT state FROM quring_sandbox WHERE session_id = '{session}';")
        for s in self.old:
            wait_for("stopped for being idle", lambda s=s: row(s) == [["STOPPED"]], IDLE_TTL_MIN * 60 + 45, 2)
        gone, *again = self.old
        turns = {}
        for i, s in enumerate(again):
            # The clock is not moved; the row says it was stopped eight days ago, and the turn starts at once.
            self.stack.sql(f"UPDATE quring_sandbox SET stopped_at = stopped_at - interval '8 days' WHERE session_id = '{s}';")
            self.api.say(s, "PLAN " + json.dumps([bash("sleep 12; cat /work/outputs/kept.txt"), {"text": "ok", "secs": 0}]))
            turns[s] = time.monotonic()
            time.sleep(1.1)
        self.stack.sql(f"UPDATE quring_sandbox SET stopped_at = stopped_at - interval '8 days' WHERE session_id = '{gone}';")
        for s in again:
            self.ended(s, 2)
            self.saw(s, "kept")
            box = self.stack.container(s)
            check(box and box["running"] and row(s) == [["RUNNING"]], f"it runs on: {box} {row(s)}")
        wait_for("the one nobody used is removed", lambda: self.stack.container(gone) is None and not row(gone), 30)
        self.ordinary(gone)
        return f"{len(again)} started again and kept, 1 removed; its files came back with its next turn"

    def single(self):
        old, new = self.stack.env["IT_AGENT_IMAGE_A"], self.stack.env["IT_AGENT_IMAGE"]

        def first():
            self.boot_old()
            self.kept = self.ordinary()

        def restart():
            self.stack.stop(A)
            self.stack.start(A)

        self.step("P2 before: boots and runs a turn", first)
        if self.results[-1][0] != "PASS":
            return
        self.step("P2 after replaces before during a turn", lambda: self.through(lambda: self.stack.replace(A, new)))
        self.step("P2 after: the next turn of a conversation before opened", lambda: self.ordinary(self.kept) and "")
        self.step("P1 after: another person speaks next", self.another_person_speaks)
        self.step("S0 turns with a command longer than the idle limit begin, and one is deleted", self.open_long)
        if self.results[-1][0] == "PASS":
            self.step("S1 its container is neither stopped nor removed", self.long_command)
            self.step("S2 nor that of a conversation deleted while its turn runs", self.deleted_while_running)
            self.step("S3 a long-stopped container is removed, one started again in between is not", self.long_stopped)
        self.step("P2 after: a container stopped for being idle runs again", self.idle_stop)
        self.step("S4 docker refuses: the stop fails, and is done later", lambda: self.stop_fails("refuses"))
        self.step("P2 after: restarted during a turn", lambda: self.through(restart))
        self.step("K docker's name is unknown: another person's turn is refused", lambda: self.stop_fails("unknown", False))
        self.step("P2 back to before on the migrated database, during a turn", lambda: self.through(lambda: self.stack.replace(A, old)))
        self.step("P2 before again: the next turn, and a new conversation", lambda: self.ordinary(self.kept) and self.ordinary() and "")

    def hours(self):
        """A drain of real hours on production's clocks: longer than the idle limit, a relay token and a browser token."""
        self.step("0 both instances boot on one database", self.boot)
        if self.results[-1][0] != "PASS":
            return
        watch = Watch(self.stack)
        watch.start()
        api, minutes = self.api, int(self.args.hours * 60)
        turns = {}

        def write(name):
            return {"tool": "EditTrigger", "args": {"op": "create", "name": name, "source": "ONCE", "afterMinutes": 600, "message": "PLAN []"}}

        def begin():
            for kind in ("native", "claude"):
                steps = [bash(f"echo {i} >> outputs/steps.txt; sleep 290", 400) for i in range(minutes // 5)]
                turns[kind] = api.open([*steps, write(f"after-hours-{kind}"), {"text": f"{kind} is done", "secs": 1}], orchestrator=kind)
            # Only the model speaks: no command touches its container for longer than the idle limit.
            turns["quiet"] = api.open([bash("echo early > outputs/early.txt"),
                                       {**bash("cat outputs/early.txt"), "secs": minutes * 60 - 120}, {"text": "quiet done", "secs": 0}])
            for s in turns.values():
                wait_for(f"{s} running on a", lambda s=s: self.running_on(s, A), 300)
            wait_for("Claude Code's first command", lambda: api.entry(turns["claude"], "toolCall"), 300)
            self.boxes = {k: self.stack.container(s) for k, s in turns.items()}
            self.switch(B)

        def drain():
            began, others = time.monotonic(), 0
            while time.monotonic() - began < minutes * 60 * 0.85 - 600:
                time.sleep(600)
                api.sign_in(password=api.password)
                a = api.instance(A)
                check(a and a["state"] == "draining" and a["turns"] == 3 and not a["drained"], f"three turns still run: {a}")
                for kind, s in turns.items():
                    check(self.running_on(s, A), f"{kind}: {api.turns(s)}")
                for kind in ("native", "claude"):
                    check(self.ended(api.open([bash("echo other"), {"text": "other", "secs": 0}], orchestrator=kind), timeout=120)[0][2]
                          == NAME[B], "new turns run on the new one")
                    others += 1
                print(f"  {(time.monotonic() - began) / 60:.0f} min: {a}", flush=True)
            for kind in ("native", "claude"):
                said = api.say(turns[kind], f"words after hours for {kind}")
                check(said["mode"] == "joined", f"words join the old turn: {said}")
            return f"{others} other turns on the new one"

        def end():
            for kind in ("native", "claude"):
                s = turns[kind]
                card = wait_for(f"{kind}: the card", lambda: api.entry(s, "confirmation", lambda e: e["state"] == "waiting"), minutes * 60 * 0.15 + 1800, 5)
                api.ok("POST", f"/api/sessions/{s}/decisions", {"confirmationId": card["id"], "decision": "approve"})
                done = self.ended(s, timeout=120)
                check(done[0][2] == NAME[A], f"{kind}: on the old one to its end: {done}")
                check(self.stack.sql(f"SELECT count(*) FROM quring_trigger WHERE trigger_nm = 'after-hours-{kind}';") == [["1"]],
                      f"{kind}: the approved write was done once")
                lines = self.stack.read(s, "outputs/steps.txt").split()
                check(lines == [str(i) for i in range(minutes // 5)], f"{kind}: each command ran once, in order: {lines}")
            self.ended(turns["quiet"], timeout=1200)
            self.saw(turns["quiet"], "early")
            for kind, s in turns.items():
                box = self.stack.container(s)
                check(box["id"] == self.boxes[kind]["id"], f"{kind}: its container is the same")
                # With no command in it past the idle limit, the turn's own instance stops it, one instance or two; the next command starts it.
                check(kind == "quiet" or box["started"] == self.boxes[kind]["started"], f"{kind}: its container was not stopped")
            wait_for("drained", lambda: api.instance(A)["drained"], 120)
            return f"after {minutes} minutes"
        self.step("4 turns of hours begin on the old one, and the switch", begin)
        if self.results[-1][0] == "PASS":
            self.step(f"4 a drain of {self.args.hours} hours", drain)
            self.step("4 the old turns end whole, and the old one is drained", end)
        watch.over.set()
        self.step("2 never two running turns in one conversation", lambda: self.never_two(watch))

    # ----- conversations that rest

    def model_calls(self, kind, words):
        """(account, how many plans of the person's the call carried) of each call whose step holds these words."""
        found = re.finditer(rf'\{{"{kind}": "[^"]*", "account": "([^"]*)", "plans": (\d+), .*?"step": \{{[^\n]*?{re.escape(words)}',
                            self.stack.compose("logs", "--no-color", "llm"))
        return [(m[1], int(m[2])) for m in found]

    def channels(self, session):
        """The agent's own processes that hold this conversation's session open."""
        box = self.stack.container(session)
        name = json.loads(self.stack.inner("inspect", box["id"]))[0]["Name"].lstrip("/")
        return [line for line in self.stack.processes().values() if "docker" in line.split(" ")[0] and " exec " in line
                and (name in line or box["id"][:12] in line)]

    def sidecars(self, session):
        return {pid for pid, line in self.stack.processes(self.stack.container(session)["id"]).items() if "sidecar/claude/dist/daemon.js" in line}

    def goes_on(self, session, kind, words, n, on=A):
        """The next words after a rest: the same session of the same conversation, in the same files."""
        began = time.monotonic()
        self.api.say(session, "PLAN " + json.dumps([bash(f"cat outputs/made.txt; echo {words}"), {"text": "again", "secs": 0}]))
        turns = self.ended(session, n, timeout=120)
        took = time.monotonic() - began
        check(turns[-1][2] == NAME[on], f"on {on}: {turns}")
        self.saw(session, "from-the-first")
        calls = self.model_calls(kind, words)
        check(calls, f"the model was asked for {words}")
        check(calls[0][1] == n, f"it still knows the {n - 1} plan(s) before: {calls}")
        return calls[0][0], took

    def rest_begins(self):
        api = self.api
        made = lambda: [bash("echo from-the-first > outputs/made.txt; cat outputs/made.txt"), {"text": "made", "secs": 0}]
        self.again, self.moved, self.crossed = (api.open(made(), orchestrator="claude") for _ in range(3))
        self.codex = api.open(made(), orchestrator="codex")
        self.busy = api.open([{"tool": "Bash", "args": {"command": "sleep 200; echo the-background-ended", "run_in_background": True}},
                              {"text": "left it running", "secs": 0}], orchestrator="claude")
        self.resting = (self.again, self.moved, self.crossed, self.codex)
        for s in (*self.resting, self.busy):
            self.ended(s, timeout=300)
            check(self.channels(s), f"{s} is held open after its turn: {self.stack.processes()}")
        self.before = len(self.stack.processes())
        # The same words with no rest between, to compare with.
        warm = api.open(made(), orchestrator="claude")
        self.ended(warm, timeout=120)
        self.warm = self.goes_on(warm, "claude", "warm", 2)[1]
        return f"{self.before} processes in the agent's container"

    def rest_lets_go(self):
        for s in self.resting:
            wait_for(f"{s} is let go", lambda s=s: not self.channels(s), 150, 1)
        check(self.channels(self.busy), "the one with background work under way is not let go")
        for s in self.resting:
            check(self.stack.container(s)["running"], "its container goes on")
        check(self.sidecars(self.again), "Claude Code itself goes on in the container")
        return f"{self.before} -> {len(self.stack.processes())} processes in the agent's container"

    def rest_ends(self):
        before = self.sidecars(self.again)
        account, took = self.goes_on(self.again, "claude", "after-the-rest", 2)
        self.first_account = account
        check(self.sidecars(self.again) == before, f"the same Claude Code: {before} {self.sidecars(self.again)}")
        return f"{took:.1f}s to the end of the turn, {self.warm:.1f}s without a rest"

    def rest_spares_background(self):
        turns = self.ended(self.busy, 2, timeout=240)
        check(turns[1][1:3] == ("completed", NAME[A]), f"its background work opened a turn when it ended: {turns}")

    def rest_and_another_account(self):
        api = self.api
        api.ok("POST", "/api/admin/claude-accounts", {"name": "second", "token": "sk-ant-oat01-played-by-another"})
        before = self.sidecars(self.moved)
        check(before, "Claude Code still runs on the account before")
        said = api.ok("POST", "/api/admin/claude-accounts/script/reassign", {"to": "second"})
        check(said["moved"] >= 3 and not said["withoutRecord"], f"moved with their records: {said}")
        account, took = self.goes_on(self.moved, "claude", "on-another-account", 2)
        check(account != self.first_account, f"the model is asked in the new account's name: {account}, before {self.first_account}")
        after = self.sidecars(self.moved)
        check(after and not after & before, f"the one on the account before is gone: {before} {after}")
        return f"{self.first_account} -> {account}, {took:.1f}s to the end of the turn"

    def rest_another_account_and_server(self):
        """The one that let go is not the one the next words reach, which never opened this conversation."""
        before = self.sidecars(self.crossed)
        check(before, "Claude Code still runs on the account before")
        self.switch(B)
        account, took = self.goes_on(self.crossed, "claude", "on-another-server", 2, on=B)
        check(account != self.first_account, f"the model is asked in the new account's name: {account}, before {self.first_account}")
        after = self.sidecars(self.crossed)
        check(after and not after & before, f"the one on the account before is gone: {before} {after}")
        return f"{self.first_account} -> {account}, {took:.1f}s to the end of the turn"

    def rest_until_the_container_stops(self):
        if self.api.instance(A)["state"] != "active":
            self.switch(A)
        wait_for("the container of the one let go stops for being idle",
                 lambda: not self.stack.container(self.codex)["running"], 10 * 60, 3)
        return f"{self.goes_on(self.codex, 'codex', 'after-the-stop', 2)[1]:.1f}s to the end of the turn"

    def rest(self):
        self.step("0 both instances boot on one database", self.boot)
        if self.results[-1][0] != "PASS":
            return
        self.step("R conversations of Claude Code and Codex end their turns and stay open", self.rest_begins)
        if self.results[-1][0] != "PASS":
            return
        self.step("R they are let go after a minute, the one with background work is not", self.rest_lets_go)
        self.step("R the next words go on in the same session", self.rest_ends)
        self.step("R background work ends, and opens its turn", self.rest_spares_background)
        self.step("R the account changed in between: the next words run on the new one", self.rest_and_another_account)
        self.step("R the account changed, and another server takes the next words", self.rest_another_account_and_server)
        self.step("R let go long enough for its container to stop: the next words start it", self.rest_until_the_container_stops)

    def schema(self):
        self.step("0 the previous version boots", self.boot_old)
        if self.results[-1][0] == "PASS":
            self.step("schema: the previous version works on what the new one migrated", self.schema_overlap)

    def all(self):
        self.step("0 both instances boot on one database", self.boot)
        if self.results[-1][0] != "PASS":
            return
        watch = Watch(self.stack)
        watch.start()
        self.step("0 a turn runs a command in a real container", self.one_turn)
        self.step("- turns of every kind are under way", self.before_switch)
        if self.results[-1][0] != "FAIL":
            self.step("- switch: activate, then the proxy", self.do_switch)
            self.step("4 a conversation hidden on the new one while its turn runs on the old one", self.hide_on_the_new)
            self.step("2 words, answer, card, tool stop and interrupt reach the old one", self.acts_reach_the_old)
            self.step("2 the default chat's words, answer and stop reach its sessions on the old one", self.chat_reaches_sub_sessions)
            self.step("3 a trigger due at the switch fires once, on the new one", self.trigger_once)
            self.step("4 the next turn uses the container the old one made", self.container_passes_over)
            self.step("1 a turn under way ends on the old one and the screen goes on", self.kept_to_the_end)
            self.step("9 values only a newer version knows are stored, and the old one's turn goes on", self.values_of_a_newer_version)
            self.step("- rollback while the old one still drains", self.rollback)
            self.step("4 a long drain: past the idle limit and many sweeps the old turn still acts and ends", self.long_drain)
            self.step("4 the hidden conversation's turn ends in its container", self.hidden_turn_ends)
            self.step("- the old one says drained", self.drains_empty)
            self.step("5 a PC whose app holds one link: turns of both instances use it, and it moves over",
                      lambda: self.pc_passes_over(PC_PEOPLE[0], False, B, A))
            if self.api.instance(A)["state"] != "active":
                self.switch(A)
            self.step("5 a PC whose app holds two links: the same, with no gap",
                      lambda: self.pc_passes_over(PC_PEOPLE[1], True, A, B))
            if self.api.instance(B)["state"] != "active":
                self.switch(B)
            self.step("8 a phone moves over, and each piece of news rings it once", lambda: self.phone_passes_over(B, A))
            if self.api.instance(A)["state"] != "active":
                self.switch(A)
            self.step("- and back", lambda: self.switch(B))
            self.step("7 Claude Code: words, answer, card, stop, background work and the next turn across the switch",
                      lambda: self.claude_passes_over(B, A))
            if self.api.instance(A)["state"] != "active":
                self.switch(A)
            self.step("7 Claude Code: the old one is stopped with turns in it", lambda: self.cut_with_its_process("claude", A, B))
            if self.api.instance(B)["state"] != "active":
                self.switch(B)
            self.step("7 Codex: words, card, stop and the next turn across the switch", lambda: self.codex_passes_over(B, A))
            if self.api.instance(A)["state"] != "active":
                self.switch(A)
            self.step("7 Codex: the old one is stopped with turns in it", lambda: self.cut_with_its_process("codex", A, B))
            if self.api.instance(B)["state"] != "active":
                self.switch(B)
            self.step("5 the old one is stopped with turns in it: each cut and continued once", self.cut_by_stop)
            self.step("6 the owner freezes and wakes after its turn went on elsewhere", self.owner_frozen)
        self.step("6 the owner is killed: recorded and continued once", self.owner_killed)
        if self.hidden_at:
            self.step("4 the hidden conversation's container is removed after its turn", self.hidden_is_removed)
        watch.over.set()
        self.step("2 never two running turns in one conversation", lambda: self.never_two(watch))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--agent-image", required=True)
    p.add_argument("--jar", help="quvi-agent/target/*.jar.original: this build's classes, put into the image's jar")
    p.add_argument("--old-image", help="run only the schema check: this image as the old instance, --agent-image as the new")
    p.add_argument("--single", action="store_true",
                   help="one instance, as production runs it: --old-image is replaced by --agent-image and comes back")
    p.add_argument("--rest", action="store_true", help="only conversations that rest: let go after a minute, and taken up again")
    p.add_argument("--hours", type=float, help="one drain of this many real hours, on production's clocks")
    p.add_argument("--sandbox-image", default="ghcr.io/daquv-core/quvi-agent-sandbox:latest")
    p.add_argument("--orchestrator-image", default="ghcr.io/daquv-core/quvi-agent-orchestrator:latest")
    p.add_argument("--orchestrator", default="native", choices=["native", "claude", "codex"])
    p.add_argument("--project", default=f"quring-two-{uuid.uuid4().hex[:8]}")
    p.add_argument("--image-cache", help="a docker volume of yours that keeps the sandbox image between runs")
    p.add_argument("--keep", action="store_true", help="leave the stack up")
    args = p.parse_args()
    if args.single and not args.old_image:
        p.error("--single needs --old-image")
    args.key, args.password = uuid.uuid4().hex, "It-" + uuid.uuid4().hex
    if args.orchestrator != "native":
        # The script is played by the model server; Claude Code and Codex talk to their own provider with a person's login.
        print(f"NOT RUN: {args.orchestrator} needs a real login in the credential pool; this harness has none")
        return 0
    return drive(DockerStack(args), args)


def drive(stack, args):
    api = Api(stack, args)
    run = Run(stack, api, args)
    try:
        run.hours() if args.hours else run.rest() if args.rest else run.single() if args.single else run.schema() if args.old_image else run.all()
        if any(r[0] == "FAIL" for r in run.results):
            stack.dump()
    finally:
        if not getattr(args, "keep", False):
            stack.down()
    print("\n== two-instance test ==")
    for status, name, note in run.results:
        print(f"{status:7} {name}" + (f" - {note}" if note else ""))
    return 1 if any(r[0] == "FAIL" for r in run.results) else 0


if __name__ == "__main__":
    sys.exit(main())
