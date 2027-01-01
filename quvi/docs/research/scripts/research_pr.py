#!/usr/bin/env python3
"""Every change this unit makes to `main` goes through a pull request — this script is how.

A skill or the nightly run that changes the corpus (documents, `catalog.json`, `removed.json`, `competitors/`,
`SATURATED_LINES.md`, a category `AGENTS.md`) works on a branch `research/<kind>-<YYMMDD>` and ends in one PR
against `main`. Nothing here pushes `main`.

  python3 docs/research/scripts/research_pr.py start <kind>                       # switch to the kind's working branch
  python3 docs/research/scripts/research_pr.py open  <kind> --title T --body-file F # commit docs/research/, push, open or extend the PR
  python3 docs/research/scripts/research_pr.py state <branch>                     # open | merged | closed | none | unknown

`--dry-run` (before or after the subcommand) prints the git and gh commands instead of running them, and reaches
no network: it assumes no PR is open.

**One open PR per kind.** `start` first looks for an open PR whose head is `research/<kind>-…` and, if there is
one, checks that branch out so the new work is added to it — a second PR for the same kind would edit the same
`catalog.json` lines as the first and conflict with it. Otherwise it branches from `origin/main`. `open` with
nothing to commit and nothing unpushed opens nothing.

The queue's state branch (`research-daily-queue`, `pop_daily_queue.py`) is not `main` and is pushed directly;
this script never touches it.
"""
import argparse
import datetime
import json
import os
import shlex
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from unit_paths import ROOT, REPO, repo_rel  # noqa: E402

KINDS = ("daily-news", "competitor-sync", "research-add", "research-rm", "research-star",
         "research-progression", "research-curate")
PREFIX = "research/"
BASE = "main"
# gh is pointed at the repository by name: the checkout's remote may be a proxy URL gh cannot map.
GH_REPO = os.environ.get("RESEARCH_GH_REPO", "daquv-core/q-platform")
UNIT = repo_rel(ROOT)  # docs/research


class Runner:
    def __init__(self, dry):
        self.dry = dry

    def run(self, cmd, query=False, check=True, stub=""):
        """Run `cmd` from the repository root. In a dry run, print it; a query returns `stub`."""
        if self.dry:
            print("+ " + " ".join(shlex.quote(c) for c in cmd))
            return subprocess.CompletedProcess(cmd, 0, stub, "")
        r = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
        if check and r.returncode != 0:
            sys.exit(f"{' '.join(cmd)} failed:\n{r.stdout}{r.stderr}")
        return r


def today():
    return datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).strftime("%y%m%d")


def current_branch():
    r = subprocess.run(["git", "branch", "--show-current"], cwd=REPO, capture_output=True, text=True)
    return r.stdout.strip()


def open_prs(rn, kind=None, head=None):
    """Open PRs against main whose head is the kind's prefix (or exactly `head`). None when gh cannot answer."""
    cmd = ["gh", "pr", "list", "--repo", GH_REPO, "--base", BASE, "--state", "open",
           "--json", "number,url,headRefName", "--limit", "200"]
    r = rn.run(cmd, query=True, check=False, stub="[]")
    if r.returncode != 0:
        return None
    rows = json.loads(r.stdout or "[]")
    if head:
        return [p for p in rows if p["headRefName"] == head]
    return [p for p in rows if p["headRefName"].startswith(f"{PREFIX}{kind}-")]


def pr_state(branch, rn=None):
    """open | merged | closed | none for the PRs whose head is `branch`; unknown when gh cannot answer."""
    rn = rn or Runner(False)
    r = rn.run(["gh", "pr", "list", "--repo", GH_REPO, "--head", branch, "--state", "all",
                "--json", "state", "--limit", "20"], query=True, check=False, stub="[]")
    if r.returncode != 0:
        return "unknown"
    states = {p["state"] for p in json.loads(r.stdout or "[]")}
    for s in ("OPEN", "MERGED", "CLOSED"):
        if s in states:
            return s.lower()
    return "none"


def remote_has(rn, branch):
    r = rn.run(["git", "ls-remote", "--heads", "origin", branch], query=True, check=False, stub="")
    return bool(r.stdout.strip())


def cmd_start(rn, kind):
    rn.run(["git", "fetch", "--quiet", "origin", BASE])
    prs = open_prs(rn, kind=kind)
    if rn.dry:
        print(f"(dry run: assuming no open {PREFIX}{kind}-… PR)")
    if prs:
        pr = sorted(prs, key=lambda p: p["number"])[-1]
        branch = pr["headRefName"]
        rn.run(["git", "fetch", "--quiet", "origin", f"+refs/heads/{branch}:refs/remotes/origin/{branch}"])
        if subprocess.run(["git", "rev-parse", "--verify", "--quiet", f"refs/heads/{branch}"],
                          cwd=REPO, capture_output=True).returncode == 0:
            rn.run(["git", "switch", "--quiet", branch])
            rn.run(["git", "merge", "--quiet", "--ff-only", f"origin/{branch}"])
        else:
            # --no-track: a single-branch clone (what `--depth 1` makes) maps no refspec to this ref, and git
            # refuses to track it. `open` names the remote branch itself, so no upstream is needed.
            rn.run(["git", "switch", "--quiet", "--no-track", "-c", branch, f"origin/{branch}"])
        print(f"branch: {branch} — adding to open PR #{pr['number']} {pr['url']}")
        return
    if prs is None:
        print("gh could not list PRs — branching from origin/main; check for an open one before opening another.")
    branch = f"{PREFIX}{kind}-{today()}"
    n = 2
    while not rn.dry and (remote_has(rn, branch) or subprocess.run(
            ["git", "rev-parse", "--verify", "--quiet", f"refs/heads/{branch}"],
            cwd=REPO, capture_output=True).returncode == 0):
        branch = f"{PREFIX}{kind}-{today()}-{n}"
        n += 1
    rn.run(["git", "switch", "--quiet", "-c", branch, f"origin/{BASE}"])
    print(f"branch: {branch} — new, from origin/{BASE}")


def cmd_open(rn, kind, title, body_file, message):
    branch = current_branch() if not rn.dry else f"{PREFIX}{kind}-{today()}"
    if not branch.startswith(f"{PREFIX}{kind}-"):
        sys.exit(f"on '{branch or 'detached HEAD'}', not a {PREFIX}{kind}-… branch — run `start {kind}` first. "
                 f"Nothing here commits to {BASE}.")
    rn.run(["git", "add", "-A", "--", UNIT])
    staged = rn.run(["git", "diff", "--cached", "--quiet"], query=True, check=False)
    if staged.returncode != 0 or rn.dry:
        rn.run(["git", "commit", "--quiet", "-m", message or f"docs(research): {kind} {today()}"])
    ahead = rn.run(["git", "rev-list", "--count", f"origin/{BASE}..HEAD"], query=True, check=False, stub="1")
    if (ahead.stdout.strip() or "0") == "0":
        print(f"nothing to commit on {branch} — no PR.")
        return
    push = rn.run(["git", "push", "--quiet", "-u", "origin", f"HEAD:refs/heads/{branch}"], check=False)
    if push.returncode != 0:
        # Someone added to the same PR branch meanwhile; this run's commits go on top of theirs.
        rn.run(["git", "pull", "--quiet", "--rebase", "origin", branch])
        rn.run(["git", "push", "--quiet", "-u", "origin", f"HEAD:refs/heads/{branch}"])
    prs = open_prs(rn, head=branch)
    if prs:
        print(f"pushed to {branch} — added to open PR #{prs[0]['number']} {prs[0]['url']}")
        return
    if not title or not body_file:
        sys.exit("no open PR for this branch — --title and --body-file are needed to open one")
    r = rn.run(["gh", "pr", "create", "--repo", GH_REPO, "--base", BASE, "--head", branch,
                "--title", title, "--body-file", body_file], stub="(dry run: PR URL)")
    print(f"opened: {r.stdout.strip()}")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--dry-run", action="store_true")
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("start")
    s.add_argument("kind", choices=KINDS)
    s.add_argument("--dry-run", action="store_true", dest="dry_sub")
    o = sub.add_parser("open")
    o.add_argument("kind", choices=KINDS)
    o.add_argument("--title")
    o.add_argument("--body-file")
    o.add_argument("-m", "--message", help="commit message (default: docs(research): <kind> <YYMMDD>)")
    o.add_argument("--dry-run", action="store_true", dest="dry_sub")
    st = sub.add_parser("state")
    st.add_argument("branch")
    st.add_argument("--dry-run", action="store_true", dest="dry_sub")
    a = ap.parse_args()
    rn = Runner(a.dry_run or getattr(a, "dry_sub", False))
    if a.cmd == "start":
        cmd_start(rn, a.kind)
    elif a.cmd == "open":
        cmd_open(rn, a.kind, a.title, a.body_file, a.message)
    else:
        print(pr_state(a.branch, rn))


if __name__ == "__main__":
    main()
