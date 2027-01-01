# 0081. 다중 인스턴스 잔여 결정 축 — 항목 3칸 분류(A4) · A6 닫음 · 보장의 거처 · Class 5 = epoch · A5 = 원자 UPDATE — Decision Record

> ADR [`0033`](0033-multi-instance-db-consistency-coordination.md) §2 **A2 TTL 표를 대체**(D4). 다중 인스턴스 잔여 축 **A4·A5·A6 및 spec 거처**를 닫는다
> Date: 2026-08-07
> 영향 도메인: yaja_and_predict_timeout(Q-028 신설), auth_and_roles(API key 사용시각), rls·semantic_layer_retrieval·pipeline(Class 5 유예 근거) — 신규 Liquibase changeset 없음

## 1. 맥락 / Context

이중화 시 깨지는 DB 로직은 여섯 부류로 인벤토리됐고 결정 축 여섯(A1~A6)이 열려 있었다.
ADR 0033 이 A1·A2 를, ADR [`0080`](0080-multi-instance-class1-reclassification-and-version-retraction.md)
이 Class 1 재분류와 Class 2 철회를 닫았다. 남은 것은 **A4(항목별 모드 분류)·A5(high-churn 카운터)·
A6(DB-HA 결합)**, 근거가 무너진 채 남은 **A2(캐시 일관성)**, 그리고 지시됐으나 선택된 적
없는 **"보장을 어디에 적는가"** 였다.

A4 를 실제로 채워보니 그것이 나머지의 입력값이었다 — **무엇이 지금 급한지를 A4 가 정한다.** 그래서
이 ADR 은 A4 를 먼저 결정하고 그 결과 위에서 나머지를 닫는다.

## 2. 결정 / Decision

### D1. A4 — 항목 분류는 2칸이 아니라 **3칸**이다

앞서 제안된 `active/active-only` / `both` 두 칸에 **"인스턴스 무관"** 을 더한다. 실제로 채워보면
셋째 칸이 가장 크다.

| 항목 | 판정 |
|---|---|
| Class 1 Setting 초기화 | **both** — failover 겹침 중 첫 로그인 |
| Class 1 EK origin | **both** (확률 낮음) |
| Class 3 yaja cycle 이중 시작 | **both** — 겹침 구간에 cron 이 걸리면 |
| Class 4 기동 stomp | **both** — failover 겹침이 곧 그 시나리오 |
| Class 5 캐시 stale | **active/active-only** |
| Class 6 취소 미전파 | **active/active-only** |
| Class 1 SlExportImport branch | **인스턴스 무관** — 한 대에서 동시 import 2건이면 발생 |
| Class 2 `LayerVersion`·`ApiKey`·EK `Review` | **인스턴스 무관** — admin 둘이 동시 편집이면 1대에서도 |
| Class 2 `Workflow`·`Node`·`Session` | **인스턴스 무관 + 실익 없음** — turn 단위 단일 소유 |
| A5 `ApiKey.lastUsedAt` | **인스턴스 무관** — 같은 키 동시 요청이면 1대에서도 |

이 표에서 두 사실이 따라 나온다. **(a) 순수 `active/active-only` 는 Class 5·6 둘뿐이다** — 나머지는
`both` 이거나 인스턴스와 무관하다. **(b) 이미 닫힌 Class 1·3·4 가 전부 `both` 였다** — Phase A 가
옳은 순서로 갔다는 사후 확인이다.

### D2. A6 — 닫는다 (해당 없음)

- **read-replica 축**: 앱은 replica 를 읽지 않는다 — DataSource 는 하나뿐이고 라우팅 코드가 없다.
  stale read 가 Class 1·5 를 악화시키는 시나리오는 성립하지 않는다.
- **failover 재시도 멱등성 축**: 이 코드베이스에 **자동 재시도 계층이 없다**(`spring-retry`·
  `@Retryable`·`RetryTemplate` 전수 0건). failover 는 예외로 표면화되고 재시도는 호출자 몫이므로,
  비멱등 작업이 자동 이중 적용되는 경로가 없다.

**단서: 자동 재시도를 도입하면 이 결정은 되살아난다.** 재시도 계층을 넣는 사람이 A6 을 다시 연다.

### D3. 보장의 거처 — 새 spec 을 만들지 않는다

`docs/spec/multi_instance_runtime.md` 신설을 기각하고, **다중 인스턴스 보장은 각 도메인 spec 안에
그 도메인의 언어로 적는다.**

그리고 실제 정착 대상은 하나뿐이다:
- **Class 3 — 이미 정착돼 있다.** `yaja_and_predict_timeout.md` Q-008 이 sentinel 행 `SELECT … FOR
  UPDATE` 직렬화와 락 순서까지 적고 ADR 0033 을 cross-ref 한다.
- **Class 4 — 정착시킨다.** 기동 시 orphan 정리가 "내 인스턴스 소유(또는 legacy NULL) + stale 임계
  초과" 행만 죽인다는 보장을 같은 spec 에 **Q-028** 로 신설한다.
- **Class 1 — spec 대상이 아니다.** "Setting 이 user_id 당 하나"는 도메인 의도가 아니라 스키마 제약
  이고, 정본은 UNIQUE 제약 자체다. spec 에 복제하면 두 곳이 된다.
- **EK assayer 는 적지 않는다.** `knowledge_assay.md` §6 이 정비 agent 의 lock·배치 형태를 명시적으로
  out of scope 로 선언했다 — 그 결정을 뒤집지 않는다.

### D4. A2 / Class 5 — TTL 을 기각하고 **epoch 폴링**을 채택하되, 착수는 active/active 와 묶는다

ADR 0033 §2 A2 의 4구간 TTL 표를 **대체한다.** 대신 **단일 epoch 행 + 경량 폴링**을 쓴다 — admin
write 경로가 epoch 정수를 원자적으로 +1 하고(선례 `EkGenerationRepository.bumpSeq`), 각 인스턴스는
짧은 주기로 **정수 하나만 SELECT** 해 값이 바뀐 경우에만 캐시를 재적재한다.

**착수는 active/active 를 실제로 켜는 작업과 함께 한다**(D1 이 Class 5 를 `active/active-only` 로
확정했으므로). 지금 구현하면 오늘 돌아가는 배포에는 순비용만 얹힌다.

Class 6(취소 전파)도 같은 칸이므로 **같이 유예**한다 — ADR 0033 의 "DB 플래그 + 폴링" 결정은 그대로
유효하고, 착수 시점만 여기에 묶인다. 다만 범위 밖으로 남겨졌던 `ChatActorRegistry` 교차
사용자 노출은 **보안 사안이므로 이 유예에 포함하지 않는다** — 별건으로 뗀다.

### D5. A5 — 축을 고르지 않는다. 원자 UPDATE 로 교체한다

원래 축은 "매 호출 정확 갱신 **vs** 배치/근사(락 경합·write 증폭 ↔ 정밀도)" 였다. **이 축이
현재 코드에 안 맞는다** — `ApiKeyLastUsedUpdater` 는 `findById` → 필드 수정 → `save` 로 SELECT +
UPDATE 두 번을 돈다. 이걸 조건 없는 원자 `UPDATE … SET last_used_at = :now WHERE id = :id` 한 번으로
바꾸면 **정밀도를 낮추지 않고** SELECT 가 사라지고 lost update 가 원천 소멸한다. 근사로 후퇴할
이유가 없어지므로 축 자체를 고르지 않는다.

## 3. 근거 / Why

**왜 3칸인가(D1).** 2칸은 "이중화하면 깨지는가"만 묻는데, 실제 사이트의 다수는 **한 대에서도 깨진다**
(요청 둘이면 충분하다). 이 항목들이 2칸 안에서 억지로 `active/active-only` 로 분류되면 "이중화 안
하니까 나중에"로 잘못 미뤄진다 — `McpToolRegistry`·`RetrievalAutoTuneJobManager` 를 이관하며
이미 경고된 함정이고, 같은 성질인 것이 넷 더 있었다. 셋째 칸은 그 함정을 분류 단계에서 막는다.

**왜 A6 을 닫는가(D2).** A6 은 "앱이 그 환경에서 올바로 동작하는가"를 묻는데, 두 하위 축 모두 그
동작을 만드는 코드가 **존재하지 않는다.** 없는 계층의 멱등성을 설계하는 건 가정 위에 결정을 쌓는
것이다. 재시도를 도입하는 시점에 그 도입자가 실제 형태를 보고 정하는 게 정보가 더 많다.

**왜 새 spec 을 안 만드나(D3).** 세 가지가 같은 방향을 가리킨다. ① **분량**: 지금 참인 다중 인스턴스
보장은 Class 3·4 둘이고 그중 하나는 이미 적혀 있다 — 파일 하나를 채울 양이 아니다. ② **독자**:
spec 은 "지금 무엇이 참인가"를 *도메인별로* 읽는 문서다. yaja 담당이 yaja spec 을 읽을 때 cycle
유일성 보장이 다른 파일에 있으면 못 본다. ③ **모양이 다르다**: yaja 는 *유일성*, 기동 정리는
*소유권*, Class 5 는 *수렴 상한* 이다 — 한 파일에 모아도 공통 문장이 안 나온다. Class 5·6 이 결정
되어 cross-cutting 분량이 실제로 생기면 그때 다시 판단해도 늦지 않다.

**왜 TTL 이 아니라 epoch 인가(D4).** Phase A 픽스들이 무해했던 이유는 **다중 인스턴스가 아니면 사실상
없는 것과 같다**는 성질 때문이다 — UNIQUE 는 경합이 없으면 발동하지 않고, sentinel 락은 무경합이며,
`owner_instance` 는 자기 행만 거른다. **TTL 은 이 성질을 처음으로 깨는 픽스다**: 인스턴스가 하나여도
잘 돌던 캐시를 주기적으로 버린다. epoch 폴링은 성질을 보존한다 — 변경이 없으면 정수 SELECT 외에
아무 일도 일어나지 않는다. 덤으로 ADR 0033 이 자백한 두 결함이 **둘 다** 사라진다: ⓐ 단일 인스턴스
순비용이 ≈0 이 되고, ⓑ `ExpressionReferenceIndexLoader` 의 engine `analyze_sql` 스윕이 *변경이
있었을 때만* 돈다(TTL 표 5-C 가 10초마다 전 expression 재분석을 시키던 칸이다). ADR 0033 이 게이트로
제안한 `InstanceIdProvider` 도 필요 없어진다 — 그 클래스는 *내 ID* 만 알지 *내가 여러 대 중 하나인지*
는 모르므로 새 플래그가 필요했는데, 비용이 애초에 0 이면 게이트할 것이 없다.

**왜 A5 의 축을 버리는가(D5).** 축은 "락 경합이 있다"를 전제하는데 원자 UPDATE 는 경합하지 않는다.
전제가 사라지면 트레이드오프가 사라지고, 트레이드오프 없는 선택은 결정이 아니라 그냥 더 나은 코드다.
`ApiKey.lastUsedAt` 은 D1 에서 **인스턴스 무관**으로 분류됐으므로 이중화를 기다릴 이유도 없다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — **Q-028 신설**: 기동 orphan 정리는 자기 소유(또는 legacy NULL)
  이면서 stale 임계를 넘긴 RUNNING 행만 실패 처리한다. Q-008(cycle 유일성)과 짝을 이룬다.
- **`auth_and_roles.md`** — API key 사용시각 갱신은 원자 UPDATE 이며 동시 요청에서 유실되지 않는다.
  (정밀도를 근사로 낮추지 않는다.)
- **`access_shaping.md` / `semantic_layer_retrieval.md` / `pipeline.md`** — Class 5 수렴 보장은 **아직 정착
  대상이 아니다.** active/active 도입 시 epoch 수렴 상한과 함께 적는다(ADR 0033 §4 가 지시한 TTL
  기반 문구는 D4 로 무효).
- **다중 인스턴스 결정 축** — **A4·A5·A6 이 닫힌다.** 열린 축은 없다. 남는 것은 *구현*(Class 1 EK
  origin, Class 4 spec 정착, Class 5·6 착수)과 *다른 워크스트림 대기*(affinity)뿐이다.
- **Liquibase** — 이 결정으로 발행되는 changeset은 **없다**. epoch 테이블은 Class 5 착수 시점에 온다.

## 5. 의도된 비대칭 / 예외

- **Class 5·6 은 "결정은 했는데 지금 안 한다"로 남는다.** 다른 부류는 결정과 착수가 붙어 있는데 이
  둘만 떨어진다 — D1 이 이 둘만 `active/active-only` 로 확정했기 때문이고, 유예의 근거는 위험이
  아니라 **오늘 배포에서 발생하지 않는다**는 사실이다.
- **`ChatActorRegistry` 만 유예에서 빠진다.** 같은 `active/active-only` 칸에 있을 법한데 예외로 뺀다 —
  교차 사용자 노출은 정합성이 아니라 보안이고, 등급이 다르면 대기 조건도 달라야 한다.
- **A6 을 "결정"으로 닫는데 정작 결정한 내용은 "지금 할 것이 없다"이다.** 빈 결정처럼 보이지만,
  축을 *열린 채로 남기는 것* 과 *없음을 확인해 닫는 것* 은 다르다 — 후자는 다음
  사람이 같은 조사를 반복하지 않게 한다.

## Appendix

### Changelog
- **2026-08-07** — 신규 작성. 다중 인스턴스 잔여 축(A4·A5·A6)과 spec 거처를
  닫고, ADR 0033 §2 A2 의 TTL 표를 epoch 폴링으로 대체(D4). A4 를 먼저 채운 결과가 나머지의 입력값
  이었다 — Class 5·6 이 `active/active-only` 로 확정되며 유예 근거가 섰고, "인스턴스 무관" 칸이
  생기며 A5·Class 2 admin 사이트·SlExportImport 가 이중화 대기에서 풀렸다.
