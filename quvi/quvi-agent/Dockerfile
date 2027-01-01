# ============================================================
# quring-agent 런타임 컨테이너 — 빌드 컨텍스트는 저장소 루트(`.`)이고 자기 pom.xml·src 와 계약 예제(contracts/fixtures)·공유 앱 키트(apps/_kit)만 COPY 한다
# ============================================================

# Where the base images come from. Empty - the default, and every build outside CI - is Docker Hub. CI passes the mirror
# of .github/base-images.txt (ghcr.io/daquv-core/mirror) when it has all of them, so a Docker Hub outage or rate limit
# stops no commit. Keep the tags below in step with that file.
ARG BASE_REGISTRY=docker.io/library
# Which stage the runtime image takes its jar from. `build` - the default, and every build outside CI - is the jar behind the
# unit and sidecar tests. CI's image build passes `jar`, the same jar without waiting for them, runs the tests beside it in
# the same job and pushes nothing until they passed (.github/workflows/build-images.yml). The PR check's image job passes
# `jar-alone`: it stands on a runner of its own, and the job beside it compiles and runs the tests.
ARG JAR_FROM=build

# Stage 0: 사이드카(Claude 세션을 쥐는 프로세스)의 TypeScript 빌드와 vitest — 이 이미지에는 들어가지 않는다(샌드박스 단계 1 이상에서만 켜진다).
#   `build` 가 이 스테이지의 표지를 받으므로 빨간불이면 PR check·deploy 의 `--target build` 가 그 자리에서 멈춘다. deploy.yml 은 이 이름(js-test)을 찾아 따로 한 번 돌린다.
FROM ${BASE_REGISTRY}/node:20-alpine AS js-test
WORKDIR /build/quvi-agent/sidecar/claude
COPY quvi-agent/sidecar/claude/package.json quvi-agent/sidecar/claude/package-lock.json ./
RUN npm ci
COPY quvi-agent/sidecar/claude/tsconfig.json quvi-agent/sidecar/claude/tsconfig.build.json quvi-agent/sidecar/claude/vitest.config.ts ./
COPY quvi-agent/sidecar/claude/src ./src
COPY quvi-agent/sidecar/claude/test ./test
# 계약 예제 — 테스트가 ../../../contracts/fixtures 를 읽는다(저장소와 같은 상대 위치).
COPY contracts/fixtures/orchestrator-wire /build/contracts/fixtures/orchestrator-wire
# 표준 샌드박스 이미지의 `ssh`·`scp`·`secret`(sandbox/remote-shim) — 의존성 없는 node 내장 test runner 로 돈다.
COPY quvi-agent/sandbox/remote-shim /build/quvi-agent/sandbox/remote-shim
RUN npm test && node --test /build/quvi-agent/sandbox/remote-shim/test/remote.test.mjs && touch /js-test-ok

# The mark alone, so that `build` with these tests cached fetches one empty file and not the stage's node_modules.
FROM scratch AS js-test-mark
COPY --from=js-test /js-test-ok /js-test-ok

# Stage 1: 의존성 다운로드 (air-gap .m2 추출 대상)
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
      '</mirrors></settings>' > "$MAVEN_HOME/conf/settings.xml"; fi
COPY quvi-agent/pom.xml .
# go-offline 만으로는 폐쇄망 .m2 가 못 된다(두 군데가 비다):
#  - 이 pom 이 덮어쓴 BOM 버전(jackson·tomcat·logback)의 전이 jar 를 덮어쓰기 전 버전으로 받고 덮어쓴 버전은 받지 않는다 → resolve 가 실제 의존 그래프를 받는다.
#  - surefire 는 test provider 를 테스트 실행 때 따로 받는다 → 같은 버전을 직접 받는다.
RUN mvn dependency:go-offline dependency:resolve -B \
    && mvn dependency:get -B -q -Dartifact=org.apache.maven.surefire:surefire-junit-platform:$(mvn help:evaluate -B -q -DforceStdout -Dexpression=maven-surefire-plugin.version)

# Stage 2: 컴파일 — compile·test·build 를 갈라 둔 것은 CI 가 단계마다 스텝·소요 시간을 따로 보이게 하려는 것이다.
#   `--target build` 는 여전히 "컴파일 + 유닛 테스트 통과 + jar" 다(PR check 가 그대로 쓴다).
FROM deps AS sources
# 계약 테스트가 읽는 예제 파일(테스트 전용) — pom 기준 ../contracts/fixtures, 저장소와 같은 상대 위치(/build/app 의 형제)에 둔다.
# deps 가 아니라 여기인 것은 예제 변경이 .m2 레이어를 무효로 만들지 않게 하려는 것이다.
COPY contracts/fixtures /build/contracts/fixtures
# quvi-data 에서 옮겨 온 것이 원본과 같은 글인지 보는 시험들이 quvi-data 의 소스·seed 를 읽는다(테스트 전용, 같은 상대 위치).
# 읽는 파일마다 COPY 를 더하면 새 시험이 늘 때마다 이미지 빌드에서만 깨진다 — src/main 을 통째로 둔다.
COPY quvi-data/src/main /build/quvi-data/src/main
# 기본 규칙의 사례 모음 — Java 사본과 데스크톱 앱의 사본이 같은 판정을 내는지 두 시험이 이 한 파일로 본다(테스트 전용, 같은 상대 위치).
# 사본을 test resource 로 두지 않는 것은 두 벌이 어긋날 자리를 하나 더 만들지 않으려는 것이다.
COPY quvi-desktop/contracts/fixtures/command-rules.cases.json /build/quvi-desktop/contracts/fixtures/command-rules.cases.json
# 시험이 quring 의 compose 가 옛 env 이름을 받는지 읽는다(테스트 전용, 같은 상대 위치).
COPY docker-compose.quring.yml /build/docker-compose.quring.yml
# 공유 _kit/ — pom 이 ../apps/_kit 으로 읽어 jar 에 넣는다(보고서를 옮긴 앱의 번들에 들어간다).
COPY apps/_kit /build/apps/_kit
# 합성 보고서를 옮기는 시험이 읽는 예제(테스트 전용, 같은 상대 위치).
COPY apps/_test/fixtures /build/apps/_test/fixtures
# 표준 샌드박스 이미지가 JVM·Go 도구를 굽지 않는지 보는 시험이 읽는다(테스트 전용, 모듈 안의 같은 상대 위치).
COPY quvi-agent/sandbox/Dockerfile ./sandbox/Dockerfile
COPY quvi-agent/orchestrator/Dockerfile ./orchestrator/Dockerfile
# 샌드박스의 `ssh` 가 문·서비스·대기열을 거쳐 돌아오는지 보는 시험이 그 스크립트를 띄운다(테스트 전용, node 가 있을 때만 돈다).
COPY quvi-agent/sandbox/remote-shim ./sandbox/remote-shim
COPY quvi-agent/src ./src

FROM sources AS compile
RUN mvn test-compile -B

# Stage 3: 유닛 테스트 — failure.ignore 로 돌려 테스트가 깨져도 이 스테이지는 성공하고 리포트가 남는다.
#   판정은 STATUS 한 줄이다: build 스테이지가 ok 가 아니면 멈추고, CI 는 test-report 로 리포트를 꺼내 요약·판정한다.
#   TEST_PART=k/n 은 시험 클래스를 이름순으로 늘어놓고 n 개마다 k 번째 것만 돌린다 — n 번에 걸쳐 모든 클래스가 꼭 한 번씩 돈다(CI 의 이미지 빌드가
#   작업 n 개로 나눠 돌린다). 비면 전부 돈다. 이름 모양은 surefire 의 기본 넷이고, 몫이 비면 실패한다.
FROM compile AS test
ARG TEST_PART=
RUN PART_FLAG= \
    && if [ -n "$TEST_PART" ]; then \
         (cd src/test/java && find . \( -name 'Test*.java' -o -name '*Test.java' -o -name '*Tests.java' -o -name '*TestCase.java' \)) \
           | sed 's|^\./||' | LC_ALL=C sort | awk -v k="${TEST_PART%/*}" -v n="${TEST_PART#*/}" 'NR % n == k % n' > /tmp/test-part \
         && test -s /tmp/test-part && PART_FLAG=-Dsurefire.includesFile=/tmp/test-part; \
       fi \
    && mvn test -B -Dmaven.test.failure.ignore=true $PART_FLAG \
    && if grep -h '<testsuite ' target/surefire-reports/TEST-*.xml | grep -qE ' (errors|failures)="[1-9]'; \
       then echo failed; else echo ok; fi > target/surefire-reports/STATUS

# 리포트만 담은 빈 이미지 — `--target test-report --output type=local,dest=<dir>` 로 꺼낸다.
FROM scratch AS test-report
COPY --from=test /build/app/target/surefire-reports/ /

# PR check 의 lock 검사만 쓴다 — fix 를 되돌린 src 로 새 `Rule:` test 만 돌린다(script/check_lock_revert.py).
FROM compile AS lock-check
ARG LOCK_TESTS=
RUN mvn test -B -Dtest="$LOCK_TESTS" -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true

FROM scratch AS lock-check-report
COPY --from=lock-check /build/app/target/surefire-reports/ /

# Stage 4: 패키징 — 시험을 기다리지 않는 jar 다. 시험을 통과했는지는 아래 `build` 가 본다.
FROM compile AS jar
# 빌드 정보에 이 빌드가 나온 자리 — CI 만 넘긴다(build-images.yml·release.yml 의 STAMP_ARGS). 커밋이 박히지 않은 빌드는 License 없이도
# 서비스하는 개발 빌드가 된다. 패키징 바로 앞에 둬서 값이 바뀌어도 컴파일·테스트 캐시는 산다.
ARG QUVI_COMMIT=
ARG QUVI_COMMIT_TIME=
RUN mvn package -B -DskipTests \
    ${QUVI_COMMIT:+-Dquvi.commit=$QUVI_COMMIT -Dquvi.commitTime=$QUVI_COMMIT_TIME}

# 시험 코드를 컴파일하지 않고 만드는 같은 jar — PR check 의 이미지 job 이 쓴다. 시험 코드는 곁의 job 이 컴파일하고 돌린다.
FROM sources AS jar-alone
RUN mvn package -B -Dmaven.test.skip=true

# 시험을 통과했을 때만 나오는 jar — 하나라도 깨졌으면 여기서 멈춘다.
FROM jar AS build
COPY --from=test /build/app/target/surefire-reports/STATUS /tmp/test-status
COPY --from=js-test-mark /js-test-ok /tmp/js-test-ok
RUN grep -qx ok /tmp/test-status || { echo "unit tests failed - see the test stage output above"; exit 1; }

FROM ${JAR_FROM} AS packaged

# Stage 5a: docker 클라이언트 — 이 이미지가 쓰는 것은 CLI 하나뿐이다(데몬·compose·buildx 는 안 든다). 정적 실행 파일이라 glibc 런타임에서도 돈다.
FROM ${BASE_REGISTRY}/docker:29-cli AS docker-cli

# Stage 5: 런타임
FROM ${BASE_REGISTRY}/eclipse-temurin:17-jre AS runtime

ARG APP_UID=1000
# 기반 이미지가 이미 그 uid 의 사용자(ubuntu)를 갖고 있다 — `useradd -o` 로 uid 를 겹쳐 만들면 uid 조회(getpwuid)는 먼저 나오는 ubuntu 를 돌려줘
# 프로세스의 HOME 이 /home/ubuntu 가 되고, ssh 는 $HOME 이 아니라 이 조회로 ~/.ssh 를 찾으므로 `ENV HOME` 만으로는 못 고친다. 자리를 비우고 만든다.
RUN existing="$(getent passwd ${APP_UID} | cut -d: -f1)"; \
    if [ -n "$existing" ]; then userdel -r "$existing"; fi; \
    useradd -u ${APP_UID} -m appuser

# 샌드박스가 다른 박스의 docker 에 있을 때 agent 는 `DOCKER_HOST=ssh://user@box` 로 거기에 닿는다(docs/spec/sandbox.md SBX-I13) — docker CLI 가
# `ssh` 를 불러 `docker system dial-stdio` 로 말하므로 둘 다 이미지에 있어야 한다. 키·known_hosts 는 이미지에 없다: 배포가 appuser 의 홈
# /home/appuser/.ssh 에 마운트한다(docs/cp_share/deployment.md).
# libexpat1: 바탕 이미지의 것이 아직 CVE-2026-154165 수정 전이라 여기서 올린다. 끝의 검사가 수정 전 버전이면 빌드를 멈춘다(#12642).
# Error-Mode=any: 저장소에 닿지 못하면 update 가 그 이유를 말하며 멈춘다 — 없으면 경고만 내고 이미 있는 옛 패키지로 넘어간다.
RUN apt-get -o APT::Update::Error-Mode=any update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openssh-client libexpat1 \
    && rm -rf /var/lib/apt/lists/* \
    && { v="$(dpkg-query -W -f='${Version}' libexpat1)"; dpkg --compare-versions "$v" ge 2.7.4-1ubuntu0.6 \
         || { echo "ERROR: libexpat1 $v is older than 2.7.4-1ubuntu0.6, the fix of CVE-2026-154165" >&2; exit 1; }; }
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
# 빌드가 그 자리에서 멈추게 — 실행 파일이 이 기반에서 안 돌면 배포 때가 아니라 CI 에서 안다.
RUN docker --version && ssh -V

WORKDIR /app
COPY --from=packaged /build/app/target/quvi-agent-*.jar app.jar
# 작업 공간과 계정 풀 자리를 이미지에 둔다 — 없는 경로에 붙은 named volume 은 root 소유로 생겨 appuser 가 쓰지 못한다
RUN mkdir -p /app/workspace /app/credentials && chown -R appuser:appuser /app
USER appuser
# 실행 시점의 값으로 확인한다 — 이름 조회(`getent passwd appuser`)는 uid 가 겹친 사용자를 못 잡는다. 이 단계는 USER appuser 의 프로세스로 돈다.
RUN test "$(id -un)" = appuser \
    && test "$HOME" = /home/appuser \
    && test "$(getent passwd "$(id -u)" | cut -d: -f6)" = /home/appuser \
    && ssh -G x | grep -i '^userknownhostsfile ' | grep -q ' /home/appuser/.ssh/known_hosts'

EXPOSE 8020

# 컨테이너 메모리 대비 max heap 비율(%). 나머지는 JVM 의 힙 밖과, 도는 대화마다 이 컨테이너에서 도는 docker·ssh 프로세스의 몫이다.
# 4G 한도에서 75 였을 때 힙 3.0G 에 그 둘(잰 값 0.74G·0.28G)이 더해져 커널이 JVM 을 죽였다(2026-12-29).
ENV JAVA_MAX_RAM_PERCENTAGE=60.0

# sh -c + exec: env var 확장하되 java 를 PID 1 로 유지(SIGTERM 전파 보존).
# `:-60.0` 은 compose 가 이 키를 빈 값으로 넘겨 ENV 를 가린 경우의 바닥 — 빈 문자열이면 JVM 이 아예 안 뜬다.
# EGRESS_INSECURE_TLS=true 면 hostname 검증도 끈다 — JDK 가 이 값을 한 번만 읽어 앱 안에서 켜면 늦을 수 있다(quvi-data/entrypoint.sh 와 같은 판정).
ENTRYPOINT ["sh", "-c", "TLS_OPTS=; \
  case ${EGRESS_INSECURE_TLS:-false} in [Tt][Rr][Uu][Ee]) TLS_OPTS=-Djdk.internal.httpclient.disableHostnameVerification=true;; esac; \
  exec java \
  -XX:MaxRAMPercentage=${JAVA_MAX_RAM_PERCENTAGE:-60.0} \
  -Djava.net.preferIPv4Stack=true \
  ${TLS_OPTS} \
  -jar app.jar"]
