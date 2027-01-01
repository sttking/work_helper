# ============================================================
# quvi 런타임 컨테이너
# ============================================================

# Where the base images come from. Empty - the default, and every build outside CI - is Docker Hub. CI passes the mirror
# of .github/base-images.txt (ghcr.io/daquv-core/mirror) when it has all of them, so a Docker Hub outage or rate limit
# stops no commit. Keep the tags below in step with that file.
ARG BASE_REGISTRY=docker.io/library

# Stage 1: quvi 앱 의존성 다운로드 (air-gap .m2 추출 대상)
# JDK 17.0.21 이상이어야 한다 — License·V3 API Key 의 ML-DSA 시험이 JDK 의 ML-DSA 를 쓴다. maven:3.9-eclipse-temurin-17 태그는
# 17.0.20 에서 멈춰 그 시험이 깨졌다(#10931).
FROM ${BASE_REGISTRY}/maven:3.10-eclipse-temurin-17 AS deps
WORKDIR /build/app
# CI only: the runner box's read-only Maven cache (control-plane adr/b7lsfz). Empty - the default, and every build
# outside CI - leaves Maven on the repositories the pom names. This writes Maven's GLOBAL settings, not ~/.m2, so the
# air-gap .m2 that script/deploy/extract-m2.sh takes from this stage never carries it, and the runtime stage does not inherit it.
ARG MAVEN_MIRROR=
RUN if [ -n "$MAVEN_MIRROR" ]; then printf '%s\n' '<settings><mirrors>' \
      "<mirror><id>ci-central</id><mirrorOf>central</mirrorOf><url>$MAVEN_MIRROR/central</url></mirror>" \
      "<mirror><id>ci-cubrid</id><mirrorOf>cubrid</mirrorOf><url>$MAVEN_MIRROR/cubrid</url></mirror>" \
      '</mirrors></settings>' > "$MAVEN_HOME/conf/settings.xml"; fi
COPY quvi-data/pom.xml .
RUN mvn dependency:go-offline -B

# Stage 2: 컴파일 — compile·test·build 를 갈라 둔 것은 CI 가 단계마다 스텝·소요 시간을 따로 보이게 하려는 것이다.
#   `--target build` 는 여전히 "컴파일 + 유닛 테스트 통과 + jar" 다(release.yml·PR check 가 그대로 쓴다).
FROM deps AS compile
COPY quvi-data/src ./src
RUN mvn test-compile -B

# Stage 3: 유닛 테스트 — failure.ignore 로 돌려 테스트가 깨져도 이 스테이지는 성공하고 리포트가 남는다.
#   판정은 STATUS 한 줄이다: build 스테이지가 ok 가 아니면 멈추고, CI 는 test-report 로 리포트를 꺼내 요약·판정한다.
FROM compile AS test
# 저장소 루트의 파일을 읽는 테스트 — repoRoot() 는 /build/app 에 script/ 가 없으면 /build 를 본다
COPY script/deploy/war.sh /build/script/deploy/war.sh
# Skills 확장 응답의 바이트를 에이전트와 같이 견주는 테스트 — 작업 디렉터리의 형제(../contracts/fixtures/mcp-skills)를 읽는다
COPY contracts/fixtures/mcp-skills /build/contracts/fixtures/mcp-skills
RUN mvn test -B -Dmaven.test.failure.ignore=true \
    && if grep -h '<testsuite ' target/surefire-reports/TEST-*.xml | grep -qE ' (errors|failures)="[1-9]'; \
       then echo failed; else echo ok; fi > target/surefire-reports/STATUS

# 리포트만 담은 빈 이미지 — `--target test-report --output type=local,dest=<dir>` 로 꺼낸다.
FROM scratch AS test-report
COPY --from=test /build/app/target/surefire-reports/ /

# PR check 의 lock 검사만 쓴다 — fix 를 되돌린 src 로 새 `Rule:` test 만 돌린다(script/check_lock_revert.py).
FROM compile AS lock-check
COPY script/deploy/war.sh /build/script/deploy/war.sh
COPY contracts/fixtures/mcp-skills /build/contracts/fixtures/mcp-skills
ARG LOCK_TESTS=
RUN mvn test -B -Dtest="$LOCK_TESTS" -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true

FROM scratch AS lock-check-report
COPY --from=lock-check /build/app/target/surefire-reports/ /

# Stage 4: 패키징 — 테스트가 통과했을 때만 jar 를 만든다(테스트는 위에서 이미 돌았으므로 건너뛴다).
FROM compile AS build
COPY --from=test /build/app/target/surefire-reports/STATUS /tmp/test-status
RUN grep -qx ok /tmp/test-status || { echo "unit tests failed - see the test stage output above"; exit 1; }
# 빌드 정보에 이 빌드가 나온 자리 — CI 만 넘긴다(deploy.yml: 커밋, release.yml: 커밋+태그). 비면 -D 를 아예 빼야
# pom 의 build-commit·build-release profile 이 꺼진다. 패키징 바로 앞에 둬서 값이 바뀌어도 컴파일·테스트 캐시는 산다.
ARG QUVI_COMMIT=
ARG QUVI_COMMIT_TIME=
ARG QUVI_RELEASE=
RUN mvn package -B -DskipTests \
    ${QUVI_COMMIT:+-Dquvi.commit=$QUVI_COMMIT -Dquvi.commitTime=$QUVI_COMMIT_TIME} \
    ${QUVI_RELEASE:+-Dquvi.release=$QUVI_RELEASE}

# Stage 5: 런타임
#   ⛔ native-image(GraalVM AOT) 스테이지를 넣지 말 것 — 운영자 진입이 전부 HTTP 계열이라
#      이 이미지가 배포하는 실행 artifact 는 jar 하나다(ADR 0062).
FROM ${BASE_REGISTRY}/eclipse-temurin:17-jre AS runtime

# 바탕 이미지의 libexpat1 이 아직 CVE-2026-154165 수정 전이라 여기서 올린다. 끝의 검사가 수정 전 버전이면 빌드를 멈춘다(#12642).
# Error-Mode=any: 저장소에 닿지 못하면 update 가 그 이유를 말하며 멈춘다 — 없으면 경고만 내고 이미 있는 옛 패키지로 넘어간다.
RUN apt-get -o APT::Update::Error-Mode=any update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends libexpat1 \
    && rm -rf /var/lib/apt/lists/* \
    && { v="$(dpkg-query -W -f='${Version}' libexpat1)"; dpkg --compare-versions "$v" ge 2.7.4-1ubuntu0.6 \
         || { echo "ERROR: libexpat1 $v is older than 2.7.4-1ubuntu0.6, the fix of CVE-2026-154165" >&2; exit 1; }; }

ARG APP_UID=1000
RUN useradd -u ${APP_UID} -o -m appuser

WORKDIR /app

COPY --from=build /build/app/target/quvi-*.jar /app/app.jar
COPY quvi-data/entrypoint.sh /app/entrypoint.sh
# 두 인스턴스를 차례로 바꿔 끼우는 배포가 돌고 있는 image 의 것과 견준다 — 한쪽에만 있는 이름이 있으면 멈춰야 하는 배포다.
COPY quvi-data/schema-stops.txt /app/schema-stops.txt

# 작업 공간은 compose 의 이름 있는 볼륨으로 마운트된다 — 이미지에 자리가 있어야 처음 만든 볼륨이 appuser 소유로 선다.
RUN mkdir -p /app/quvibot-workspace \
    && chmod +x /app/entrypoint.sh \
    && chown -R appuser:appuser /app

# 컨테이너 메모리 대비 max heap 비율(%). **JVM ergonomic 기본 1/4 를 명시값으로 고정한 것이지
# 상향이 아니다.** 이 컨테이너는 힙 말고도 DuckDB(federation `memory-limit` × 동시도, 문서 함수 문장)와
# PDFBox/POI 파싱을 같은 cgroup 에서 먹고, `FEDERATION_DUCKDB_MEMORY_LIMIT` 기본값이 "힙은 25%" 를
# 전제로 산정돼 있다 — 여기를 올리면 그 값을 같이 내려야 한다(/deploy-tuning skill 의 배분 산식).
# ⚠️ 비율로 두는 이유: 배포처 컨테이너 한도가 4G~16G 로 제각각이라 `-Xmx` 고정값은 그중 하나에서만
#    맞고 나머지에서는 조용히 과·소 할당이 된다.
ENV JAVA_MAX_RAM_PERCENTAGE=25.0

# 스크래치 경로 선언 — 앱에는 경로 기본값이 없다(미설정 = 해당 기능 비활성). /app 은 appuser
# 소유라 이 packaging 이 자기 경로를 여기서 선언한다.
# override 하려면 compose 의 environment: 에 직접 넣어야 한다 — .env 만으로는 안 먹는다(compose 가
# 이 키들을 전달하지 않음). 그때도 빈 값을 넘기면 이 ENV 를 가려 기능이 죽으니 실제 경로를 줄 것.
ENV QUVI_ATTACHMENT_STAGING_DIR=/app/attachment-staging \
    QUVI_QUVIBOT_WORKSPACE_DIR=/app/quvibot-workspace \
    FEDERATION_DUCKDB_TEMP_DIR=/app/federation-spill \
    QUVI_EVAL_SPILL_DIR=/app/eval-spill

EXPOSE 8199

ENTRYPOINT ["/app/entrypoint.sh"]
