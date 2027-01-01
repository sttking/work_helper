# Federation — SQL agent 지시 예시

> 아래 두 조각은 심기지 않는다(절차는 skill 로 심겨 있다). 서로 다른 물리 backend 에 흩어진 데이터를 한 질문에서 조인해야 하는 도메인에서,
> 관리자가 읽고 sql_agent 의 system 프롬프트를 대신할 배포 행이나 전역 커스텀 컨텍스트로 옮겨 쓴다. 표준 프롬프트
> (`seed - …`)는 고칠 수 없으니 배포 행을 만들어 배선한다 → [`README.md`](README.md)

단일 소스 도메인에는 **넣지 않는다.** 넣으면 "문법은 하나가 아니다"·"한 문장은 한 묶음 안에서만
쓴다" 같은 제약이 없는 곳에 생기고, agent 가 밟을 수 없는 절차를 매 질문마다 읽는다.

도메인 계약의 정본은 [`spec/federation.md`](../spec/federation.md).

---

## 옮길 내용 (1) — 역할 문장에 덧붙이는 한 줄

sql_agent system 프롬프트의 역할 문장에 이어 붙인다 — `seed - system` 본문을 옮긴 배포 행에 붙이고 그 행을
sql_agent 의 system 프롬프트로 배선한다.

```
문법은 하나가 아닙니다 — 스키마는 함께 읽을 수 있는 묶음 단위로 오고 묶음마다 자기 dialect 를 달고 있으므로, 문장마다 그 문장이 참조하는 묶음의 dialect 문법으로 작성하세요. 한 문장은 한 묶음 안에서만 씁니다.
```

## 절차 — 심겨 있다

나눠 읽고 합치는 절차(`load: true`로 묶음마다 보관하고 보관 이름만 읽는 DuckDB 문장으로 합치기)는 제품 skill
`Federation Query`로 실려 있어 옮길 것이 없다(`quvi-data/src/main/resources/seed/skills/federation_query.md`).
skill 목록에는 이름과 적용 조건 한 줄만 서고 본문은 그 작업일 때만 실린다.

## 옮길 내용 (2) — TABLE_SELECTOR 노드를 켠 배포라면

선택된 스키마를 실어 보내는 사용자 프롬프트(`seed - user.tableselector`)의 스키마 절 머리에 붙인다 — 이것도
제품 소유 행이니 그 본문을 옮긴 배포 행에 붙이고 그 행을 sql_agent 의 user 프롬프트로 배선한다.

```
tables 의 각 항목은 자기 dialect 를 답니다 — 그 테이블을 쓰는 문장은 그 dialect 문법으로 작성하세요.
```

## 옮길 때 확인할 것

- **커스텀 컨텍스트로 넣는 경우**: 두 조각을 한 건에 담고 전역 소유로 등록한다.
