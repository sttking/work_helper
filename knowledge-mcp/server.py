"""
knowledge-mcp — 내 git 저장소들을 quring 에이전트가 읽게 하는 MCP 서버 (streamable-HTTP, 127.0.0.1 전용).

설정: repos.json  { "root": "repos", "repos": [ { "name": "...", "url": "...", "branch": "main" }, ... ] }
  - name  : 도구 인자에 쓰는 짧은 이름 (소문자·숫자·-)
  - url   : clone 주소. 비공개 저장소는 git credential manager(gh auth setup-git)가 인증한다.
  - path  : (선택) 이미 PC 에 있는 clone 의 절대경로 — 있으면 url 로 clone 하지 않고 그 폴더를 쓴다.
  - branch: (선택) 기본 브랜치

실행: python server.py  [--host 127.0.0.1] [--port 8040]
quring 에 등록: Settings/대화에서 개인 MCP Server 로  http://127.0.0.1:8040/mcp  (키 없음)
"""
from __future__ import annotations

import argparse
import fnmatch
import json
import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from mcp.server.mcpserver import MCPServer
from mcp.types import ToolAnnotations

HERE = Path(__file__).resolve().parent
CONFIG = HERE / "repos.json"
MAX_FILE_BYTES = 400_000          # read_file 이 한 번에 돌려주는 상한
MAX_SEARCH_LINES = 200
TEXT_SUFFIXES = {".md", ".txt", ".java", ".kt", ".py", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".json", ".yml", ".yaml",
                 ".xml", ".html", ".css", ".sql", ".sh", ".ps1", ".toml", ".ini", ".properties", ".env.example",
                 ".csv", ".gradle", ".cfg", ".rst", ".adoc", ".vue", ".svelte", ".go", ".rs", ".c", ".h", ".cpp",
                 ".cs", ".rb", ".php", ".swift", ".m", ".scala", ".dart", ".hwp", ".mdx"}

READ_ONLY = ToolAnnotations(readOnlyHint=True, destructiveHint=False, idempotentHint=True, openWorldHint=False)
WRITES = ToolAnnotations(readOnlyHint=False, destructiveHint=False, idempotentHint=True, openWorldHint=True)


@dataclass
class Repo:
    name: str
    path: Path
    url: str | None
    branch: str | None

    def exists(self) -> bool:
        return (self.path / ".git").exists()


def _load() -> tuple[Path, dict[str, Repo]]:
    if not CONFIG.exists():
        CONFIG.write_text(json.dumps({"root": "repos", "repos": []}, indent=2, ensure_ascii=False), encoding="utf-8")
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    root = (HERE / cfg.get("root", "repos")).resolve()
    root.mkdir(parents=True, exist_ok=True)
    repos: dict[str, Repo] = {}
    for r in cfg.get("repos", []):
        name = r["name"]
        path = Path(r["path"]).resolve() if r.get("path") else root / name
        repos[name] = Repo(name, path, r.get("url"), r.get("branch"))
    return root, repos


def _save(root: Path, repos: dict[str, Repo]) -> None:
    cfg = json.loads(CONFIG.read_text(encoding="utf-8")) if CONFIG.exists() else {}
    cfg["root"] = cfg.get("root", "repos")
    cfg["repos"] = [
        {"name": r.name, **({"url": r.url} if r.url else {}), **({"branch": r.branch} if r.branch else {}),
         **({"path": str(r.path)} if r.path.parent != root else {})}
        for r in repos.values()
    ]
    CONFIG.write_text(json.dumps(cfg, indent=2, ensure_ascii=False), encoding="utf-8")


def _git_exe() -> str:
    found = shutil.which("git")
    if found:
        return found
    for cand in (r"C:\Program Files\Git\cmd\git.exe", r"C:\Program Files\Git\bin\git.exe", "/usr/bin/git"):
        if Path(cand).exists():
            return cand
    raise RuntimeError("git executable not found; install Git or put it on PATH")


GIT = _git_exe()


def _git(repo: Repo, *args: str, check: bool = True, timeout: int = 120) -> str:
    p = subprocess.run([GIT, "-C", str(repo.path), *args], capture_output=True, text=True, encoding="utf-8",
                       errors="replace", timeout=timeout)
    if check and p.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {p.stderr.strip() or p.stdout.strip()}")
    return p.stdout


def _repo(name: str) -> Repo:
    _, repos = _load()
    if name not in repos:
        raise ValueError(f"unknown repo '{name}'. Known: {', '.join(sorted(repos)) or '(none — use add_repo)'}")
    r = repos[name]
    if not r.exists():
        raise ValueError(f"repo '{name}' is configured but not cloned yet at {r.path}. Call sync('{name}').")
    return r


def _safe_rel(repo: Repo, rel: str) -> Path:
    target = (repo.path / rel).resolve()
    if repo.path != target and repo.path not in target.parents:
        raise ValueError("path escapes the repository")
    return target


def _is_text(path: Path) -> bool:
    if path.suffix.lower() in TEXT_SUFFIXES or path.name.lower() in {"readme", "license", "dockerfile", "makefile", "agents.md", "claude.md"}:
        return True
    try:
        with open(path, "rb") as f:
            chunk = f.read(4096)
        return b"\x00" not in chunk
    except OSError:
        return False


server = MCPServer(
    name="knowledge",
    title="My git knowledge",
    instructions=(
        "Read-only access to the person's own git repositories (documents, code, notes). "
        "Start with list_repos, then repo_overview to orient, search to find, read_file to read. "
        "Quote file paths as repo:path so the person can open them. sync pulls the latest commits; "
        "add_repo clones a new repository. Nothing here writes into the repositories themselves."
    ),
)


@server.tool(annotations=READ_ONLY, description="List the configured repositories: name, local path, remote url, branch, last commit, cloned or not.")
def list_repos() -> list[dict[str, Any]]:
    _, repos = _load()
    out = []
    for r in repos.values():
        row: dict[str, Any] = {"name": r.name, "path": str(r.path), "url": r.url, "branch": r.branch, "cloned": r.exists()}
        if r.exists():
            try:
                row["head"] = _git(r, "log", "-1", "--format=%h %ad %s", "--date=short").strip()
                row["current_branch"] = _git(r, "rev-parse", "--abbrev-ref", "HEAD").strip()
            except Exception as e:  # noqa: BLE001
                row["error"] = str(e)
        out.append(row)
    return out


@server.tool(annotations=READ_ONLY, description="Orientation for one repository: README head, top-level entries, file count, recent commits.")
def repo_overview(repo: str, readme_chars: int = 4000) -> dict[str, Any]:
    r = _repo(repo)
    files = sorted({f for f in _git(r, "ls-files", "--cached", "--others", "--exclude-standard").splitlines() if f})
    top: dict[str, int] = {}
    for f in files:
        head = f.split("/", 1)[0]
        top[head] = top.get(head, 0) + 1
    readme = None
    for cand in ("README.md", "readme.md", "README", "README.rst", "README.txt", "AGENTS.md"):
        p = r.path / cand
        if p.exists():
            readme = p.read_text(encoding="utf-8", errors="replace")[:readme_chars]
            break
    return {
        "repo": r.name, "path": str(r.path), "file_count": len(files),
        "top_level": [{"entry": k, "files": v} for k, v in sorted(top.items())],
        "recent_commits": _git(r, "log", "-10", "--format=%h %ad %an: %s", "--date=short").strip().splitlines(),
        "readme": readme,
    }


@server.tool(annotations=READ_ONLY, description="List tracked files of a repository, optionally under a sub-directory and/or matching a glob like '**/*.md'.")
def list_files(repo: str, subdir: str = "", glob: str = "", max_results: int = 500) -> dict[str, Any]:
    r = _repo(repo)
    args = ["ls-files", "--cached", "--others", "--exclude-standard"]
    if subdir:
        _safe_rel(r, subdir)
        args += ["--", subdir.strip("/")]
    files = sorted({f for f in _git(r, *args).splitlines() if f})
    if glob:
        files = [f for f in files if fnmatch.fnmatch(f, glob) or fnmatch.fnmatch(Path(f).name, glob)]
    # 에이전트는 도구 결과를 10만 자쯤에서 자른다 — 그보다 큰 목록은 잘린 JSON 이 되어 쓸모가 없다. 상한을 두고 폴더별 수를 같이 준다.
    max_results = max(1, min(max_results, 1500))
    by_dir: dict[str, int] = {}
    for f in files:
        head = f.split("/", 1)[0] if "/" in f else "(root)"
        by_dir[head] = by_dir.get(head, 0) + 1
    return {"repo": r.name, "total": len(files), "files": files[:max_results], "truncated": len(files) > max_results,
            "by_top_dir": by_dir, "hint": "narrow with subdir or glob when truncated; repo_overview gives per-folder counts"}


@server.tool(annotations=READ_ONLY, description=(
    "Full-text search over tracked files (git grep, case-insensitive, fixed string unless regex=true). "
    "Omit repo to search every repository. glob narrows paths, e.g. '*.md' or 'docs/**'. Returns repo, path, line, text."))
def search(query: str, repo: str = "", glob: str = "", regex: bool = False, max_results: int = 60) -> dict[str, Any]:
    _, repos = _load()
    targets = [_repo(repo)] if repo else [x for x in repos.values() if x.exists()]
    hits: list[dict[str, Any]] = []
    for r in targets:
        # --untracked: 아직 commit 하지 않은 파일도 찾는다(ignore 된 것은 빼고) — 작업 중인 저장소도 지식이다
        args = ["grep", "-n", "-I", "-i", "--no-color", "--untracked", "--max-depth=-1"]
        args.append("-E" if regex else "-F")
        args += ["-e", query]
        if glob:
            args += ["--", glob]
        out = _git(r, *args, check=False)
        for line in out.splitlines():
            m = re.match(r"^(.*?):(\d+):(.*)$", line)
            if not m:
                continue
            hits.append({"repo": r.name, "path": m.group(1), "line": int(m.group(2)), "text": m.group(3)[:300]})
            if len(hits) >= max_results:
                break
        if len(hits) >= max_results:
            break
    return {"query": query, "count": len(hits), "truncated": len(hits) >= max_results, "hits": hits}


@server.tool(annotations=READ_ONLY, description=(
    "Read one file from a repository. start_line/end_line (1-based, inclusive) read a slice; "
    "large files are cut at 400 KB and say so. Binary files are refused."))
def read_file(repo: str, path: str, start_line: int = 0, end_line: int = 0) -> dict[str, Any]:
    r = _repo(repo)
    target = _safe_rel(r, path)
    if not target.is_file():
        raise ValueError(f"no such file: {path}")
    if not _is_text(target):
        raise ValueError(f"{path} is binary; read_file serves text only")
    text = target.read_text(encoding="utf-8", errors="replace")
    lines = text.splitlines()
    total = len(lines)
    if start_line or end_line:
        s = max(1, start_line or 1)
        e = min(total, end_line or total)
        text = "\n".join(lines[s - 1:e])
        rng = {"start_line": s, "end_line": e}
    else:
        rng = {"start_line": 1, "end_line": total}
    truncated = len(text.encode("utf-8")) > MAX_FILE_BYTES
    if truncated:
        text = text.encode("utf-8")[:MAX_FILE_BYTES].decode("utf-8", errors="ignore")
    return {"repo": r.name, "path": path, "total_lines": total, **rng, "truncated": truncated, "content": text}


@server.tool(annotations=READ_ONLY, description="Recent commits of a repository, optionally for one path.")
def git_log(repo: str, path: str = "", count: int = 20) -> dict[str, Any]:
    r = _repo(repo)
    args = ["log", f"-{max(1, min(count, 200))}", "--format=%h|%ad|%an|%s", "--date=short"]
    if path:
        _safe_rel(r, path)
        args += ["--", path]
    rows = []
    for line in _git(r, *args).splitlines():
        h, d, a, s = line.split("|", 3)
        rows.append({"hash": h, "date": d, "author": a, "subject": s})
    return {"repo": r.name, "commits": rows}


@server.tool(annotations=WRITES, description=(
    "Fetch and fast-forward the repository to its remote (git pull --ff-only); clones it first if not yet cloned. "
    "Omit repo to sync all. Changes nothing inside the repositories except bringing them up to date."))
def sync(repo: str = "") -> list[dict[str, Any]]:
    root, repos = _load()
    targets = [repos[repo]] if repo else list(repos.values())
    if repo and repo not in repos:
        raise ValueError(f"unknown repo '{repo}'")
    results = []
    for r in targets:
        try:
            if not r.exists():
                if not r.url:
                    raise RuntimeError("no url and not cloned")
                args = ["clone", "--quiet"] + (["--branch", r.branch] if r.branch else []) + [r.url, str(r.path)]
                p = subprocess.run([GIT, *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=900)
                if p.returncode != 0:
                    raise RuntimeError(p.stderr.strip())
                results.append({"repo": r.name, "action": "cloned", "head": _git(r, "log", "-1", "--format=%h %s").strip()})
            else:
                before = _git(r, "rev-parse", "HEAD").strip()
                out = _git(r, "pull", "--ff-only", "--quiet", timeout=600)
                after = _git(r, "rev-parse", "HEAD").strip()
                results.append({"repo": r.name, "action": "up-to-date" if before == after else "updated",
                                "from": before[:7], "to": after[:7], "note": out.strip() or None})
        except Exception as e:  # noqa: BLE001
            results.append({"repo": r.name, "action": "failed", "error": str(e)})
    return results


@server.tool(annotations=WRITES, description=(
    "Register a repository and clone it. name: short id (lowercase letters, digits, '-'); url: git clone url; "
    "branch optional. Or give path to an existing local clone instead of url."))
def add_repo(name: str, url: str = "", branch: str = "", path: str = "") -> dict[str, Any]:
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,40}", name):
        raise ValueError("name must be lowercase letters, digits or '-'")
    root, repos = _load()
    if name in repos:
        raise ValueError(f"'{name}' already exists")
    if not url and not path:
        raise ValueError("give url or path")
    r = Repo(name, Path(path).resolve() if path else root / name, url or None, branch or None)
    if path and not r.exists():
        raise ValueError(f"{path} is not a git repository")
    repos[name] = r
    _save(root, repos)
    result = sync(name)[0] if not path else {"repo": name, "action": "registered", "path": str(r.path)}
    return result


@server.tool(annotations=WRITES, description="Forget a repository (removes it from the list; the clone on disk is kept).")
def remove_repo(name: str) -> dict[str, Any]:
    root, repos = _load()
    if name not in repos:
        raise ValueError(f"unknown repo '{name}'")
    r = repos.pop(name)
    _save(root, repos)
    return {"repo": name, "action": "removed-from-list", "path_kept": str(r.path)}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8040)
    a = ap.parse_args()
    root, repos = _load()
    print(f"[knowledge-mcp] root={root} repos={list(repos)} → http://{a.host}:{a.port}/mcp", file=sys.stderr)
    server.run(transport="streamable-http", host=a.host, port=a.port, streamable_http_path="/mcp", json_response=True)


if __name__ == "__main__":
    main()
