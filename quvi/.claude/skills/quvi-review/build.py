#!/usr/bin/env python3
"""수정 agent 의 빌드·테스트 — CPU 와 메모리에 맞춘 몇 자리에서, 이미 컴파일된 것 위에서.

    build.py quvi-agent FooTest,BarTest        Java 모듈의 테스트 (quvi-data · quvi-agent · quvi-web)
    build.py quvi-agent FooTest --full         모듈 전체를 다시 컴파일해서
    build.py quvi-web/frontend [파일…]          타입 검사와 vitest (quvi-desktop · quvi-mobile · sidecar 도 같다)
    build.py apps [파일…]                         node --test

수정 worktree 는 finding 마다 새것이라 target/ 도 node_modules 도 없다. 그대로 mvn 을 부르면 파일 하나를 고친 테스트에도 모듈 전체를
컴파일하고(quvi-agent 에서 CPU 152초, 바뀐 파일만이면 18초), 한꺼번에 도는 빌드가 CPU 보다 많으면 제한 시간이 있는 시험이 고친 코드와
상관없이 실패한다. 그래서 빌드는 자리(slots)를 받아 돌고 나머지는 온 차례대로 기다리며, 바탕 worktree 가 컴파일해 둔 target/ 을 옮겨 와
바뀐 파일만 컴파일한다. 바뀐 파일을 부르는 쪽은 다시 컴파일하지 않으므로, 시그니처를 바꿨거나 NoSuchMethodError 처럼 말이 안 되는 실패가
나면 --full 로 다시 돌린다.

자리 수는 cgroup 의 CPU·메모리 한도에서 나온다. NIGHTLY_BUILD_SLOTS 로 정할 수 있다.
"""
import argparse
import contextlib
import fcntl
import hashlib
import json
import os
import pwd
import shutil
import signal
import subprocess
import sys
import time
from pathlib import Path

import moved

JAVA = ("quvi-data", "quvi-agent", "quvi-web", "quring-agent", "quring-web")
MAX_DRIFT = 200            # 바탕과 이만큼 넘게 다르면 바탕을 다시 컴파일한다


def git(root, *a, check=True):
    r = subprocess.run(["git", "-C", str(root), "-c", "core.quotePath=false", *a], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise SystemExit(f"git {' '.join(a[:3])} failed: {r.stderr.strip()[:300]}")
    return r.stdout


def cache_dir(root):
    if os.environ.get("NIGHTLY_ROOT"):
        return Path(os.environ["NIGHTLY_ROOT"]) / "build"
    common = (root / git(root, "rev-parse", "--git-common-dir").strip()).resolve()
    return common.parent.parent / "nightly" / "build"


def maven_repo(cache):
    """Maven 의 기본 저장소는 passwd 의 홈 아래다($HOME 이 아니다). 샌드박스에서는 거기에 쓸 수 없어 mvn 이 바로 죽는다."""
    m2 = Path(pwd.getpwuid(os.getuid()).pw_dir) / ".m2" / "repository"
    try:
        m2.mkdir(parents=True, exist_ok=True)
        if os.access(m2, os.W_OK):
            return []
    except OSError:
        pass
    return [f"-Dmaven.repo.local={cache / 'm2'}"]


def sandbox_limits(root=Path("/sys/fs/cgroup")):
    """(CPU 수, 메모리 GiB) — cgroup 한도. nproc·free 는 호스트의 값을 보인다."""
    try:
        q, period = (root / "cpu.max").read_text().split()
        cpus = int(q) / int(period) if q != "max" else os.cpu_count() or 1
    except (OSError, ValueError):
        cpus = os.cpu_count() or 1
    try:
        m = (root / "memory.max").read_text().strip()
        mem = int(m) / 2 ** 30 if m != "max" else None
    except (OSError, ValueError):
        mem = None
    return cpus, mem if mem is not None else os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES") / 2 ** 30


CPUS_PER_SLOT, GIB_PER_SLOT, GIB_SPARE = 2, 3, 2


def slots(limits=None):
    """함께 도는 빌드의 수 — CPU 둘과 메모리 3 GiB 에 하나, 2 GiB 는 빌드 밖의 것(agent·git·npm)에 남긴다.
    CPU 둘보다 적게 주면 제한 시간이 있는 시험이 끊긴다: CPU 하나를 셋이 나누면 IdpAllowedDomainsSignInTest 가 실패한다. 메모리는 셋이 함께 돌 때
    모두 합쳐 많아야 2.2 GiB 였고(2026-12-31, 시험 JVM 하나씩), 시험 JVM 이 둘이 되어도 들게 잡았다."""
    if os.environ.get("NIGHTLY_BUILD_SLOTS", "").isdigit():
        return max(1, int(os.environ["NIGHTLY_BUILD_SLOTS"]))
    cpus, mem = limits or sandbox_limits()
    return max(1, int(min(cpus // CPUS_PER_SLOT, (mem - GIB_SPARE) // GIB_PER_SLOT)))


@contextlib.contextmanager
def held(path, how=fcntl.LOCK_EX):
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w") as f:
        fcntl.flock(f, how)
        yield f


def alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True


def first_in_line(queue, me):
    """기다리는 것 가운데 내가 가장 먼저 물었는가 — 죽은 프로세스의 표는 걷는다."""
    line = []
    for t in queue.glob("*"):
        try:
            asked = int(t.read_text() or 0)
        except (OSError, ValueError):                       # 막 쓰는 중이거나 막 걷힌 표
            continue
        if alive(int(t.name)):
            line.append((asked, int(t.name)))
        else:
            t.unlink(missing_ok=True)
    return not line or min(line)[1] == me


@contextlib.contextmanager
def turn(cache, root, module, what, n, poll=2):
    """빈 자리 하나를 온 차례대로 쥔다 → 자리 번호. 부른 쪽의 시간이 다 되어 같은 것을 다시 부르면, 기다리던 앞의 것은 줄에서 빠지고 다시 부른
    것이 그 차례를 잇는다 — 앞의 것은 결과를 볼 사람이 없는 빌드다. 한 worktree 의 한 모듈은 한 번에 하나만 돈다: target/ 이 하나다."""
    key = lambda x: hashlib.sha1(x.encode()).hexdigest()[:12]
    mark, me = cache / "waiting" / key(f"{root}|{module}|{what}"), str(os.getpid())
    mark.parent.mkdir(exist_ok=True)
    asked = mark.stat().st_mtime_ns if mark.exists() else time.time_ns()
    mark.write_text(me)
    os.utime(mark, ns=(asked, asked))
    ticket = cache / "queue" / me
    ticket.parent.mkdir(exist_ok=True)

    def wait(take):
        while True:
            got = take()
            if got is not None:
                return got
            time.sleep(poll)
            if mark.exists() and mark.read_text() not in ("", me):
                raise SystemExit("[build] the same build was asked again — this one leaves the queue")

    def lock(f):
        try:
            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
            return True
        except BlockingIOError:
            return False

    def free_slot():
        if not first_in_line(ticket.parent, os.getpid()):
            return None
        return next((i for i, f in enumerate(files) if lock(f)), None)

    (cache / "trees").mkdir(exist_ok=True)
    files = [open(cache / (f".lock{i}" if i else ".lock"), "w") for i in range(n)]
    try:
        with open(cache / "trees" / key(f"{root}|{module}"), "w") as tree:
            wait(lambda: lock(tree) or None)
            ticket.write_text(str(asked))                   # 자기 worktree 의 앞 빌드를 기다리는 동안은 남의 줄을 막지 않는다
            slot = wait(free_slot)
            ticket.unlink(missing_ok=True)
            mark.unlink(missing_ok=True)
            yield slot
    finally:
        ticket.unlink(missing_ok=True)
        for f in files:
            f.close()


def own_tmp(cache, slot):
    """임시 폴더를 캐시 아래에 자리마다 새로 둔다. 샌드박스의 /tmp 는 64 MB 이고 noexec 다 — DuckDB 는 23 MB 라이브러리를 거기 풀어 실행하므로
    고친 코드와 상관없이 시험이 실패하고, 실패한 시험이 남긴 것이 다음 빌드의 자리까지 먹는다(2026-12-30). 자리를 쥔 채 부른다."""
    tmp = cache / (f"tmp{slot}" if slot else "tmp")
    shutil.rmtree(tmp, ignore_errors=True)
    tmp.mkdir(parents=True)
    os.environ["TMPDIR"] = str(tmp)
    os.environ["JAVA_TOOL_OPTIONS"] = f"{os.environ.get('JAVA_TOOL_OPTIONS', '')} -Djava.io.tmpdir={tmp}".strip()   # surefire 가 띄우는 JVM 도 읽는다


def test_forks():
    """한 빌드가 띄울 시험 프로세스의 수 — 자리에 돌아가는 CPU 하나에 하나, 많아야 셋. quvi-agent pom 의 기본은 여덟인데 CPU 가 하나인 샌드박스에서는
    여럿이 Spring 을 함께 띄우다 2분을 쓰고(같은 시험 6개가 280초, 하나로 띄우면 80초), 그 사이 제한 시간이 있는 첫 호출이 끊겨 고친 코드와 상관없이 실패했다(IdpAllowedDomainsSignInTest, 2026-12-30)."""
    return max(1, min(3, int(sandbox_limits()[0] // slots())))


def mvn(module_dir, repo, *args):
    env = {**os.environ, "MAVEN_OPTS": os.environ.get("MAVEN_OPTS", "-Xmx1g")}
    # quvi-web 의 pom 은 Java 테스트 하나에도 npm ci·화면 빌드·vitest 전체를 돌린다 — 화면은 run_node 로 따로 본다(CI 의 Dockerfile 도 이렇게 건너뛴다)
    return subprocess.run(["mvn", "-q", "-B", "-Dfrontend.skip=true", f"-Dsurefire.forks={test_forks()}", *repo, *args], cwd=module_dir, env=env).returncode


def compiled_at(root, cache, module, head):
    """바탕에 이 모듈이 컴파일돼 있고 head 와 넉넉히 가까우면 그 commit, 아니면 빈 글."""
    base, stamp = cache / "base", cache / f"{module}.sha"
    have = stamp.read_text().strip() if stamp.exists() and (base / module / "target" / "classes").is_dir() else ""
    if not have:
        return ""
    diff = git(root, "diff", "--name-status", "--no-renames", have, head, "--", module, check=False).splitlines()
    return have if len(diff) <= MAX_DRIFT and not any(x.startswith("D") or x.endswith("pom.xml") for x in diff) else ""


def compile_base(root, cache, module, repo, head):
    """바탕 worktree 에 이 모듈을 컴파일해 둔다."""
    base, stamp = cache / "base", cache / f"{module}.sha"
    if not (base / ".git").exists():
        git(root, "worktree", "prune")
        git(root, "worktree", "add", "-q", "-f", "--detach", str(base), head)
    # 바탕의 다른 모듈이 컴파일된 commit 과 소스가 어긋나도 된다 — 옮기는 것은 target 뿐이고 견주는 commit 은 모듈마다 적는다
    git(base, "checkout", "-q", "-f", "--detach", head)
    shutil.rmtree(base / module / "target", ignore_errors=True)
    stamp.unlink(missing_ok=True)
    print(f"[build] compiling {module} once at {head[:8]} for this run …", flush=True)
    if mvn(base / module, repo, "test-compile") != 0:
        raise SystemExit(f"[build] {module} does not compile at {head[:8]} — not this change's doing")
    stamp.write_text(head)


def seed_from_base(root, cache, module, repo, head):
    """바탕의 target 을 이 worktree 로 옮긴다. 옮기는 동안은 바탕을 함께 읽고, 다시 컴파일하는 동안은 혼자 쓴다."""
    with held(cache / ".base", fcntl.LOCK_SH) as lock:
        while not (sha := compiled_at(root, cache, module, head)):
            fcntl.flock(lock, fcntl.LOCK_EX)
            if not compiled_at(root, cache, module, head):  # 기다리는 사이 다른 자리가 해 두었을 수 있다
                compile_base(root, cache, module, repo, head)
            fcntl.flock(lock, fcntl.LOCK_SH)
        seed(root, cache / "base", sha, module)


def seed(root, base, sha, module):
    """바탕의 target 을 옮기고, 바탕과 다른 소스만 target 보다 새것으로 보이게 한다."""
    target = root / module / "target"
    if not (target / "classes").is_dir():
        shutil.rmtree(target, ignore_errors=True)
        subprocess.run(["cp", "-a", str(base / module / "target"), str(target)], check=True)
        old = min((p.stat().st_mtime for p in target.rglob("*.class")), default=time.time()) - 60
        for f in git(root, "ls-files", "-z", "--", module).split("\0"):
            if f and (root / f).exists():
                os.utime(root / f, (old, old))
    changed = set(git(root, "diff", "--name-only", "--no-renames", sha, "--", module).split("\n"))
    changed |= set(git(root, "ls-files", "--others", "--exclude-standard", "--", module).split("\n"))
    for f in filter(None, changed):
        p = root / f
        if p.exists():
            os.utime(p)
        elif f.endswith(".java"):                           # 지운 소스의 class 가 남아 있으면 없는 것이 있는 것처럼 돈다
            kind = "test-classes" if "/src/test/" in f else "classes"
            rel = f.split("/java/", 1)[-1][:-5]
            for c in (target / kind).glob(f"{rel}.class"):
                c.unlink()
            for c in (target / kind).glob(f"{rel}$*.class"):
                c.unlink()


def run_java(root, cache, module, tests, full):
    repo = maven_repo(cache)
    args = [f"-Dtest={tests}", "-Dsurefire.failIfNoSpecifiedTests=false"] if tests else []
    if full:
        shutil.rmtree(root / module / "target", ignore_errors=True)
    else:
        seed_from_base(root, cache, module, repo, git(root, "rev-parse", "HEAD").strip())
        args.append("-Dmaven.compiler.useIncrementalCompilation=false")
    return mvn(root / module, repo, *args, "test" if tests else "test-compile")


def node_modules_store(d, cache, module, lock):
    """이 package-lock.json 의 node_modules 를 둔 자리 — 없으면 깐다. 파일로 묶인 이웃 패키지(file:…)는 원래 자리에서만 풀리므로 제자리에 깔고 None 을 준다."""
    install = lambda where: subprocess.run(["npm", "ci", "--no-audit", "--no-fund", "--ignore-scripts", "--loglevel=error"], cwd=where).returncode
    if '"file:' in (d / "package.json").read_text(encoding="utf-8"):
        if install(d) != 0:
            raise SystemExit(f"[build] npm ci failed in {module}")
        return None
    store = cache / "node" / f"{module.replace('/', '_')}-{hashlib.sha1(lock.read_bytes()).hexdigest()[:10]}"
    with held(cache / "node" / f".{store.name}.lock"):      # 같은 것을 두 자리가 함께 깔지 않는다
        if not (store / "ok").exists():
            shutil.rmtree(store, ignore_errors=True)
            store.mkdir(parents=True)
            for f in ("package.json", "package-lock.json", ".npmrc"):
                if (d / f).exists():
                    shutil.copy(d / f, store / f)
            if install(store) != 0:
                raise SystemExit(f"[build] npm ci failed in {module}")
            (store / "ok").write_text("")
    return store


def run_node(root, cache, module, files):
    d = root / module
    pkg = json.loads((d / "package.json").read_text(encoding="utf-8"))
    lock, link = d / "package-lock.json", d / "node_modules"
    linked = False
    if lock.exists() and not link.exists():
        store = node_modules_store(d, cache, module, lock)
        if store:
            link.symlink_to(store / "node_modules")
            linked = True
    try:
        rc = 0
        scripts = pkg.get("scripts", {})
        if "typecheck" in scripts:
            rc = subprocess.run(["npm", "run", "-s", "typecheck"], cwd=d).returncode
        elif (d / "tsconfig.json").exists():
            rc = subprocess.run(["npx", "--no-install", "tsc", "--noEmit"], cwd=d).returncode
        if "vitest" in scripts.get("test", ""):
            rc = subprocess.run(["npx", "--no-install", "vitest", "run", f"--maxWorkers={test_forks()}", *files], cwd=d).returncode or rc
        elif files or scripts.get("test"):
            rc = subprocess.run(["node", "--test", *(files or sorted(str(p.relative_to(d)) for p in d.glob("_test/*.test.mjs")))], cwd=d).returncode or rc
        return rc
    finally:
        if linked:                                          # 링크는 .gitignore 의 `node_modules/` 에 걸리지 않아 커밋에 딸려 간다
            link.unlink(missing_ok=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("module")
    ap.add_argument("what", nargs="*", help="Java: 테스트 클래스(쉼표로), 그 밖: 테스트 파일")
    ap.add_argument("--full", action="store_true")
    a = ap.parse_args()
    root, module = Path(git(Path.cwd(), "rev-parse", "--show-toplevel").strip()), a.module.strip("/")
    module = moved.here(root, module + "/").rstrip("/")     # 폴더 이름이 바뀌기 전이든 뒤든 두 이름을 다 받는다
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))    # 끊겨도 finally 가 node_modules 링크를 걷게
    if module not in JAVA and not (root / module / "package.json").exists():
        raise SystemExit(f"unknown module '{module}' — {', '.join(JAVA)}, or a folder with package.json")
    cache = cache_dir(root)
    cache.mkdir(parents=True, exist_ok=True)
    t0 = time.time()
    # apps 의 시험은 1초짜리다 — 몇 분짜리 빌드 뒤에 세우지 않는다
    with turn(cache, root, module, f"{a.what}|{a.full}", slots()) if module != "apps" else contextlib.nullcontext() as slot:
        if slot is not None:
            own_tmp(cache, slot)
        waited, t1 = time.time() - t0, time.time()
        rc = run_java(root, cache, module, ",".join(a.what), a.full) if module in JAVA else run_node(root, cache, module, a.what)
    line = f"[build] {module} {'ok' if rc == 0 else f'FAILED ({rc})'} — waited {waited:.0f}s, ran {time.time() - t1:.0f}s"
    with open(cache / "times.log", "a", encoding="utf-8") as f:
        f.write(f"{time.strftime('%FT%T')} {root.name} {line} {' '.join(a.what)[:200]}\n")
    print(line)
    sys.exit(rc)


if __name__ == "__main__":
    main()
