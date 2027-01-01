# 자기 도구를 쓰는 오케스트레이터(Claude Code·Codex)가 일하는 컨테이너의 이미지 — 표준 샌드박스 이미지(quvi-agent/sandbox)와 따로다(SBX-I15).
# 표준 이미지가 가진 도구(셸·python3·문서 변환·코드 작업의 도구·원격 서버의 명령·PC 경유 프록시) 위에 node, Claude 사이드카(dist 와 의존성), Codex 를 얹는다. 컨테이너는 벽 안에서 돌고(SBX-I3)
# 모델 제공자에는 배포가 이름 준 프록시로만 닿는다(SBX-I14) — 그래서 이미지는 실행 때 아무것도 내려받지 않는다.
# 빌드 컨텍스트는 저장소 루트(`.`)다.

ARG BASE_REGISTRY=docker.io/library

# node 의 실행 파일 — ubuntu 에 NodeSource 를 얹지 않고 공식 node 이미지에서 가져온다(glibc 버전이 낮은 쪽이 높은 쪽 위에서 돈다).
FROM ${BASE_REGISTRY}/node:20-bookworm-slim AS node

# 사이드카의 TypeScript 빌드 — 시험은 quring-agent 이미지의 js-test 단계가 이미 한다.
FROM node AS sidecar
WORKDIR /sidecar
COPY quvi-agent/sidecar/claude/package.json quvi-agent/sidecar/claude/package-lock.json ./
RUN npm ci
COPY quvi-agent/sidecar/claude/tsconfig.json quvi-agent/sidecar/claude/tsconfig.build.json ./
COPY quvi-agent/sidecar/claude/src ./src
RUN npm run build && npm prune --omit=dev

FROM ubuntu:24.04

# 표준 샌드박스 이미지와 같은 도구 — 문서 변환(python3·unzip·zip·poppler·LibreOffice 와 한글 글꼴)과 코드 작업(git·ripgrep·jq·curl·컴파일러·
# python venv). 표준 이미지에 도구를 더하면 여기에도 더한다: 모델의 셸은 어느 오케스트레이터에서나 같은 것을 만난다(SBX-I15).
# 끝의 검사: 수정 전 libexpat1(CVE-2026-154165)이면 빌드를 멈춘다 — 이 층은 빌드 캐시에서 다시 쓰여 옛 패키지가 남을 수 있다(#12642).
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      python3 unzip zip poppler-utils ca-certificates git \
      ripgrep jq curl build-essential python3-venv python3-pip \
      libreoffice-writer-nogui libreoffice-impress-nogui libreoffice-calc-nogui fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/* \
    && dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libexpat1)" ge 2.6.1-2ubuntu0.10

COPY quvi-agent/sandbox/fonts /opt/quring-fonts
RUN sh /opt/quring-fonts/install.sh

COPY quvi-agent/sandbox/doc2md /usr/local/bin/doc2md
# PC 경유 네트워크의 로컬 프록시(SBX-I14) — 아래 ENV 가 이 이미지에 프록시가 있다고 말한다: Claude 사이드카와 codex 가 그것을 보고 쓴다.
COPY quvi-agent/sandbox/quring-net-proxy /usr/local/bin/quring-net-proxy
RUN chmod 0755 /usr/local/bin/doc2md /usr/local/bin/quring-net-proxy
ENV QUVI_NET_PROXY=http://127.0.0.1:18480

# push 는 remote 와 공통 커밋을 협상해 바뀐 만큼만 보낸다.
RUN git config --system push.negotiate true

# 메모리 상한에서 모델의 명령이 Claude Code 보다 먼저 죽게 한다 — Claude 사이드카가 이 이름을 보고 쓴다.
COPY quvi-agent/orchestrator/quring-command /usr/local/bin/quring-command
RUN chmod 0755 /usr/local/bin/quring-command
ENV QUVI_COMMAND_PREFIX=/usr/local/bin/quring-command

COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx

# 대화의 원격 서버에 쓰는 quring 자신의 `ssh`·`scp`·`secret`(SBX-I18) — 표준 이미지와 같은 파일이다. OpenSSH 는 없다.
COPY quvi-agent/sandbox/remote-shim/remote.mjs quvi-agent/sandbox/remote-shim/ssh.mjs \
     quvi-agent/sandbox/remote-shim/scp.mjs quvi-agent/sandbox/remote-shim/secret.mjs \
     quvi-agent/sandbox/remote-shim/words.json /opt/remote-shim/
# 셋의 첫 줄은 `/usr/bin/node` 를 부른다(표준 이미지의 node 자리) — 이 이미지의 node 는 /usr/local/bin 에 있어 그 자리에도 둔다.
RUN ln -s /usr/local/bin/node /usr/bin/node \
    && chmod 0755 /opt/remote-shim /opt/remote-shim/*.mjs \
    && test ! -e /usr/bin/ssh && test ! -e /usr/bin/scp \
    && ln -s /opt/remote-shim/ssh.mjs /usr/local/bin/ssh && ln -s /opt/remote-shim/scp.mjs /usr/local/bin/scp \
    && ln -s /opt/remote-shim/secret.mjs /usr/local/bin/secret

# Claude 사이드카 — Claude CLI 는 SDK 가 플랫폼별 패키지로 함께 싣는다(node_modules).
COPY --from=sidecar /sidecar/dist /opt/quring/sidecar/claude/dist
COPY --from=sidecar /sidecar/node_modules /opt/quring/sidecar/claude/node_modules
COPY --from=sidecar /sidecar/package.json /opt/quring/sidecar/claude/package.json

# Codex — app-server 를 표준입출력으로 말한다. 버전은 빌드 인자로 고정한다.
ARG CODEX_VERSION=0.179.0
RUN npm install -g "@openai/codex@${CODEX_VERSION}" && npm cache clean --force \
    && mv /usr/local/bin/codex /usr/local/bin/codex-cli
COPY quvi-agent/orchestrator/codex /usr/local/bin/codex
RUN chmod 0755 /usr/local/bin/codex && codex --version
# 어댑터가 Codex 자신의 도구를 끄는 설정 이름(CodexConfig) — 버전을 올려 이름이 사라지면 여기서 멈춘다. 모르는 이름을 app-server 는 말없이 넘긴다.
RUN CODEX_HOME="$(mktemp -d)" codex -c 'web_search="disabled"' -c agents.enabled=false -c features.shell_tool=false \
    -c features.unified_exec=false -c features.multi_agent_v2=false features list > /dev/null

# 컨테이너는 작업 공간 디렉토리 소유자의 uid 로 뜨고(`docker run --user`) 루트는 읽기 전용이다 — 쓸 곳은 볼륨(/work)과 /tmp 뿐이다.
ENV HOME=/tmp
WORKDIR /work
# 표준 이미지와 같다 — 기다리기만 하고, 로컬 프록시가 죽으면 되살린다.
CMD ["sh", "-c", "(while true; do python3 /usr/local/bin/quring-net-proxy; sleep 1; done) & exec sleep infinity"]
