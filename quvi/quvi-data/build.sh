#!/bin/bash
#
# quvi 빌드 — 호스트 JDK/Maven 직접 (docker 미접촉).
#
# "빌드"는 이제 프로세스지 docker 호출이 아니다. 그래서 컨테이너 안에서 이 스크립트를 돌려도
# docker-in-docker 가 되지 않는다 (격리된 agent 워크스페이스가 성립하는 근거).
#
# 이미지는 여기서 만들지 않는다 — 이미지가 필요한 경로는 각자 굽는다:
#   - GHCR 배포        : .github/workflows/deploy.yml (buildx)
#   - 반출용 image tar·jar·war: .github/workflows/release.yml (GitHub Release asset)
# 통합테스트(dialect-it/sqlglot-it)도 별도 진입점: script/integration-test.sh
#
# 선결: JDK 17, Maven 3.9+ (호스트)
# 산출물: quvi-data/target/quvi-<ver>.jar
#
# 사용: build.sh [--skip-tests]
#   기본은 테스트 포함 — 종전 docker 빌드가 이미지 안에서 `mvn package`(surefire)를 돌렸으므로
#   그 커버리지를 유지한다. Failsafe(@Tag 통합테스트)는 integration-test.sh 소관이라 여기 안 돈다.
#
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

MVN_ARGS=(-B -Dmaven.javadoc.skip=true)
for a in "$@"; do
  case "$a" in
    --skip-tests) MVN_ARGS+=(-DskipTests) ;;
    -h|--help)    awk 'NR>1 && /^#/ {print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *)            echo "[ERROR] 알 수 없는 인자: $a (--skip-tests)"; exit 2 ;;
  esac
done

command -v mvn >/dev/null || { echo "[ERROR] mvn 없음 — JDK 17 + Maven 3.9+ 필요"; exit 1; }

echo "[BUILD] quvi (host mvn: $(mvn -v 2>/dev/null | head -1))"
(cd "$SCRIPT_DIR" && mvn "${MVN_ARGS[@]}" package)

JAR=$(find "$SCRIPT_DIR/target" -maxdepth 1 -name 'quvi-*.jar' \
        -not -name '*-sources.jar' -not -name '*-javadoc.jar' | head -1)
[ -n "$JAR" ] || { echo "[ERROR] quvi jar 산출 실패"; exit 1; }

echo "[BUILD] quvi complete → $JAR ($(du -h "$JAR" | cut -f1))"
