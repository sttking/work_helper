"""폴더 이름이 바뀐 저장소를 두 이름으로 읽는다 — quring-agent·quring-web 과 그 Java 패키지가 quvi-agent·quvi-web 으로 옮겨졌다.

이월 finding·장부·열린 PR 은 옛 경로를 들고 있고 저장소는 어느 쪽 이름일 수도 있다. 이름만 옮긴 파일을 "없어졌다"·"바뀌었다"로 읽으면
열린 finding 이 통째로 재확인으로 가고 quring 쪽 전체가 그날의 변경이 된다. 지문은 늘 옛 이름으로 만든다 — 이미 이슈에 적힌 것과 맞아야 한다.
"""
import re
import subprocess
from pathlib import Path

# script/rename_to_quvi.py 가 이 파일의 옛 이름까지 새 이름으로 고치지 않도록 떼어 적는다
OLD, NEW = "quring", "quvi"
MARK = f"{NEW}-agent"                      # 이 폴더가 있으면 옮긴 저장소다
KEPT = "AppsWithoutUniverseMigration"      # 패키지를 옮기지 않은 클래스 (script/rename_to_quvi.py)

_NOW = [(re.compile(rf"com([./])daquv\1{OLD}\1(agent|web)\b(?!\1migration\1{KEPT})"), rf"com\1daquv\1{NEW}\2"),
        (re.compile(rf"(?<!daquv-core/)(?<![\w-]){OLD}-(agent|web)/(?!\d|{OLD}-|{NEW}-data\b)"), rf"{NEW}-\1/")]
_WAS = [(re.compile(rf"com([./])daquv\1{NEW}(agent|web)\b"), rf"com\1daquv\1{OLD}\1\2"),
        (re.compile(rf"(?<!daquv-core/)(?<![\w-]){NEW}-(agent|web)/"), rf"{OLD}-\1/")]


def _sub(rules, text):
    for pattern, new in rules:
        text = pattern.sub(new, text)
    return text


def now(text):
    return _sub(_NOW, text)


def was(text):
    return _sub(_WAS, text)


def here(root, text):
    """이 저장소가 쓰는 이름으로."""
    return now(text) if (Path(root) / MARK).is_dir() else was(text)


def same(text):
    """이름만 다른 두 글이 같아지는 꼴 — 견줄 때만 쓴다."""
    return now(text).replace(f"{OLD}-agent", f"{NEW}-agent").replace(f"{OLD}-web", f"{NEW}-web")


def _tree(repo, rev):
    out = subprocess.run(["git", "-C", str(repo), "ls-tree", "-r", "-z", rev], capture_output=True, text=True, check=True).stdout
    return {path: head.split()[2] for head, _, path in (e.partition("\t") for e in out.split("\0") if e)}


def _blobs(repo, shas):
    raw = subprocess.run(["git", "-C", str(repo), "cat-file", "--batch"], input="".join(s + "\n" for s in shas).encode(),
                         capture_output=True, check=True).stdout
    at, out = 0, []
    for _ in shas:
        end = raw.index(b"\n", at)
        size = int(raw[at:end].split()[2])
        out.append(raw[end + 1:end + 1 + size].decode("utf-8", "surrogateescape"))
        at = end + size + 2
    return out


def crosses(repo, since, head):
    has = [subprocess.run(["git", "-C", str(repo), "cat-file", "-e", f"{r}:{MARK}"], capture_output=True).returncode == 0 for r in (since, head)]
    return has[0] != has[1]


def changed(repo, since, head):
    """since..head 에서 내용이 바뀐 파일. 이름을 옮긴 커밋이 그 사이에 있으면 이름만 바뀐 파일은 뺀다."""
    if not crosses(repo, since, head):
        out = subprocess.run(["git", "-C", str(repo), "-c", "core.quotePath=false", "diff", "--name-only", since, head],
                             capture_output=True, text=True, check=True).stdout
        return [l for l in out.splitlines() if l]
    a, b = _tree(repo, since), _tree(repo, head)
    a, b_key = {now(p): s for p, s in a.items()}, {now(p): p for p in b}
    out = [b_key.get(k, k) for k in a.keys() ^ b_key.keys()]
    both = [k for k in a.keys() & b_key.keys() if a[k] != b[b_key[k]]]
    old, new = _blobs(repo, [a[k] for k in both]), _blobs(repo, [b[b_key[k]] for k in both])
    return sorted(out + [b_key[k] for k, x, y in zip(both, old, new) if same(x) != same(y)])
