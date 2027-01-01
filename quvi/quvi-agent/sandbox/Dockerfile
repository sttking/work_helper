# 샌드박스 단계 1(컨테이너)의 이미지 — 대화마다 하나 뜨는 컨테이너가 쓰는 최소 런타임: 셸·python3·문서 변환 도구뿐이다.
# 네트워크 없이(또는 배포가 이름 준 네트워크뿐으로) 읽기 전용 루트로 돌고 작업 공간 볼륨만 마운트된다(docs/spec/sandbox.md SBX-I3) — 그래서 이미지는
# 실행 때 아무것도 내려받지 않고, 늘 대기만 한다. 일은 agent 의 `docker exec` 가 한다.
FROM ubuntu:24.04

# python3: 표준 라이브러리만(doc2md 와 분석 스크립트). unzip·zip: 묶음 파일. poppler-utils: pdftotext·pdftoppm.
# LibreOffice(GUI 없음): docx·pptx·xlsx 를 pdf 로 바꾼다 — `soffice --headless --convert-to pdf`. fonts-noto-cjk 는 한글 문서가
# 네모로 깨지지 않게 하고, 문서가 흔히 부르는 글꼴은 아래 fonts/ 가 담는다. 고객이 산 글꼴은 이 이미지에 파일을 더한 이미지로 넣는다(SBX-I21).
# 끝의 검사: 수정 전 libexpat1(CVE-2026-154165)이면 빌드를 멈춘다 — 이 층은 빌드 캐시에서 다시 쓰여 옛 패키지가 남을 수 있다(#12642).
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      python3 unzip zip poppler-utils \
      libreoffice-writer-nogui libreoffice-impress-nogui libreoffice-calc-nogui fonts-noto-cjk \
    && rm -rf /var/lib/apt/lists/* \
    && dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libexpat1)" ge 2.6.1-2ubuntu0.10

# 코드 작업 — git, ripgrep, jq, curl, 컴파일러(build-essential), python venv, node·npm. 이 컨테이너는 네트워크가 없어(또는 배포가 이름 준 네트워크뿐이라)
# 안에서 내려받는 것은 패키지 미러(QUVI_AGENT_SANDBOX_PACKAGE_MIRROR)를 거치는 것뿐이다 — 이미지는 도구만 굽는다.
# 언어 도구체인(JDK·Maven·Go 등)은 여기 없다 — 배포자가 만든 이미지를 샌드박스 프로필로 등록해 대화가 고른다(docs/spec/sandbox.md SBX-I15).
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      ca-certificates git ripgrep jq curl build-essential python3-venv python3-pip nodejs npm \
    && rm -rf /var/lib/apt/lists/*

COPY fonts /opt/quring-fonts
RUN sh /opt/quring-fonts/install.sh

# push 는 remote 와 공통 커밋을 협상해 바뀐 만큼만 보낸다 — 큰 tree 가 통째로 나가지 않게.
RUN git config --system push.negotiate true

# 한글 문서(.hwp)를 WriteFile 이 고칠 수 있는 .hwpx 로 바꾼다. 화면이 한글 문서를 그리는 것과 같은 라이브러리·같은 버전이다(quvi-web/frontend/package.json).
RUN mkdir -p /opt/rhwp && cd /tmp && npm pack --silent @rhwp/core@0.8.7 \
    && echo "30e8a17400583570afec9169baeef3f0785e023e2a51344ed44eb8539a60e6a6  rhwp-core-0.8.7.tgz" | sha256sum -c - \
    && tar -xzf rhwp-core-0.8.7.tgz -C /opt/rhwp --strip-components=1 && rm -rf rhwp-core-0.8.7.tgz .npm
COPY hwp2hwpx.mjs /opt/rhwp/hwp2hwpx.mjs
RUN chmod -R a+rX /opt/rhwp && chmod 0755 /opt/rhwp/hwp2hwpx.mjs && ln -s /opt/rhwp/hwp2hwpx.mjs /usr/local/bin/hwp2hwpx

# 아이폰의 사진(.heic)을 .png 로 바꾼다. 화면이 그것을 그리는 것과 같은 라이브러리·같은 버전이다(quvi-web/frontend/package.json).
RUN mkdir -p /opt/libheif && cd /tmp && npm pack --silent libheif-js@1.23.7 \
    && echo "58c805ba246597339c3d2bc11a3d76884d1c6bb0d483dbb996d003204d763d1a  libheif-js-1.23.7.tgz" | sha256sum -c - \
    && tar -xzf libheif-js-1.23.7.tgz -C /opt/libheif --strip-components=1 && rm -rf libheif-js-1.23.7.tgz .npm
COPY heic2png.mjs /opt/libheif/heic2png.mjs
RUN chmod -R a+rX /opt/libheif && chmod 0755 /opt/libheif/heic2png.mjs && ln -s /opt/libheif/heic2png.mjs /usr/local/bin/heic2png

COPY doc2md /usr/local/bin/doc2md
# PC 경유 네트워크의 로컬 프록시(SBX-I14) — 환경에 문의 주소와 토큰이 있을 때만 일을 한다. 없으면 모든 연결이 직접 나간다.
COPY quring-net-proxy /usr/local/bin/quring-net-proxy
RUN chmod 0755 /usr/local/bin/doc2md /usr/local/bin/quring-net-proxy

# 대화의 원격 서버에 쓰는 quring 자신의 `ssh`·`scp`·`secret`(docs/spec/sandbox.md SBX-I18, remote_dirs.md RD-C2·RD-C3) — OpenSSH 가 아니다:
# 명령 하나가 원격 호출의 문(QUVI_REMOTE_URL)에 대화의 값(QUVI_REMOTE_TOKEN)으로 묻는 PC call 하나이고, 대화를 만든 사람의 데스크톱 앱이 돌린다.
# 이 이미지에는 OpenSSH 클라이언트가 없다(git 은 그것을 권할 뿐이고, 위의 apt 줄은 모두 권하는 것을 건너뛴다) — 그래서 PATH 의 ssh·scp 는 이것들이다.
COPY remote-shim/remote.mjs remote-shim/ssh.mjs remote-shim/scp.mjs remote-shim/secret.mjs remote-shim/words.json /opt/remote-shim/
RUN chmod 0755 /opt/remote-shim /opt/remote-shim/*.mjs \
    && test ! -e /usr/bin/ssh && test ! -e /usr/bin/scp \
    && ln -s /opt/remote-shim/ssh.mjs /usr/local/bin/ssh && ln -s /opt/remote-shim/scp.mjs /usr/local/bin/scp \
    && ln -s /opt/remote-shim/secret.mjs /usr/local/bin/secret

# 컨테이너는 작업 공간 디렉토리 소유자의 uid 로 뜨고(`docker run --user`) 루트는 읽기 전용이다 — HOME 은 쓰기 가능한 /tmp 로 준다.
ENV HOME=/tmp
WORKDIR /work

# `docker run --init` 이 좀비를 거둔다. 이 컨테이너는 TERM 까지 기다리기만 하고, 로컬 프록시가 죽으면 되살린다(프록시 환경이 걸린 컨테이너는
# 프록시가 없으면 밖으로 나가는 모든 연결이 닫힌 포트로 간다).
CMD ["sh", "-c", "(while true; do python3 /usr/local/bin/quring-net-proxy; sleep 1; done) & exec sleep infinity"]
