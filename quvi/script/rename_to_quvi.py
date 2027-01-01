#!/usr/bin/env python3
"""quring-agent·quring-web 폴더와 Java 패키지를 quvi-agent·quvi-web, com.daquv.quviagent·com.daquv.quviweb 으로 옮긴다.

이름을 바꾸기 전에 갈라진 브랜치는 `git merge origin/main` 대신 아래 한 줄로 main 을 받는다. 두 번 돌려도 결과가 같다.

    git fetch origin main && git show origin/main:script/rename_to_quvi.py | python3 - --merge

브랜치를 옮겨 커밋하고, 공통 조상도 똑같이 옮긴 것을 바탕으로 origin/main 을 합친다. 그래야 git 이 이름을 짐작하지 않고 내용만
견준다. 푸시는 하지 않는다. --merge 가 없으면 지금 브랜치의 이름만 옮겨 커밋한다.

바꾸는 것은 경로·모듈 이름·패키지 이름뿐이다. 남는 것:
  - 배포되는 서비스·workflow의 이름(http://quring-agent:8020)
  - 앱의 식별자 com.daquv.quring 과 MCP _meta 의 com.daquv.quring/…
  - db/changelog 와 거기서 이름으로 부르는 클래스(KEPT_CLASS) — Liquibase 의 체크섬에 클래스 이름이 든다. 바꾸면 이미 적용한
    changeset 이 달라졌다며 서버가 뜨지 않는다.
"""
import os
import re
import subprocess
import sys

FOLDERS = {"quring-agent": "quvi-agent", "quring-web": "quvi-web"}
KEPT_CLASS = "AppsWithoutUniverseMigration"
MAIN = "origin/main"
SCRATCH = "refs/quvi-rename/scratch"
SELF = "script/rename_to_quvi.py"
# 글자 그대로 두는 파일: 적용된 changeset, 그 changeset 이 부르는 클래스, 이 파일.
KEPT_FILE = re.compile(r"/resources/db/|/migration/" + KEPT_CLASS + r"\.java$|^" + re.escape(SELF) + "$")

NAME = r"quring-(agent|web)"
RULES = [
    # Java 패키지. KEPT_CLASS 를 짚는 곳은 옛 이름 그대로다.
    (re.compile(r"com([./])daquv\1quring\1(agent|web)\b(?!\1migration\1" + KEPT_CLASS + ")"), r"com\1daquv\1quvi\2"),
    # 폴더 안의 경로. 이미지 주소, "quring-agent/quring-web" 처럼 둘을 늘어놓은 글, User-Agent 의 "quring-agent/0.1" 은 경로가 아니다.
    (re.compile(r"(?<!daquv-core/)(?<![\w-])" + NAME + r"/(?!\d|quring-(?:agent|web)\b|quvi-data\b)"), r"quvi-\1/"),
    # 조각으로 적은 경로: Path.of("..", "quring-agent", …) · join(root, "quring-web", …) · ROOT / "quring-agent"
    (re.compile(r'(?<=", ")' + NAME + r'(?=", ")'), r"quvi-\1"),
    (re.compile(r'(?<=/ ")' + NAME + r'(?=")'), r"quvi-\1"),
    # Maven 모듈과 jar, npm 패키지
    (re.compile(r"(?<=<module>)" + NAME + r"(?=</module>)|(?<=<artifactId>)" + NAME + r"(?=</artifactId>)"),
     lambda m: "quvi-" + (m[1] or m[2])),
    (re.compile(r"(?<=-pl )" + NAME + r"\b"), r"quvi-\1"),
    (re.compile(r"(?<=target/)" + NAME + r"(?=-)"), r"quvi-\1"),
    (re.compile(r'(?<="name": ")quring-(agent-sidecar-claude|web-frontend|web-e2e)(?=")'), r"quvi-\1"),
    (re.compile(r"(?<=check_lock_revert\.py plan )" + NAME + r"\b|(?<=check_lock_revert\.py revert )" + NAME + r"\b"),
     lambda m: "quvi-" + (m[1] or m[2])),
]


def git(*args, **kw):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True, **kw).stdout


def rewrite(text):
    for pattern, new in RULES:
        text = pattern.sub(new, text)
    return text


def new_path(path):
    if path.endswith("/" + KEPT_CLASS + ".java"):
        head, _, rest = path.partition("/")
        return FOLDERS.get(head, head) + "/" + rest
    return rewrite(path)


def renamed(commit, message, parent=None):
    """commit 의 파일을 새 이름으로 옮긴 커밋을 만든다. 작업 트리는 건드리지 않는다. 옮길 것이 없으면 None."""
    listed = [e.partition("\t") for e in git("ls-tree", "-r", "-z", commit).split("\0") if e]
    files = {path: head.split() for head, _, path in listed}
    # -I: 글이 아닌 파일은 뺀다
    named = subprocess.run(["git", "grep", "-lzI", "quring", commit, "--"], capture_output=True, text=True).stdout.split("\0")
    named = [p[len(commit) + 1:] for p in named if p]
    named = [p for p in named if files[p][0] != "120000" and not KEPT_FILE.search(new_path(p))]
    asked = "".join(files[p][2] + "\n" for p in named).encode()
    blobs = subprocess.run(["git", "cat-file", "--batch"], input=asked, stdout=subprocess.PIPE, check=True).stdout
    stream, at, changed = [], 0, {}
    for path in named:
        end = blobs.index(b"\n", at)
        size = int(blobs[at:end].split()[2])
        raw = blobs[end + 1:end + 1 + size]
        at = end + size + 2
        new = rewrite(raw.decode("utf-8", "surrogateescape")).encode("utf-8", "surrogateescape")
        if new != raw:
            changed[path] = f":{len(changed) + 1}"
            stream.append(b"blob\nmark %s\ndata %d\n%s\n" % (changed[path].encode(), len(new), new))
    moved = sum(new_path(p) != p for p in files)
    if not moved and not changed:
        return None
    who = git("var", "GIT_COMMITTER_IDENT").strip()
    text = message.encode()
    stream.append(b"commit %s\ncommitter %s\ndata %d\n%s\n" % (SCRATCH.encode(), who.encode(), len(text), text))
    if parent:
        stream.append(b"from %s\n" % parent.encode())
    stream.append(b"deleteall\n")
    stream += [f"M {mode} {changed.get(p, sha)} {new_path(p)}\n".encode() for p, (mode, _, sha) in files.items()]
    try:
        subprocess.run(["git", "fast-import", "--quiet", "--force"], input=b"".join(stream), check=True)
        made = git("rev-parse", SCRATCH).strip()
    finally:
        subprocess.run(["git", "update-ref", "-d", SCRATCH])
    print(f"{commit[:10]}: 옮긴 파일 {moved}개, 글을 고친 파일 {len(changed)}개")
    return made


def is_renamed(commit):
    return subprocess.run(["git", "cat-file", "-e", f"{commit}:quvi-agent/pom.xml"], capture_output=True).returncode == 0


def rename_head():
    head = git("rev-parse", "HEAD").strip()
    if is_renamed(head):
        # 옮긴 뒤에 적힌 옛 이름은 옛 커밋을 읽으려고 일부러 적은 것이다
        print("이 브랜치는 이미 옮겼다.")
        return
    made = renamed(head, "chore: quring-agent·quring-web 폴더와 Java 패키지를 quvi 이름으로 옮긴다 (script/rename_to_quvi.py)\n", head)
    if made:
        git("merge", "-q", "--ff-only", "--no-stat", made)


def merge_main():
    main, base = git("rev-parse", MAIN).strip(), git("merge-base", "HEAD", MAIN).strip()
    if not is_renamed(main):
        sys.exit(f"{MAIN} 이 아직 옛 이름이다. 이름을 바꾸는 PR 이 머지된 뒤에 돌릴 것.")
    if main == base:
        print("main 의 끝이 이미 들어 있다.")
        return
    if is_renamed(base):
        sys.exit(subprocess.run(["git", "merge", "--no-edit", main]).returncode)
    rename_head()
    done = subprocess.run(["git", "merge-recursive", renamed(base, "renamed base\n") or base, "--", "HEAD", main], stdout=subprocess.PIPE, text=True)
    if done.returncode not in (0, 1):
        sys.exit("합치지 못했다:\n" + done.stdout)
    # merge-recursive 는 커밋을 만들지 않는다. 부모 둘을 가진 merge 커밋이 되도록 git merge 가 남기는 것과 같은 표시를 둔다.
    for name, text in (("MERGE_HEAD", main + "\n"), ("MERGE_MSG", "Merge main into the branch, both under the quvi names\n")):
        with open(git("rev-parse", "--git-path", name).strip(), "w") as f:
            f.write(text)
    if done.returncode:
        print("\n".join(line for line in done.stdout.splitlines() if line.startswith("CONFLICT")))
        sys.exit("충돌이 남았다. 위의 파일을 고쳐 git add 하고 git commit 할 것.")
    git("commit", "-q", "--no-edit")
    print("main 을 합쳤다. 확인한 뒤 git push 할 것.")


if __name__ == "__main__":
    os.chdir(git("rev-parse", "--show-toplevel").strip())
    if git("status", "--porcelain", "--untracked-files=no").strip():
        sys.exit("커밋하지 않은 변경이 있다. 먼저 커밋하거나 stash 할 것.")
    merge_main() if "--merge" in sys.argv[1:] else rename_head()
