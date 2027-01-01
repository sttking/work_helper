#!/usr/bin/env python3
"""quvi 의 패키지 의존이 배포 단위 경계(quvi ↔ agent)를 얼마나 어기는지 세고, 새 위반이 늘지 않게 막는다.

제품을 quvi·agent·web 배포 단위로 나누기 전의 측정이다. 코드를 고치지 않는다 — 위반은 세어서
기준선에 굳힐 뿐이고, 이 검사가 답하는 질문은 "내 변경이 위반을 늘렸는가" 다.

    python3 script/check_boundaries.py             # 규칙별 위반 수·상위 목록·양쪽이 쓰는 클래스·순환 숫자 보고
    python3 script/check_boundaries.py --baseline  # 지금 위반을 기준선으로 굳힌다
    python3 script/check_boundaries.py --check     # 기준선에 없는 위반이 있으면 exit 1 (줄어든 건 통과)

배포 단위 ↔ 패키지 대응과 규칙의 매개변수는 script/boundaries.yaml. 규칙:
    R1 data(`quvi-data`) 쪽은 agent 쪽(`llm`·`agent.common`·루프·대화 …)을 import 하지 않는다.
       위반 목록 = 걷어낼 때 풀어야 하는 data 안의 LLM·agent 사용처 인벤토리.
    R2 배포 단위 사이에 순환이 없다 — R1 이 막지 않는 나머지 방향(agent→data, web 이 낀 쌍).

방법: `import com.daquv.quvi.…;` 문장만 읽는다(NoInlineFqcnTest 가 인라인 FQCN 을 금지하므로
import 가 완전한 신호). 와일드카드 import 는 그 패키지로, static import 는 첫 대문자 세그먼트
앞까지 잘라 패키지로 센다. 위반의 식별 단위는 (규칙, 파일, import 한 클래스) 라서 같은 패키지에서
클래스 하나를 더 import 해도 새 위반이다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 규칙이나 매핑을 손댔으면 일부러 위반을 주입해서만 확인된다
— 아무 dto 에 `import com.daquv.quvi.agent.common.…;` 한 줄, 아무 service.sl 클래스에
`import com.daquv.quvi.llm.…;` 한 줄을 넣어 --check 가 실패하는지 본 뒤 원복한다.
"""
from __future__ import annotations

import argparse
import fnmatch
import json
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONFIG = Path(__file__).resolve().parent / "boundaries.yaml"
BASELINE = Path(__file__).resolve().parent / "check_boundaries.baseline.json"

BASE_PKG = "com.daquv.quvi"
IMPORT_RE = re.compile(r"^import\s+(static\s+)?(com\.daquv\.quvi(?:\.\w+)*)(\.\*)?\s*;", re.M)
RULES = ("R1", "R2")


# ── boundaries.yaml 읽기 ────────────────────────────────────────────────────────────
# PyYAML 이 러너에 있다는 보장이 없어 쓰는 부분집합만 읽는다: 들여쓰기 매핑, `key: [a, b]`,
# `- item` 목록, `{}`, `#` 주석.

def _scalar(text: str):
    text = text.strip()
    if text.startswith("[") and text.endswith("]"):
        inner = text[1:-1].strip()
        return [s.strip() for s in inner.split(",")] if inner else []
    if text == "{}":
        return {}
    return text


def load_config(path: Path) -> dict:
    lines = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        body = raw.split("#", 1)[0].rstrip()
        if body.strip():
            lines.append((len(body) - len(body.lstrip()), body.strip()))

    def block(i: int, indent: int):
        if lines[i][1].startswith("- "):
            items = []
            while i < len(lines) and lines[i][0] == indent and lines[i][1].startswith("- "):
                items.append(lines[i][1][2:].strip())
                i += 1
            return items, i
        out: dict = {}
        while i < len(lines) and lines[i][0] == indent:
            key, _, rest = lines[i][1].partition(":")
            i += 1
            if rest.strip():
                out[key.strip()] = _scalar(rest)
            elif i < len(lines) and lines[i][0] > indent:
                out[key.strip()], i = block(i, lines[i][0])
            else:
                out[key.strip()] = {}
        return out, i

    parsed, _ = block(0, lines[0][0])
    return parsed


# ── 소스 스캔 ───────────────────────────────────────────────────────────────────────

class Edge:
    """한 파일의 import 한 줄이 닿는 곳."""
    __slots__ = ("file", "fqcn", "src_pkg", "dst_pkg", "dst_file")

    def __init__(self, file: str, fqcn: str, src_pkg: str, dst_pkg: str, dst_file: str):
        self.file, self.fqcn, self.src_pkg, self.dst_pkg, self.dst_file = file, fqcn, src_pkg, dst_pkg, dst_file


def split_import(name: str, wildcard: bool) -> tuple[str, str]:
    """`com.daquv.quvi.a.b.C.D` → (패키지 `a.b`, 최상위 클래스 `C`). 와일드카드는 클래스가 없을 수 있다."""
    segs = name[len(BASE_PKG):].lstrip(".").split(".") if len(name) > len(BASE_PKG) else []
    pkg: list[str] = []
    for i, seg in enumerate(segs):
        if seg[:1].isupper():
            return ".".join(pkg), seg
        pkg.append(seg)
    return ".".join(pkg), ""


def scan(source_root: Path) -> tuple[list[Edge], dict[str, list[str]], int]:
    """(import 목록, 패키지 → 소속 파일들(루트 기준 상대 경로), 와일드카드 import 수)."""
    edges: list[Edge] = []
    pkg_files: dict[str, list[str]] = defaultdict(list)
    wildcards = 0
    for path in sorted(source_root.rglob("*.java")):
        rel = path.relative_to(source_root).as_posix()
        pkg = ".".join(rel.split("/")[:-1])
        pkg_files[pkg].append(rel)
        text = path.read_text(encoding="utf-8", errors="replace")
        for static, name, star in IMPORT_RE.findall(text):
            dst_pkg, cls = split_import(name, bool(star))
            if star and not static and not cls:
                wildcards += 1
            dst_file = f"{dst_pkg.replace('.', '/')}/{cls}.java".lstrip("/") if cls else ""
            if dst_pkg == pkg:
                continue
            edges.append(Edge(rel, name + (".*" if star else ""), pkg, dst_pkg, dst_file))
    return edges, dict(pkg_files), wildcards


# ── 모듈·노드 대응 ──────────────────────────────────────────────────────────────────

def under(pkg: str, prefix: str) -> bool:
    return pkg == prefix or pkg.startswith(prefix + ".")


def under_any(pkg: str, prefixes: list[str]) -> bool:
    return any(under(pkg, p) for p in prefixes)


class Layout:
    def __init__(self, cfg: dict):
        self.split = set(cfg.get("node_split", []))
        self.default = cfg["default_module"]
        self.modules: dict[str, list[str]] = cfg["modules"]
        self.pending: list[str] = cfg.get("pending", [])
        self.file_rules = [(m, e) for m, entries in self.modules.items() for e in entries if e.endswith(".java")]
        self.pkg_rules = [(m, e) for m, entries in self.modules.items() for e in entries if not e.endswith(".java")]

    def node(self, pkg: str, plain: bool = False) -> str:
        """패키지 그래프의 노드 — 모듈 항목이 가른 접두가 있으면 그것, 없으면 `node_split` 규칙. `plain` 은 후자만."""
        segs = pkg.split(".") if pkg else []
        if not segs:
            return "(root)"
        cut = 0 if plain else max((len(p.split(".")) for _, p in self.pkg_rules if under(pkg, p)), default=0)
        if cut and cut >= (2 if segs[0] in self.split else 1):
            return ".".join(segs[:cut])
        return ".".join(segs[:2] if segs[0] in self.split else segs[:1])

    def module(self, pkg: str, file: str) -> str:
        for mod, pattern in self.file_rules:
            if file and fnmatch.fnmatch(file, pattern):
                return mod
        best, best_len = self.default, -1
        for mod, prefix in self.pkg_rules:
            if under(pkg, prefix) and len(prefix) > best_len:
                best, best_len = mod, len(prefix)
        return best

    def is_pending(self, pkg: str) -> bool:
        return under_any(pkg, self.pending)


# ── 규칙 ────────────────────────────────────────────────────────────────────────────

Violation = tuple[str, str, str, str, str]  # (규칙, 출발 단위, 도착 단위, 파일, import)


def strongly_connected(graph: dict[str, set[str]]) -> list[set[str]]:
    index: dict[str, int] = {}
    low: dict[str, int] = {}
    stack: list[str] = []
    on: set[str] = set()
    out: list[set[str]] = []

    def visit(v: str) -> None:
        index[v] = low[v] = len(index)
        stack.append(v)
        on.add(v)
        for w in sorted(graph.get(v, ())):
            if w not in index:
                visit(w)
                low[v] = min(low[v], low[w])
            elif w in on:
                low[v] = min(low[v], index[w])
        if low[v] == index[v]:
            comp = set()
            while True:
                w = stack.pop()
                on.discard(w)
                comp.add(w)
                if w == v:
                    break
            out.append(comp)

    for v in sorted(graph):
        if v not in index:
            visit(v)
    return out


def evaluate(cfg: dict, layout: Layout, edges: list[Edge]) -> tuple[list[Violation], dict]:
    rules = cfg["rules"]
    pairs = {tuple(p.split(">")) for p in rules["R2"]["forbidden_pairs"]}
    unknown = {m for pair in pairs for m in pair} | set(rules["R1"]["from"]) | set(rules["R1"]["forbidden"])
    unknown -= set(layout.modules)
    if unknown:
        sys.exit(f"boundaries.yaml: modules 에 없는 모듈: {sorted(unknown)}")
    found: list[Violation] = []
    typed: list[tuple[str, str, Edge]] = []
    r1 = rules["R1"]
    for e in edges:
        a, b = layout.module(e.src_pkg, e.file), layout.module(e.dst_pkg, e.dst_file)
        if a == b:
            continue
        typed.append((a, b, e))
        row = (layout.node(e.src_pkg), layout.node(e.dst_pkg), e.file, e.fqcn)
        if a in r1["from"] and b in r1["forbidden"]:
            found.append(("R1", *row))
        if (a, b) in pairs:
            found.append(("R2", *row))
    found.sort()
    return found, {"typed": typed}


def group(found: list[Violation]) -> dict:
    """규칙 → "출발 -> 도착" → {count, files{파일: [import…]}} — 기준선의 모양."""
    out: dict = {r: {} for r in RULES}
    for rule, src, dst, file, fqcn in found:
        cell = out[rule].setdefault(f"{src} -> {dst}", {"count": 0, "files": {}})
        cell["count"] += 1
        cell["files"].setdefault(file, []).append(fqcn.removeprefix(BASE_PKG + "."))
    return {r: {k: out[r][k] for k in sorted(out[r])} for r in RULES}


def flatten(grouped: dict) -> set[tuple[str, str, str]]:
    return {(r, f, i) for r, cells in grouped.items() for cell in cells.values() for f, imps in cell["files"].items() for i in imps}


# ── 보고 ────────────────────────────────────────────────────────────────────────────

def mutual_pairs(layout: Layout, edges: list[Edge]) -> tuple[int, dict[tuple[str, str], int]]:
    """설계자가 잰 방법 — 노드(agent·service 는 두 단계) 사이에서 서로를 import 하는 쌍."""
    count: dict[tuple[str, str], int] = defaultdict(int)
    for e in edges:
        a, b = layout.node(e.src_pkg, plain=True), layout.node(e.dst_pkg, plain=True)
        if a != b:
            count[(a, b)] += 1
    pairs = {tuple(sorted(k)) for k in count if (k[1], k[0]) in count}
    return len(pairs), count


def print_report(cfg: dict, layout: Layout, edges: list[Edge], pkg_files: dict, wildcards: int, found: list[Violation], extra: dict, top: int) -> None:
    grouped = group(found)
    n_files = sum(len(v) for v in pkg_files.values())
    print(f"== 스캔: Java {n_files}개, 패키지 간 import {len(edges)}건(와일드카드 {wildcards}건)")
    per_mod: dict[str, int] = defaultdict(int)
    for pkg, files in pkg_files.items():
        for f in files:
            per_mod[layout.module(pkg, f)] += 1
    print("== 배포 단위별 파일 수: " + ", ".join(f"{m} {per_mod.get(m, 0)}" for m in layout.modules))

    npairs, node_count = mutual_pairs(layout, edges)
    print(f"== 서로를 import 하는 패키지 쌍(전체, 노드: agent·service 는 두 단계, 나머지는 첫 단계): {npairs}개")
    both = sorted({tuple(sorted(k)) for k in node_count if (k[1], k[0]) in node_count},
                  key=lambda p: -(node_count[p] + node_count[(p[1], p[0])]))
    for a, b in both[:6]:
        print(f"   {a} <-> {b}  ({node_count[(a, b)]}/{node_count[(b, a)]})")
    inner = [e for e in edges if layout.module(e.src_pkg, e.file) == layout.module(e.dst_pkg, e.dst_file) == layout.default]
    print(f"== 그중 data(`{layout.default}`) 안끼리: {mutual_pairs(layout, inner)[0]}쌍 — 한 배포 단위 안의 일이라 규칙의 대상이 아니다(숫자만)")

    for rule in RULES:
        cells = grouped[rule]
        total = sum(c["count"] for c in cells.values())
        files = {f for c in cells.values() for f in c["files"]}
        print(f"\n== {rule}: 위반 import {total}건, 파일 {len(files)}개, 경로 {len(cells)}개")
        for key, cell in sorted(cells.items(), key=lambda kv: (-kv[1]["count"], kv[0]))[:top]:
            print(f"   {cell['count']:5d}  {key}  ({len(cell['files'])}파일)")

    typed = extra["typed"]
    fwd = sum(1 for a, b, _ in typed if a == layout.default and b == "quring-agent")
    back = sum(1 for a, b, _ in typed if a == "quring-agent" and b == layout.default)
    print(f"\n== data↔agent 순환: data→agent {fwd}건 (R1), agent→data {back}건 (R2)")

    pend = [(k, c) for k, c in grouped["R1"].items() if layout.is_pending(k.split(" -> ")[0])]
    n_pend = sum(c["count"] for _, c in pend)
    print(f"== R1 중 출발이 `pending`({', '.join(layout.pending)}) 인 것: {n_pend}건 — 소속이 정해지면 이 숫자가 data 쪽에서 사라지거나 agent 로 옮겨 간다")

    def class_rows(src_mod: str, dst_mod: str) -> list[tuple[int, str]]:
        users: dict[str, set[str]] = defaultdict(set)
        for a, b, e in typed:
            if a == src_mod and b == dst_mod:
                users[e.dst_file[:-5].replace("/", ".") if e.dst_file else e.dst_pkg + ".*"].add(e.file)
        return sorted(((len(v), k) for k, v in users.items()), key=lambda r: (-r[0], r[1]))

    print("\n== 양쪽이 쓰는 클래스 — 반대편 배포 단위가 import 하는 클래스(import 하는 파일 수 상위). 모듈로 만들지 않고 복제·표준 라이브러리·스키마로 푼다:")
    for title, src, dst in (("agent 가 쓰는 data 쪽 클래스", "quring-agent", layout.default), ("data 가 쓰는 agent 쪽 클래스", layout.default, "quring-agent")):
        rows = class_rows(src, dst)
        print(f"  [{title}] 서로 다른 클래스 {len(rows)}개")
        for n, name in rows[:top]:
            print(f"   {n:5d}  {name}")
        by_node: dict[str, int] = defaultdict(int)
        for n, name in rows:
            by_node[layout.node(name.rsplit(".", 1)[0], plain=True)] += 1
        print("   패키지(노드)별 클래스 수: " + ", ".join(f"{k} {v}" for k, v in sorted(by_node.items(), key=lambda kv: (-kv[1], kv[0]))[:12]))

    print("\n== 정보: llm.. 을 import 하는 파일 수 (노드별, 배포 단위):")
    users2: dict[str, set[str]] = defaultdict(set)
    for e in edges:
        if under(e.dst_pkg, "llm") and not under(e.src_pkg, "llm"):
            users2[layout.node(e.src_pkg)].add(e.file)
    for node, files in sorted(users2.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        mods = sorted({layout.module(f.rsplit("/", 1)[0].replace("/", "."), f) if "/" in f else layout.module("", f) for f in files})
        print(f"   {len(files):5d}  {node}  [{', '.join(mods)}]")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--baseline", action="store_true", help="지금 위반을 기준선으로 저장")
    ap.add_argument("--check", action="store_true", help="기준선에 없는 위반이 있으면 exit 1")
    ap.add_argument("--top", type=int, default=20, help="보고에서 규칙·쌍마다 보일 상위 개수")
    args = ap.parse_args()

    cfg = load_config(CONFIG)
    layout = Layout(cfg)
    edges, pkg_files, wildcards = scan(ROOT / cfg["source_root"])
    found, extra = evaluate(cfg, layout, edges)
    grouped = group(found)

    if args.baseline:
        BASELINE.write_text(json.dumps(grouped, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
        counts = "  ".join(f"{r}={sum(c['count'] for c in grouped[r].values())}" for r in RULES)
        print(f"기준선 저장: {BASELINE.relative_to(ROOT)}  ({counts})")
        return 0

    if args.check:
        if not BASELINE.exists():
            print("기준선이 없다. 먼저 --baseline 을 돌린다.", file=sys.stderr)
            return 2
        base = flatten(json.loads(BASELINE.read_text(encoding="utf-8")))
        now = flatten(grouped)
        new, fixed = sorted(now - base), sorted(base - now)
        print(f"== 기준선에 없는 새 위반: {len(new)}건")
        for rule, file, imp in new:
            print(f"   {rule}  {file}  ← {imp}")
        print(f"== 기준선에는 있는데 사라진 위반: {len(fixed)}건"
              + (" — 줄어든 것은 통과다. 기준선을 줄이려면 --baseline 으로 다시 굳힌다" if fixed else ""))
        if new:
            print("\n새 위반을 없애거나, 의도한 변경이면 이슈에 이유를 적고 --baseline 으로 기준선을 갱신한다.")
        return 1 if new else 0

    print_report(cfg, layout, edges, pkg_files, wildcards, found, extra, args.top)
    return 0


if __name__ == "__main__":
    sys.exit(main())
