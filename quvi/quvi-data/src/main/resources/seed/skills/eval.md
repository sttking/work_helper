# Eval

이 서버를 평소처럼 쓰는 agent 가 이 Universe 의 Eval Case 에 얼마나 잘 답하는지 재고, 한 번에 한 가지씩 고쳐 나간다. 시험을 모는 것은 너다. 서버는 질문을 내주고, 낸 SQL 을 그 Gold 와 견주어 판정하고, run 을 기록할 뿐이다. Gold 는 서버 밖으로 나가지 않으므로 시험받는 agent 가 스스로를 채점할 수 없다.

너는 **모는 쪽**이다. **답하는 agent** 는 각 질문에 답하는 쪽 — 서브 agent 든, 서브 세션이든, 맥락을 비운 뒤 한 케이스씩 답하는 너 자신이든. 맥락을 어떻게 비울지는 client 의 몫이다. 중요한 것은 각 질문이 사람의 질문처럼, 다른 것은 아무것도 모른 채 답해지는 것이다.

## 1. run 열기

`StartEvalRun` 을 한 번 부른다. 답하는 agent 의 `model` 과 `effort` 를 알면 밝힌다 — run 과 함께 기록되고, 모델이 다른 두 run 은 한 가지 변화가 아니다. `evalCaseIds` 나 `split` 은 일부러 좁힐 때만 준다 — 편집 뒤에는 그 응답의 `affectedTests.evalCaseIds` 가 그 편집이 닿는 케이스라 빠른 확인이 되지만, 설명이 바뀌어 처음으로 어떤 column 을 고르게 된 케이스는 거기 없으니 편집을 마쳤다고 말하기 전에 모든 케이스를 한 번 돈다. Branch 를 재려면 `branch` 를 준다(5절). 주지 않으면 run 은 main 에서 돈다.

`runId`, `cases` — 케이스마다 `evalCaseId`·`question`·`split` — 그리고 `connection` 이 온다: 답하는 agent 가 붙을 데이터 표면의 주소다(`path`, Branch run 이면 `?branch=…` 가 붙는다). `notEligible` 의 케이스는 SQL 하나로 답할 수 없어(이어지는 질문이 있거나 되묻기를 기대한다) 빠진다.

## 2. 케이스마다 새 맥락에서 답하기

답하는 agent 는 `connection` 이 가리키는 데이터 연결로 이 서버에 붙는다 — Branch run 이면 주소에 그 `?branch=…` 가 붙은 데이터 표면의 MCP 서버 항목이다(없으면 그 Branch 용으로 client 에 하나 더한다). 다른 연결로 낸 답은 판정받는 Version 과 다른 Version 을 읽은 답이다. Branch 연결은 읽기만 한다: 아래 도구를 내고 아무것도 쓰지 않는다.

케이스마다 답하는 agent 에게 **질문만**, 아래의 답 형식과 함께 준다 — evalCaseId·split·다른 질문·앞선 판정은 주지 않는다. 답하는 agent 는 평소대로 답한다:

- 데이터 표면의 instructions·prompt·skill;
- `ListTables`, 필요한 table 의 `GetTableSchema`(그 Expression·Join 이 지표를 계산하는 검증된 길이다), 질문이 코드값을 이름으로 말하면 `RetrieveCodeMapping`;
- `ExecuteSql` 로 SQL 을 돌려 결과를 확인한다.

답하는 agent 는 **답으로 삼을 SQL 하나**를 돌려준다 — 그 결과가 곧 답인 SELECT 다. 사람에게 되묻거나 포기할 것이면 SQL 없이 돌려준다.

그 SQL 은 혼자 돌아야 한다. `load: true` 로 보관한 표는 판정하는 자리에 없다. 보관한 표를 합쳐 만든 답이면 답하는 agent 는 한 문장으로 돌려준다: `loadedTable` 마다 같은 이름의 CTE 를 두고 그 본문에 보관할 때 돌린 SELECT 를 넣은 뒤, 합치는 SELECT 를 잇는다. 그 문장을 `load` 없이 `ExecuteSql` 로 한 번 돌려 결과가 같은지 확인한다.

답하는 agent 는 `StartEvalRun`·`SubmitEvalAnswer`·`ReadEval` 를 부르지 않고, 다른 케이스나 그 결과를 읽지 않는다. 판정을 보면 질문이 아니라 채점기에 맞춰 답을 고친다.

## 3. 내기

답이 올 때마다 `SubmitEvalAnswer` 를 `runId`·`evalCaseId`·`sql` 로 부른다(agent 가 SQL 을 내지 않았으면 `sql` 을 뺀다). client 가 답하는 agent 의 소모를 알면 `inputTokens`·`outputTokens`·`elapsedMs` 도 준다 — 비용도 잰다.

케이스 하나에 run 마다 답 하나다: 두 번째로 내면 거절되므로 마지막 SQL 만 낸다. `train` 케이스는 판정·사유·답 결과의 앞 행을, `heldOut` 케이스는 판정만 돌려준다. 정의하지 않은 보관 표를 읽는 SQL 은 거절되고 그 케이스의 답을 쓰지 않는다: 같은 답하는 agent 에게 위의 한 문장으로 다시 쓰게 해서 낸다. `remaining` 이 남은 수이고, 마지막 답으로 run 이 끝난다.

## 4. 이전 run 과 견주기

`ReadEval(view=status, runId=…)` 를 부른다. split 마다 판정을 세고, `vsPrevious` 에서 직전에 끝난 run 과 split 마다 견준다: `regressed`·`improved`·`moved`, `successRate` 의 변화, 그리고 `noise` — 같은 조건의 최근 run 들에서 정답률이 흔들린 폭이다. `withinNoise` 가 true 면 그 변화가 흔들림보다 크지 않다: 개선이 아니다. `withinNoise` 가 null 이면 흔들림을 모른다 — 작은 변화를 진짜로 읽기 전에 같은 조건으로 다시 돌려 잰다. `sameConditions` 가 false 면 그 밖에 바뀐 것을 `conditionDiff` 가 말한다(모델·client·설정).

## 5. 고치기 — 한 번에 한 가지, Branch 에서

1. train 실패를 읽는다: `ReadEval(view=status, runId=…, evalCaseIds=[…])` 가 train 케이스마다 질문·Gold·답의 SQL·사유를 준다. held-out 케이스에는 읽을 상세가 없다 — 그래서 공정한 검사로 남는다. 여기서 읽은 것은 모는 쪽인 너의 것이다: Gold·사유 같은 실패 상세를 답하는 agent 에게 넘기지 않는다.
2. 여러 실패가 함께 가진 원인 하나를 찾는다 — 빠지거나 틀린 Expression·Join·column 설명·Code Mapping·memory·skill.
3. 이 고치기의 변경만 든 Branch 에서 한다. 운영자 연결에서 `CreateBranch` 가 main 에서 Branch 를 열고 편집을 그리로 옮긴다. 연결이 이미 다른 일이 든 Branch 에 있으면, 먼저 사람에게 `branch` prompt 로 main 으로 옮겨 달라고 한다 — 남의 변경이 섞인 run 은 네 변경에 대해 아무것도 말하지 않는다.
4. 고치기 **전에** 그 Branch 에서 한 번 돌린다: `StartEvalRun` 에 `branch` 로 그 이름을 주고, 답하는 agent 는 돌아온 `connection` 으로 붙인다. 이 run 이 기준이다: 고친 뒤의 run 과 같은 종류의 연결로 읽어서, 견줌이 그 변경만을 잰다.
5. Branch 에서 **한 가지만** 고치고, 같은 `branch`·`split`·`model`·`effort` 로 다시 돌린다. `vsPrevious` 가 그 Branch 의 바로 앞 run 과 견준다.
6. **train 과 held-out 이 둘 다** `withinNoise` 를 넘어 좋아졌을 때만 남긴다 — 그러면 그 Branch 의 마지막 run 이 다음 변경의 기준이다. 어느 한쪽이 떨어졌거나 흔들림 안이면 되돌린다: 그 변경에 `EditVersions` op `discardChanges` 카드를, 또는 Branch 를 버리려면 op `closeBranch` 카드를 세워 사람이 확인하게 한다.
7. 비용도 목표다: 정답률이 같은 두 변화 중 token 과 시간을 덜 쓰는 쪽을 남긴다.
8. merge 는 하지 않는다. 남긴 변경이 Branch 에 모이면 사람에게 merge 를 청한다. Pull Request 를 원하면 `EditVersions` op `openPullRequest` 카드를 세워 사람이 확인하게 한다. merge 뒤 main 에서 다시 잰다.

사람에게 무엇을 고쳤는지, split 마다 전후 정답률, 그 차이가 흔들림을 넘는지를 알린다.
