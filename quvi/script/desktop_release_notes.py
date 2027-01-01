#!/usr/bin/env python3
"""데스크톱 앱 릴리스의 안내 글 — 앞서 공개된 버전 뒤로 설치 파일에 들어간 PR 의 제목을 늘어놓는다.

    script/desktop_release_notes.py native-v0.6.1 "Windows" < 공개된 릴리스의 태그 목록(한 줄에 하나)

quvi-desktop-release.yml 이 릴리스를 공개하기 직전에 부른다. 앞 버전은 태그가 아니라 공개된 릴리스에서 고른다 — 빌드가 실패해 나가지
않은 번호의 변경도 이 버전에 처음 실려 나가기 때문이다. 문서와 시험만 바꾼 PR 은 설치 파일에 들어가지 않으므로 뺀다
(control-plane 의 scripts/quring_desktop_follow.py 가 릴리스할지 정할 때도 같은 경로를 본다).

사람에게 뜨는 업데이트 알림의 글은 이것이 아니라 앱 안에 있다(ADR n8wq3c). 전체 이력이 있는 checkout 에서만 돈다.
"""
import re
import subprocess
import sys

TAG_RE = re.compile(r"^native-v(\d+)\.(\d+)\.(\d+)$")
# quring-web 은 quvi-web 의 옛 폴더 이름이다 — 이름이 바뀌기 전의 커밋도 센다.
PATHS = ("quvi-desktop", "quvi-web/frontend/src/i18n/product.ts", "quring-web/frontend/src/i18n/product.ts", ":(exclude,glob)quvi-desktop/**/*.md",
         ":(exclude)quvi-desktop/test", ":(exclude)quvi-desktop/contracts/fixtures", ":(exclude)quvi-desktop/vitest.config.ts",
         ":(exclude)quvi-desktop/.gitignore")
MERGE_RE = re.compile(r"^Merge pull request #(\d+) from \S+$")


def version(tag):
    m = TAG_RE.match(tag)
    return tuple(int(p) for p in m.groups()) if m else None


def before(tag, published):
    """`tag` 보다 낮은 공개된 버전 가운데 가장 높은 것. 없으면 None."""
    lower = [t for t in published if version(t) and version(t) < version(tag)]
    return max(lower, key=version) if lower else None


def line(subject, body):
    """머지 커밋이면 PR 의 제목(본문 첫 줄)과 번호, 아니면 커밋 제목."""
    m = MERGE_RE.match(subject)
    title = next((l.strip() for l in body.splitlines() if l.strip()), "") if m else ""
    return f"- {title} (#{m.group(1)})" if title else f"- {subject}"


def notes(tag, platforms, previous, log):
    head = f"Desktop app ({platforms}). Unsigned builds."
    if previous is None:
        return head + "\n"
    changes = [line(*entry.strip("\n").split("\x1f")) for entry in log.split("\x1e") if entry.strip()]
    return "\n".join([head, "", f"Changes since {previous[len('native-v'):]}:", "", *(changes or ["- none in the installer"])]) + "\n"


def main(tag, platforms):
    if not version(tag):
        sys.exit(f"not native-v<major>.<minor>.<patch>: {tag}")
    previous = before(tag, sys.stdin.read().split())
    log = "" if previous is None else subprocess.run(
        ["git", "log", "--first-parent", "--format=%s%x1f%b%x1e", f"{previous}..{tag}", "--", *PATHS],
        check=True, capture_output=True, text=True).stdout
    sys.stdout.write(notes(tag, platforms, previous, log))


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
