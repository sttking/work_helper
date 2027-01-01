# 0159. retrieval 은 후보를 좁히고 확정은 LLM 이 한다 — 예외는 맥락이 이미 처리된 자리 둘 — Decision Record

⚠️ **Partially superseded by ADR [fjeyzg](fjeyzg-the-system-stops-converting-literals-the-agent-writes-code-values.md)** (2026-12-04) — 예외 (a) code mapping forward: Code Mapping 도 후보를 좁히고 agent 가 고른다. 원칙과 예외 (b)(WL 구조 지문), 외부 vector db 를 두지 않는 결정은 그대로 유효하다.

> Date: 2026-09-22
> 영향 도메인: semantic_layer_retrieval · code_mapping · note · gold_digger · yaja_and_predict_timeout
> 관계: 후속 서술 ADR 이다 — 새 결정을 내리지 않고, 이미 각 도메인이 따로 내린 결정들이 **한 원칙의 적용과 예외**라는 사실과 그 판단 축을 적는다.
>   원칙을 적용한 결정: [0041](0041-ek-document-digest-duckdb-catalog-and-sql-native-retrieval.md) (retrieve-narrow → LLM-select) · [0067](0067-ek-catalog-bm25-with-like-fallback.md)·[0107](0107-ek-digest-search-metadata-axes-retired.md) (lexical 안에서의 recall 분담).
>   예외를 세운 결정: [0001](0001-smq-deprecation.md) §3 (code mapping 의 가치 = 유사도 검색) · [0050](0050-safe-sql-pool-similarity-blocking.md)·[0057](0057-yaja-similarity-nonparametric-no-gpu-blobstore-ek-only.md)·[0093](0093-yaja-wlknn-runtime-evidence-verdict.md) (yaja 지문 판정) · [0131](0131-duplicate-is-a-fingerprint-not-a-judgement.md) (gold 중복 판정에서 LLM 을 걷어냄).

## 0. 요약 / TL;DR

quvi 의 retrieval 은 **recall 단계**다 — 후보를 K 안으로 좁히고, 그 안에서 무엇이 맞는지는 LLM 이 대화 맥락을 들고 고른다. 이 구조에서 벗어나 유사도 점수가 곧 확정인 자리는 둘뿐이다: **(a) code mapping** — 질의가 literal 하나이고 후보가 짧은 단어라 hybrid lexical 이 LLM 보다 정확하다; **(b) WL 구조 지문** — SQL↔SQL 은 자연어가 아니라 대화 맥락이 비교에 들어오지 않고, 구조 지문에는 눈금이 있다(yaja 게이트·gold 중복). 둘 다 **질의가 이 자리에 닿을 때 대화 맥락이 이미 처리돼 있는** 자리다. 외부 vector db 를 두지 않는 것은 이 원칙이 그 인프라의 주된 정당화 근거를 없애기 때문이다. 새 retrieval 자리가 생기면 §5 의 순서로 어느 쪽인지 정한다.

## 1. 맥락 / Context

같은 결론이 다섯 자리에 흩어져 있고 서로를 "동형이다" 로만 가리킨다.

- `semantic_layer_retrieval.md` I3 — "Model retrieval 은 LLM judgment 의 입력이지 대체가 아니다".
- ADR 0041 — EK 검색은 "retrieve-narrow → LLM-select, **SL retrieval 과 같은 구조**".
- `note.md` I(검색 능력) — "retrieval 은 후보를 좁히는 recall 단계이고 최종 선택은 agent — **SL 과 동형**".
- `code_mapping.md` §1 — "유사도 검색은 LLM 이 직접 하면 부정확하므로 시스템이 책임진다" — 위와 **반대 방향**인데 반대라는 자각이 없다.
- ADR 0131 — gold 중복 판정에서 "뺄셈에서 LLM 을 걷어낸다" — 역시 반대 방향이고, 근거는 "싸고 결정적" 이라 원칙과 대조되지 않는다.

그래서 새 retrieval 자리(예: Clip 검색, 첨부 테이블 발견)가 생겼을 때 어느 선례를 따를지 정할 기준이 없다. code mapping 을 본 사람은 "점수로 확정해도 되네" 로 가고, note 를 본 사람은 "LLM 이 골라야 하네" 로 간다. 둘 다 선례가 있으니 둘 다 맞아 보인다.

그리고 적힌 근거가 절반이다. 원칙 쪽은 **miss cost 비대칭**(테이블을 틀리면 결과가 틀린다)만 적혀 있고, 예외 쪽은 **인프라 비용**(embedding index 의 메모리·init·의존성)만 적혀 있다. 둘 다 비용 논리라 원칙과 예외가 왜 갈리는지 — 실제 판단 축 — 가 문서에 없다.

## 2. 결정 / Decision

### 2.1 원칙 — retrieval 은 pruning 이고 확정은 LLM 이다

retrieval 의 계약은 *recall* 이다: 정답이 top-K 안에 **들어 있으면** 된다(너그러운 recall 목표). *precision* — K 안에서 무엇을 쓸지 — 은 LLM 이 대화 맥락 전체를 들고 고른다. retrieval 결과를 confirmed selection 으로 쓰지 않는다.

이 원칙이 서는 자리: SL model retrieval(TableSelector 가 고른다), SL expression retrieval(agent 가 SQL 을 쓰며 고른다), note_catalog 검색(agent 가 `WHERE`/`ORDER BY` 로 좁히고 body 를 읽을지 고른다).

### 2.2 예외 (a) — 앞단이 맥락을 소비한 뒤의 literal↔값 매칭은 hybrid lexical 이 확정한다

code mapping forward 치환. 질의가 WHERE 자리의 literal **하나**("카뱅")이고 후보가 짧은 등록 명칭("카카오뱅크")이다. 여기서는 retriever 의 top-1 이 곧 치환이고 LLM 은 개입하지 않는다.

이 자리에 맥락이 **없는** 것이 아니다 — "카뱅" 이 무엇을 가리키는지는 맥락이 정했다. 다만 그 맥락은 **앞단의 sqlAgent 가 이미 소비했다**: 맥락을 든 LLM 이 질문을 읽고 그 literal 을 골라 SQL 에 박은 결과물이 여기 도착한다. 그래서 여기서 맥락을 다시 여는 것은 복구가 아니라 중복이다.

### 2.3 예외 (b) — SQL 은 맥락이 응결된 산출물이다, 구조 지문이 확정한다

SQL 한 편은 그 자체가 맥락을 다 쓰고 나온 산출물이라, SQL↔SQL 비교에 대화 맥락이 다시 들어올 자리가 없다. WL 구조 지문(`service/sql/fingerprint/`) 위의 두 소비자 — yaja 실행 안전성 게이트(WL-kNN 최근접의 계급으로 BLOCK/REVIEW/PASS)와 gold_digging 중복 판정(지문 코사인이 임계를 넘으면 중복). 둘은 **표현을 공유하고 판정을 공유하지 않는다**(ADR 0131 §5).

### 2.4 이 원칙이 외부 vector db 의 주된 근거를 없앤다

외부 vector db·retrieval 라이브러리를 두지 않고 in-memory + stdlib 로 구현한다(`semantic_layer_retrieval.md` I2).

이것은 원칙과 무관한 비용 판단이 아니다. vector db 가 값을 하는 것은 "검색이 정답을 찾아온다" 를 기대할 때인데, 이 원칙은 그 기대를 하지 않는다. 다만 원칙이 배제를 **강제**하지는 않는다 — pruning 만 해도 lexical recall 이 모자라면 embedding 이 답일 수 있다. 그래서 알고리즘으로서의 embedding 은 열려 있고(in-process strategy), 닫는 것은 외부 인프라다.

### 2.5 예외가 아닌 것

- **column label 적립** — 검색도 유사도 확정도 없다. 라벨이 얼릴 자격을 증명하지 않기 때문이다 — [0160](0160-labels-are-approved-by-default-reject-teaches-the-next-one.md) 이 판정기를 폐기하고 자동 승인 + reject 로 갔다. 그 ADR 이 이 원칙의 **적용 사례이자 한계 사례**다: 이 자리에 두려던 판정기가 원칙(LLM 이 고른다)에도 예외(짧은 단어라 lexical 이 확정한다)에도 속하지 않았고, 맥락을 보는 LLM 이 이미 앞단(LABEL 노드)에 있어 두 번째 판정이 중복이었다. **판단 축을 대면 '판정기를 두지 않는다' 가 답인 자리도 있다.**
- **GoldNeighborFinder** — 최근접 gold 를 찾지만 "판정이 아니라 확인 재료" 다. 사람에게 주는 pruning 이라 원칙 쪽이다.

### 2.6 버린 접근

**(가) 원칙을 spec 하나의 invariant 로 두기.** `semantic_layer_retrieval.md` I3 옆에 적으면 code mapping·gold_digger 를 읽는 사람은 못 본다. 도메인 횡단 판단 축은 어느 spec 의 소유도 아니다.

**(나) 예외 (a) 를 "LLM 이 못 해서" 로만 적기.** 그 문장은 이미 `code_mapping.md` §1 에 있는데 예외로 읽히지 않았다. *왜* 못 하는지 — 질의와 후보의 모양 — 가 없으면 다음 자리에 적용할 수 없다.

**(다) 예외 (b) 를 gold_digging 과 yaja 로 나눠 적기.** 같은 지문 모델의 두 소비자를 다른 예외로 세면 "맥락이 없고 눈금이 있다" 는 하나의 근거가 둘로 복제된다.

## 3. 근거 / Why

**출발점은 LLM 이 무엇에 강하고 무엇에 막히는가다.** transformer 는 맥락 처리에 강하다 — 여러 턴에 걸친 지시, 생략, 정정을 안에서 푼다. 막히는 것은 능력이 아니라 **context window 의 크기**다. lexical/embedding retrieval 은 바로 그 한계를 메우려고 들어온다. 즉 retrieval 의 존재 이유는 *정답을 찾아오는 것*이 아니라 *맥락 처리를 할 LLM 앞에 후보를 창 안에 들어갈 만큼 줄여 놓는 것*이다.

**vector RAG 가 흔히 실패하는 지점이 여기다.** "RAG 가 정답을 찾아온다" 를 기대하면 맥락 처리까지 embedding 에 떠넘기게 된다 — 대화 맥락에 의존하는 발화를 벡터 하나로 눌러 담아야 하고, 그 순간 위 문단의 분업이 무너진다. quvi 는 그 기대를 하지 않는다: lexical/embedding 은 pruning 까지, 확정은 맥락을 든 LLM.

**그래서 vector db 를 배제한다(§2.4).** pruning 만 할 도구에 재임베딩·인덱스·외부 인프라를 끌어올 이유가 없다. 카디널리티가 작다는 것은 그 판단을 편하게 해 주는 사정이지 이유가 아니다.

**판단은 두 단계다. 1차 축이 원칙과 예외를 가르고, 2차 축은 예외 안에서 도구를 고른다.**

- **1차 — 이 자리에 닿을 때 대화 맥락이 이미 처리됐는가?** 아니면 원칙(LLM 이 확정), 그렇다면 예외.
- **2차 — 후보가 짧은 단어인가 구조인가?** 단어면 hybrid lexical, 구조면 우리 지문.

1차만이 원칙과 예외를 가른다. 후보의 모양은 예외로 정해진 뒤 어느 도구를 쓸지를 정할 뿐이다.

**원칙이 서는 이유는 miss cost 만이 아니라 질의의 모양이다.** NL2SQL 의 질의는 대화 맥락에 의존한다 — *"아까 그 표에서 지역만 빼줘"* 는 그 발화만으로 검색 질의가 되지 않는다. lexical 이든 embedding 이든 retrieval 이 약해지는 지점이 바로 여기다: 과거 맥락을 안 넣으면 검색이 틀리고, history 를 그대로 얹으면 과거 발화가 최신 발화보다 훨씬 길어 검색이 과거에 끌린다. **맥락이 길수록 검색이 아니라 LLM 이 골라야 한다** — LLM 은 맥락 안에서 최신 발화의 무게를 스스로 정한다. 그래서 retrieval 에는 recall 만 맡기고, 후보가 K 이하면 retrieval 을 아예 돌리지 않고 전량을 준다(I1 hybrid — 기본은 "LLM 이 다 보고 고른다" 이고 retrieval 은 그게 안 될 때의 예산 장치다).

**예외 (a) 가 서는 이유는 맥락이 앞단에서 이미 소비됐기 때문이다.** WHERE 자리의 literal 은 맥락을 든 sqlAgent 가 골라 놓은 결과물이다 — 여기서 맥락을 다시 여는 것은 복구가 아니라 두 번째 판정이고, 같은 논증이 column label 에서는 판정기를 아예 없애는 결론으로 갔다([0160]). 그 다음 2차 축이 도구를 고른다: **질의와 후보가 둘 다 짧은 단어다.** 남은 것은 단어 하나이고, 후보도 등록 명칭 하나다. 단어↔단어 매칭은 LLM 이 잘 못 하는 일이고(표기 변형·로마자·자모 분해를 일관되게 못 잰다) hybrid lexical 이 잘 하는 일이다 — 토큰 매치·로마자·편집거리를 **가중치로 세밀하게 조절**할 수 있고 eval 로 그 가중치를 잰다. 즉 여기서 시스템이 확정하는 것은 LLM 을 못 믿어서가 아니라 **이 모양의 문제는 lexical 이 더 정확해서** 다. 그런데 이 점수에는 "몇 점이면 같은 뜻" 이라는 눈금이 없어(`ForwardCodeMappingApplier` 의 0.0 상한), 확정의 안전장치는 임계가 아니라 **2~5위 고지** — 사용자가 임의 선택을 알아챌 수 있게 하는 것 — 다.

**embedding 배제는 별개 사유다.** 후보 텍스트가 짧다는 것은 lexical 의 적합성 근거이지 embedding 의 배제 근거가 아니다. embedding 을 배제하는 것은 코드값이 **많고 자주 바뀌기** 때문이다 — 캐시 단위마다 재임베딩·invalidation 이 따라오고, 그 비용이 짧은 단어 매칭에서 얻을 정확도 이득을 넘는다. 두 근거를 섞어 적으면 "짧아서 embedding 을 안 쓴다" 로 읽히는데, 그건 틀린 추론이다.

**예외 (b) 가 서는 이유도 같다 — SQL 은 맥락이 응결된 산출물이다.** 맥락을 든 agent 가 질문을 다 읽고 써낸 결과가 SQL 이므로, SQL↔SQL 비교에 대화 맥락이 다시 들어올 자리가 없다. 2차 축에서는 후보가 단어가 아니라 구조다. 그 위에 구조 지문은 눈금을 갖는다(같은 구조면 1.0). 눈금을 우리가 만든 모델(WL 그래프 커널)로 보증한다는 것은 임계를 둘 수 있는 **근거**이지 예외의 이유가 아니다. 그래서 임계·kNN 이 성립한다. 그리고 두 소비자 모두 **fail-closed 축**이 있다 — 게이트는 오차단이 싸고 오통과가 비싸며, 중복 판정은 오탐이 "후보로 남김" 일 뿐이다(ADR 0131 §5 "코사인은 점수이지 동치 판정이 아니다"). LLM 이 이 자리에 들어오면 결정성이 사라지고(같은 문장에 같은 답이 안 나온다) 비용만 는다.

**셋을 한 축에 놓으면:**

| 자리 | 1차: 맥락이 처리됐나 | 2차: 후보의 모양 | 누가 확정 |
|---|---|---|---|
| SL model/expression · note_catalog | **아니오** — 발화가 이전 턴에 의존한다 | description 문장 | **LLM** (+ miss cost 가 이를 못 박는다) |
| code mapping forward | **예** — sqlAgent 가 literal 을 골라 놨다 | 짧은 단어 | **hybrid lexical** — 조절 가능하고 이 모양에 더 정확 |
| yaja 게이트 · gold 중복 | **예** — SQL 이 맥락의 산출물이다 | 구조 | **WL 지문** — 눈금이 있고(우리 모델이 보증) fail-closed |

## 4. 함의 / Consequences

- **`semantic_layer_retrieval.md`** — I3 의 근거에 "질의의 맥락 의존성" 이 더해진다. §5 에 "retrieval 이 확정하지 않는 것은 이 도메인의 사정이 아니라 원칙" 이라는 항목이 서고 본 ADR 을 가리킨다. Cross-reference 의 `code_mapping.md` 항목이 "책임 분리" 에서 "원칙과 예외의 관계" 로 바뀐다.
- **`code_mapping.md`** — §1 의 "LLM 이 직접 하면 부정확" 이 본 ADR 예외 (a) 를 가리키고, §5 "Retriever 구현" 의 근거가 적합성(짧은 단어↔단어, hybrid lexical 의 조절성)과 embedding 배제(많고 자주 변함)로 갈라 적힌다.
- **`note.md`** — "SL 과 동형" 이 본 ADR 을 가리킨다.
- **`gold_digger.md` · `yaja_and_predict_timeout.md`** — 지문이 확정 판정을 내리는 것이 예외 (b) 임을 한 줄로 가리킨다.
- **`semantic_layer_retrieval.md` I2** — vector db 배제의 근거에 "pruning 에만 쓰므로" 가 앞에 선다. 카디널리티·air-gap 은 뒤따르는 사정이다. 닫는 것은 외부 인프라이고 알고리즘은 아니다(§2.4).
- **코드** — 변화 없음. 후속 서술이다.

## 5. 새 retrieval 자리가 생겼을 때

순서대로 묻는다.

**1차.** 이 자리에 질의가 닿을 때 대화 맥락이 이미 처리됐는가? — 앞단의 LLM 이 맥락을 읽고 낸 산출물(literal·SQL·alias)을 받는 자리인가, 아니면 사용자 발화를 직접 받는 자리인가.

- **아직 아니다** → 원칙. retrieval 은 후보가 K 를 넘을 때만 켜고, 확정은 LLM.
- **이미 처리됐다** → 예외. 2차로 간다. 여기서 맥락을 다시 여는 판정기를 세우면 앞단과 중복이다 — 그 중복이 드러난 자리에서는 판정기를 아예 없애는 것이 답이었다([0160](0160-labels-are-approved-by-default-reject-teaches-the-next-one.md)).

**2차.** 후보가 무엇인가.

- **짧은 단어** → 예외 (a). hybrid lexical 로 확정하되, 점수에 눈금이 없으므로 안전장치는 임계가 아니라 차순위 고지다.
- **구조(SQL·AST)** → 예외 (b). 우리 지문으로 재고 임계로 확정하되, fail-closed 축이 있어야 한다.
- **둘 다 아니다(문장·문서)** → 예외로 세우지 말 것. 맥락이 처리됐더라도 문장↔문장은 눈금이 없다.
4. 어디에도 안 들면 **원칙**이다. "점수로 확정해도 될 만큼 정확하다" 는 예외 사유가 아니다 — 정확도는 eval 로 재는 것이고, 확정 주체는 질의의 모양이 정한다.

embedding 은 셋 어디에서도 기본이 아니다. 원칙 자리에서는 lexical recall miss 실측(fallback-to-origin 율 등)이 필요를 입증할 때 그 도메인 안에서(별도 store 없이) 검토한다 — `note.md` Appendix, `semantic_layer_retrieval.md` §6.

## Appendix

### Changelog
- **2026-09-22** — 신규 작성. 흩어진 다섯 결정을 한 원칙과 두 예외로 묶고 판단 축을 적는다.
