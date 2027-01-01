# ============================================================
# quring-web 런타임 컨테이너 — 빌드 컨텍스트는 저장소 루트(`.`)이고 자기 디렉토리(pom.xml·src·frontend)와 앱 번들(`apps/`)·화면 테스트용 계약 예제(`contracts/fixtures`)만 COPY 한다
# 화면 번들(Vite)은 Node 스테이지에서 만들어 jar 의 static/ 으로 들어간다 — 런타임 이미지에는 Node 가 없다.
# ============================================================

# Where the base images come from. Empty - the default, and every build outside CI - is Docker Hub. CI passes the mirror
# of .github/base-images.txt (ghcr.io/daquv-core/mirror) when it has all of them, so a Docker Hub outage or rate limit
# stops no commit. Keep the tags below in step with that file.
ARG BASE_REGISTRY=docker.io/library

# Stage 1: 화면 번들 (Vite + React + TypeScript → dist) — web_quvi 의 frontend-build 와 같은 베이스·같은 `npm ci`
FROM ${BASE_REGISTRY}/node:20-alpine AS frontend-build
WORKDIR /build
COPY quvi-web/frontend/package.json quvi-web/frontend/package-lock.json ./
RUN npm ci
COPY quvi-web/frontend/index.html quvi-web/frontend/tsconfig.json quvi-web/frontend/vite.config.ts ./
COPY quvi-web/frontend/src ./src
# Canvas 가 초안에 심는 제품 파일 — ../../apps/_kit, 저장소와 같은 상대 위치.
COPY apps/_kit/draft-host.js apps/_kit/report-kit.js apps/_kit/report-kit-words.js apps/_kit/page-files.js apps/_kit/page-pdf.js apps/_kit/report-layout.js apps/_kit/report-actions.js apps/_kit/report-actions.css apps/_kit/tokens.css /apps/_kit/
# 카드 안의 화면에 심는 읽기 스크립트와, 콘솔도 스스로 돌리는 찾기 스크립트 — ../src, 저장소와 같은 상대 위치.
COPY quvi-web/src/main/resources/apps-reader/reader.js quvi-web/src/main/resources/apps-reader/finder.js /src/main/resources/apps-reader/
RUN npm run build

# 브라우저 없이 도는 화면 테스트(vitest)와 제품이 싣는 앱 번들의 테스트(apps/_test, node 내장 test runner — 의존성 없음) —
# 빨간불이면 이 스테이지가 실패하고, `build` 가 이 스테이지의 표지를 받으므로 PR check·deploy 의 `--target build` 가 그 자리에서
# 멈춘다. build-images.yml 은 이 이름(js-test)의 스테이지를 찾아 따로 한 번 돌린다.
FROM frontend-build AS js-test
# 계약 예제 — 테스트가 ../../contracts/fixtures 를 읽는다(저장소와 같은 상대 위치). 운영 번들·이미지에는 들어가지 않는다.
COPY contracts/fixtures/valid /contracts/fixtures/valid
COPY contracts/fixtures/stream /contracts/fixtures/stream
COPY contracts/fixtures/app-icons.json /contracts/fixtures/app-icons.json
# quvi-data 의 원본과 같은지 보는 앱 테스트가 읽는 파일 — ../../quvi-data, 저장소와 같은 상대 위치. 읽는 파일마다 한 줄이다.
COPY quvi-data/src/main/java/com/daquv/quvi/dto/suggestion/Suggestion.java /quvi-data/src/main/java/com/daquv/quvi/dto/suggestion/Suggestion.java
COPY quvi-data/src/main/java/com/daquv/quvi/service/mcp/McpServerJson.java /quvi-data/src/main/java/com/daquv/quvi/service/mcp/McpServerJson.java
COPY quvi-data/src/main/resources/seed/tools.yaml /quvi-data/src/main/resources/seed/tools.yaml
COPY quvi-data/src/main/resources/mcp/ui/shaped-sql.html /quvi-data/src/main/resources/mcp/ui/shaped-sql.html
COPY quvi-data/src/main/resources/mcp/ui/table-preview.html /quvi-data/src/main/resources/mcp/ui/table-preview.html
COPY quvi-data/src/main/resources/report-html/report-kit.js /quvi-data/src/main/resources/report-html/report-kit.js
COPY quvi-agent/src/main/resources/prompts/voice.prompt /quvi-agent/src/main/resources/prompts/voice.prompt
COPY quvi-agent/src/main/resources/words /quvi-agent/src/main/resources/words
# 화면 언어의 목록이 같은지 보는 테스트가 읽는 파일 — ../src, 저장소와 같은 상대 위치.
COPY quvi-web/src/main/java/com/daquv/quviweb/apps/FirstPaintFilter.java /src/main/java/com/daquv/quviweb/apps/FirstPaintFilter.java
# 서버 화면이 데스크톱 앱에 넘기는 색 토큰·작업 공간 멤버가 앱의 계약과 같은지 보는 테스트가 읽는 파일 — ../../quvi-desktop.
COPY quvi-desktop/contracts/src/native.ts /quvi-desktop/contracts/src/native.ts
COPY apps /apps
# vitest starts a worker for every core it sees, and a build container sees all of the machine's, which other builds are using too. Some 45 at
# once took turns on far fewer cores, and tests that take 1 to 3 s alone ran past their 20 s.
RUN npm test -- --maxWorkers=16 && npm --prefix /apps test && touch /js-test-ok

# Stage 2: 의존성 다운로드 (air-gap .m2 추출 대상)
FROM ${BASE_REGISTRY}/maven:3.10-eclipse-temurin-17 AS deps
WORKDIR /build/app
# CI only: the runner box's read-only Maven cache (control-plane adr/b7lsfz). Empty - the default, and every build
# outside CI - leaves Maven on the repositories the pom names. This writes Maven's GLOBAL settings, not ~/.m2, so the
# air-gap .m2 that script/deploy/extract-m2.sh takes from this stage never carries it, and the runtime stage does not inherit it.
ARG MAVEN_MIRROR=
RUN if [ -n "$MAVEN_MIRROR" ]; then printf '%s\n' '<settings><mirrors>' \
      "<mirror><id>ci-central</id><mirrorOf>central</mirrorOf><url>$MAVEN_MIRROR/central</url></mirror>" \
      '</mirrors></settings>' > "$MAVEN_HOME/conf/settings.xml"; fi
COPY quvi-web/pom.xml .
# go-offline 만으로는 폐쇄망 .m2 가 못 된다(두 군데가 비다):
#  - 이 pom 이 덮어쓴 BOM 버전(jackson·tomcat·logback)의 전이 jar 를 덮어쓰기 전 버전으로 받고 덮어쓴 버전은 받지 않는다 → resolve 가 실제 의존 그래프를 받는다.
#  - surefire 는 test provider 를 테스트 실행 때 따로 받는다 → 같은 버전을 직접 받는다.
RUN mvn dependency:go-offline dependency:resolve -B \
    && mvn dependency:get -B -q -Dartifact=org.apache.maven.surefire:surefire-junit-platform:$(mvn help:evaluate -B -q -DforceStdout -Dexpression=maven-surefire-plugin.version)

# Stage 3: 컴파일 — compile·test·build 를 갈라 둔 것은 CI 가 단계마다 스텝·소요 시간을 따로 보이게 하려는 것이다.
#   `--target build` 는 여전히 "컴파일 + 유닛 테스트 통과 + jar" 다(PR check 가 그대로 쓴다).
FROM deps AS compile
# 화면은 위 스테이지가 이미 빌드했다 — pom 의 npm 실행은 건너뛰고(frontend.skip) 그 dist 를 pom 이 읽는 자리에 둔다.
COPY --from=frontend-build /build/dist ./frontend/dist
# jar 가 앱에 내는 제품 글꼴과 라이선스(pom 의 apps-fonts) — 화면 번들(dist)과 별개로 소스의 vendor 에서 읽는다.
COPY quvi-web/frontend/src/vendor/shared-css/vendor/pretendard ./frontend/src/vendor/shared-css/vendor/pretendard
COPY quvi-web/frontend/src/vendor/shared-css/vendor/jetbrains-mono ./frontend/src/vendor/shared-css/vendor/jetbrains-mono
# 앱 번들 — pom 이 ../apps 로 읽는 자리(/build/apps)
COPY apps /build/apps
COPY quvi-web/src ./src
RUN mvn test-compile -B -Dfrontend.skip=true

# Stage 4: 유닛 테스트 — failure.ignore 로 돌려 테스트가 깨져도 이 스테이지는 성공하고 리포트가 남는다.
#   판정은 STATUS 한 줄이다: build 스테이지가 ok 가 아니면 멈추고, CI 는 test-report 로 리포트를 꺼내 요약·판정한다.
FROM compile AS test
RUN mvn test -B -Dfrontend.skip=true -Dmaven.test.failure.ignore=true \
    && if grep -h '<testsuite ' target/surefire-reports/TEST-*.xml | grep -qE ' (errors|failures)="[1-9]'; \
       then echo failed; else echo ok; fi > target/surefire-reports/STATUS

# 리포트만 담은 빈 이미지 — `--target test-report --output type=local,dest=<dir>` 로 꺼낸다.
FROM scratch AS test-report
COPY --from=test /build/app/target/surefire-reports/ /

# PR check 의 lock 검사만 쓴다 — fix 를 되돌린 src 로 새 `Rule:` test 만 돌린다(script/check_lock_revert.py).
FROM compile AS lock-check
ARG LOCK_TESTS=
RUN mvn test -B -Dfrontend.skip=true -Dtest="$LOCK_TESTS" -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true

FROM scratch AS lock-check-report
COPY --from=lock-check /build/app/target/surefire-reports/ /

# Stage 5: 패키징 — 테스트가 통과했을 때만 jar 를 만든다(테스트는 위에서 이미 돌았으므로 건너뛴다).
FROM compile AS build
COPY --from=test /build/app/target/surefire-reports/STATUS /tmp/test-status
COPY --from=js-test /js-test-ok /tmp/js-test-ok
RUN grep -qx ok /tmp/test-status || { echo "unit tests failed - see the test stage output above"; exit 1; }
RUN mvn package -B -DskipTests -Dfrontend.skip=true

# Stage 6: 런타임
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
COPY --from=build /build/app/target/quvi-web-*.jar app.jar
RUN chown -R appuser:appuser /app
USER appuser

EXPOSE 8030

# 컨테이너 메모리 대비 max heap 비율(%) — web_quvi 와 같은 값. 이 컨테이너는 힙 말고 큰 native 사용처가 없다.
ENV JAVA_MAX_RAM_PERCENTAGE=75.0

# sh -c + exec: env var 확장하되 java 를 PID 1 로 유지(SIGTERM 전파 보존).
# `:-75.0` 은 compose 가 이 키를 빈 값으로 넘겨 ENV 를 가린 경우의 바닥 — 빈 문자열이면 JVM 이 아예 안 뜬다.
ENTRYPOINT ["sh", "-c", "exec java \
  -XX:MaxRAMPercentage=${JAVA_MAX_RAM_PERCENTAGE:-75.0} \
  -Djava.net.preferIPv4Stack=true \
  -jar app.jar"]
