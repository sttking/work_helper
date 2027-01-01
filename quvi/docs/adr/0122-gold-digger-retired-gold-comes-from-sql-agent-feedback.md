# 0122. Gold Digger 폐기 — gold SQL 은 별도 agent 가 캐는 것이 아니라 sqlAgent 실행에 대한 피드백에서 나온다 — Decision Record

> Date: 2026-08-28
> 영향 도메인: gold_digging (**도메인 폐기** — spec 파일 삭제), sql_novelty (gold 생산의 단일 소유자로 승격),
>   test_infrastructure (등록 경로 하나 소멸), sql_eval (I45 의 *근거* 교체), quvibot·tui (mode 소멸),
>   semantic_layer (의도적 미사용 소비자 소멸), mcp_server_forward (§9 표면 판단 대상 소멸), context (seed prompt·tool 소멸)
> 관계: ADR [0073](0073-gold-digging-tool-agent-and-one-at-a-time-adjudication.md) 과
>   [0076](0076-gold-digger-deferred-adjudication-and-open-conversation.md) 을 **대체**한다. 둘의 내부 설계
>   판단(도구를 쥔 agent·하나씩 판정·거절 이유 누적·판정 보류)은 틀리지 않았다 — 그 판단들이 붙어 있던
>   **도구 자체**가 사라진다.

## 0. 요약 / TL;DR

gold SQL 은 **semantic layer 를 무엇으로 고칠지 정하는 기준**이다. 그런데 지금 그 기준을 만드는 경로가
둘이고, 그중 Gold Digger 는 **런타임이 실제로 무엇을 틀리는지와 무관한 자리**에서 정답을 만든다 — 운영자가
질문을 지어내고, raw DDL 위에서 별도 agent 가 후보를 파고, 사람이 고른다. 그렇게 모인 정답 분포는 채점은
할 수 있어도 **무엇을 고쳐야 하는지는 말해주지 않는다.**

**Gold Digger 를 폐기한다.** gold SQL 은 앞으로 오직 **sqlAgent 가 실제로 실행한 답변에 대한 사후 피드백**
에서만 만들어진다 — SQL Novelty 검수 큐(PENDING→GOLD), 좋아요 self-service 승급, 보고서 등록의 positive
후보 풀. 그 결과 정답이 semantic layer 가 만든 SQL 이 되므로 **0073·0076 이 지키던 "raw DDL only, SL 큐레이션
미사용" 요구는 함께 폐기**된다. 독립성의 원천은 raw 스키마가 아니라 **사람의 승인**으로 이사한다.

## 1. 맥락 / Context

Gold Digging 은 "운영자가 한 자연어 질문에 대한 정답 SQL 을 대화형으로 캐내 agent-test 케이스로 등록"하는
도구다(`gold_digger.md` §1). 0073 이 그 후보 생성기를 SQL 실행 도구를 쥔 agent 로 바꿨고, 0076 이 판정
보류와 대화 단위 세션을 추가했다. 그 뒤 진입 채널이 콘솔(TUI mode)과 설치 흐름의 첫 질문 칸(`/setup/dig`)
둘로 늘었다(`gold_digger.md` I13).

**같은 기간에 gold 를 만드는 다른 경로가 자랐다.** SQL Novelty 는 실사용 NL2SQL 답변을 기존 gold 와 비교해
NOVEL 을 검수 큐에 올리고, 운영자 승인 시 **생성 SQL 이 곧 gold SQL 이 된다**(`gold_digger.md` §4 승인).
여기에 두 갈래가 더 붙었다 — 사용자의 좋아요가 PENDING 을 운영자 없이 GOLD 로 승급시키고(§5 의도된 예외),
질의를 보고서로 등록한 행위가 SQL 내용/구조 축으로 결합되는 **별개의 positive gold 후보 풀**을 만든다(§5).

즉 gold 생산 경로는 이미 둘이다. 문제는 그 둘이 서로 다른 것을 만든다는 데 있다. 넷:

**(a) 한쪽만 실사용에 붙어 있다.** Novelty 가 만드는 gold 는 정의상 *누군가 실제로 물어본 질문*이다.
Gold Digger 가 만드는 gold 는 *운영자가 지어낸 질문*이다. 두 분포를 한 셋에 섞으면 회귀 테스트의 통과율이
무엇을 뜻하는지 말할 수 없다 — 실사용 커버리지인지 운영자의 상상력인지 구분되지 않는다.

**(b) 별도 agent 의 정답은 고칠 곳을 가리키지 못한다.** continual learning 에서 gold 가 하는 일은 채점이
아니라 **다음 수정의 지목**이다. "SL 을 어떻게 고쳐야 하나"는 *런타임이 실제로 틀린 지점*에서만 나온다.
Gold Digger 의 정답은 런타임을 한 번도 통과하지 않은 SQL 이라, FAIL 이 나도 그것이 SL 의 결함인지 애초에
런타임이 도달할 수 없는 표현인지 갈리지 않는다. **피드백 루프가 닫히지 않는다.**

**(c) 그 독립성이 값을 못 한다.** `gold_digger.md` I3·§5 는 raw DDL only 를 예외 없이 못박았다 — "정답이
큐레이션 편향을 물려받으면 그걸로 채점하는 회귀 테스트가 *큐레이션과 얼마나 일치하나*를 재게 된다." 이
논증은 gold 의 지위가 **외부 기준점**일 때 성립한다. 그런데 gold 를 SL 수정의 입력으로 쓰는 순간 필요한
것은 외부 기준점이 아니라 **런타임이 도달한 답과 사람이 원한 답의 차이**다. 차이를 재려면 한쪽이 런타임의
산물이어야 하는데, raw DDL 요구는 정확히 그것을 금지한다.

**(d) 유지비가 실사용 분포와 무관한 표면에 든다.** 별도 agent 조립·전용 prompt·전용 tool 둘·TUI mode·
pipeline type·workflow type·판정 창구 구현 둘(콘솔 blocking + web polling)·설치 화면의 dig 단계가 모두
이 도구 하나를 위해 서 있다. PR 1208 이 브라우저 콘솔에서 mode 를 걷어낸 것도 같은 압력의 결과였다 —
판정이 대화 안에서만 오가 옆에 펼쳐 둘 화면이 없는 모드였다.

## 2. 결정 / Decision

1. **Gold Digger 를 폐기한다.** agent·도구·세션·판정 창구 둘·TUI mode·pipeline/workflow type·seed
   prompt·seed tool·설치 흐름의 dig 단계를 전부 걷어낸다. `gold_digger.md` 는 spec 에서 삭제한다.
2. **gold SQL 은 sqlAgent 실행에 대한 피드백에서만 나온다 — 그 피드백 표면을 강화하는 것이 Gold Digger
   를 대체한다.** 그 축은 이미 셋이 서 있고 전부 `gold_digger.md` 가 소유한다 — 운영자 검수 승급
   (PENDING→GOLD), 좋아요 self-service 승급, 보고서 등록의 positive 후보 풀. **Gold Digger 를 없애는
   대가는 그 축을 두껍게 하는 것으로 치른다** — 별도 발굴 도구를 두는 대신 sqlAgent 가 실제로 한 일에
   대한 신호를 더 받는다. 무엇을 어떻게 두껍게 할지는 이 ADR 이 열거하지 않는다. 이 ADR 이 정하는 것은
   **gold 가 그 축에서만 나온다**는 것이다.
3. **"raw DDL only, SL 큐레이션 미사용" 요구를 폐기한다** (`gold_digger.md` I3 및 §5 비대칭 표 전체).
   gold SQL 은 앞으로 SL 큐레이션을 쓴 sqlAgent 의 산물이다. **독립성의 원천은 사람의 승인으로 이사한다**
   (§3).
4. **known-wrong 후보의 정답 보충은 SL 을 쓰는 일반 대화로 한다.** `gold_digger.md` §4 의 known-wrong
   계약("질문은 보존하되 정답 SQL 을 운영자가 보충")이 유일한 수동 저작 자리로 남고, 그 자리에서 쓰는
   도구는 raw DDL agent 가 아니라 SL 을 쓰는 평범한 대화다.
5. **설치 흐름의 첫 질문 칸은 dig 가 아니라 첫 chat 질문이 된다.** `gold_digger.md` §4 의 cold-start
   contract 가 이미 이 자리를 덮는다 — 비교 기준이 0건이면 LLM 호출 없이 곧장 NOVEL→PENDING 으로 큐에
   오른다. 갓 설치한 사용자의 첫 질문은 그대로 첫 gold 후보가 된다.
6. **"채택은 화면에 SQL 을 띄운 채 명시 창구로만 받는다" 는 계약은 살아남고 거처만 옮긴다.** 0076 §2-2
   가 세운 이 규칙은 novelty 검수 화면의 승인 동작이 이미 만족한다. 좋아요의 self-service 승급이 그에
   대한 의도된 예외라는 기록(`gold_digger.md` §5)도 그대로 선다.
7. **enum 값까지 제거한다 — 껍데기로 남기지 않는다.** `PipelineType`·`PipelineNodeType`·`PromptType`
   의 `GOLD_DIGGER` 를 지운다. 이미 배포된 DB 행이 그 값을 문자열로 들고 있으므로 **값 제거는 그 행을
   정리하는 Liquibase changeset 을 동반할 수 있다**(§4). 반면 Gold Digger 로 등록된 기존 gold SQL
   케이스는 **소급 삭제하지 않는다** — 출처와 무관하게 유효한 gold 다.

### 버린 접근

**(가) 둘을 병행 유지.** Gold Digger 를 남기고 novelty 와 함께 쓴다. **기각** — 맥락 (a) 가 그대로 남고,
그것이 이 결정의 이유 전부다. 병행은 "정답 분포가 무엇인가" 라는 물음을 영구히 미결로 두는 선택이다.
유지비(맥락 d)는 부차적 이유일 뿐, 진짜 비용은 **회귀 테스트 결과의 해석 불가능성**이다.

**(나) Gold Digger 를 novelty 검수 안의 "정답 보충 도구"로 축소.** known-wrong 후보(§2-4)에 정답을
채워 넣는 자리에 raw DDL agent 를 남기는 안. 매력적이지만 **기각** — 그 자리에서 필요한 것은 *여러
후보를 파는 루프*가 아니라 *이 질문 하나의 정답*이고, 질문·발화·틀린 SQL·실행 결과가 이미 화면에 있다.
그리고 raw DDL 을 고집하면 §2-3 이 뒤집은 부등호가 이 한 자리에만 되살아나 — 보충된 정답만 SL 과 독립하고
승인된 정답은 아닌 — **정답 분포가 두 규칙으로 쪼개진다.** 남기는 순간 별도 agent 조립도 함께 남는다.

**(다) SL 독립 채점 셋을 별도 트랙으로 유지.** raw DDL gold 를 "SL 격차 측정용" 별도 셋으로 분리 보존하는
안. **기각** — 측정하려는 것이 바뀌었다(맥락 b). SL 이 도달할 수 없는 정답과의 거리는 *숫자로는* 의미가
있지만 **행동으로 옮길 수 없는 숫자**다. 실수요가 생기면 그때 별건으로 세운다.

## 3. 근거 / Why

**부등호를 뒤집은 것은 gold 의 지위 변화다.** 0073 시점에 gold 는 **회귀 테스트의 기준점**이었고, 그
지위에서는 SL 독립이 옳다 — 기준점이 측정 대상에 오염되면 안 되기 때문이다. continual learning 에서
gold 는 **SL 을 고치는 입력**이다. 그 지위에서는 독립성보다 **실사용 실패에 붙어 있는 것**이 우선한다.
아무도 안 물어본 질문의 정답은 어디를 고칠지 알려주지 않고, 고칠 곳을 모르는 기준점은 채점표만 만든다.

**순환처럼 보이는 것이 순환이 아닌 이유 — 독립 신호는 처음부터 사람에게 있었다.** "SL 이 만든 SQL 로
SL 을 고친다"는 자기확인처럼 읽힌다. 그러나 gold 가 되는 SQL 은 **사람이 실행 결과를 보고 승인한 것만**
이다(검수 승급·좋아요·보고서 등록 셋 다 사람의 행위다). 사람의 승인은 SL 의 출력이 아니므로 루프는
거기서 끊긴다. 되짚어 보면 0073 도 판정 권한만은 절대 기계에 넘기지 않았다(`gold_digger.md` I12) —
즉 **독립성의 진짜 원천은 그때도 사람이었고, raw DDL 은 그 사람에게 SL 편향된 초안을 보여주지 않으려는
보조 장치**였다. 이 결정은 본체를 그대로 두고 보조 장치만 뗀다.

**얼어붙은 SL 출력은 오히려 좋은 회귀 기준이다.** novelty 가 등록하는 gold 는 "SL 버전 N 에서 사람이
맞다고 승인한 답"의 스냅샷이다. 이후 SL 을 고쳐 그 케이스가 깨지면 그것은 **행동으로 옮길 수 있는 신호**
다 — 무엇을 언제 고쳐서 깨졌는지가 특정된다. raw DDL gold 가 깨질 때는 그 특정이 안 된다.

**cold start 는 실제로 문제가 아니다.** `gold_digger.md` I13 이 web 채널을 정당화한 근거는 "갓 설치한
사용자의 범위야말로 gold SQL 이 0건" 이었다. 그런데 gold 0건은 novelty 가 **이미 계약으로 다루는 상태**다
(§4 cold-start: 비교 corpus 0건이면 검색 없이 NOVEL). 첫 사용자가 chat 에서 첫 질문을 하면 그 답변이 곧
첫 후보가 된다. 설치 흐름이 필요했던 것은 *정답을 그 자리에서 확정하는 것*이 아니라 *gold 셋이 비어 있지
않게 만드는 것*이었고, 후자는 질문을 시작하는 것만으로 충족된다.

**잃는 것을 정직하게 적는다.** ① **SL 이 체계적으로 틀린 영역은 사람도 편향된 후보만 보게 된다.** 승인
문턱이 "결과를 보고 맞다고 판단"이므로, 그럴듯하게 틀린 결과는 gold 로 굳을 수 있다. 완화 수단은 부정
신호 경로(신고·known-wrong 재분류)와 사람의 결과 검토뿐이고, 그것은 raw DDL 이 주던 보호보다 약하다.
② **아무도 아직 안 물어본 질문에 정답을 미리 박을 수단이 사라진다** — gold 셋이 전적으로 반응적이 된다.
③ **거절 이유의 누적 되먹임**(0073 이 이 도구의 "가장 비싼 자원"이라 부른 것)이 도구와 함께 사라진다.
그 자리를 대신하는 것은 §2-2 의 피드백 축 강화이지, 같은 루프의 이식이 아니다.

## 4. 함의 / Consequences

- **`gold_digger.md`** — **삭제.** 도메인이 소멸한다. 그 안에서 살아남는 주장은 둘이고 둘 다 거처를
  옮긴다: **(i)** 채택을 화면에 SQL 을 띄운 채 명시 창구로만 받는다(I12·§4 채택 창구) → `gold_digger.md`
  의 승인 계약이 이미 만족하므로 문장으로 정착시킨다. **(ii)** register 의 `(universeId, inputQuestion)`
  중복 거부(I10) → gold 등록 경로 전체에 걸린 규칙이므로 `test_infrastructure.md` 또는 novelty 승인
  계약이 소유한다. ⚠️ **I10 은 spec 이 ground truth 이고 코드가 아직 conform 하지 않은 gap 으로 표시돼
  있었다 — 거처를 옮기면서 그 gap 표시를 잃지 말 것.**
- **`gold_digger.md`** — **gold 생산의 단일 소유자가 된다.** §1 목적에 그 사실이 들어가고, cold-start
  contract 가 설치 흐름을 겸한다는 것(§2-5)이 명시된다. known-wrong 의 "정답 보충"(§4)은 **유일한 수동
  저작 자리**로 승격되므로 그 지위를 본문이 밝혀야 한다. §5 의 좋아요·보고서 등록 비대칭은 **불변**이며,
  Gold Digger 가 사라지면서 오히려 이 도메인의 중심 계약이 된다.
- **`test_infrastructure.md`** — gold SQL entity·저장 경로·평가 옵션 기본값 **전부 불변**. 등록 경로가
  하나 줄 뿐이다. 수동 등록 경로는 유지된다. `:358` 의 `gold_digger.md` I10 참조는 (i) 의 새 거처를
  가리키도록 바뀐다.
- **`sql_eval.md` I45** — **결론은 유지, 근거가 교체된다.** gold 가 SL wrapping rewrite 를 타지 않는다
  (`rewrite=false`)는 그대로 옳다 — novelty 가 등록하는 생성 SQL 은 **이미 물리 SQL** 이라 다시 rewrite
  하면 안 된다. 하지만 그 이유를 "운영자가 물리 스키마 기준으로 쓴, SL 과 독립한 ground truth 이므로
  (`gold_digger.md` I3)" 라고 적은 문장은 **거짓이 된다.** 새 근거는 "gold 는 승인 시점에 얼어붙은 물리
  SQL 이며, 이후 SL 편집이 정답을 움직이지 않는 것이 회귀 신호의 조건이다" 이다. 코드매핑 forward 치환
  (I45 본문)은 영향 없다 — 이미 코드값인 literal 을 no-op 으로 통과시키므로 런타임 산물 gold 도 그대로
  동작한다.
- **`quvibot.md`** — 세션 mode 목록에서 GOLD_DIGGER 가 빠진다(0076 §2-4 반전). mode 는 QuviBot·Alchemist
  둘이 된다. mode 별 대화 버퍼·reattach 의 mode 추종 배관은 남은 둘에 대해 그대로다.
- **`tui.md`** — I7 mode 목록이 셋에서 둘로 줄고, "Gold Digger 만 콘솔 밖에도 진입 channel 이 있다"
  (`:214`)와 "Gold Digger 는 브라우저 문이 없다"(`:230`)가 함께 사라진다. **PR 1208 이 브라우저에서
  이미 걷어낸 상태라 화면 쪽 잔여물은 없다.**
- **`semantic_layer.md`** — 큐레이션을 **의도적으로 사용하지 않는 유일한 소비자**가 사라진다. 이제 SL 을
  읽는 모든 경로가 큐레이션을 쓴다.
- **`mcp_server_forward.md`** — §9 의 "Gold Digger 표면 — 열지 않는다" 항목과 §-미결의 관련 조항이 대상
  소멸로 닫힌다. `ProposeCandidate`/`RunSql` 을 막던 벽의 *논거*는 다른 도구에도 걸리므로, 도구가
  사라진다고 그 논거까지 지우지 않는다.
- **`universe.md`** — 본문 수정 없음. I13 첫 조립 계약은 dig 를 언급하지 않는다. 바뀌는 것은 설치 화면
  구성뿐이다.
- **`context.md` / seed** — `prompts.yaml` 의 `gold_digger` 행과 `prompts/gold_digger.system.prompt`,
  `tools.yaml` 의 GOLD_DIGGER scope 도구 둘이 사라진다. **seed 는 insert-if-absent 라 이미 배포된 행은
  자동으로 지워지지 않는다** — 기존 배포에서는 운영자 콘솔 `/context` 또는 `editContext` 로 정리한다.
- **quvi 코드에서 동반 소멸** — `agent/golddig/` 전량(`CandidateAdjudicator`·`GoldDigSession`·
  `GoldDigSqlRunner`·`SqlProbe`·`tool/ProposeCandidateHandler`·`tool/RunSqlHandler`·`tool/dto/*`) ·
  `service/golddig/` 전량(`RawDdlContextBuilder`·`WebGoldDigService`·`WebGoldDigSession`·
  `WebGoldDigAdjudicator`) · `controller/GoldDigWebController` · `dto/setup/DigStateDto` ·
  `tui/server/GoldDigConsoleAdjudicator` · `TuiMode.GOLD_DIGGER` · `QuviBotComponentFactory` 의 gold
  digger 조립 · `QuviRuntimeConfiguration.goldDiggerPipelineSteps` 와 그 provider 경로 ·
  `AgentExecutor`·`Session`·`CompactCommand` 의 mode 분기.
- **web_quvi 코드에서 동반 소멸** — `templates/setup.html` 의 dig 단계와 `static/js/setup.js` 의 폴링·
  판정 배선, `dto/quvi/PipelineType` 의 값.
- **enum 값 제거에 딸린 데이터 정리** (§2-7). `WorkflowType` 은 enum 이 아니라 **String 상수 클래스**라
  상수를 지워도 과거 trace 행 읽기는 깨지지 않는다 — 그냥 컬럼에 남은 문자열이다. 깨지는 것은
  `PipelineType`·`PipelineNodeType` 쪽이다: `PipelineType.parseNames` 는 모르는 이름에
  `IllegalArgumentException` 을 던지도록 **의도적으로 fail-loud** 이고(값의 출처가 `joinNames` 뿐이라
  조용히 버리면 안 되므로), 그 값은 배포된 `quvi_prompt`·`quvi_tool`·`quvi_response_format` 행의 scope
  문자열에 남아 있다. **seed 는 insert-if-absent 라 그 행들이 저절로 지워지지 않으므로, 값 제거는 그
  행에서 `GOLD_DIGGER` 를 걷어내는 Liquibase changeset 을 동반할 수 있다.** ⚠️ 새 changeset 은 버전
  디렉토리를 임의로 고르지 말고 착수 시 사용자에게 확인한다.

**관측성.** `WorkflowType.GOLD_DIGGER` workflow 가 더는 생성되지 않는다. trace 4계층 계약
(`trace.md`)은 남은 agent 들에 대해 그대로다.

## 5. 의도된 비대칭 / 예외

- **gold 를 만드는 SQL 은 SL 큐레이션을 쓴 SQL 이고, 그 gold 로 SL 을 고친다.** 순환으로 읽히지만
  **사람의 승인이 사이에 있어 닫히지 않는다**(§3). `gold_digger.md` §5 의 비대칭 표 다섯 줄이 통째로
  소멸하고 그 자리에 이 한 줄이 선다.
- **gold 는 승인 시점에 얼어붙는다 — 이후 SL 편집을 따라가지 않는다.** 런타임 pred 는 항상 현재 SL 로
  다시 만들어지는 것과 대비된다. 그 비대칭이 곧 회귀 신호의 정의다(`sql_eval.md` I45).
- **좋아요는 운영자 없이 gold 를 만든다.** `gold_digger.md` §5 에 이미 의도된 예외로 기록돼 있으며,
  Gold Digger 가 사라져도 **예외의 지위는 그대로다** — 운영자 검수가 여전히 정식 경로다.

## Appendix

### Open questions

(없음)

### Changelog
- **2026-08-28** — 신규 작성. Gold Digger 폐기 결정, gold 생산을 sqlAgent 피드백 축 하나로 통일하고
  그 축의 강화로 대가를 치름, raw DDL 독립성 요구 폐기와 독립성 원천의 사람으로의 이사, enum 값까지
  제거(데이터 정리 changeset 동반 가능), 0073·0076 대체. 구현 미착수.
