# m2kq7v. 표준 tool 의 문장은 영어 한 벌이고, 표준 prompt 는 배포가 언어 판을 고른다 — Decision Record

> Date: 2026-10-24
> 영향 도메인: context, config_binding
> 관계: ADR rrrewd(제품 소유 행은 매 기동 표준값으로 맞춘다)의 공급 길을 그대로 쓴다. `context.md` §4 에 "표준값의 언어"
>   계약을 더한다.

## 0. 요약 / TL;DR

표준 tool 의 `description`·`parameters` 는 영어로 쓴다 — 한 벌뿐이다. 표준 prompt 는 한국어(`ko`, 기본)와 영어(`en`)
판을 싣고, 배포 설정 `quvi.seed.prompt-language` 가 어느 판을 심을지 고른다. 고른 판이 빠져 있으면 기동하지 않는다.

## 1. 맥락 / Context

- LLM 에 매 호출 실리는 문장 중 가장 큰 덩어리가 tool 정의다(Resident 인 `GetTableSchema`·`ExecuteSql` 은 SQL agent 의
  모든 호출에 실린다). 같은 뜻이면 영어가 한국어보다 token 이 적다 — GPT 계열(`o200k`)은 한국어가 약 1.4 배, Claude 는
  새 tokenizer 에서 차이가 줄었지만 공개된 한국어 수치가 없다.
- tool 의 문장은 제품 소유라 고객이 고치지 않는다(`context.md` I1). 고객이 읽고 고치는 것은 prompt 와 custom context 다.
- 고객 대부분이 한국어를 쓰지만, 해외 배포를 준비하려면 prompt 의 언어를 배포마다 고를 자리가 있어야 한다.

## 2. 결정 / Decision

- **D1. 표준 tool 의 description·parameters 는 영어 한 벌이다.** 배포가 고르지 않는다 — 고객이 읽고 고치는 문장이 아니고,
  두 벌을 두면 갈린다(`/tool-authoring` §2 의 "중복은 갈릴 씨앗"). 제품 어휘는 `ui_glossary.md` 표기 그대로다(원래 영어다).
  tool 이 돌려주는 오류·응답 문장은 이번 결정에 들지 않는다 — 따로 정한다.
- **D2. 표준 prompt 는 언어 판을 싣고 배포가 고른다.** `quvi.seed.prompt-language` = `ko`(기본) | `en` (L2, `config_binding.md`).
  한국어 판은 manifest 의 `file` 자리 그대로, 다른 판은 같은 파일 이름으로 `seed/prompts/<언어>/` 아래 있다. manifest 의
  항목(이름·description·배선)은 언어와 무관하게 하나다 — 언어는 본문만 바꾼다.
- **D3. 언어를 바꾼 기동은 표준값이 바뀐 기동이다.** 기동 지문에 언어가 들어가, 바꾼 다음 기동이 제품 소유 prompt 행을 그
  판으로 맞춘다(새 main 커밋, 직전 커밋에 옛 판이 남는다). 운영자 행·custom context 는 건드리지 않는다 — 그 언어는 운영자의
  것이다.
- **D4. 고른 판이 하나라도 없으면 기동을 막는다.** 없는 판을 한국어로 메우면 한 배포에 두 언어의 표준값이 섞인 채 조용히
  남는다. 모든 표준 prompt 에 `en` 판이 있고 두 판의 치환 토큰이 같다는 것은 property test 가 잠근다.
- **D5. 출력 언어를 못박은 문장은 판마다 다르다.** 한국어 판이 "한국어로 쓴다" 인 자리는 영어 판에서 "대화의 언어로 쓴다"
  다 — 영어 판은 사용자가 한국어를 쓴다고 가정할 수 없는 배포를 위한 것이다.
- **D6. 옛 이름 이관의 지문 대조는 한국어 판 이력으로만 한다** (`prompt_history.yaml`) — 옛 이름으로 심긴 행은 한국어 판뿐이었다.

## 3. 다른 길과 버린 까닭

- **prompt 도 영어 한 벌.** 고객이 읽고 고치는 문장이다 — 고객의 언어여야 운영자가 자기 행으로 옮겨 고칠 수 있다.
- **tool 문장도 배포가 고른다.** 고를 사람이 없다(고객이 고치지 않는다). 두 벌은 고칠 때마다 한쪽이 뒤처진다.
- **사용자 locale 로 turn 마다 판을 고른다.** 표준값은 version 의 행이라 turn 마다 바꿀 수 없고, 한 Universe 의 사용자
  언어가 섞일 일은 해외 배포 전에는 없다. 필요해지면 판 대신 행을 언어별로 두는 것을 그때 따진다.
- **없는 판은 한국어로 대신한다.** D4 의 까닭.

## 4. 결과 / Consequences

- tool 문장의 token 이 줄어든다(얼마인지는 모델의 token 계수기로 재야 한다 — 이 결정의 근거가 수치가 아니라 "고객이
  고치지 않는 문장" 이라는 성질이다).
- 표준 prompt 를 고칠 때 두 판을 함께 고친다 — 한쪽만 고치면 두 언어 배포가 다르게 동작한다(검사는 토큰과 파일 유무까지만
  잡는다).
- seed skill(`skills.yaml`)·response format 의 언어는 이번 결정에 들지 않는다.
