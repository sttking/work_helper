# Column Label 정리

Column Label 은 답의 표에 보이는 결과 열 이름이다. 이름은 이 순서로 정해진다.

1. **Semantic Layer label** — 결과 열이 Semantic Layer column 으로 되짚어지면 그 column 의 label.
2. **Column Label 저장소** — 1이 없으면 결과 헤더 이름으로 저장소의 ACTIVE 행. 운영자가 정한 행이 예전에 자동으로 굳은 행보다 먼저다.
3. 둘 다 없으면 정해진 이름이 없다. 자동으로 짓거나 굳히는 것은 없다 — 사람이 정하거나 승인해야 이름이 선다. 남아 있는 PENDING 행은 예전에 자동으로 지은 것이고, 승인하기 전에는 쓰이지 않는다.

**판단은 운영자가 한다.** 운영자가 가리킨 열이나 고른 행만 고친다. 테스트 진단 중에 이름이 이상해 보여도 스스로 고치지 말고 운영자에게 알린다 — 저장소에서 내린 이름은 사람이 다시 정하기 전에는 돌아오지 않는다.

## 1. 지금 이름과 출처를 본다

`ListColumnLabels(columns=[운영자가 가리킨 열])`. 헤더 이름 그대로 넣는다. `shownFrom` 이 어느 쪽을 고칠지 알려 준다.

- `SEMANTIC_LAYER` — Semantic Layer label 이 이기고 있다. 저장소를 고쳐도 안 보인다.
- `SEMANTIC_LAYER_DIFFERS_BY_TABLE` — 같은 이름의 column 이 여러 table 에 있고 label 이 다르다. 운영자에게 어느 table 의 열인지 묻고 `TableName.columnName` 으로 고친다.
- `COLUMN_LABEL_STORE` — 저장소 행이 보이고 있다.
- `NONE_AUTHORED_ON_NEXT_ANSWER` — 정해진 이름이 없다. 다음 답이 새로 짓지도 않는다.

## 2. 고친다 — `EditColumnLabel`

어디에 쓸지는 도구가 정한다. 응답의 `target` 을 운영자에게 그대로 알린다.

| 운영자의 말 | 호출 | 반영 |
|---|---|---|
| "이 열 이름은 X 로" | `label="X"` | Semantic Layer column 이면 working Branch(병합 전까지 배포된 답엔 안 보임), 아니면 저장소에 운영자 값으로 즉시 |
| "이 이름 틀렸어, 내려" | `remove=true` | Semantic Layer label 이면 비움(Branch), 저장소면 ACTIVE 행을 거절(즉시) |
| "이 열들 이름은 각각 …로" (열이 여럿, "전부" 포함) | `labels=[{column, label}, …]` | Semantic Layer column 만 working Branch 에 한 번에 쓴다. 호출 하나에 최대 200개 — 남은 것은 다음 호출로. 응답의 `items` 에서 바뀜·이미 같음·못 찾음·모호함·거절을 항목마다 알린다. 안 된 항목은 이름과 까닭을 운영자에게 알린다 |

저장소에 행이 없는 열(`NONE_AUTHORED_ON_NEXT_ANSWER`)의 첫 이름은 `label` 과 함께 `displayType` 을 넣는다 — 답에 나온 그 열의 값에 맞는 타입이다. 가릴 수 없으면 운영자에게 묻는다. 카드에도 보인다.

**저장소 쓰기는 확인 카드를 운영자가 눌러야 반영된다.** 호출은 바뀔 내용만 돌려주고(`confirmRequired=true`) 운영자 앞에 확인 카드를 세운다. 다시 불러 적용하지 말고 말로 동의를 받지도 않는다 — 카드가 무엇을 바꾸는지(어떤 행이 내려가거나 문구가 바뀌거나 밀려나는지, Universe 전체에 바로 반영된다는 것)와 그 카드에서 적용하거나 취소한다는 것을 알린다. 적용됐다고 말하기 전에 `ListColumnLabels` 로 다시 읽는다. 카드를 그릴 화면이 없는 채널(MCP)에서는 반영되지 않으니, 사람이 Column Label 화면에서 하도록 알린다.

## 3. 내릴까, 정할까

- **질문 하나에만 맞는 이름**("2026년 총매출", "강남지점 잔액")이 쌓였으면 내린다. 다른 질문에 그 이름이 재사용되는 것이 이 저장소의 사고다.
- **운영자가 바른 이름을 알면** 내리지 말고 이름을 정한다(`label`). 내리기만 하면 그 열은 이름 없이 남는다.
- **원본 column 이 그대로 나온 열**이면 저장소보다 Semantic Layer label 이 오래간다 — 버전 diff 로 검토되고 저장소보다 먼저 쓰인다. `EditColumnLabel` 은 그런 열을 알아서 Semantic Layer 로 보낸다.
- **같은 헤더가 서로 다른 계산에 쓰이는 열**(예: `amt` 가 어떤 답에선 매출 합계, 어떤 답에선 비용 합계)에 이름을 정하면 그 이름이 모든 답에 붙는다. 운영자에게 이 점을 말하고 정한다.

## 4. 훑어보고 여러 행을 한 번에

운영자가 "쌓인 라벨 좀 보자" 하면 `ListColumnLabels()`(기본 ACTIVE, 최근 것부터, `status` 로 PENDING·REJECTED·DEACTIVE). `reviewedBy` 가 `auto-gate` 인 행이 예전에 자동으로 굳은 것이다. 질문 하나에만 맞는 이름으로 보이는 행을 골라 운영자에게 보인다.

운영자가 그중 여러 행을 한 번에 승인·거절·비활성하라고 하면 `EditColumnLabel(ids=[그 행들의 id], action=APPROVE|REJECT|DEACTIVATE)`. 운영자가 고른 행의 id 만 넣는다 — 운영자가 고르지 않은 행을 보태지 않는다. 이것도 저장소 쓰기라 2의 확인 카드로 간다. 카드는 바뀌는 행마다 열·문구·지금 상태 → 누르면 될 상태를 보이고, 이 Universe 의 행이 아니거나 그 action 이 받지 않는 상태인 id 는 빠진 채 응답 message 에 적혀 온다 — 그것도 운영자에게 알린다.

| action | 받는 행 | 결과 |
|---|---|---|
| `APPROVE` | PENDING·REJECTED | ACTIVE — 운영자가 정한 행으로 다음 답부터 쓰인다 |
| `REJECT` | PENDING·ACTIVE | REJECTED — 문구가 틀렸다는 표시. 자동으로 되살아나지 않는다 |
| `DEACTIVATE` | ACTIVE·REJECTED | DEACTIVE — 문구를 판단하지 않고 내린다. 자동으로 되살아나지 않는다 |

한 열의 이름을 내리거나 정하는 것은 여전히 2의 `remove`·`label` 이다 — 그쪽은 쓸 자리(Semantic Layer 인지 저장소인지)를 도구가 정한다.

## 5. 누가 언제 바꿨나

"이 라벨 누가 바꿨어?", "최근에 뭐가 바뀌었어?" 에는 `ListColumnLabels(view=history, columns=[그 열])` — 열을 빼면 Universe 전체의 최근 줄이다. 줄마다 행 id·바꾼 종류·문구와 상태의 전후·actor 가 온다. actor 가 `auto-gate` 면 예전의 자동 저장이나 자동 굳힘이고, 아니면 화면이나 agent 로 바꾼 사람이다.
