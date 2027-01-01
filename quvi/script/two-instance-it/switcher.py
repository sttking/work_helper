#!/usr/bin/env python3
"""The program that replaces a slot in production (control-plane's quring-slot) and its front, with two real quring-agents.

    python3 script/two-instance-it/switcher.py --switcher DIR --agent-image IMAGE --project NAME

DIR holds `quring-slot` and `front-nginx.conf.j2` as control-plane has them. The program runs as it is; what stands in for the
server are two small programs on its PATH: `docker`, which copies the front's files into its container instead of a bind mount (a
runner may itself be a container), and `systemctl`, which runs the drain's unit as a process.
"""
import argparse
import http.client
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from datetime import datetime, timedelta
from pathlib import Path

import run as it
from run import bash, check, wait_for

PORTS = (8020, 8021)
WAIT_MINUTES = 1

DOCKER = r"""#!/bin/sh
# The front's files go in by copy: before it starts, and before each word with its nginx.
case "$1 $2" in
  "start $FRONT") "$REAL_DOCKER" cp "$FRONT_DIR/." "$FRONT:/etc/quring-front" >&2 ;;
  "exec $FRONT") "$REAL_DOCKER" cp "$FRONT_DIR/." "$FRONT:/etc/quring-front" >&2 ;;
esac
exec "$REAL_DOCKER" "$@"
"""
SYSTEMCTL = r"""#!/bin/sh
verb=$1; for unit; do :; done
running() { [ -f "$STATE/drain.pid" ] && kill -0 "$(cat "$STATE/drain.pid")" 2>/dev/null; }
case $verb in
  start) running || { nohup python3 "$SLOT" drain "${unit#*@}" >> "$STATE/drain.log" 2>&1 & echo $! > "$STATE/drain.pid"; } ;;
  stop) running && kill "$(cat "$STATE/drain.pid")"; rm -f "$STATE/drain.pid" ;;
esac
exit 0
"""


class Switcher(it.DockerStack):
    """The same stack, whose agents and front carry the names quring-slot gives them."""

    def __init__(self, args):
        super().__init__(args)
        self.dir = Path(tempfile.mkdtemp(prefix="slots-"))
        for name in ("bin", "state", "front/agent"):
            os.makedirs(self.dir / name)
        s = self.service
        text = (it.HERE / "docker-compose.yml").read_text()
        text = text.replace("quring-agent-a", f"{s}-a").replace("quring-agent-b", f"{s}-b").replace("build: ./llm", f"build: {it.HERE}/llm")
        head, _, slots = text.partition(f"\n  {s}-a:\n")
        slots, _, tail = slots.partition("\nvolumes:\n")
        one, _, two = slots.partition(f"\n  {s}-b:\n")
        slot = ("\n  {name}:\n    container_name: {name}\n    networks: {{default: {{aliases: [{alias}]}}}}\n    stop_grace_period: 60s\n"
                "    labels: {{rollout: \"${{IT_ROLLOUT}}\"}}\n{body}")
        self.old_image, self.env["IT_AGENT_IMAGE_A"] = args.before_image, f"{args.project}-agent" + ("-old" if args.before_image else "")
        self.env["IT_ONE_IMAGE"] = self.env["IT_AGENT_IMAGE_A"]
        slots = (slot.format(name=f"{s}-a", alias=f"{s}-a", body=one.replace("${IT_AGENT_IMAGE_A}", "${IT_AGENT_IMAGE}")) + slot.format(name=f"{s}-b", alias=f"{s}-b", body=two)
                 # The single container of before: no address, no key and conversations' containers of its own.
                 + slot.format(name=s, alias="front.it.test", body=one).replace("<<: *agent-env\n", "<<: *agent-env\n      QUVI_AGENT_SANDBOX_SHARED: \"${IT_ONE_SHARED}\"\n"
                                                                       "      QUVI_AGENT_INSTANCE_KEY: \"\"\n")
                 .replace("${IT_AGENT_IMAGE_A}", "${IT_ONE_IMAGE}").replace("${IT_ID_A}", "quring-app-agent").replace("${IT_ADDRESS_A?}", '""')
                 + f"\n  {s}-front:\n    container_name: {s}-front\n    image: nginx:1.31.10\n    mem_limit: 128m\n"
                 "    entrypoint: [nginx, -c, /etc/quring-front/nginx.conf, -g, daemon off;]\n"
                 f"    networks: {{default: {{aliases: [front.it.test, {s}]}}}}\n")
        self.file = self.dir / "docker-compose.yml"
        self.file.write_text(head + slots + "\nvolumes:\n" + tail)
        self.env["IT_ROLLOUT"] = "0"
        self.env["IT_ONE_SHARED"] = "false"
        front = (Path(args.switcher) / "front-nginx.conf.j2").read_text()
        front = re.sub(r"\{% for port in item\.ports %\}\n(.*?)\{% endfor %\}\n", lambda m: "".join(
            m[1].replace("{{ port }}", str(p)) for p in PORTS), front, flags=re.S)
        front = front.replace("{{ quring_front_status_port }}", "8099").replace("{{ ansible_managed }}", "").replace("{{ item.service }}", s)
        check("{{" not in front and "{%" not in front, "the front's template is filled in")
        (self.dir / "front/agent/nginx.conf").write_text(front)
        (self.dir / ".env").write_text(f"QUVI_AGENT_INSTANCE_KEY='{args.key}'\n")
        slot_config = {"project": self.project, "compose": str(self.file), "front_dir": str(self.dir / "front"), "state_dir": str(self.dir / "state"),
                       "front_status_port": 8099, "wait_minutes": WAIT_MINUTES, "env_file": str(self.dir / ".env"),
                       "network": f"{self.project}_default", "ready_path": "/health/ready", "units": {"agent": {
                           "service": s, "ports": list(PORTS), "ready_port": 8020, "ready_seconds": 300, "stop_seconds": 60,
                           "instance": "/internal/instance"}}}
        (self.dir / "slots.json").write_text(json.dumps(slot_config))
        self.slot = Path(args.switcher).resolve() / "quring-slot"
        for name, body in (("docker", DOCKER), ("systemctl", SYSTEMCTL)):
            (self.dir / "bin" / name).write_text(body)
            os.chmod(self.dir / "bin" / name, 0o755)
        self.slot_env = {**self.env, "PATH": f"{self.dir}/bin:{os.environ['PATH']}", "REAL_DOCKER": shutil.which("docker"), "FRONT": f"{s}-front",
                         "FRONT_DIR": str(self.dir / "front/agent"), "STATE": str(self.dir / "state"), "SLOT": str(self.slot),
                         "QURING_SLOT_CONFIG": str(self.dir / "slots.json")}

    @property
    def service(self):
        return f"{self.project}-qa"

    def first(self):
        return (self.service,)

    def compose(self, *args, **kw):
        # A project directory of its own would send ./llm elsewhere.
        return self.docker("compose", "-p", self.project, "-f", str(self.file), *args, **kw)

    def quring_slot(self, *args):
        done = subprocess.run([sys.executable, str(self.slot), *args], capture_output=True, text=True, env={**self.slot_env, **self.env,
                              "PATH": self.slot_env["PATH"]}, timeout=900)
        said = (done.stdout + done.stderr).strip()
        print("   | " + "\n   | ".join(said.splitlines()), flush=True)
        self.ips.clear()
        return done.returncode, said

    def deploy(self):
        """A new pin: the compose file says something else than what runs."""
        self.env["IT_ROLLOUT"] = uuid.uuid4().hex[:8]
        return self.quring_slot("switch", "agent")

    def slots_off(self, image):
        """What control-plane's role does when the slots are switched off, and its order (tasks/slots_off.yml)."""
        s = self.service
        subprocess.run([str(self.dir / "bin/systemctl"), "stop", "quring-drain@agent"], env=self.slot_env, check=True)
        left = [n for n in (f"{s}-a", f"{s}-b", f"{s}-front") if self.docker("ps", "-aq", "--filter", f"name=^{n}$")]
        self.docker("stop", "-t", "60", *left)
        self.docker("rm", "-f", *left)
        (self.dir / "front/agent/active.conf").unlink()
        (self.dir / "state/agent.drain.json").unlink(missing_ok=True)
        # It has to take over containers that the slots made for more than one.
        self.env.update({"IT_ONE_SHARED": "true", "IT_ONE_IMAGE": image})
        self.ips.clear()
        self.compose("up", "-d", "--no-deps", s)

    def read(self, session, name):
        """From a stopped container as well: a single instance stops the containers of the turns that it is stopped with."""
        return self.docker("exec", self._id("dind"), "sh", "-c", f"docker cp {self.container(session)['id']}:/work/{name} - | tar -xO")

    def alive(self, service):
        return self.docker("inspect", "-f", "{{.State.Running}}", service, ok=False) == "true"

    def dump(self):
        print((self.dir / "state/drain.log").read_text() if (self.dir / "state/drain.log").exists() else "no drain", flush=True)
        print(self.docker("logs", "--tail", "60", f"{self.service}-front", ok=False), flush=True)
        super().dump()

    def down(self):
        subprocess.run([str(self.dir / "bin/systemctl"), "stop", "quring-drain@agent"], env=self.slot_env)
        super().down()
        shutil.rmtree(self.dir, ignore_errors=True)


class Client(threading.Thread):
    """A request every 100 ms at the front, each on a connection of its own."""

    def __init__(self, stack):
        super().__init__(daemon=True)
        self.stack, self.on, self.sent, self.bad = stack, True, 0, []
        self.start()

    def run(self):
        host = self.stack.front.removeprefix("http://").split(":")[0]
        while self.on:
            self.sent += 1
            try:
                c = http.client.HTTPConnection(host, 8020, timeout=10)
                c.request("GET", "/health/ready")
                status = c.getresponse().status
                c.close()
                if status >= 500:
                    self.bad.append(status)
            except (OSError, http.client.HTTPException) as e:
                self.bad.append(repr(e))
            time.sleep(0.1)

    def stop(self):
        time.sleep(1)
        self.on = False
        self.join(15)
        return f"{len(self.bad)} of {self.sent} requests failed" + (f": {self.bad[:3]}" if self.bad else "")


class SwitcherRun(it.Run):
    def front(self):
        self.stack.front = f"http://{self.stack.docker('inspect', '-f', '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}', self.stack.service + '-front')}:8020"

    def single_first(self):
        """As production is before the slots: one container that thinks it is alone."""
        one = self.stack.service
        self.stack.up()
        self.stack.front = self.stack.url(one)
        self.ready(one)
        self.api.sign_in()
        self.api.register_model()
        self.kept = self.ordinary()
        self.kept_box = self.stack.container(self.kept)

    def turned_on(self):
        """The first switch: the single one is stopped with its turns, which the first slot continues."""
        api = self.api
        cut = {"a command": api.open([bash("echo x >> outputs/writes.txt; sleep 300", 400)]),
               "Claude Code": api.open([bash("echo x >> outputs/writes.txt; sleep 300", 400)], orchestrator="claude")}
        for what, s in cut.items():
            wait_for(f"{what}: its command", lambda s=s: api.entry(s, "toolCall", lambda e: e["state"] == "run")
                     or check(all(t[1] == "running" for t in api.turns(s)), f"{what} ended early: {api.entries(s)[-2:]}"), 300)
        time.sleep(2)
        code, said = self.stack.deploy()
        check(code == 0 and "[SWITCHED]" in said, f"switched: {code}")
        self.front()
        check(not self.stack.alive(self.stack.service), "the single one is gone")
        state = api.instance(it.A)
        check(state and state["state"] == "active" and state["handover"] is True, f"the first slot is active: {state}")
        notes = {what: self.continued_once(s, it.A, ("restarted", "owner_lost"), settle=5) for what, s in cut.items()}
        for what, s in cut.items():
            check(self.stack.read(s, "outputs/writes.txt").split() == ["x"], f"{what}: the command was not run again by itself")
        self.ordinary(self.kept)
        box = self.stack.container(self.kept)
        check(box["id"] == self.kept_box["id"] and box["count"] == 1, f"the conversation's container of before is used: {self.kept_box} {box}")
        return re.search(r"closed for at most [\d.]+s", said)[0] + "; " + "; ".join(f"{k}: {v}" for k, v in notes.items())

    def deployed(self, old, new):
        """A new pin with turns under way."""
        api = self.api
        works = api.open([bash(f"sleep 6; echo {i} >> outputs/steps.txt") for i in range(12)] + [{"text": "whole", "secs": 2}])
        claude = api.open([bash(f"sleep 6; echo {i} >> outputs/steps.txt") for i in range(12)] + [{"text": "whole", "secs": 2}], orchestrator="claude")
        halt = api.open([{"text": "never said", "secs": 300}])
        card = api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": "by-the-switcher", "source": "ONCE",
                                                          "afterMinutes": 600, "message": "PLAN []"}}])
        for s in (works, claude, halt, card):
            wait_for(f"{s} running", lambda s=s: self.running_on(s, old), 60)
        waiting = wait_for("the card", lambda: api.entry(card, "confirmation", lambda e: e["state"] == "waiting"))
        stream = it.Stream(api, works)
        stream.start()
        wait_for("the stream speaks", lambda: stream.at)
        client = Client(self.stack)
        code, said = self.stack.deploy()
        asked = client.stop()
        check(code == 0 and "[SWITCHED]" in said, f"switched: {code}")
        check(asked.startswith("0 of"), asked)
        a, b = api.instance(old), api.instance(new)
        check((a["state"], b["state"]) == ("draining", "active") and a["turns"] == 4 and not a["drained"], f"{a} {b}")
        check(self.ended(api.open([bash("echo new"), {"text": "new", "secs": 0}]))[0][2] == it.NAME[new], "a new turn runs on the new one")
        check(api.say(works, "and the columns")["mode"] == "joined", "words join the old turn")
        api.ok("POST", f"/api/sessions/{halt}/interrupt", {})
        api.ok("POST", f"/api/sessions/{card}/decisions", {"confirmationId": waiting["id"], "decision": "approve"})
        self.ended(halt, status="interrupted", timeout=30)
        self.ended(card)
        for s in (works, claude):
            turns = self.ended(s, timeout=150)
            check(turns[0][2] == it.NAME[old], f"on the old one to its end: {turns}")
            check(self.stack.read(s, "outputs/steps.txt").split() == [str(i) for i in range(12)], "each command ran once, in order")
        check(stream.ended is None, f"the stream opened before went on to the end: {stream.ended}")
        wait_for("the drain stops the empty one", lambda: not self.stack.alive(old), 150, 2)
        return asked

    def long_turn(self, on):
        s = self.api.open([bash("echo x >> outputs/writes.txt; sleep 400", 600)])
        wait_for("its command", lambda: self.api.entry(s, "toolCall", lambda e: e["state"] == "run"))
        check(self.running_on(s, on), f"on {on}")
        time.sleep(2)
        return s

    def back(self, old, new):
        """Rolled back while the old one drains."""
        s = self.long_turn(old)
        code, _ = self.stack.deploy()
        check(code == 0 and self.api.instance(new)["state"] == "active", "switched")
        client = Client(self.stack)
        code, _ = self.stack.quring_slot("back", "agent")
        asked = client.stop()
        check(code == 0 and asked.startswith("0 of"), f"back: {code} {asked}")
        a, b = self.api.instance(old), self.api.instance(new)
        check(a["state"] == "active" and b["state"] in ("draining", "passive"), f"{a} {b}")
        check(self.ended(self.api.open([{"text": "after back", "secs": 0}]))[0][2] == it.NAME[old], "a new turn runs on the one gone back to")
        check(self.running_on(s, old), "its turn went on")
        self.api.ok("POST", f"/api/sessions/{s}/interrupt", {})
        self.ended(s, status="interrupted")
        wait_for("the other one is empty and stopped", lambda: not self.stack.alive(new), 150, 2)
        return asked

    def deploy_waits(self, old, new):
        """The next deploy waits; its time passes, the turn that is left is cut, and the new one continues it."""
        s = self.long_turn(old)
        check(self.stack.deploy()[0] == 0, "switched")
        time.sleep(WAIT_MINUTES * 60 + 20)
        check(self.stack.alive(old) and self.running_on(s, old), "nobody waits: nothing is cut past the limit")
        began = time.monotonic()
        code, said = self.stack.deploy()
        check(code == 75 and "QURING_SLOT_BUSY" in said, f"the deploy waits: {code}")
        wait_for("its time passed", lambda: not self.stack.alive(old), WAIT_MINUTES * 60 + 90, 1)
        took = time.monotonic() - began
        check(took > WAIT_MINUTES * 60 - 5, f"not before its time: {took:.0f}s")
        note = self.continued_once(s, new, ("restarted", "owner_lost"))
        check(self.stack.read(s, "outputs/writes.txt").split() == ["x"], "the command was not run again by itself")
        code, _ = self.stack.quring_slot("switch", "agent")
        check(code == 0 and self.api.instance(old)["state"] == "active", "then the waiting deploy goes on")
        wait_for("the drain stops the empty one", lambda: not self.stack.alive(new), 150, 2)
        return f"cut {took:.0f}s after the deploy asked; {note}"

    def cut(self, old, new):
        """A person in a hurry."""
        s = self.long_turn(old)
        check(self.stack.deploy()[0] == 0, "switched")
        began = time.monotonic()
        check(self.stack.quring_slot("cut", "agent")[0] == 0 and not self.stack.alive(old), "stopped at once")
        took = time.monotonic() - began
        return f"stopped in {took:.0f}s; {self.continued_once(s, new, ('restarted', 'owner_lost'))}"

    def in_place(self, active, other):
        """A pin of the version before while the slots stay on: it cannot hand over, so it takes the place alone, and still fires triggers."""
        api, new = self.api, self.stack.env["IT_AGENT_IMAGE"]
        s = self.long_turn(active)
        due, name = datetime.now(it.KST) + timedelta(seconds=100), "after-the-pin-back"
        planner = api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": name, "source": "ONCE",
                                                             "fireAt": due.strftime("%Y-%m-%dT%H:%M:%S"), "message": 'PLAN [{"text": "fired", "secs": 1}]'}}])
        card = wait_for("trigger card", lambda: api.entry(planner, "confirmation", lambda e: e["state"] == "waiting"))
        api.ok("POST", f"/api/sessions/{planner}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        self.ended(planner)
        self.stack.env["IT_AGENT_IMAGE"] = self.stack.env["IT_AGENT_IMAGE_A"]
        code, said = self.stack.deploy()
        check(code == 0 and "without a hand-over" in said and not self.stack.alive(active), f"replaced in place: {code}")
        check(api.instance(other)["state"] == "active", f"it holds the place: {api.instance(other)}")
        note = self.continued_once(s, other, ("restarted", "owner_lost"), settle=5)
        self.ordinary(self.kept)

        def fires():
            return self.stack.sql("SELECT w.owner_instance, w.workflow_status, f.session_id FROM quring_trigger_fire f"
                                  " JOIN quring_trigger t ON t.trigger_id = f.trigger_id"
                                  f" LEFT JOIN quring_workflow w ON w.workflow_id = f.workflow_id WHERE t.trigger_nm = '{name}';")
        wait_for("the trigger fired and its turn ended", lambda: fires() and fires()[0][1] == "completed", 150)
        time.sleep(5)
        rows = fires()
        api.sessions.extend(r[2] for r in rows if r[2])
        check(len(rows) == 1 and rows[0][0] == it.NAME[other], f"fired once, in the one that is left: {rows}")
        self.stack.env["IT_AGENT_IMAGE"] = new
        code, said = self.stack.deploy()
        check(code == 0 and api.instance(active)["state"] == "active", f"and forward again: {code}")
        self.ordinary(self.kept)
        return note

    def turned_off(self, active, image):
        """Back to one container with the slots gone: turns under way are cut once and go on in it, and it opens new ones and triggers."""
        api, one = self.api, self.stack.service
        s = self.long_turn(active)
        due = datetime.now(it.KST) + timedelta(seconds=45)
        planner = api.open([{"tool": "EditTrigger", "args": {"op": "create", "name": f"after-the-slots-{image}", "source": "ONCE",
                                                             "fireAt": due.strftime("%Y-%m-%dT%H:%M:%S"), "message": 'PLAN [{"text": "fired", "secs": 1}]'}}])
        card = wait_for("trigger card", lambda: api.entry(planner, "confirmation", lambda e: e["state"] == "waiting"))
        api.ok("POST", f"/api/sessions/{planner}/decisions", {"confirmationId": card["id"], "decision": "approve"})
        self.ended(planner)
        began = time.monotonic()
        self.stack.slots_off(self.stack.env[image])
        self.stack.front = self.stack.url(one)
        self.ready(one)
        took = time.monotonic() - began
        note = self.continued_once(s, one, ("restarted", "owner_lost"), settle=5)
        check(self.stack.read(s, "outputs/writes.txt").split() == ["x"], "the command was not run again by itself")
        self.ordinary(self.kept)
        self.ordinary()
        box = self.stack.container(self.kept)
        check(box["id"] == self.kept_box["id"] and box["count"] == 1, f"the conversation's container of before is used: {self.kept_box} {box}")

        def fires():
            return self.stack.sql("SELECT w.owner_instance, w.workflow_status, f.session_id FROM quring_trigger_fire f"
                                  " JOIN quring_trigger t ON t.trigger_id = f.trigger_id"
                                  " LEFT JOIN quring_workflow w ON w.workflow_id = f.workflow_id WHERE t.trigger_nm = 'after-the-slots-" + image + "';")
        wait_for("the trigger fired and its turn ended", lambda: fires() and fires()[0][1] == "completed", 90)
        time.sleep(5)
        rows = fires()
        api.sessions.extend(r[2] for r in rows if r[2])
        check(len(rows) == 1 and rows[0][0] == it.NAME[one], f"fired once, in the one that is left: {rows}")
        return f"closed for {took:.0f}s; {note}"

    def all(self):
        A, B = it.A, it.B
        # Without a version before, both images are the same and hand over: there is nothing to replace in place.
        pin_back = [("a pin of the version before while the slots stay on, and forward again", lambda: self.in_place(A, B))] if self.stack.old_image else []
        self.step("one container, as production is now", self.single_first)
        for name, fn in (("turning the slots on, with turns under way", self.turned_on),
                         ("a deploy with turns under way: no request fails, each turn ends where it began, the old one stops by itself", lambda: self.deployed(A, B)),
                         ("back, while the old one drains", lambda: self.back(B, A)),
                         ("a deploy that waits: the old one has its last minute, and its turn goes on in the new one", lambda: self.deploy_waits(B, A)),
                         ("cut by a person", lambda: self.cut(B, A)),
                         ("turning the slots off, with turns under way", lambda: self.turned_off(A, "IT_AGENT_IMAGE")),
                         ("turning them on again", self.turned_on),
                         ("turning them off, back to the version before the slots", lambda: self.turned_off(A, "IT_AGENT_IMAGE_A")),
                         ("and on once more", self.turned_on),
                         *pin_back):
            if self.results[-1][0] != "PASS":
                self.results.append(("NOT RUN", name, "the one before failed"))
                continue
            self.step(name, fn)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--switcher", required=True)
    p.add_argument("--agent-image", required=True)
    p.add_argument("--before-image", help="what the single container runs before the slots, and goes back to")
    p.add_argument("--project", default=f"quring-slots-{uuid.uuid4().hex[:8]}")
    p.add_argument("--sandbox-image", default="ghcr.io/daquv-core/quvi-agent-sandbox:latest")
    p.add_argument("--orchestrator-image", default="ghcr.io/daquv-core/quvi-agent-orchestrator:latest")
    args = p.parse_args()
    for name in ("jar", "old_image", "image_cache", "hours", "single"):
        setattr(args, name, None)
    args.orchestrator, args.key, args.password = "native", uuid.uuid4().hex, "It-" + uuid.uuid4().hex
    it.A, it.B = f"{args.project}-qa-a", f"{args.project}-qa-b"
    it.NAME.clear()
    it.NAME.update({it.A: "quring-app-agent-a", it.B: "quring-app-agent-b", f"{args.project}-qa": "quring-app-agent"})
    stack = Switcher(args)
    run = SwitcherRun(stack, it.Api(stack, args), args)
    try:
        run.all()
        if any(r[0] == "FAIL" for r in run.results):
            stack.dump()
    finally:
        stack.down()
    print("\n== quring-slot with two real quring-agents ==")
    for status, name, note in run.results:
        print(f"{status:7} {name}" + (f" - {note}" if note else ""))
    return 0 if all(r[0] == "PASS" for r in run.results) else 1


if __name__ == "__main__":
    sys.exit(main())
