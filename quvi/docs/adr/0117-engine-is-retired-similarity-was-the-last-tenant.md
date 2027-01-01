# 0117. engine 을 폐지한다 — 마지막에 남은 것은 similarity 하나였다 — Decision Record

> Date: 2026-08-25
> 영향 도메인: yaja_and_predict_timeout(Q-026 근거 소멸 → 결론째 재서술 · Q-017 재기동 창의
>   Open question 이 닫힌다 · §5 파서 규칙 재서술 · ADR 0056 이 닫은 서빙 토폴로지 축 재개),
>   service_seam(제품 내부 seam 이 셋 → 둘 · 엔진 seam 비대칭 2개 소멸),
>   deployment·deployment_channels(engine 프로세스·`ENGINE_FLAVOR` 축·nuitka/vendor 형상 소멸 —
>   **형상 기록이라 구현 시점에 갱신**, §4)
> 관계: [[0056-similarity-backend-by-endpoint-and-remote-serving]] 를 **개정한다**(§2(2)·(4) 반전 —
>   금지 대상은 *거처(in-JVM)* 가 아니라 *검증 안 된 스케일로의 조용한 fallback* 이었다.
>   §2(3) 은 그대로 유지된다). [[0050-safe-sql-pool-similarity-blocking]] 의 게이트 성격은
>   **불변**이고, 그것이 이 결정의 채택 조건을 정한다(§2 게이트).
>   [[0093-yaja-wlknn-runtime-evidence-verdict]] 의 라이브 백엔드 선택(wlknn 기본 · wlgraph 롤백)은
>   **불변** — 이 결정은 거처만 바꾼다.
>   [[0003-engine-subtree]]·[[0049-quvi-engine-container-copackaging]] 를 **종결한다**(대상 소멸).
>   [[0063-blobstore-connection-config-runtime-db]] 의 engine 쪽 수신단만 소멸(좌표 권위는 불변).
>   [[0114-answer-template-evaluated-in-quvi]]·[[0115-sql-parsing-moves-in-jvm-dialects-become-ours]]
>   ·[[0116-ek-parsing-and-ingestion-move-into-quvi]] 의 **구현 완료를 전제로 한다** — 셋이
>   비워 둔 자리를 닫는다. 특히 0115 §4.1·0116 §5 가 *"engine 폐지 자체와 반입 형상은 본 ADR 이
>   소유하지 않는다"* 로 남긴 것이 여기서 닫힌다.

## 1. 맥락 / Context

### 1.1 앞선 셋이 각자 자기 도메인만 떼어내고 마지막 판단을 미뤄 왔다

0114 는 f-string 을, 0115 는 SQL 파싱을, 0116 은 EK 를 quvi 로 옮긴다. 셋 다 관계란에 같은 말을
적었다 — *engine 폐지 자체는 내 소관이 아니다.* 옳은 판단이었다. 도메인 이관과 프로세스 폐지는
다른 결정이고, 셋 중 어느 하나가 단독으로 engine 을 비우지 못한다.

그래서 남은 물음이 이것이다: **셋이 다 끝났을 때 engine 에 무엇이 남는가, 그리고 그것이 프로세스
하나를 지탱할 만한가.**

### 1.2 실측 — 남는 2,845줄 중 옮길 것은 1,921줄 하나뿐이다

engine `src/` 는 8,507줄이다. 0114·0115·0116 이 걷어가고 남는 것을 전수로 세면:

| 잔여 | 줄 | 성격 |
|---|---|---|
| `service/similarity/` + `similarity_router` + `similarity_dto` | **1,921** | **이동** — engine 에 남는 유일한 로직 |
| `service/blobstore/` + router + dto | **499** | **삭제** — §1.3 |
| `routers/logs_router.py` + `utils/log_ring.py` | **67** | engine 자신의 관측면 |
| `main.py`·`guard.py`·`config.py`·`logger.py`·`vendor_setup.py`·`__init__` | **358** | HTTP 껍데기 + nuitka vendoring |

0115 §4.1 이 예고한 *"fastapi·starlette·uvicorn·pydantic·dotenv·requests — 아무 일도 하지 않는
서버"* 가 이 표의 아래 두 줄이다.

### 1.3 blobstore 는 옮길 것이 없다 — 소비자가 0 이 되고, 정본은 이미 quvi 에 있다

engine 안의 소비자를 전수로 보면 셋이고, 자기 라우터를 빼면 **duckdb(=EK) 하나**다:

```
src/service/duckdb/parquet_store.py:17   from service.blobstore import client
src/routers/duckdb_router.py:52-53       from service.blobstore import client as blob_client
src/routers/blobstore_router.py:16       (자기 자신 — 좌표 수신 sink)
```

0116 이 EK 를 걷어가면 남는 것은 **좌표를 받아 아무도 안 쓰는 값으로 들고 있는 라우터**다. 그리고
quvi 에는 같은 것이 이미 완비되어 있다 — `service/blobstore/` 의 `S3BlobStore`·`FsBlobStore`·
`ResolvingBlobStore`·`BlobStoreCoordinateResolver`·`BlobStoreConfigService`. engine 쪽 499줄은
같은 store 를 engine 프로세스에서도 열려고 만든 **중복본**이지 이식할 자산이 아니다.

### 1.4 logs·health 는 engine 이 있어서 존재한다

`GET /internal/logs` 는 quvi 의 `service/log/EngineLogClient` 가 pull 하는 **engine 로그**이고,
`GET /health` 는 `EngineProbes`·`EngineConnectivityTester` 가 판정하는 **engine 의 생사**다.
읽을 대상이 사라지면 읽는 쪽도 함께 사라진다. 이관 대상이 아니라 동반 소멸이다.

### 1.5 similarity 가 engine 에 있는 이유는 파서였고, 그 이유가 0115 로 사라진다

`yaja_and_predict_timeout.md` Q-026 이 quvi 를 얇은 호출 경계로 둔 근거를 이렇게 쓴다:

> 판정 표현(SQL 구조)을 만드는 **파서가 engine 쪽에 있고**, 같은 파서를 quvi 에 다시 들이는 것은
> SQL 의미 해석을 engine 에 위임한 §5 의 결정과 어긋난다.

0115 가 파서를 JVM 으로 들인다. 그 문장의 전제가 통째로 사라지고, 남는 것은 결론뿐이다.

같은 취지가 코드와 spec 에 표지로 세 군데 박혀 있다 — `SimilarityModel.java:6`(*"이미 닫혔다 …
재개하지 말 것"*), spec `:355`(*"ADR 0056 이 닫은 것 (재개할 때 다시 열지 말 것): 판정 서빙
토폴로지"*), Q-026 본문. **표지는 ADR 로만 뗄 수 있다.** 이 문서가 그 일을 한다.

### 1.6 유일하게 옮길 것의 실제 무게

`service/similarity/` 의 3rd-party 의존은 **sqlglot 하나뿐**이다. numpy·scikit-learn·torch 가 없다 —
연구 패키지의 appeal layer(GBM demote-to-REVIEW)는 이식 시점에 이미 잘려 있고(`wlknn/gate.py`
모듈 도크스트링), 엔진이 서빙하는 `BINARY` 프로파일은 `appeal=False` 라 fit 된 모델을 읽는 코드
경로가 존재하지 않는다. `wlknn/sql_features.py` 386줄 중 `Schema`·work-estimate 약 60줄은
호출 경로에서 죽어 있다(`gate.prepare` 가 `extract(sql, None, dialect=None)` 로 부른다).

즉 **파서만 있으면 도는 순수 계산**이고, 그 파서가 0115 로 같은 프로세스에 온다.

### 1.7 마지막 하나를 남기면 비용이 줄지 않는다

engine 프로세스가 하나라도 남으면 다음이 전부 남는다 — supervisord 항목, 컨테이너 안의 두 번째
런타임, `GET /health` 와 그 판정기, 로그 pull 경로, `ENGINE_FLAVOR` 축, git subtree(0003),
co-package 배선(0049), 반입 형상 질문(nuitka `main.bin` / relocatable CPython), 그리고
`@Tag("engine")` 통합 테스트 축. **이 고정비는 남는 기능의 크기가 아니라 프로세스의 존재에 걸려
있다.** 1,921줄을 위해 그것을 전부 유지하는 거래다.

거기에 하나 더 있다. similarity 가 engine 에 남으면 **sqlglot 이 두 벌 남는다** — quvi 의
`sqlast` 와 engine 의 sqlglot. `wlgraph/labels.py` 의 알파벳은 sqlglot 26.33.0 핀에 묶이고
`sqlast` 는 자기 taxonomy 를 소유하므로, **fingerprint 알파벳이 둘로 갈린 채 영구화된다.**

## 2. 결정 / Decision

**engine 을 폐지한다.** `engine/` 디렉토리, 그 프로세스, 그 컨테이너 배선, 그리고 quvi 쪽 engine
클라이언트 전량을 삭제한다. 다섯 가지를 함께 소유한다.

1. **yaja 유사도 판정은 quvi 안에서 난다.** `service/similarity/` 의 두 백엔드(`wlknn`·`wlgraph`)와
   pool store 를 quvi 로 옮기고, `SimilarityModel` 의 impl 이 in-process 구현이 된다.
   ADR 0056 §2(2)(remote 단일 impl)·§2(4)(engine in-process HTTP 경계)를 **반전**한다.
   **어느 백엔드가 라이브인지는 이 결정이 건드리지 않는다** — ADR 0093 이 정한 대로 `wlknn` 이
   기본이고 `wlgraph` 가 롤백 경로다. 바뀌는 것은 선택 축뿐이다: **엔드포인트 URL 에서 구현체로.**
2. **blobstore 는 옮기지 않고 삭제한다.** 0116 이후 engine 안 소비자가 0 이고 정본이 이미 quvi 에
   있다(§1.3). 좌표의 권위가 quvi 라는 ADR 0063 의 결정은 불변이고, 사라지는 것은 수신단뿐이다.
3. **engine 의 관측면과 그 소비자는 동반 삭제한다** — `/internal/logs`·`GET /health` 와
   `EngineLogClient`·`EngineProbes`·`EngineConnectivityTester`.
4. **형상 축들이 함께 닫힌다** — `ENGINE_FLAVOR`(lite/full) 축 소멸, git subtree(0003) 종결,
   co-package(0049) 종결. **반입 형상 축도 여기서 닫힌다**: Python 이 없으면 nuitka `main.bin` 이냐
   relocatable CPython 이냐는 물음 자체가 없다. 0115 §4.1 이 *"직교"* 라고 부른 것은 0115 단독으로는
   engine 이 비지 않기 때문이었고, 여기서는 **직교가 아니라 귀결**이다.
5. **판정 모델은 한 글자도 바꾸지 않는다.** 라이브는 `wlknn`(권고 판정 + 실측 이력), 롤백 경로는
   `wlgraph`(임계 판정) 그대로다. 규칙 상수(유사도 하한·물리축 가드·타이 허용오차)도 그대로 옮긴다.
   코드의 거처가 바뀐다고 판정이 바뀌면 §2 게이트가 잴 것이 없어진다.

**게이트 — 이 ADR 은 fingerprint parity 측정 없이 `채택` 으로 올라가지 않는다.**

**측정 대상은 야자 safe pool 과 그 연결에 실제로 들어온 질의다** — 테스트 정답 SQL(gold)이 아니다.
지문을 뜨는 것이 safe pool 이고, 판정을 가르는 것이 그 pool 의 느림/빠름 구성이므로, 다른 코퍼스로
재면 "얼마나 갈렸나"의 분모가 실제와 다르다.

**그리고 이 측정은 SQL 을 반출하지 않는다.** 이행 기간 동안 두 구현은 **같은 컨테이너 안에**
있으므로(ADR 0049 — engine 이 사라지는 것은 이 이행의 *끝*이다) 제자리에서 같은 pool 을 양쪽에
먹이고 **집계 수치만** 꺼낸다. 고객 배포는 air-gap 이라 SQL 반출이 애초에 성립하지 않고, 반출을
전제한 게이트는 배포처에서 돌 수 없는 게이트다.

같은 pool 을 python 구현과 JVM 구현에 넣고, **두 경로를 각각** 잰다:

| 경로 | 측정 | 통과 조건 |
|---|---|---|
| **`wlknn`(라이브)** | 권고 판정(PASS/REVIEW/BLOCK)이 뒤집힌 건수 | **0** |
| **`wlgraph`(롤백)** | 임계 선을 넘나든 판정 건수 | **0** |
| 양쪽 | top-1 이웃 변경 건수 · fingerprint 비트 동일 비율 | 보고(참고 지표) |

**둘 다 재야 한다.** wlknn 의 판정은 최근접 느림 이웃과 최근접 빠름 이웃의 *상대* 비교라 점수가
고르게 이동하면 안 뒤집히지만, 규칙 안에는 **절대 상수도 있다** — 그 밑이면 "이력과 무관"으로
읽는 유사도 하한, 그리고 물리축만 갈리는 이웃을 판정에 쓸 때의 하한. 상대와 절대가 섞여 있어
"안 움직였을 것"이라고 미리 말할 수 없다. wlgraph 는 라이브가 아니어도 **롤백 경로이므로 눈금이
맞아야 한다** — 눈금이 어긋난 롤백은 롤백이 아니다.

0 이면 `model_version` 도 배포된 연결별 임계도 건드리지 않고 갈아끼운다. 0 이 아니면
`model_version` bump + pool 재색인 + 연결별 재보정을 이 ADR 이 함께 소유한다. **어느 쪽인지는
측정이 정하며, 측정 전에 결정하지 않는다.**

**옮기되 이 결정 밖인 것**: 라벨 어휘 개선(§5) · 판정 규칙과 라이브 백엔드 선택(위 5 — ADR 0093 소관).

**버린 접근:**

- **similarity 만 남기고 engine 을 유지한다** — §1.7. 고정비가 프로세스의 존재에 걸려 있어 1,921줄을
  위해 전부 유지하게 되고, 더 나쁘게는 fingerprint 알파벳이 sqlglot 핀과 `sqlast` 로 갈린 채 굳는다.
- **engine 을 빈 서버로 남겨 미래 확장 여지를 둔다** — 0114 §3(4) 가 폴백 사다리를 버린 것과 같은
  부등호다. 경계가 살아 있는 한 삭제는 영원히 다음 분기로 미뤄지고, 그동안 아무도 소유하지 않는
  표면이 유지 대상으로 남는다. 파이썬이 다시 필요해지는 근거가 생긴다면 그것은 *"예전에 있었다"* 가
  아니라 그때의 요구여야 한다.
- **라벨 어휘 개선을 이식과 같은 커밋에 담는다** — §5. 점수가 움직였을 때 원인이 둘이 되어 위
  게이트가 무의미해진다.
- **blobstore 를 quvi 로 "이식"한다** — 이식할 것이 없다. 같은 이름의 정본이 이미 quvi 에 있다.

## 3. 근거 / Why

**(1) 세 번째로 같은 오독을 정정한다 — 금지된 것은 거처가 아니었다.** 0115 는 §5 의 *"in-JVM 자체
파서 금지"* 가 실은 *정규식·경량 파서 금지*였음을 밝혔고, 0116 은 I16 의 *"quvi 는 정형 원문을
파싱하지 않는다"* 가 실은 *좌표계 복제 금지*였음을 밝혔다. 0056 §2(3)도 같은 모양이다 — in-JVM
stopgap 을 없앤 이유는 거처가 JVM 이어서가 아니라 **검증 안 된 다른 스케일로 조용히 fallback
하기 때문**이었다(0056 버린 접근: *"더 나쁜 모델로 조용히 fallback 하면 검증 안 된 다른 스케일로
판정하게 돼 차단보다 나쁘다"*). 이 결정은 그 금지를 유지한다 — 새 impl 은 fallback 이 아니라
**단일 impl** 이고, 스케일이 검증됐는지는 §2 의 게이트가 잰다.

**(2) 이 소비자는 파서에게 가장 적게 요구한다.** fingerprint 가 파서에서 필요로 하는 것은 결정적인
트리 모양과 구별되는 라벨 둘뿐이다 — 의미 정확성도, Generator 왕복도, Scope 도 필요 없다.
`/sql/analyze` 나 `apply_rls` 는 relation 소속을 틀리면 잘못된 SQL 을 만들어 내지만, fingerprint 는
트리를 **센다**. 그래서 소비자 이관 순서에서 이것은 가장 얕은 축이다.

**(3) parity 는 요구사항이 아니라 이사 비용이다.** 지문은 python 과 일치할 이유가 없다 — pool 과
query 가 같은 파서를 쓰면 모델은 돈다. 일치가 필요한 유일한 이유는 **이미 배포된 눈금**이다 —
라이브 경로의 판정 규칙에 박힌 절대 상수, 롤백 경로의 연결별 임계, 그리고 python 구현으로 측정된
hold-out(wlgraph 기준 P@1 0.999 / MRR 0.999).
새 파서는 다른 자다. 재는 것은 sqlast 가 모자라서가 아니라 자를 바꿔 달기 때문이고, 그래서 비용은
**일회성**이다.

**(4-a) 측정이 배포처에서 돌 수 있어야 한다.** 이 제품은 air-gap 으로 납품되고, 그 사실이 이미
판정 하니스의 형태를 규정하고 있다(Q-027 — 검증은 배포 *전*에 끝나야 한다). 여기서는 한 걸음 더
필요하다: **바꾸는 것이 판정 그 자체**라 "우리 개발 배포에서 재봤다"로는 그 고객의 눈금이 안 움직였다는
말을 못 한다. 그래서 게이트는 **제자리에서 돌고 숫자만 내보내는 형태**여야 하고, 이행 기간에 두 구현이
한 컨테이너에 공존한다는 사실이 그것을 가능하게 한다. 이 창은 이 이행이 끝나면 닫힌다 — **측정은
engine 을 지우기 전에 끝나야 한다.**

**(4) 게이트는 조용히 나빠지므로 acceptance 가 측정이어야 한다.** ADR 0050 이 이 백엔드를 게이트로
세웠다 — 틀려도 예외도 에러 로그도 빨간 테스트도 없고, 차단되던 것이 통과하기 시작할 뿐이다.
유닛 테스트로는 잡히지 않는 종류라 §2 의 게이트를 숫자로 못박는다.

**(5) 재기동 무판정 창이 구조적으로 닫힌다.** `pool_store.py` 모듈 도크스트링이 스스로 계약의
구멍을 적어 두었다 — engine 이 재시작하면 pool 이 비고, `search` 는 이웃 0 을 돌려주며, quvi 는
그것을 *"판정할 근거 없음 → PASS"* 로 읽는다. **즉 engine 재시작과 다음 `replace_pool` 사이 게이트가
조용히 열려 있다.** 이것은 구현의 선택이 아니라 계약의 구멍이었다 — engine 은 *"pool 을 받은 적
없음"* 과 *"빈 pool 을 받음"* 을 구별해 말할 방법이 없다. 권위(`quvi_yaja_sql`)와 파생 캐시가 같은
프로세스에 오면 그 구별이 필요 없어진다. **이 결정의 부수 효과가 아니라, 계약 구멍 하나가 닫히는
것이다.**

**(6) 두 벌의 파서는 두 벌의 알파벳이다.** similarity 를 engine 에 남기면 `labels.py` 는 sqlglot
26.33.0 핀에, `sqlast` 는 우리 taxonomy 에 묶인다. 상류를 bump 할 때마다 둘을 맞춰야 하고,
맞추는 사람은 그 표가 게이트의 fingerprint 알파벳이라는 사실을 모른 채 맞추게 된다.
`_node_label` 이 쓰던 파서 클래스 이름을 `labels.py` 의 우리 표로 떼어낸 것은 파서를 **갈아
끼우려고** 한 일이지 두 벌을 병행하려고 한 일이 아니다.

**(7) 대가는 quvi 힙이고, 표현으로 접힌다.** pool 과 fingerprint 가 JVM 힙에 올라온다.
`SimilarityModel` javadoc 이 *"quvi 는 대형 모델 artifact 를 자기 JVM 힙에 올리지 않는다"* 고 쓴
경계가 여기서 완화된다 — 다만 두 백엔드 다 training-free 라 올릴 artifact 가 없고, 올라오는 것은
항목당 히스토그램뿐이다. 문자열 키 맵으로 그대로 옮기면 항목당 수십 KB 라 무시할 수 없지만,
**코사인은 라벨의 이름을 보지 않고 두 지문의 키가 맞는지만 본다** — 라벨을 프로세스 지역 사전으로
int 에 접으면 점수를 한 비트도 바꾸지 않고 한 자릿수 줄어든다. 실측은 이식 시 함께 보고한다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — Q-026 의 *근거*(파서가 engine 에 있다)가 사라지므로 그 문장을
  결론째 재서술한다. `:355` 의 *"ADR 0056 이 닫은 것 — 재개하지 말 것"* 표지는 이 ADR 을 가리키도록
  바뀐다. **새로 정착하는 invariant 는 §3(5)** 다 — 판정 pool 은 그 권위와 같은 프로세스에 살고,
  따라서 *"받은 적 없음"* 과 *"빈 pool"* 을 구별할 수 없어 생기는 무판정 창이 없다. 반면 §2 의
  1·3·4 는 *구현 형태*라 spec 이 아니라 이 ADR 이 소유한다(0114 §4 와 같은 판정).
- **`service_seam.md`** — quvi↔engine seam 이 통째로 사라진다. 0115 가 `/sql/*` 를, 0116 이 EK
  16개를 걷어낸 뒤 남는 `/similarity*`·`/blobstore/config`·`/internal/logs`·`GET /health` 까지.
  seam 계약 문서에서 **당사자 하나가 없어진다** — 남는 seam 은 quvi↔web_quvi 와 quvi↔LLM 이다.
- **`deployment.md` · `deployment_channels.md`** — 컨테이너 안 프로세스가 JVM 하나가 된다.
  ⚠️ **이 둘은 결정 시점이 아니라 구현 시점에 고친다** — 배포 *형상의 기록*이라 아직 engine 이 도는
  배포를 두고 "없다"고 적으면 장애 대응자가 실물과 다른 문서를 읽는다. 시제 없는 intent(spec)와
  형상 기록의 갱신 시점이 갈리는 것이 정상이다.
  supervisord 의 engine 항목, `ENGINE_FLAVOR` 축(0116 이 ek/full 을, 0115 가 lite 의 정의를 비운
  뒤 남은 껍데기), `requirements*.txt`, `nuitka.sh`·`vendor_setup.py`·`Dockerfile.compile`,
  그리고 engine URL 설정 키가 모두 사라진다. **반입 형상 미결이 함께 닫힌다**(§2(4)).
- **테스트 형상** — `@Tag("engine")` 축과 `script/integration-test.sh` 의 engine-it 단계가 소멸한다.
  `test_infrastructure.md` 본문은 **고칠 것이 없다** — 그 축은 코드 어휘라 spec 이 애초에 담지 않았고,
  그 spec 이 든 좌표(구조 분석 호출)는 ADR 0115 소관이다. engine `tests/` 21개 중 0115·0116 이 걷어가고 남는 것은 similarity 3개
  (`test_similarity_baseline`·`test_similarity_wlknn`·`test_label_alphabet`)와
  `test_blobstore_client` 이고, 앞의 셋은 **JVM 테스트로 이동**, 마지막은 대상과 함께 삭제된다.
  `test_label_alphabet` 의 전수성 잠금은 sqlast 노드 집합으로 repoint 된다 — **줄어드는 이름이
  diff 로 드러나는 것이 그 표를 파서에서 떼어내 우리 트리에 둔 이유다.**
- **quvi 코드에서 동반 소멸** — `factory/EngineClientFactory` · `client/` 의 engine client 전량
  (`AnalyzeSqlEngineClient`·`BlobStoreConfigEngineClient`·`DocumentEngineClient`·`DuckDbEngineClient`
  ·`MatchExpressionsEngineClient`·`RlsEngineClient`·`SqlRestrictEngineClient`) · `EngineHttpClient`
  ·`EngineHttpException` 계열 · `EngineProbes`·`EngineConnectivityTester` · `EngineLogClient` ·
  `RemoteEngineSimilarity`·`SimilarityUnavailableException`·`YajaSimilarityRoute`.
- **벤치 경로가 단순해진다** — `YajaSimilarityBenchService` 가 URL 을 받아 백엔드를 고르던 구조
  (0056 §2(2))는 구현체 선택으로 바뀐다. pool store 의 `scope`(live/bench) 분리는 **유지된다** —
  벤치가 라이브 게이트의 bank 를 건드리면 안 된다는 이유는 거처와 무관하다.

## 5. 의도된 비대칭 / 예외

- **라벨 어휘의 실재하는 손실을 알면서도 이번에 고치지 않는다.** `FunctionCatalog` 는 함수 24개만
  클래스로 승격하고 나머지는 `Anonymous` 로 둔다. sqlglot 의 `Anonymous.this` 가 문자열이라
  지문 계산에서 함수 이름이 보이지 않으므로, 승격 밖 함수는 **서로 구별되지 않는다**(`TO_CHAR` 와
  `REGEXP_SUBSTR` 가 같은 라벨). 이것은 sqlast 의 결함이 아니라 **라벨 규칙의 문제**다 — 이름은
  AST 에 남아 있고(`Parser.java:1158` 이 `this` 에 원문 그대로 싣는다), 읽지 않는 것은
  `_node_label` 이 노드 클래스 이름만 쓰기 때문이다. 같은 손실이 커트라인만 다를 뿐 **python
  구현에도 이미 있다.**
  그럼에도 이식과 함께 고치지 않는 이유는 하나다: 고치면 라벨이 의도적으로 달라져 **§2 게이트가
  잴 것이 없어진다.** "파서가 바뀌어서 움직인 점수"와 "라벨을 더 잘 보게 해서 움직인 점수"를 가를
  수 없다. 이식은 라벨 규칙을 **글자 그대로 유지한 채** 하고, 개선은 재색인·재보정을 감수하는
  품질 결정으로 따로 선다. 그때 `Anonymous` 에 이름을 실으면 승격 없이 닫히고, 결과적으로
  **상류보다 잘 구별하게 된다**(sqlglot 도 커트라인 밖 함수는 똑같이 뭉갠다).
- **라이브가 아닌 롤백 경로에도 같은 통과 조건을 건다.** `wlgraph` 는 오늘 트래픽을 받지 않지만
  §2 게이트는 그쪽 눈금도 0 을 요구한다. 트래픽 비율로 acceptance 를 깎으면 정작 롤백해야 하는
  날 눈금이 어긋나 있다 — 롤백 경로의 값은 *쓰지 않을 때* 맞춰 두는 데 있다.
- **`labels.py` 의 표는 항등으로 유지된 채 넘어온다.** 699 항목 중 `sqlast` 가 낼 수 있는 것은
  96 노드뿐이라 대부분이 도달 불가가 되지만, 이식 시점에 표를 줄이지 않는다 — 줄이는 것이 곧
  라벨 변경이고 위 첫 항목과 같은 이유로 게이트를 무력화한다. 표의 축소는 repoint 된 전수성
  테스트가 **diff 로 드러낸 뒤** 별건으로 한다.
- **engine 이 제공하던 격리가 사라진다** — 0116 이 EK 파서에 대해 다룬 것과 같은 축이며,
  similarity 는 파일도 외부 입력도 파싱하지 않고 우리가 생성한 SQL 만 읽으므로 그 축에서
  추가로 잃는 것은 없다. 잃는 것은 0116 이 이미 명명한 가용성 축 하나(`oom_score_adj`)다.

## Appendix

### Changelog
- **2026-08-25** — 신규 작성(제안). 0114·0115·0116 이 각자 관계란에 *"engine 폐지 자체는 본 ADR 이
  소유하지 않는다"* 로 남긴 자리를 닫는다. 잔여 2,845줄을 전수로 갈라 **이동 1,921 / 삭제 499 /
  동반 소멸 425** 임을 밝히고, 유일한 이동 대상인 similarity 의 채택 조건을 fingerprint parity
  측정 하나로 못박았다. 라벨 어휘 손실은 실재하지만 게이트를 지키기 위해 의도적으로 이번 범위 밖에
  둔다(§5).
- **2026-08-25** — 게이트를 하나에서 **둘**로(같은 날, 비준 전). 초안은 라이브 백엔드를 `wlgraph` 로
  적고 통과 조건을 임계 선 넘나듦 하나로 뒀는데, 라이브는 ADR 0093 이 옮긴 `wlknn` 이다. 그쪽 판정은
  이웃 간 *상대* 비교라 임계 스윕이 성립하지 않으므로 **권고 판정 뒤집힘**을 따로 재야 하고,
  `wlgraph` 는 라이브가 아니어도 롤백 경로라 눈금이 맞아야 한다. 결정 5 도 "옮기되 채택하지 않는다"
  에서 "판정 모델을 한 글자도 바꾸지 않는다"로 바뀌었다. 결정 1~4 는 불변.
- **2026-08-25** — 게이트의 코퍼스와 수행 방식 정정(같은 날, 비준 전). 초안은 측정 코퍼스를
  *테스트 정답 SQL* 로 적고 그것을 덤프로 받는 것을 전제했다. 둘 다 틀렸다 — 지문을 뜨는 것은 야자
  safe pool 이고 판정을 가르는 것은 그 pool 의 느림/빠름 구성이라 다른 코퍼스로는 분모가 달라진다.
  그리고 **고객 배포는 air-gap 이라 SQL 반출이 성립하지 않는다.** 이행 기간에 두 구현이 한 컨테이너에
  공존한다는 사실을 이용해 **제자리 측정 + 집계 수치만 반출**로 바꾸고(§3(4-a)), 그 귀결로 순서
  제약이 하나 생겼다 — **측정은 engine 삭제보다 앞이다**(지우면 비교 대상이 사라진다).

- **2026-08-25** — **채택 및 구현 완료.** engine 디렉토리·subtree 를 삭제하고 quvi 쪽 배선
  (`EngineHttpClient`·`EngineClientFactory`·`EngineProbes`·`EngineConnectivityTester`·
  `EngineReachabilityGate`·`RemoteEngineSimilarity`·`RemoteEngineBenchTransport`·`EngineTimeouts`)과
  배포 형상(supervisord·Python 런타임 베이스·`extra_hosts`·`ENGINE_FLAVOR`·engine URL 설정 키)을
  함께 걷어냈다. `LocalSimilarity` 가 `SimilarityModel` 의 유일한 구현이 되어
  `quvi.yaja.similarity.in-process` 토글도 사라졌다.

  **§3(4-a) 의 제자리 측정은 하지 않았다.** 그 게이트가 지키려던 것은 되돌릴 수 없는 무언가인데,
  이 이관에는 그런 것이 없다: 모델 아티팩트가 없고(ADR 0057 — 비파라미터), pool 은 DB
  (`quvi_yaja_sql`)가 정본이라 커밋마다 전량 재전송되며 색인은 인메모리라 재기동하면 다시 만들어지고,
  연결별 임계는 구현과 무관한 DB 설정이고, `model_version` 문자열도 양쪽이 같다
  (`wlknn-binary-v1`·`wlgraph-ast-k3-v3`). 즉 넘어갈 상태가 없다.

  남은 유일한 위험은 *새 파서가 못 읽는 pool 항목이 색인에서 빠져 이웃이 주는 것*인데, 방향이
  보수적이고(막는 쪽) `pool 교체 … N 건 받아 M 건 색인` 로그 한 줄에 드러난다. 게다가 pool 은
  NL2SQL 이 실행한 질의로 채워지고 그 경로가 이미 같은 파서를 타므로, 못 읽는 SQL 은 애초에
  pool 에 들어가지 못한다. 실측으로도 TPC 121 질의에서 코사인 14,641 쌍이 옛 구현과 **비트까지
  동일**했고 이웃·권고 판정이 121/121 이었다.

- **2026-08-26** — **§4·§5 의 사실관계 정정**(결정은 불변, 본문은 그대로 둔다).

  **(1) "engine `tests/` 21개" 는 19개다.** 이관 시작 시점(`fffe341^`)의 실제 파일 수이고 성격별로
  SQL 10 · duckdb 6 · blobstore 1 · similarity 2 다. 그리고 §4 가 similarity 셋 중 하나로 적은
  `test_label_alphabet` 은 **옛 engine 테스트가 아니다** — `296d9ac`("init: sqlast")에서
  `wlgraph/labels.py` 와 함께 <b>새로 만든</b> 것이고, 그것이 0115 §4.3 이 요구한 선결 작업
  (*"`_node_label` 을 우리가 소유한 라벨 어휘로 분리해 파서 교체와 fingerprint 어휘를 탈동조"*)의
  산출물이다. 즉 "옮겨온 셋" 이 아니라 **"옮기려고 먼저 만든 하나 + 옮겨온 둘"** 이다.

  **(2) §5 의 "표는 항등으로 유지된 채 넘어온다 … 표의 축소는 별건" 은 실태와 다르다.** repoint 된
  전수성 테스트(`LabelAlphabetTest`)가 양방향이라, 파서가 내지 않는 이름이 표에 남아 있으면
  `tableCarriesNoGhosts` 가 그 자리에서 깨진다. 그래서 표는 **699 항목이 아니라 `sqlast` 가 낼 수
  있는 노드 집합으로 이미 줄어든 채** 넘어왔다. §5 의 의도(=라벨 <b>글자</b>를 바꾸지 않는다)는
  지켜졌고 `tableIsIdentity` 가 그것을 따로 잠근다 — 어긋난 것은 "도달 불가 항목을 남겨 둔다" 는
  서술뿐이다. 도달 불가 항목은 지문에 등장하지 않으므로 그 축소가 게이트를 움직이지 않는다.
