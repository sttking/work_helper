# 8fcw5t. LLM 설정·agent 설정·채점 기본값은 version 의 값이다 — branch 에서 바꿔 test 하고 PR 로 main 에 오른다 — Decision Record

> Date: 2026-10-13
> 영향 도메인: sl_version · universe · test_infrastructure · semantic_layer_retrieval · pipeline
> 관계: ADR [`0109`](0109-settings-follow-the-universe-axis.md) D2(Universe 설정 표)의 일부 항목을 version 으로 옮긴다.
> ADR [`9wrv2k`](9wrv2k-wiring-is-a-version-value.md)(배선은 version 의 값)와 같은 근거이고, ADR
> [`c4tq8w`](c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)(Test Case 는 version 축)이 막으려던 일이 채점
> 기본값에도 걸린다. ADR [`a9l6pt`](a9l6pt-roles-are-many-and-main-moves-only-by-approved-pr.md) 의 "main 은 승인된 PR 로만
> 바뀐다" 가 이 값들에도 걸린다.

## 1. 맥락 / Context

Universe 설정(`quvi_universe_config`)에는 그 Universe 의 모든 질의에 걸리는 값이 있고, 고치는 즉시 main 을 포함한 모든
version 에 걸렸다. 그중 셋은 운영자가 바꿔 가며 test 로 견주는 값이다.

- **LLM 설정** — 모델·endpoint·temperature·출력 상한·thinking·verbosity·effort·병렬 tool 호출·첫 tool 선택·재시도 횟수.
  node override 가 비운 칸을 채우는 아래 층이다. 9wrv2k 로 node override 는 version 에 올랐는데 아래 층은 밖에 남아,
  node 하나의 모델을 바꾸려면 PR 이 필요하고 기본 모델을 바꾸면 승인 없이 모든 version 의 답이 바뀌었다.
- **agent 설정** — expression·model top-K, 개인 custom context 켜기, QuviBot context 넘침 복구 횟수, DB 날짜 형식.
  매 질문의 retrieval 과 prompt 를 바꾼다.
- **채점 기본값** — 허용 오차, 행·열 순서 무시, 추가 열 허용, 더 넓은 범위 허용, 시간·tool 호출 상한. Test Case 마다의
  채점 설정(version 축)이 비운 칸을 채우는 아래 층이다. 고치면 c4tq8w 가 막으려던 "모든 version 의 잣대를 한꺼번에
  바꾸는 일" 이 그대로 일어났다.

`sl_version.md` §5 의 판정 축 둘 — 격리가 되나(Universe 안에 사나), gate 가 성립하나(사람이 고치고 매 요청 작동하고 test
로 검증되나) — 로 보면 셋 다 두 질문에 "예" 다.

## 2. 결정 / Decision

**위 세 묶음은 Semantic Layer version 의 값이다.** version 마다 한 벌이고, 정한 항목만 담는다 — 없는 항목은 제품
기본값으로 떨어진다. 다른 SL data 와 같은 규칙을 탄다.

- **fork 가 복사하고, diff 가 항목 하나(설정 키 하나)씩 세우고, merge·부분 merge·revert·항목 되돌리기·version 삭제가 함께
  옮기고 지운다.** diff category 는 `setting` 이다. 항목을 비우는 것도 변경이다(DELETED).
- **바꾸는 것은 branch 에서만이다.** active main 과 PR 이 열린 version 은 거절이다. 같은 값을 다시 보내는 것은 바꾸는 것이
  아니라 통과한다 — 화면이 한 번에 여러 칸을 보내도 main 에서 다른 칸의 저장이 막히지 않는다.
- **그 version 으로 도는 것은 그 version 의 값을 읽는다.** branch 에서 도는 질의·agent test·retrieval 흉내(tuning·
  simulation)는 그 branch 의 값으로, 그 밖은 active main 의 값으로 돈다. 개인 LLM 조정은 그 위에 그대로 얹힌다.
- **설치 흐름의 언어모델 고르기도 테이블 들여오기와 같이 설치 branch 에 쓰고 merge 한다.**
- **옛 Universe 설정의 값은 기동이 옮긴다.** 그 Universe 의 모든 version(지난 main 커밋 포함 — revert 의 대상이다)에 같은
  값으로 옮기고, Universe 설정에서 비운다.
- **SL export 가 `settings` 블록으로 싣고, import 는 들여오는 version 의 설정을 그 블록으로 통째로 바꾼다.** 블록이 없는 옛
  export 는 설정을 건드리지 않는다.

**Universe 에 남는 것**: test 배치 크기와 결과 보관 기간·개수(결과를 바꾸지 않는 운영 값), 고를 수 있는 모델 목록과 고객
화면 자리의 등급(누가 무엇을 쓰나), 배포 행의 키 파일·streaming·context window(배포 인프라).

**버린 접근**

- **Universe 설정에 두고 승인만 따로 걸기.** 승인 대기 중인 값을 시험할 자리가 여전히 없다 — 실험이 막히는 것이 문제의
  절반이다(9wrv2k 와 같은 이유).
- **LLM 기본값만 node override 로 흡수하기.** 채점 기본값과 top-K 는 node 의 값이 아니라 갈 자리가 없다. 그리고 node 마다
  같은 값을 적게 되어 "기본값" 이라는 한 칸이 사라진다.

## 3. 근거 / Why

0109 가 이 값들을 Universe 에 둔 근거는 "사람마다 갈리면 안 된다" 였고 그것은 그대로다 — version 도 사람이 아니라
Universe 안의 축이다. 그때 version 을 고르지 않은 것은 version 축이 SL 핵심만 들고 있었기 때문이다. 지금은 prompt·tool·
배선·Test Case 가 version 에 있고, "LLM 을 바꿔 test 를 돌려 본다" 가 운영자가 매일 하는 실험인데 그 실험의 절반(아래 층)만
밖에 있었다. 밖에 두면 실험이 곧 운영 변경이다.

## 4. 함의 / Consequences

- **`sl_version.md`** — I1 의 version 소속 목록과 변경 항목의 종류에 설정. §5 의 branch 방식 목록과 SL Version 관리 대상에
  설정. Universe 자체는 여전히 versioned 가 아니다 — 그 설정의 일부가 version 에 산다.
- **`universe.md`** — I9: LLM 선택·검색 폭·평가 기준은 Universe 마다 정해지되 그 Universe 의 version 의 값이다. 설정 해소의
  "Universe 설정" 이 그 version 의 값을 가리킨다.
- **`test_infrastructure.md`** — I61·I62 의 전역 설정은 version 의 값이다. 목록·저작 화면의 "전역 따름" 은 그 목록의
  version 의 값으로 그린다. main 에서는 읽기 전용이다.
- **`semantic_layer_retrieval.md`** — I9 의 운영 K 는 흉내 내는 그 version 의 K 다.
- **`pipeline.md`** — node override 가 비운 칸을 채우는 LLM 설정도 같은 version 의 값이다.

## 5. 의도된 비대칭 / 예외

- **이 축에 오르기 전에 찍힌 main 커밋에는 기동이 지금의 값을 옮겨 둔다.** 그 커밋으로 revert 하면 설정은 이행 시점의
  값으로 돌아간다 — 그 커밋이 찍혔을 때의 값은 기록된 적이 없어 되살릴 재료가 없다(9wrv2k 와 같다).
- **설정 화면의 한 탭에 version 의 칸과 배포의 칸이 섞여 있다.** LLM 탭의 키 파일·streaming·context window 는 배포의
  값이라 main 에서도 고쳐진다. 칸을 탭으로 다시 가르지 않고 version 의 칸만 main 에서 잠근다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성.
