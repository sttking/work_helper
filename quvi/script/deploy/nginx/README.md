# 사이트별 nginx conf 보관소

**실제로 서빙 중인 conf 의 백업본**을 여기 모은다. 지금까지 nginx 설정은 각 호스트 로컬
(`/etc/nginx/conf.d/`, 배포 서버의 compose 디렉토리)에만 있어서 그 VM 이 날아가면 복구본이 없었다.

- **자사 환경(개발·테스트·데모 호스트)의 conf 만 둔다.** 고객 사이트 conf 는 이름·도메인이 고객을 가리키므로
  저장소에 넣지 않고 그 호스트에만 둔다. 한 빌드가 모든 고객에게 나가기 때문이다.
- **file 이름은 사이트 이름이다** — `<site>.conf`. 대상 서버에 가져갈 conf 를 이 이름으로 고른다.
  conf 에는 비밀이 없어 **커밋한다**. ignore 하면 백업 목적이 없다.
- **여기 있는 건 템플릿이 아니라 특정 호스트에서 실제로 돌던 실물이다.** web_quvi 앞단의 레퍼런스 템플릿
  `web_quvi/nginx/default.conf` 는 web_quvi 를 싣는 릴리스 라인의 저장소에 있다(`main` 에는 없다).
- **파일 헤더 주석에 어느 형태인지 적는다** — 호스트 nginx(`proxy_pass http://127.0.0.1:8010`)인지
  컨테이너 nginx(`proxy_pass http://web-quvi:8010`, `--profile with-nginx`)인지. 같은 도메인 이름으로
  두 형태가 존재할 수 있다.
- ⚠️ **자동 동기화 없다.** 호스트에서 conf 를 고쳤으면 여기에도 손으로 반영해야 한다.

## 배포

**반영 로직은 `../install_nginx_conf.sh` 하나뿐이다** — 대상 서버에서 실행되며, 컨테이너 재생성 없이
파일만 갈아끼우고 `nginx -s reload` 한다. 대상 경로는 그 서버에서 `docker inspect` 로 알아낸다(서버마다
compose 위치가 달라 가정하지 않는다). 백업 → `nginx -t` → 실패 시 자동 롤백.

⚠️ **무엇도 이 conf 와 스크립트를 실어 나르지 않는다.** tag Release asset 에 들어 있지 않으므로, 여기서 고친
사이트 conf 는 `install_nginx_conf.sh` 와 함께 Release asset 과 따로 손으로 대상 서버에 복사해야 반영된다.
대상 서버에서:

```bash
./install_nginx_conf.sh nginx/<site>.conf
```

## SSE transport 배포 (`QUVIBOT_TRANSPORT=sse`)

앱이 `X-Accel-Buffering: no` 를 보내 기본 `location /` 로도 대개 동작하지만, `/sse/` 전용 location 에서 명시적으로
끈다. 레퍼런스 conf 는 WS 기본 배포용이라 이 블록이 없다 — SSE 사이트 conf 에만 더한다.

```nginx
location /sse/ {
    proxy_pass http://web-quvi:8010;
    proxy_http_version 1.1;
    proxy_set_header Connection "";        # keep-alive (WS upgrade 아님)
    proxy_buffering off;                   # 핵심 — 이벤트 즉시 flush
    proxy_cache off;
    gzip off;
    proxy_read_timeout 3600s;              # 장수명 stream
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Request-Id $request_id;
    proxy_pass_header Set-Cookie;
}
```

버퍼링이 남아 있으면 화면은 "연결 중"에 머물고 어느 쪽에도 오류가 나지 않는다. web_quvi log 의
`콘솔 대화 화면 SSE conn 이벤트 미수신 통보` WARN 과 닫힘 log 의 `posts=0 framesWritten=N` 으로 확인한다.

## WebSocket 이 막힌 배포의 chat 질문 (HTTP `/api/chat`)

WebSocket 을 열 수 없는 화면은 질문을 HTTP 로 보내고, web_quvi 는 답을 기다리는 동안 응답에 줄을 흘린다
(`app.chat.http-keep-alive-ms`, 기본 20초). 앱이 `X-Accel-Buffering: no` 를 보내 기본 `location /` 로 동작한다.
nginx 앞에 다른 proxy·LB 가 있으면 그쪽도 이 응답을 버퍼링하지 않아야 하고(`proxy_pass_header X-Accel-Buffering`),
그 idle timeout 이 이 간격보다 길어야 한다. 버퍼링이 남아 있으면 줄이 답과 함께 몰려 도착해 앞단의 idle timeout 에서
답이 다시 끊긴다.
