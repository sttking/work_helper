#!/bin/bash
set -e

# egress TLS skip(EGRESS_INSECURE_TLS, ADR 0019) 시, cert 체인 검증은 EgressTls 가 trust-all
# SSLContext 로 끄지만 hostname 검증은 JVM 전역 프로퍼티로만 꺼진다 (java.net.http 한계).
# 코드의 setProperty(applyHostnameBestEffort)는 JDK 가 클래스 로드 시 1회 읽어 too-late 일 수 있어,
# 여기서 JVM 인자로 확실히 끈다. self-signed 는 보통 호스트명도 안 맞으므로 이 둘을 같이 꺼야
# skip 이 실제로 동작한다 (/deploy-tuning skill §egress TLS).
# 앱 코드는 env 를 직접 읽지 않는다(app.egress.insecure-tls 하나) — JVM 인자는 JVM 이 뜨기 전에 정해야 해서
# 이 스크립트만 env 를 읽는다.
EXTRA_JAVA_OPTS=""
case "${EGRESS_INSECURE_TLS,,}" in
    true)
        echo "[entrypoint] EGRESS_INSECURE_TLS=on → java.net.http hostname 검증 비활성화 (내부망 전용)" >&2
        EXTRA_JAVA_OPTS="-Djdk.internal.httpclient.disableHostnameVerification=true"
        ;;
esac

# 외부 JDBC 드라이버 — 배포물에 싣지 않는 벤더 jar(예: SAP jConnect)를 배포처가 /app/drivers 로
# 마운트하면 classpath 에 올린다(pom 의 ZIP layout = PropertiesLauncher 가 loader.path 를 읽는다).
# -d 로 거른다: compose 는 미설정이면 /dev/null 을 마운트해 이 경로가 디렉토리가 아닌 파일이 된다.
if [ -d /app/drivers ]; then
    EXTRA_JAVA_OPTS="${EXTRA_JAVA_OPTS} -Dloader.path=/app/drivers"
fi

# GC 로그 — "그 시각에 JVM 이 멈춰 있었나"에 답하는 유일한 상시 신호. GC 당 한 줄(pause 포함)이라
# 평시 부피가 작고, stdout 이라 `docker logs` 로 그대로 나온다. gc* 로 넓히면 부피가 폭증하니 금지.
# 끄려면 JAVA_GC_LOG_OPTS 를 빈 값으로 준다(`:-` 가 아니라 `-` 라 빈 값이 기본값을 되살리지 않는다).
JAVA_GC_LOG_OPTS="${JAVA_GC_LOG_OPTS--Xlog:gc:stdout:time,uptime}"

# 힙은 명시 비율로만 뜬다(기본값은 Dockerfile ENV=25.0). 여기 `:-25.0` 는 compose 가 이 키를 빈
# 값으로 넘겨 ENV 를 가린 경우의 바닥 — 빈 문자열이면 `-XX:MaxRAMPercentage=` 가 되어 JVM 이 아예
# 안 뜬다(스크래치 경로 ENV 와 같은 함정).
exec runuser -u appuser -- java \
    -XX:MaxRAMPercentage=${JAVA_MAX_RAM_PERCENTAGE:-25.0} \
    --add-opens=java.base/java.nio=ALL-UNNAMED \
    -Djava.net.preferIPv4Stack=true \
    ${JAVA_GC_LOG_OPTS} \
    ${EXTRA_JAVA_OPTS} \
    -jar app.jar
