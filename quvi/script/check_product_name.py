#!/usr/bin/env python3
"""사람이 읽는 글에 제품 이름을 박아 넣지 않았는지 본다 (QRG-I7).

quring 은 대개 고객이 정한 이름으로 나간다. 이름은 배포 설정(branding.productName)에서 오고, 설치된 앱의 이름은 빌드 값
(QUVI_PRODUCT_NAME)에서 온다. 글에는 이렇게 쓴다:

    화면(quring-web i18n)      "{product|이|가} 답했습니다"
    데스크톱 앱(quvi-desktop)  src/i18n/*.json 의 "{product|이|가} 답했습니다"
    휴대폰 앱(quvi-mobile)     strings.ts 의 {product}
    quring-agent               Branding#name()

    python3 script/check_product_name.py        # 대조 (걸린 줄 있으면 exit 1)

⚠️ 문자열 안의 이름만 본다. 주석·식별자·경로·환경 변수 이름(quring-web, window.quvi, QUVI_*)은 사람이 읽는 글이 아니다.
⚠️ "0건" 을 작동 증거로 믿지 말 것 — 훑는 곳이나 정규식을 손댔으면 아무 파일에 `"quring이 답했습니다"` 를 심어 짚히는지 본다.
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

SCANNED = (
    "quvi-desktop/src/", "quvi-desktop/static/", "quvi-desktop/electron-builder.config.cjs",
    "quvi-mobile/src/", "quvi-mobile/app.config.ts", "quvi-mobile/modules/",
    "quvi-web/frontend/src/", "quvi-web/src/main/java/", "quvi-agent/src/main/java/",
    # 데이터 서버 — 모델과 카드를 보는 사람이 읽는 글을 내는 곳
    "quvi-data/src/main/java/com/daquv/quvi/agent/", "quvi-data/src/main/java/com/daquv/quvi/service/mcp/server/",
    "quvi-data/src/main/java/com/daquv/quvi/service/dbbrowse/AgentWriteService.java",
    "quvi-data/src/main/resources/words/", "quvi-data/src/main/resources/mcp/ui/",
)
SKIPPED = re.compile(r"/vendor/|/gallery/|\.test\.tsx?$|/test[A-Z]\w*\.ts$")

# 단어로 선 이름만 — 앞뒤에 식별자의 글자가 붙으면(quring-web, /mcp/quring, QUVI_X) 이름이 아니라 식별자다.
NAME = re.compile(r"(?<![\w./:@$#-])(?:quring|quvi|큐링|큐비)(?![A-Za-z0-9_]|[-./:=][\w/*{]|\()", re.IGNORECASE)
LITERAL = re.compile(r'"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|\'(?:[^\'\\\n]|\\.)*\'|`(?:[^`\\]|\\.)*`', re.DOTALL)
COMMENT = re.compile(r"/\*.*?\*/|(?<![:\"'`\\])//[^\n]*", re.DOTALL)

# 사람의 화면에 오지 않는 줄 — 로그, 그리고 정규식 리터럴의 따옴표 때문에 문자열로 읽힌 주석.
LOG = re.compile(r"\s*(?:log\.|console\.|//|/?\*)")

# 이름을 적어도 되는 줄: 파일 → (줄에 든 말, 까닭)
ALLOWED: dict[str, list[tuple[str, str]]] = {
    "quvi-desktop/src/core/product.ts": [("FIRST_NAME =", "설정이 없는 배포의 첫 이름")],
    "quvi-mobile/src/core/product.ts": [("FIRST_NAME =", "설정이 없는 배포의 첫 이름")],
    "quvi-web/frontend/src/branding.ts": [("FIRST_NAME =", "설정이 없는 배포의 첫 이름")],
    "quvi-agent/src/main/java/com/daquv/quviagent/settings/Branding.java": [("FIRST_NAME =", "설정이 없는 배포의 첫 이름")],
    "quvi-web/frontend/src/people/api.ts": [("GroupSource =", "API 의 값")],
    "quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/webpage/WebPages.java": [("User-Agent", "바깥 웹 서버가 읽는 값")],
    "quvi-desktop/src/core/certAuth.ts": [("Symbol(", "코드가 맞추는 이름")],
    "quvi-desktop/src/core/sshKey.ts": [("generateOneOffKey(", "SSH 키의 comment — 발급 창구의 기록에 남는다")],
    "quvi-desktop/src/main/hosts/certificates.ts": [("generateOneOffKey(", "SSH 키의 comment — 발급 창구의 기록에 남는다")],
    "quvi-data/src/main/java/com/daquv/quvi/agent/tool/settings/McpGatewayToolPoliciesSettingArea.java": [("A quvi:<tool> row", "Tool Policy 이름의 접두사")],
    # 붙는 서버가 스스로 대는 이름 — 등록부가 여기서 이름을 제안한다
    "quvi-data/src/main/java/com/daquv/quvi/service/mcp/server/McpSurface.java": [('"QUVI Data"', "resource_name")],
    "quvi-data/src/main/java/com/daquv/quvi/service/mcp/server/oauth/McpOAuthServer.java": [('"resource_name"', "resource_name")],
    "quvi-agent/src/main/java/com/daquv/quviagent/apps/PageReplay.java": [("window.quvi", "화면의 스크립트가 부르는 이름"), ("defineProperty(quvi", "화면의 스크립트가 부르는 이름")],
    # 서버가 뜰 때 운영자가 서버 로그에서만 읽는 글
    "quvi-agent/src/main/java/com/daquv/quviagent/atrest/AtRestCipher.java": [("is not set: quring keeps", "기동 오류")],
    "quvi-agent/src/main/java/com/daquv/quviagent/atrest/QuviRecoveryCodeKeys.java": [("enrolled through quring", "기동 오류")],
    "quvi-agent/src/main/java/com/daquv/quviagent/issuer/IssuerConfig.java": [("does not start without quring's", "기동 오류")],
}


def tracked() -> list[str]:
    out = subprocess.run(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
                         cwd=ROOT, capture_output=True, check=True).stdout
    return [p for p in out.decode("utf-8").split("\0") if p.startswith(SCANNED) and not SKIPPED.search(p)]


def blank(m: re.Match[str]) -> str:
    return re.sub(r"[^\n]", " ", m.group(0))


def texts(path: str, source: str) -> list[tuple[int, str]]:
    """(줄 번호, 사람이 읽을 수 있는 글) — 코드는 문자열만, 마크업은 태그를 뺀 글과 전부."""
    if path.endswith((".html", ".xml")):
        body = re.sub(r"<!--.*?-->|<[^>]*>", blank, source, flags=re.DOTALL)
        return [(no, line) for no, line in enumerate(body.splitlines(), 1)]
    if path.endswith(".json"):
        return [(no, line.split('": "', 1)[1]) for no, line in enumerate(source.splitlines(), 1)
                if '": "' in line and not line.strip().startswith('"$')]
    if not path.endswith((".ts", ".tsx", ".cjs", ".java", ".kt")):
        return []
    found = []
    # 문자열 안의 `//`(주소)를 주석으로 읽지 않도록 문자열과 주석을 한 번에 훑는다.
    for m in re.finditer(f"{LITERAL.pattern}|{COMMENT.pattern}", source, re.DOTALL):
        if m.group(0)[0] in "\"'`":
            for i, line in enumerate(m.group(0).split("\n")):
                found.append((source.count("\n", 0, m.start()) + 1 + i, line))
    return found


def named(path: str, text: str) -> bool:
    rest = NAME.search(re.sub(r"\$\{[^}]*\}", "", text))
    if rest is None:
        return False
    # 소문자 한 낱말("quring")은 식별자일 수 있다. 문장이거나 대문자로 쓴 이름이면 사람이 읽는다.
    return re.search(r"[가-힣]|\S\s+\S", text) is not None or rest.group(0) != rest.group(0).lower()


def main() -> int:
    hits = []
    files = tracked()
    for path in files:
        lines = (source := (ROOT / path).read_text(encoding="utf-8", errors="replace")).splitlines()
        for no, text in texts(path, source):
            if LOG.match(lines[no - 1]) or not named(path, text):
                continue
            if not any(word in lines[no - 1] for word, _ in ALLOWED.get(path, [])):
                hits.append(f"{path}:{no}: {lines[no - 1].strip()[:160]}")
    if hits:
        print("사람이 읽는 글에 제품 이름이 적혀 있다 — 배포 설정의 이름을 쓴다 (쓰는 법은 이 파일 머리말):")
        for hit in dict.fromkeys(hits):
            print(f"  {hit}")
        return 1
    print(f"OK — 파일 {len(files)}개에서 박아 넣은 제품 이름 0건")
    return 0


if __name__ == "__main__":
    sys.exit(main())
