# 0078. yaja 유사도 = wlgraph 승격(정식 명칭), plan 축 폐기 — Decision Record

> Date: 2026-08-06
> 영향 도메인: yaja_and_predict_timeout.md, mcp_client.md(I7 예외 소멸), custom_api.md(`/explain` = 소비자 없이 존치)
> 관계: ADR `0057-yaja-similarity-nonparametric-no-gpu-blobstore-ek-only` §2 가 명시적으로 남긴 유보 — **"둘 중 어느 쪽을 라이브로 올릴지는 이 결정이 정하지 않는다(벤치 비교 중)"** — 를 **닫는다**. ADR `0056-similarity-backend-by-endpoint-and-remote-serving` 의 엔드포인트-선택 구조는 **불변**이다(선택지가 둘에서 하나로 줄 뿐, 백엔드 교체 지점은 여전히 engine 이 `/similarity` 에 무엇을 마운트하느냐다).

## 1. 맥락 / Context

ADR 0056 이 후보 백엔드 둘(`wlkernel`·`patchcore`)을 engine 안에 엔드포인트로 공존시켰고, 0057 이 "둘 다 비파라미터·GPU 미채택"까지 확정한 뒤 남은 미결은 **하나**였다: 어느 쪽을 라이브로 올리나. 판정은 spec Q-027 의 벤치 하니스(quvi 소유, 모델과 무관한 자)로 두 엔드포인트를 같은 테스트 집합에 태워 비교하는 것으로 미뤄져 있었다.

두 후보는 **성능이 아니라 입력 요구**에서 비대칭이었다.

- `wlkernel` 은 물리 SQL 하나면 돌고, EXPLAIN plan 은 있으면 융합하고 없으면 AST 단독으로 판정한다 — 즉 **어느 배포에서나 선다**.
- `patchcore` 는 plan patch 의 memory bank 가 표현 자체라, **plan 이 없으면 판정을 아예 못 한다** — plan 이 안 되는 배포에서는 선택지가 아니다.

그리고 quvi 쪽에서 plan 은 싸지 않다. spec §6 이 이미 *"기능은 보유하되 기본은 쓰지 않는다"* 로 정착시켜 둔 상태였고, 그 이유가 그대로 비용이다 — 수집 가능 dialect 가 Oracle·PostgreSQL(+ CUSTOM gateway `/explain`)뿐이고, 권한·진단 테이블 존재·temp 공간에 의존하며, **Oracle 은 `EXPLAIN PLAN ... FOR` 가 `PLAN_TABLE` 에 INSERT 하는 구조라 수집 자체가 고객 DB write** 다(quvi 전체 read-only 의 유일한 예외로 spec §5 가 소유하고 있었다). 게다가 plan 은 켜고 끄는 스위치가 아니라 **배선**이다: 융합 표현에서는 질의와 pool 항목 중 한쪽에만 plan 이 실리면 겹치지 않는 성분이 노름만 키워 점수가 일제히 떨어지므로, 라이브 게이트가 싣는 연결에서는 야간 pool 적재도 함께 plan 을 채워야 한다.

벤치 결과 **두 후보의 근접 검색 품질에 의미 있는 차이가 없었다.** 같은 방향이 연구 hold-out 재측정에도 있었다 — `wlkernel` 은 AST 단독과 AST⊕plan 융합이 같은 수준(P@1 0.999 / MRR 0.999)이었다. 즉 plan 은 **비용은 확실하고 이득은 측정되지 않는 축**이다.

## 2. 결정 / Decision

- **`wlgraph` 를 라이브 판정 백엔드로 승격한다.** 종전 후보명 `wlkernel` 의 **정식 명칭은 `wlgraph`** 로 확정한다. 라이브 유사도 판정은 이것 하나다.
- **`patchcore` 는 승격하지 않는다.** 후보에서 내린다.
- **plan 축을 폐기한다.** `wlgraph` 는 **AST 단독**으로 고정하고(plan 융합 없음), quvi 의 EXPLAIN 수집 배선 전체 — 연결별 수집 모드 스위치, 권한 탐침, dialect 별 수집기, CUSTOM gateway `/explain` 매핑, pool 적재 시 plan 첨부, 벤치의 plan dump — 를 은퇴시킨다. 판정 입력에서 **`plan_rows` 라는 신호 축 자체가 사라진다.**
- **개명은 문서가 먼저, 코드가 뒤따른다.** 이 ADR 시점에 코드 식별자는 아직 `wlkernel`(engine 모듈 경로·백엔드 이름·`model_version` 문자열·라우터)이다. 문서(ADR·spec)는 `wlgraph` 를 정식 명칭으로 쓰고, 코드 개명과 `patchcore` 제거는 뒤따르는 별도 작업이다. **spec 은 코드 좌표를 적지 않으므로 이 과도기는 spec 에 나타나지 않는다** — 과도기의 유일한 기록이 이 문장이다.

**버린 접근**:

- **`patchcore` 승격** — 검색 품질 이득이 없는데 plan 을 *필수* 로 만든다. 그러면 plan 이 구조적으로 안 되는 배포에서 게이트가 아예 설 수 없고, Oracle 배포에서는 게이트를 켜는 것이 곧 고객 DB write 를 켜는 것이 된다.
- **둘 다 유지(선택은 배포가)** — 점수 스케일이 둘이면 연결별 threshold 도 둘이고, Q-027 배포 전 검증도 둘이며, 그 배포가 어느 쪽으로 판정 중인지가 운영 상태로 늘어난다. 이득이 측정되지 않은 선택지에 그 값을 계속 낼 이유가 없다.
- **plan 을 optional 로 남기기(있으면 융합, 없으면 AST)** — *"켜면 좋고 끄면 그만"이 아니다*. 혼재 가용성이 점수를 흔들기 때문에 라이브와 야간 pool 적재의 켜짐 조건을 맞춰야 하고, 결국 배포마다 다른 표현으로 판정하게 된다 — 배포 전 검증(Q-027)이 검증한 것과 배포에서 도는 것이 갈린다. **이 배선이 사라지는 것이 이 결정의 이득 본체**이므로 optional 로 남기면 이득이 남지 않는다.
- **이름을 `wlkernel` 로 두기** — 남는 것은 스코어러(WL kernel)가 아니라 표현(SQL 구조 그래프)이다. plan 융합이 빠지면서 이름이 가리키던 "fused kernel" 도 아니게 됐다.

## 3. 근거 / Why

- **부등호를 뒤집은 것은 "성능이 같다"는 측정 하나다.** 품질이 같으면 남는 비교축은 비용뿐이고, plan 은 순수 비용이다 — 권한 의존, dialect 의존, Oracle write 예외, 그리고 라이브·야간 양쪽을 맞춰야 하는 배선.
- **가장 값비싼 예외가 사라진다.** Oracle `PLAN_TABLE` write 는 "데이터 평면 밖 진단"이라는 설명으로 정당화되던 예외였다. 고객 심사(에어갭·read-only 계정 요구)에서 설명해야 할 예외가 하나 없어지고, `[[mcp_client]]` I7 의 never-write-SQL 은 **예외 없는 명제**가 된다. 설명이 필요 없는 시스템이 설명이 잘 된 시스템보다 낫다.
- **오류비용 비대칭(Q-002)과 충돌하지 않는다.** plan 제거는 신호를 잃는 것처럼 보이나, 그 신호는 (a) 기본 OFF 라 실제 배포에서 대개 없었고 (b) 있을 때도 검색 품질 이득이 측정되지 않았다. 없던 것을 없앤 것이지 판정을 약하게 한 것이 아니다.
- **볼륨·카디널리티 축(Q-011)의 공백은 plan 이 메우기로 한 적이 없다.** 그 자리는 분포 모델(`[[yaja_distribution_model]]`)의 selectivity/joint/lift 신호가 맡기로 spec 이 정해 두었고, 그 신호를 라이브 판정 입력으로 싣는 일은 이 결정과 **독립적으로 여전히 미결**이다. plan 이 빠졌다고 그 미결이 커지지도 작아지지도 않는다.
- **선택지를 하나로 줄이는 비용이 낮다.** 0056 의 엔드포인트-선택 구조가 남아 있어, 다음 후보가 오면 라우터에 마운트하고 벤치 URL 을 바꾸는 것으로 같은 비교를 다시 한다. 지금 하나로 줄이는 것이 되돌리기 어려운 결정이 아니다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — 정본. (1) Q-027 하위의 "후보 모델은 engine 에 엔드포인트로 공존한다(wlkernel·patchcore)" → **wlgraph 단일 승격**으로 교체(백엔드 교체 시 threshold recalibrate 규칙은 불변). (2) Q-005 의 인프라 실패 목록에서 **"실행계획 수집 실패" 삭제**. (3) §5 fail-closed 경계의 예시(구조적으로 수집 불가한 보조 신호)를 실행계획 → **WHERE 분해/분포 신호**로 교체 — 경계 규칙 자체는 불변. (4) §5 **Oracle 실행계획 수집 read-only 예외 항목 삭제**. (5) §6 "실행계획 수집 — 기능은 보유하되 기본은 쓰지 않는다(결정)" 항목 **삭제**하고, 그 안에 있던 *CUSTOM 연결의 분포 구조적 결측* 사실은 Open questions 의 fail-open↔fail-safe 항목이 흡수(plan 이 사라져 "신호가 뒤집힌다"는 대비 자체가 성립하지 않는다). (6) Q-026 근거의 "AST 구조든 실행계획 patch 든" → **AST 구조**. (7) Open questions 의 **"유사도 모델의 구조"는 닫히고**, 남는 미결은 *그 표현에 볼륨·카디널리티를 어떻게 싣나* 로 좁혀진다. (8) closed-list 에 이 ADR 추가.
- **`mcp_client.md`** — I7 의 never-write-SQL 예외 서술(**Oracle `PLAN_TABLE` 진단 write**)이 지시 대상을 잃는다. 예외를 소유하던 쪽이 yaja spec 이었으므로 그쪽 삭제가 본체이고, 여기서는 cross-ref 문장을 걷어 **예외 없는 read-only** 로 되돌린다.
- **`custom_api.md` · gateway guide** — §4.A.2 `/explain`(gateway 가 자기 dialect 의 EXPLAIN 을 돌려 plan 행을 캐리어로 반환)의 **유일한 소비자가 사라진다**. 계약에서 **걷어내지 않고 "소비자 없음"으로 표시해 존치**한다 — 규약 본문은 그대로 두고 신규 연동사에게 *구현 불필요* 임을 명시한다(체크리스트에서도 필수 항목에서 뺀다). (이유: 이 표면은 quvi 코드가 아니라 **고객사가 구현하는 wire 계약**이라, 지우는 것이 곧 이미 구현한 연동사의 코드를 문서 없는 것으로 만든다. 반대로 존치 비용은 문서 한 절뿐이다 — 소비자 없는 *코드* 와 달리 조용히 썩지 않는다. 대신 "혹시 몰라서" 가 다시 필수처럼 읽히지 않도록 소비자 부재를 눈에 띄게 적는다.)
- **코드(후속 작업)** — ~~문서 선행이므로 아래는 아직 코드에 반영되지 않았다~~ → **완료 (2026-08-06, 같은 날. Changelog 참조)**: engine `service/similarity/wlkernel/` → `wlgraph/` 개명과 `patchcore/` 제거(라우터 마운트·백엔드 등록 포함), plan 융합 경로 제거, quvi 의 EXPLAIN 수집 경로 전부 제거(연결 gate mode·권한 탐침·PG/Oracle 수집기·CUSTOM `/explain` 매핑·pool 적재 plan 첨부·벤치 plan dump), `plan_rows` 신호 키 제거. ⚠️ **`model_version` 문자열이 바뀌면 0056 의 계약대로 연결별 차단 threshold 를 recalibrate 해야 한다** — 개명·표현 변경이 같은 릴리스에 섞이면 어느 쪽이 점수를 움직였는지 못 가린다.
- ~~**`table_stats` 신호** — 제거 pass 에서 존치 여부를 별도로 판단한다.~~ → **해소 (2026-08-06)**: ADR 0079 가 신호 자루째 폐기했다. 읽는 백엔드가 `patchcore` 뿐이었고 그것이 사라지자 생산자만 남았기 때문이다.
- **Q-027 하니스** — 비교 대상이 하나가 됐다고 하니스가 불필요해지지 않는다. 배포 전 게이트(유사도 순위 ↔ 실행시간 순위 일치)는 그대로이고, 다음 후보가 올 때 같은 자로 잰다.

## 5. 의도된 비대칭 / 예외

- ~~**후보가 하나인데 벤치는 여전히 임의 엔드포인트 URL 을 받는다.**~~ → **번복 (2026-08-06)**: 라우트가 `/similarity` 하나뿐이라 그 입력은 유효값이 기본값 하나인 자유 입력, 즉 손잡이가 아니라 오타 표면이었다. 벤치는 이제 라이브와 같은 엔드포인트(`/similarity`)를 쓰고 `scope="bench"` 로만 격리된다. 다음 후보가 올 때 그 형태(라우트 추가 / 별도 프로세스)에 맞춰 다시 뚫는다 — 지금 형태를 얼려 두는 것이 그 비용을 줄이지 않는다.
- **엔드포인트-선택 구조(0056)를 남긴 채 선택지는 하나.** 라우터 마운트가 곧 백엔드 교체 지점이라는 성질을 유지하는 것이 다음 교체의 비용을 낮춘다.
- **문서가 코드보다 먼저 이름을 바꾼다.** 한동안 spec 은 `wlgraph`, 코드는 `wlkernel` 이다 — spec 이 코드 좌표를 적지 않는다는 규약 덕에 spec 은 거짓이 되지 않지만, 코드를 검색해 찾는 사람에게는 이 ADR 이 유일한 다리다.

## Appendix

### Changelog
- **2026-08-06** — 코드 반영 완료(같은 날). engine `wlkernel/` → `wlgraph/` 개명·`patchcore/` 제거·plan 융합 제거(`model_version`: `baseline-wlkernel-rot-k3-v2` → `wlgraph-ast-k3-v3`), quvi 의 EXPLAIN 수집 배선 전면 제거(collector 4종·권한 탐침·CUSTOM `/explain` 매핑·전용 Hikari 풀·`plan_rows` 신호 키·plan 스냅샷 저장·야간 plan capture), 그 과정에서 **소비자가 이미 없던 설정 3종**(`explain_gate_enabled`·`explain_timeout_ms`·`max_per_entry`)도 함께 제거. §2 의 "코드 식별자는 아직 wlkernel" 과 §5 의 "한동안 spec 은 wlgraph, 코드는 wlkernel" 은 이 시점부로 해소됐다.
- **2026-08-06** — 신규 작성. 벤치 비교 종료: 검색 품질 차이가 없고 plan 을 요구하지 않아 단순한 `wlkernel` 을 `wlgraph` 라는 정식 명칭으로 승격, `patchcore` 미승격, plan 축(EXPLAIN 수집 배선·`plan_rows` 신호·Oracle write 예외) 폐기. 0057 이 남긴 마지막 유보 종결.
