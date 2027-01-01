# 0017. WebSocket frame 상한 — 버퍼 확대에서 발신측 절단 + 단일 1MB knob 으로 전환 — Decision Record

> Date: 2026-06-02
> 영향 도메인: web_transport(신규), web_integration, web_quvi, system/SERVER_SPEC_INTERNAL

## 1. 맥락 / Context

quvi 의 실시간 WS 채널은 frame 상한을 진다: 컨테이너가 수신 버퍼를 넘는 메시지를 받으면 메시지가
아니라 세션 전체를 1009("message too big")로 닫고, 그 결과 진행 중 agent 까지 협조적 취소된다(상세:
`docs/spec/web_transport.md` §1). 이 상한값이 어떻게 정해졌는지가 오래도록 yml 주석·git 이력에만
있었고, git 으로 재구성한 연대기는 "측정"이 아니라 "봉합"의 역사였다:

1. **~2026-05-15**: 기본값 1MB.
2. **2026-05-16** (`f7054acc2`): custom report 의 progress 메시지(section_patch outerHTML, 결과 HTML
   통째 inline)가 1MB 를 자주 초과 → 1009 close → 진행 카드/spotlight UX 가 사일런트하게 죽음.
   **16MB 로 상향**. 다음 날(`7cd58bd1e`) LRO inline 임계도 16MB 환경 기준으로 동조.
3. **2026-05-21** (`545979401`): chat_quvi → web_quvi 이관. 새 web_quvi 설정이 **1MB 로 회귀**.
   16MB 로 올렸던 이유가 이관을 넘어가지 못했다(의도 기록 없음 — 유실로 보인다).
4. **2026-06-02** (`8e3bc8e3b` "ws frame knob"): 본 결정. 버퍼를 키우는 대신 발신 측에서 자른다.

즉 이 결정 시점의 문제는 두 가지였다: (a) 16MB 상향의 동인이 된 "결과 HTML 을 progress 메시지에
inline" 구조가 ADR 0015(report view-spec on VFS)로 사라져, 큰 데이터 HTML 자체가 WS 에서 빠지고
있었다. (b) 버퍼를 키우는 방향은 동시 연결 수 × 버퍼 크기로 메모리 예산을 직접 부풀린다
(`system/SERVER_SPEC_INTERNAL.md` §3.6: WS 버퍼 1MB/연결 × R, proxy 이중 버퍼로 연결당 ≈2MB). 더
키우는 것은 멀티홉 양끝(quvi·web_quvi)을 같은 값으로 동조시켜야 하는 부담도 키운다.

## 2. 결정 / Decision

**frame 상한을 키우는 전략을 버리고, 발신 측에서 자르는 전략으로 전환한다.**

- 단일 knob `app.websocket.text-buffer-size` 를 **1MB(1,048,576)로 고정**하고, 모든 홉(quvi·web_quvi)이
  같은 값을 쓴다.
- 보내기 직전 choke point 에서 직렬화된 메시지가 `frame 상한 − 64KB` 를 넘으면 필드 단위로 잘라
  마커를 붙이는 발신측 절단(`LargeFieldTruncator`)을 backstop 으로 둔다.
- WS 채널의 성격을 **진행상황/제어 평면**으로 못박는다 — consistency-critical 데이터(결과 행·최종
  artifact·tool result 전문)는 WS 가 아니라 HTTP lazy fetch / 영속 trace 로 흐른다.

버린 접근: **버퍼 확대(16MB 류)**. 데이터를 WS 에 실은 채로 한도만 키우는 방향은 메모리 예산을
연결 수에 비례해 부풀리고, "또 넘으면 또 키운다"는 회귀를 부른다.

## 3. 근거 / Why

이전 접근(16MB)의 탄생 맥락과 부등호가 뒤집힌 맥락:

- **16MB 가 옳았던 시절**: 결과 HTML 을 progress 메시지에 통째 inline 하던 구조에서는, 큰 보고서가
  진행 메시지 자체를 1MB 초과로 만들었다. 그 시점엔 버퍼를 키우는 게 UX 를 살리는 최단 경로였다.
- **부등호가 뒤집힌 맥락**: ADR 0015 로 report 가 VFS 기반이 되면서 inline data HTML 이 사라졌고,
  `nl2sql_runtime.md` I5(lazy resultRef)·`custom_report.md` I9(lazy dataset)로 데이터 평면이 이미 WS
  밖으로 나갔다. 큰 데이터가 WS 에 실릴 이유가 사라지자, 큰 버퍼의 정당성도 함께 사라졌다. 남은 건
  "데이터는 HTTP, WS 는 진행 상황"이라는 구조이고, 이 구조에선 1MB 면 충분하며 절단은 비정상 케이스의
  최후 방어선이면 된다.

값과 여유의 적정성은 사후 실측으로 확인됐다(throwaway boundary 테스트, PR 미포함):
측정 단위는 char(UTF-16)로 컨테이너와 절단기가 일치했고(한국어 3배 byte 우려는 미발생), 64KB 여유는
최악 6배 JSON escaping 에도 약 99k char 헤드룸으로 충분했다. 1MB 는 측정으로 *고른* 값은 아니지만,
측정이 그 정합성을 *반증하지 못했고* 데이터 평면 분리가 그 정합을 구조적으로 받쳐준다.

## 4. 함의 / Consequences

각 도메인은 자기 invariant 를 자기 본문에 정착시키고, 본 ADR 은 결과를 cross-reference 로 묶는다.

- **`web_transport.md`** (신규) — frame 상한의 동일값 규약(I1), char 단위(I2), WS=제어 평면·데이터
  off-WS(I3), preview 표면 비정본성(I3a), 발신측 절단=backstop+위반신호(I4), TUI 무절단 비대칭을
  정착. 본 ADR 의 결정이 만든 현재형 invariant 의 거처.
- **`web_integration.md` / `web_quvi.md`** — 두 §6 이 "transport 영역"으로 밀어낸 frame/절단 주제의
  수신처가 `web_transport.md` 임을 cross-link.
- **`system/SERVER_SPEC_INTERNAL.md`** §3.6 — WS 버퍼 1MB/연결 × R 메모리 예산이 frame 상한값과
  연동됨을 `web_transport.md` 로 cross-ref(값 변경 시 사이징 함수임을 명시).

구현됨 / 재검증 대상:

- **절단 가시성 — 구현됨**. 정책(절단 = I3 위반 신호, 조용히 삼키지 않음)은 본 ADR(D1-a)+I4 로
  결정됐고, surfacing 도 구현됐다: 모든 절단 경로가 envelope `truncated:true` typed flag 를 달고
  (`capJsonToFrame` + `ServerToClient.ToolEnd.truncated`), chat 은 "일부 생략됨" toast·QuviBot 콘솔은
  tool entry 배지로 표시하며, 누락돼 있던 quvibot 절단 `log.warn` 도 추가됐다. 운영 메트릭 격상은
  **미채택**(커스텀 메트릭 인프라 부재 — 보수적 의존성 정책; log.warn 파리티로 대체). 정본은
  `web_transport.md` I3a 로 안전하고, 가시화 invariant 는 I4 가 소유한다.
- **char 단위 가정의 스택 의존**: Tomcat 양끝 char-버퍼에 의존 — byte-기준 스택으로 교체 시 I2 재검증
  필요.

## 5. 의도된 비대칭 / 예외

- **TUI 채널 무절단**: 같은 QuviBot wire 가 TUI 에서는 Unix domain socket 을 타며 frame 상한·절단이
  없다. 절단은 wire protocol 이 아니라 WS transport 의 속성 — `web_transport.md` §5.

## Appendix

### Changelog
- **2026-06-18** — 영구 EK(quvibot/Alchemist) 첨부를 **off-WS HTTP 스테이징**으로 전환해 본 ADR 의
  "데이터는 HTTP, WS 는 제어 평면" 결정을 재확인. 직전 PR(#718)이 EK 첨부를 base64 로 WS 에 인라인하며
  frame knob 을 1MB→16MB 로 키웠던 것(본 ADR §2 가 버린 "버퍼 확대" 회귀)을 환원: 첨부는 web_quvi→quvi
  `POST /internal/quvibot/attachments`(`QuviBotAttachmentStagingService`)로 빠지고 WS 엔 handle 만 실려
  frame knob 이 **1MB 로 복귀**. 첨부 크기 한도는 frame 이 아니라 `quvi.ek.max-upload-bytes` 게이트가
  소유(`knowledge.md` §3, `docs/deployment.md` EK 절).
- **2026-06-12** — 신규 작성(backfill). 2026-06-02 의 전략 반전 결정을 실측 검증과 함께
  ADR 로 정착. Date 는 실제 결정 시점(2026-06-02)을 기록(ADR 번호는 인용 핸들).
- **2026-06-12** — §4 후속 항목 "절단 가시성" 을 구현 완료로 갱신(typed `truncated` flag + chat toast /
  quvibot 배지 + log.warn 파리티; 운영 메트릭 격상은 미채택).
- **2026-06-12** — `web_transport.md` write-spec 격리 패스에 맞춰 §4 가시성 cross-ref 정정(삭제된
  Appendix "구현됨" → I4/I3a 직접 참조).
