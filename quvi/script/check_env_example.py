#!/usr/bin/env python3
"""`docker-compose.yml` 이 `${VAR}` 로 읽는 env 마다 루트 `.env.example` 에 줄이 있는지 대조한다.

    python3 script/check_env_example.py

`.env.example` 은 손으로 쓰는 템플릿이라(키마다 설명·앵커가 붙는다) compose 에 키가 늘 때 같이 늘지
않으면 아무도 모른다. release 워크플로우는 compose 에서 env.example 을 자동 생성하지만, 호스트 JAR
(run.sh·run-jar.sh 가 루트 `.env` 를 source)와 개발자는 이 파일에서 시작한다.

줄은 `KEY=` 와 주석 처리한 `# KEY=` 둘 다 친다 — 선택 키는 주석으로 두는 것이 이 파일의 관례다.
반대 방향(`.env.example` 에만 있는 키)은 보지 않는다 — "호스트 JAR 전용" 절의 키는 compose 가 일부러 안 읽는다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 규칙을 손댔으면 `.env.example` 의 키 한 줄을 지워 짚히는지 보고 원복한다.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
COMPOSE = ROOT / "docker-compose.yml"
ENV_EXAMPLE = ROOT / ".env.example"

# release.yml 의 env.example 생성과 같은 자리표 규칙 — 주석 속 `${...}` 도 친다
COMPOSE_REF = re.compile(r"\$\{([A-Z_][A-Z0-9_]*)")
ENV_LINE = re.compile(r"^#?\s*([A-Z_][A-Z0-9_]*)=", re.MULTILINE)


def main() -> int:
    for path in (COMPOSE, ENV_EXAMPLE):
        if not path.exists():
            print(f"[ERROR] 대조 대상이 없다: {path.relative_to(ROOT)} — repo 체크아웃에서 돌려야 한다")
            return 2

    referenced = set(COMPOSE_REF.findall(COMPOSE.read_text(encoding="utf-8")))
    templated = set(ENV_LINE.findall(ENV_EXAMPLE.read_text(encoding="utf-8")))
    missing = sorted(referenced - templated)
    if missing:
        print("docker-compose.yml 이 ${VAR} 로 읽는데 .env.example 에 줄이 없는 env — "
              "알맞은 절에 `KEY=` 또는 기본값을 쓴 `# KEY=기본값` 으로 더한다:")
        for name in missing:
            print(f"  {name}")
        return 1
    print(f"✓ compose 가 읽는 env {len(referenced)}개 전부 .env.example 에 있음")
    return 0


if __name__ == "__main__":
    sys.exit(main())
