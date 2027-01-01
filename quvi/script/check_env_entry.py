#!/usr/bin/env python3
"""앱이 받는 env 는 `application.yml` 의 `${ENV}` 로만 들어오는지 대조한다 (config_binding CB-I8).

    python3 script/check_env_entry.py

두 가지를 본다:
- `docker-compose.yml` 이 서비스에 넘기는 env 이름은 그 서비스 자신의 `application.yml` 에
  `${ENV}` 자리표로 선언돼 있다. 서비스가 여럿이 되면 서비스마다 제 yml 과 대조한다 — 합쳐 대조하면 한쪽만 읽는 env 를 다른 서비스에 넘겨도 통과한다.
- 프로덕션 Java(`src/main/java`)가 `System.getenv(` 를 부르지 않는다.

⚠️ <b>이 검사는 모듈 안에 못 산다.</b> 모듈의 소스와 compose 가 동시에 있어야 대조되는데,
Dockerfile 은 자기 `src` 만 COPY 하므로 빌드 컨테이너(surefire) 안에는 compose 가 없다. 같은
검사를 JUnit 으로 두면 CI 의 Docker 빌드에서만 `NoSuchFileException` 으로 빨개진다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 규칙이나 순회 범위를 손댔으면 compose 의 env 이름 하나를
yml 에 없는 이름으로 바꿔 짚히는지 보고 원복한다.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
COMPOSE = ROOT / "docker-compose.yml"
# compose 서비스 → 그 서비스가 읽는 yml. environment 를 받는 서비스가 여기 없으면 실패한다 — 새 서비스가
# 대조 없이 지나가지 않게.
SERVICE_YML = {"quvi": ROOT / "quvi-data/src/main/resources/application.yml"}
YMLS = list(SERVICE_YML.values())
JAVA_ROOTS = [ROOT / "quvi-data/src/main/java"]

# 앱 설정이 아니라 OS·JVM 이 읽는 env — yml 이 소유할 수 없다(JVM 인자).
NOT_APP_CONFIG = {"TZ", "JAVA_MAX_RAM_PERCENTAGE"}

YML_PLACEHOLDER = re.compile(r"\$\{([A-Z_][A-Z0-9_]*)")
COMPOSE_TOP_KEY = re.compile(r"^([a-z0-9_-]+):")
COMPOSE_SERVICE = re.compile(r"^  ([a-z0-9_-]+):\s*$")
COMPOSE_ENV_HEADER = re.compile(r"^    environment:\s*$")
COMPOSE_OTHER_KEY = re.compile(r"^    \S.*")
COMPOSE_ENV_KEY = re.compile(r"^      ([A-Z_][A-Z0-9_]*):")


def declared_in_yml() -> dict[str, set[str]]:
    return {service: set(YML_PLACEHOLDER.findall(yml.read_text(encoding="utf-8")))
            for service, yml in SERVICE_YML.items()}


def undeclared_compose_env(declared: dict[str, set[str]]) -> tuple[list[str], list[str]]:
    """(yml 에 없는 `서비스: ENV`, SERVICE_YML 에 없는데 environment 를 받는 서비스) 를 돌려준다."""
    undeclared: list[str] = []
    unknown: list[str] = []
    in_services = False
    in_env = False
    service = None
    for line in COMPOSE.read_text(encoding="utf-8").splitlines():
        top = COMPOSE_TOP_KEY.match(line)
        if top:
            # volumes:·networks: 아래 이름도 두 칸 들여쓰기라 서비스로 잡히지 않게 구역을 본다
            in_services = top.group(1) == "services"
            in_env = False
            continue
        if not in_services:
            continue
        svc = COMPOSE_SERVICE.match(line)
        if svc:
            service = svc.group(1)
            in_env = False
        elif COMPOSE_ENV_HEADER.match(line):
            in_env = True
            if service not in declared:
                unknown.append(service)
        elif in_env and COMPOSE_OTHER_KEY.match(line):
            in_env = False
        elif in_env and service in declared:
            key = COMPOSE_ENV_KEY.match(line)
            if key and key.group(1) not in declared[service] and key.group(1) not in NOT_APP_CONFIG:
                undeclared.append(f"{service}: {key.group(1)}")
    return undeclared, unknown


def env_readers() -> list[str]:
    return [str(p.relative_to(ROOT))
            for root in JAVA_ROOTS for p in sorted(root.rglob("*.java"))
            if "System.getenv(" in p.read_text(encoding="utf-8")]


def main() -> int:
    for path in [COMPOSE, *YMLS, *JAVA_ROOTS]:
        if not path.exists():
            print(f"[ERROR] 대조 대상이 없다: {path.relative_to(ROOT)} — repo 체크아웃에서 돌려야 한다")
            return 2

    failed = False
    undeclared, unknown = undeclared_compose_env(declared_in_yml())
    if undeclared:
        failed = True
        print("compose 가 넘기는데 그 서비스의 application.yml 에 ${ENV} 선언이 없는 env — 그 서비스 yml 에 "
              "${ENV:기본값} 으로 선언하거나, 그 서비스가 안 읽는 env 면 compose 의 그 서비스에서 지운다:")
        for item in undeclared:
            print(f"  {item}")
    if unknown:
        failed = True
        print("environment 를 받는데 대조할 yml 이 정해지지 않은 compose 서비스 — "
              "script/check_env_entry.py 의 SERVICE_YML 에 그 서비스의 yml 을 적는다:")
        for item in unknown:
            print(f"  {item}")

    readers = env_readers()
    if readers:
        failed = True
        print("System.getenv 를 부르는 프로덕션 파일 — env 는 yml 의 ${ENV} 로만 들어온다:")
        for item in readers:
            print(f"  {item}")

    if failed:
        return 1
    print("✓ compose env 전부 그 서비스의 yml 에 선언됨, 프로덕션 코드의 System.getenv 0건")
    return 0


if __name__ == "__main__":
    sys.exit(main())
