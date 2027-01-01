#!/usr/bin/env python3
"""Competitor and peer repositories — what moved since we last read them.

The repositories are other people's and are not kept anywhere: what this repo keeps is
``competitors/repos.json``, one row per repository with the commit we last read it at
(``read``) and the day (``read_at``). Whether one moved is a ``git ls-remote`` against that
commit; what changed is ``read..HEAD`` in a clone made on demand under ``.tmp/ref/``, which
is disposable. So this runs the same in a fresh sandbox and on a long-lived host, and the
answer to "what moved" does not depend on which machine pulled last.

The on-demand clone is blobless (``--filter=blob:none``): history and trees, with file
contents fetched only when a diff or a checkout asks for them. The whole set is several GB
as full clones; the largest is under 100 MB this way.

    python3 docs/research/scripts/competitor_repos.py                    # every repo: last read, head, MOVED
    python3 docs/research/scripts/competitor_repos.py status WrenAI cube # named repos only
    python3 docs/research/scripts/competitor_repos.py changes WrenAI     # log and diff --stat, read..HEAD
    python3 docs/research/scripts/competitor_repos.py path WrenAI        # a checkout to read code in
    python3 docs/research/scripts/competitor_repos.py mark WrenAI cube   # read up to today's head
    python3 docs/research/scripts/competitor_repos.py mark --all
    python3 docs/research/scripts/competitor_repos.py add owner/name [--name short]

``mark`` is the only thing that moves ``read``. Run it once the changes have been read and
whatever they affect is fixed; the ledger change is committed with that work. What each
repository is for is in ``COMPETITOR_REPOS.md``.
"""
import argparse
import datetime
import json
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LEDGER = ROOT / "competitors" / "repos.json"
CLONES = ROOT / ".tmp" / "ref"


def load():
    return json.loads(LEDGER.read_text(encoding="utf-8"))["repos"]


def save(rows):
    LEDGER.write_text(json.dumps({"repos": rows}, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")


def url(row):
    return f"https://github.com/{row['repo']}.git"


def git(*args, cwd=None, check=True):
    r = subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True)
    if check and r.returncode != 0:
        sys.exit(f"git {' '.join(args)} failed:\n{r.stdout}{r.stderr}")
    return r


def head(row):
    """The default branch's commit upstream, or None when the repository cannot be reached."""
    r = git("ls-remote", url(row), "HEAD", check=False)
    out = r.stdout.split()
    return out[0] if r.returncode == 0 and out else None


def pick(rows, names):
    if not names:
        return rows
    by = {r["name"]: r for r in rows}
    missing = [n for n in names if n not in by]
    if missing:
        sys.exit(f"not in {LEDGER.relative_to(ROOT)}: {', '.join(missing)}")
    return [by[n] for n in names]


def clone(row):
    """The on-demand clone, brought to upstream's head. Never checked out here."""
    d = CLONES / row["name"]
    if (d / ".git").is_dir():
        git("fetch", "--quiet", "--filter=blob:none", "origin", cwd=d)
        git("remote", "set-head", "origin", "--auto", cwd=d, check=False)
    else:
        if d.exists():
            shutil.rmtree(d)
        CLONES.mkdir(parents=True, exist_ok=True)
        git("clone", "--quiet", "--filter=blob:none", "--no-checkout", url(row), str(d))
    return d


def cmd_status(rows):
    print(f"{'REPO':<36} {'READ':<21} {'HEAD':<10} MOVED")
    print("-" * 84)
    moved = unreachable = 0
    for row in rows:
        now = head(row)
        read = f"{row['read'][:9]} {row['read_at']}"
        if now is None:
            note, unreachable = "UNREACHABLE", unreachable + 1
        elif now == row["read"]:
            note = "up to date"
        else:
            note, moved = "MOVED", moved + 1
        print(f"{row['name']:<36} {read:<21} {(now or '-')[:9]:<10} {note}")
    print()
    print(f"{moved} of {len(rows)} moved since last read." + (f" {unreachable} could not be reached." if unreachable else ""))
    if moved:
        print("Read each with `changes <name>`, then `mark` it once what it affects is fixed.")


def cmd_changes(row):
    d = clone(row)
    tip = git("rev-parse", "origin/HEAD", cwd=d).stdout.strip()
    if tip == row["read"]:
        print(f"{row['name']}: up to date at {tip[:9]} (read {row['read_at']})")
        return
    if git("cat-file", "-e", row["read"] + "^{commit}", cwd=d, check=False).returncode != 0:
        # Upstream rewrote its history: the commit we read is gone, so there is no range to show.
        print(f"{row['name']}: the commit read on {row['read_at']} ({row['read'][:9]}) is no longer upstream — history was rewritten.")
        print(git("log", "--oneline", "-40", tip, cwd=d).stdout, end="")
        return
    rng = f"{row['read']}..{tip}"
    n = git("rev-list", "--count", rng, cwd=d).stdout.strip()
    print(f"{row['name']}: {n} commit(s) since {row['read_at']}  ({row['read'][:9]}..{tip[:9]})")
    print(f"clone: {d.relative_to(ROOT)}  —  git -C {d.relative_to(ROOT)} diff {row['read'][:9]}..{tip[:9]} -- <path>")
    print()
    print(git("log", "--oneline", "-40", rng, cwd=d).stdout, end="")
    if int(n) > 40:
        print(f"… {int(n) - 40} more")
    print()
    stat = git("diff", "--stat", rng, cwd=d).stdout.rstrip().split("\n")
    print("\n".join(stat[-20:]))


def cmd_path(row):
    d = clone(row)
    git("checkout", "--quiet", "--detach", "origin/HEAD", cwd=d)
    print(d)


def cmd_mark(rows, names, everything):
    if not names and not everything:
        sys.exit("name the repositories read, or --all")
    targets = {r["name"] for r in pick(rows, names)}
    today = datetime.date.today().isoformat()
    for row in rows:
        if row["name"] not in targets:
            continue
        now = head(row)
        if now is None:
            print(f"{row['name']}: UNREACHABLE — left at {row['read'][:9]}")
            continue
        was = row["read"]
        row["read"], row["read_at"] = now, today
        print(f"{row['name']}: {was[:9]} -> {now[:9]}" if was != now else f"{row['name']}: still {now[:9]}, read today")
    save(rows)


def cmd_add(rows, repo, name):
    name = name or repo.split("/")[-1]
    if any(r["name"] == name or r["repo"].lower() == repo.lower() for r in rows):
        sys.exit(f"already listed: {name} ({repo})")
    row = {"name": name, "repo": repo, "read": "", "read_at": ""}
    now = head(row)
    if now is None:
        sys.exit(f"cannot reach https://github.com/{repo}")
    row["read"], row["read_at"] = now, datetime.date.today().isoformat()
    rows.append(row)
    save(rows)
    print(f"{name}: listed at {now[:9]}. Say what it is for in COMPETITOR_REPOS.md.")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = ap.add_subparsers(dest="cmd")
    sub.add_parser("status").add_argument("names", nargs="*")
    sub.add_parser("changes").add_argument("name")
    sub.add_parser("path").add_argument("name")
    m = sub.add_parser("mark")
    m.add_argument("names", nargs="*")
    m.add_argument("--all", action="store_true")
    a = sub.add_parser("add")
    a.add_argument("repo")
    a.add_argument("--name")
    args = ap.parse_args()

    rows = load()
    if args.cmd in (None, "status"):
        cmd_status(pick(rows, getattr(args, "names", [])))
    elif args.cmd == "changes":
        cmd_changes(pick(rows, [args.name])[0])
    elif args.cmd == "path":
        cmd_path(pick(rows, [args.name])[0])
    elif args.cmd == "mark":
        cmd_mark(rows, args.names, args.all)
    elif args.cmd == "add":
        cmd_add(rows, args.repo, args.name)


if __name__ == "__main__":
    main()
