# `docs/adr/` — Architecture Decision Records

> ADR 작성법(무엇이 ADR 이 되나 · 작성 규약 · 완료 조건 · supersession 배너)의 정본은
> [`../DOC_CONVENTION.md`](../DOC_CONVENTION.md). type 사이의 경계는 [`../AGENTS.md`](../AGENTS.md).
> 이 file 은 quvi 고유 사항만 소유한다. ADR 목록은 이 디렉토리 자체다 — 행을 더하는 index 표를 두지 않는다.

## ADR 의 완료 조건

정본은 공통 규약 「ADR의 완료 조건 = spec 개정」. quvi 가 더하는 것: code 를 그 spec 에 맞추는 것은
별개 작업이고 순서도 그때 정한다 — 여기서 고정하지 않는다.

## 용어 표기

새로 쓰는 ADR 은 영어로 쓴다(공통 규약 「작성 규약」) — 제품 어휘는 `../spec/ui_glossary.md` 표기 그대로.
**이미 쓰인 ADR 은 소급해 고치지 않는다** — ADR 은 그 시점의 기록이고, 표기 통일의 값어치가 기록을
건드리는 값보다 작다. 그래서 옛 ADR 과 새 ADR 의 표기는 갈린다.

## 옛 domain 이름

ADR 머리말의 `영향 도메인` 줄은 **그 결정 당시의 spec 이름**이라 지금 없는 것이 섞여 있다.
고치지 않는다 — 소급 수정 대상이 아니다(위). 찾아갈 때 이 표로 옮겨 읽는다.

| 옛 이름 | 지금 | 근거 |
|---|---|---|
| `knowledge` (EK) | — (은퇴) | 지식 domain 이 Note 로 갔다가 Note 기계째 걷혔다. 읽는 쪽은 `document` (ADR hm7e04) |
| `knowledge_assay` | — (은퇴) | `assay` 로 옮겼다가 같이 걷혔다. 되풀이 관측은 `document` 의 DOC-I18·DOC-I19 가 이었다 |
| `knowledge_storage` | — (은퇴) | `note_storage` 로 옮겼다가 같이 걷혔다 |
| `rls` | `access_shaping` | 열 권한·물리 주소가 종류로 들어오며 이름이 범주를 못 덮게 됐다 (`access_shaping.md` §5) |
| `custom_api` | `proxy` | 고객이 세우는 것은 자유 설계 API 가 아니다 (`proxy.md` §1) |
| `gold_digging` · `sql_novelty` | `gold_digger` → `suggestion` | 앞은 폐기되고 뒤가 gold 생산 단일 소유자로 (ADR 0122) |
| `gold_digger` | `suggestion` | Gold Candidate 판정이 은퇴하고 새 Test Case 는 Suggestion 으로만 들어온다 (ADR r7gq4m) |
| `predict_timeout` | `query_guard_and_predict_timeout` | |
| `yaja_and_predict_timeout` | `query_guard_and_predict_timeout` | Yaja 가 Query Guard 로 개명 |
| `yaja_distribution_model` | — (은퇴) | 분포 모델 은퇴 (ADR 0079) |
| `unstructured_eval` | `test_infrastructure` | 자연어로 끝나는 기대 종류가 걷히며 남은 규칙(I86)이 기대 종류의 거처로 옮겼다. I41·I42 는 비운 번호 (ADR wnvaek) |
| `unstructured_element` | `document` | 입구 규칙은 `document` 로 옮겨 새 번호(DOC)를 받았다. `UE` prefix 와 번호는 비운다 (ADR hm7e04) |
| `note` | — (은퇴) | Note·Clip·Alchemist 와 함께 걷혔다. `NOTE` prefix 와 번호는 비운다. 찾는 규칙은 `document` 의 DOC-C1–C5 (ADR hm7e04) |
| `note_storage` | — (은퇴) | 추출·저장·commit 이력이 걷혔다. `NS` prefix 와 번호는 비운다 |
| `assay` | — (은퇴) | 점검 주기가 Document Index 의 refresh 로 대체됐다 (`document` 의 DOC-I18·DOC-I19). `AY` prefix 와 번호는 비운다 |
| `github_relay` (GHR) | — (은퇴) | quring 의 GitHub 연결·relay 가 걷혔다 — relay 는 quring-toolbox 의 독립 서비스다 (ADR r5dm9c). `GHR` prefix 와 번호는 비운다 |
| `attachment_table` | — (은퇴) | 구조화 Note 의 표를 만들 입구가 없어졌다. `AT` prefix 와 번호는 비운다 |
| `analytic_layer` | — (은퇴) | 분석 주제가 Semantic Context 의 Skill 이 되고 Semantic Layer 와의 결합은 인용이 진다(`semantic_layer`·`agent_custom_context`). `AL` prefix 는 비운다 (ADR p76ee9). 분석 mode 도 은퇴했다 — 그 규칙이던 NR-I19·NR-C23–NR-C26 은 비운 ID 다 (ADR km4vs2) |
| `preset` | — (은퇴) | 플랫폼의 preset(층·개정·대화 고정)이 걷혔다. `PST` prefix 와 번호는 비운다. 남은 규칙은 SQ-I44(PST-I11)·SQ-I45(PST-I12)·SQ-C13(PST-C5)·AGH-C15(PST-C6)·PID-I31(PST-I9) 로 갔다 (ADR qrwhjz) |
| `platform_identity` | `quring_identity` | 제품의 이 부분 이름이 platform 에서 quring 으로 바뀌었다 (ADR qr3nm9). 같은 card ID(`PID`) 를 그대로 쓴다 |
| `platform_trigger` | `quring_trigger` | 위와 같다. card ID(`PTG`) 그대로 (ADR qr3nm9) |

`deployment`·`deployment_channels`·`system/…` 은 `docs/` 의 다른 file 이고, `engine`·`xl2sql`·
`langqv`·SI 플랫폼 LLM provider 는 은퇴한 component 라 spec 이 없다.

## q-play 에서 온 ADR

6글자 ID 가 아니고 `qp` 로 시작하는 `qp0154-…` 는 q-play 의 4자리 번호 ADR 을 복사하며 개명한 것이다 — quvi 의 같은 번호
ADR(`0154-…`)과 다른 결정이다. 6글자 ID 로 온 것은 ID 그대로다. 복사본은 그 결정의 시점 기록이라 본문을 소급해 고치지 않지만, 복사하지 않은
ADR 로 가는 링크·번호는 풀어 문장으로 읽히게 했다(원본은 q-play 저장소에 있다).

| 본문의 말 | 지금 가리키는 것 |
|---|---|
| `q-play` | `quring`(web·agent) — 복사된 ADR 본문의 "q-play" 는 전부 이것이다 |

## 새 ADR

ID·파일명·머리말의 정본은 공통 규약 「작성 규약」「ADR 목록은 디렉토리다」다. quvi 에서 손이 가는 곳만:

- **파일 하나만 더한다.** [`_template.md`](_template.md) 를 `<ID>-kebab-title.md` 로 복사한다. ID 를 뽑는 법과
  결정 시점순으로 보는 법은 공통 규약에 있다.
- **이미 있는 4자리 번호(`0001`…) 다음 값을 쓰지 않는다** — quvi 에는 옛 번호 ADR 이 섞여 있고, 그 파일명·번호는 그대로 둔다.
