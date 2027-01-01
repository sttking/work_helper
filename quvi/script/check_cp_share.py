#!/usr/bin/env python3
"""`docs/cp_share/deployment.md` 의 환경 이름 목록이 compose 와 같은지 대조한다.

    python3 script/check_cp_share.py

control-plane 은 `docker-compose.quring.yml` 을 가져가지 않고 자기 compose 를 그려서(adr/fadcrk) 이름을 이 문서에서 옮긴다 — compose 에 이름이
늘거나 사라지는데 이 문서가 그대로면 아무도 모른 채 두 쪽이 갈라진다. 문서의 `<!-- env:<서비스> -->` 블록 안 이름을 대조한다:

  - quring-agent · quring-web: 블록 = `docker-compose.quring.yml` 이 그 서비스에 주는 환경 이름 전부(양쪽 모두).
  - quvi-data: 블록의 이름은 모두 `docker-compose.yml` 의 `quvi` 서비스가 실제로 주는 이름이어야 한다(그 서비스가 주는 이름 중 일부만 적는다).

⚠️ <b>"통과" 를 작동 증거로 믿지 말 것.</b> 규칙을 손댔으면 compose 에 키 하나를 더하거나 문서에서 한 줄을 지워 짚히는지 보고 원복한다.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "cp_share" / "deployment.md"
QURING_COMPOSE = ROOT / "docker-compose.quring.yml"
QUVI_COMPOSE = ROOT / "docker-compose.yml"

SERVICE = re.compile(r"^  ([a-z][a-z0-9-]*):\s*$")
ENV_KEY = re.compile(r"^      ([A-Z][A-Z0-9_]*):")
BLOCK = re.compile(r"<!-- env:([a-z-]+) -->\s*```\n(.*?)```\s*<!-- /env -->", re.DOTALL)
NAME = re.compile(r"[A-Z][A-Z0-9_]*")


def service_env_names(compose: Path) -> dict[str, set[str]]:
    names: dict[str, set[str]] = {}
    service = None
    in_services = False
    for line in compose.read_text(encoding="utf-8").splitlines():
        if line.startswith("services:"):
            in_services = True
            continue
        if in_services and re.match(r"^\S", line):
            in_services = False
        if not in_services:
            continue
        m = SERVICE.match(line)
        if m:
            service = m.group(1)
            continue
        m = ENV_KEY.match(line)
        if m and service:
            names.setdefault(service, set()).add(m.group(1))
    return names


def main() -> int:
    for path in (DOC, QURING_COMPOSE, QUVI_COMPOSE):
        if not path.exists():
            print(f"[ERROR] 대조 대상이 없다: {path.relative_to(ROOT)} — repo 체크아웃에서 돌려야 한다")
            return 2

    documented = {m.group(1): set(NAME.findall(m.group(2))) for m in BLOCK.finditer(DOC.read_text(encoding="utf-8"))}
    quring = service_env_names(QURING_COMPOSE)
    quvi = service_env_names(QUVI_COMPOSE)

    failed = False
    for service in ("quring-agent", "quring-web"):
        if service not in documented:
            print(f"docs/cp_share/deployment.md 에 `<!-- env:{service} -->` 블록이 없다")
            failed = True
            continue
        missing = sorted(quring.get(service, set()) - documented[service])
        extra = sorted(documented[service] - quring.get(service, set()))
        if missing:
            print(f"{service}: compose 가 주는데 문서에 없는 이름 — 문서 블록에 더한다: {' '.join(missing)}")
            failed = True
        if extra:
            print(f"{service}: 문서에 있는데 compose 가 주지 않는 이름 — 문서에서 빼거나 compose 에 더한다: {' '.join(extra)}")
            failed = True

    if "quvi-data" not in documented:
        print("docs/cp_share/deployment.md 에 `<!-- env:quvi-data -->` 블록이 없다")
        failed = True
    else:
        unknown = sorted(documented["quvi-data"] - quvi.get("quvi", set()))
        if unknown:
            print(f"quvi-data: docker-compose.yml 의 quvi 서비스가 주지 않는 이름 — 오타이거나 옛 이름: {' '.join(unknown)}")
            failed = True

    if failed:
        return 1
    print(f"✓ cp_share 의 환경 이름 — quring-agent {len(documented['quring-agent'])}개·quring-web {len(documented['quring-web'])}개가 compose 와 같고, "
          f"quvi-data {len(documented['quvi-data'])}개가 모두 실재함")
    return 0


if __name__ == "__main__":
    sys.exit(main())
