# 0065. External Knowledge 의 원점 — origin↔digest N:M 모델 + xl2sql 도메인 흡수 — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the Origin-to-Note N:M model is retired; a Document is what a Document Query yields and carries its own name and
> description.

> Date: 2026-05-31
> 영향 도메인: knowledge (§1·§2·I16~I23 신설), federation(참조)

> **backfill 기록 (2026-08-02).** 이 결정은 당시 ADR 없이 `docs/spec/knowledge.md`
> 헤더 changelog 로만 남아 있었다. spec 에서 결정 서사를 걷어내는 정리(→ `AGENTS.md` Hard rule 5)
> 과정에서 그 원문을 근거로 backfill 한다 — `docs/adr/AGENTS.md` 의 "기록된 적 없는 옛 결정도
> 발견 즉시 backfill" 규정에 따른다. **늦게 적었을 뿐 결정은 2026-05-31 에 일어났다.**

## 1. 맥락 / Context

EK 도메인은 두 갈래에서 동시에 압력을 받고 있었다.

**(1) 1:1 모델의 한계.** 초기 EK 는 **문서 1개당 원본 1 : 메타 1** 의 1:1 모델이었다. 원본 파일
하나를 올리면 그에 대한 메타(요약·설명)가 하나 붙는 구조다. 그런데 실제 운영에서 정착된 요구는
둘 다 이 모델을 벗어났다:

- 하나의 정제된 지식이 **여러 원본을 종합**한다 (예: 여러 규정 문서를 묶어 하나의 판단 기준).
- 원본이 바뀌면 정제본도 **따라 최신화**되어야 한다 — 즉 원본과 정제본은 한 번 만들고 끝나는
  관계가 아니라 **지속 동기화 관계**다.

1:1 에서는 첫 번째가 아예 표현 불가능하고, 두 번째는 "원본을 고치면 메타를 사람이 다시 쓴다"
외에 방법이 없었다.

**(2) xl2sql 이라는 별도 도메인의 존재.** 같은 시기 `docs/spec/xl2sql.md` 라는 별도 도메인 spec 이
있었다. XL2SQL 은 **EK 의 전신**으로, "DB 외에 Excel 도 처리한다"는 요구를 Excel → DuckDB →
DbConnection 경로로 풀려던 시도였다. 그런데 Excel 외의 문서(pdf·docx 등)까지 다루려다 보니
그 안에서 origin↔digest 구조가 도입됐다 — 즉 **EK 구조 자체가 xl2sql 안에서 자라난 것**이라,
두 도메인이 같은 문제를 두 어휘로 서술하는 상태가 됐다.

## 2. 결정 / Decision

**(A) origin↔digest 를 N:M 으로 개정하고, 동기화를 시스템 책임으로 만든다.**

- **origin** (원본) 과 **digest** (정제 지식) 를 분리된 1급 개념으로 두고 **N:M** 으로 잇는다 —
  digest 하나가 여러 origin 을 참조할 수 있고, origin 하나가 여러 digest 에 쓰일 수 있다.
- **digester** — origin 을 읽어 digest 를 생성하는 LLM 경로. origin 의 **구조화 여부를 판정해
  분기**한다(구조화 = 표 → DuckDB, 비정형 = 텍스트 → digest body).
- **Assayer** — 원본 변경을 감지해 digest 최신화를 트리거하는 스케줄 경로.
- admin web 검수 큐 + 런타임 구조화까지 포함해 한 벌로 착지시킨다.
- 구 1:1 모델의 스키마는 남기지 않고 **drop 한다** (Liquibase `v1.10.10`).

**(B) `xl2sql.md` 도메인을 EK 로 흡수하고 파일을 삭제한다.**

- 구조화 Excel 처리는 **EK 의 digest 과정 안으로** 들어온다 — 별도 파이프라인이 아니라
  digester 의 한 분기다.
- xl2sql 의 **DbConnection/workspace 모델은 버린다.** 더 가벼운 "digest = 가벼운 SL metadata
  + DuckDB 라우팅" 으로 대체한다.
- 흡수해 살린 invariant: **DuckDB-cache**, **engine 의 결정적 변환**, **description 자동생성**.
- 결과로 EK spec 에 I16~I23 을 신설한다.

## 3. 근거 / Why

**왜 N:M 인가.** 1:1 은 "문서 = 지식" 을 가정한다. 실제 지식은 문서 경계와 일치하지 않는다 —
한 판단 기준이 여러 문서에 흩어져 있고, 한 문서가 여러 주제를 담는다. 1:1 을 유지한 채
"여러 원본"을 표현하려면 원본을 합친 가짜 문서를 만들거나 같은 메타를 복제해야 하는데, 둘 다
원본이 바뀌는 순간 무너진다. **N:M 은 그 둘을 만들지 않아도 되는 최소 구조**다.

**왜 동기화를 시스템이 지나.** 정제본은 원본의 파생물이고, 파생물이 원본보다 낡으면 그건 지식이
아니라 오답이다. 사람이 갱신하는 모델은 "언제 낡았는지" 를 사람이 알아야 성립하는데, origin 이
외부에 있으면(업로드 후 원천이 갱신) 알 방법이 없다. 그래서 감지(Assayer)와 재생성(digester)을
분리해 시스템 경로로 만들었다.

**왜 xl2sql 을 별도 도메인으로 안 두나.** 두 문서가 **같은 문제를 서술하고 있었다.** xl2sql 이
Excel 외 문서까지 다루려고 origin↔digest 를 들여온 시점에서 이미 EK 였고, 남은 차이는
어휘뿐이었다. 별도로 두면 (a) 같은 구조를 두 곳에 적어 drift 하고, (b) "Excel 은 어느 spec 을
보나" 라는 질문이 영구히 남는다. **구조화/비정형은 도메인 경계가 아니라 digester 의 분기**라는
것이 이 결정의 핵심이며, 실제로 그렇게 구현됐다.

**왜 DbConnection/workspace 모델을 버렸나.** xl2sql 은 Excel 한 장을 사실상 하나의 DB 연결처럼
다뤘다 — 무겁고, 문서 수만큼 연결이 늘고, EK 의 N:M 과 맞물리지 않는다. digest 를 "가벼운 SL
metadata + DuckDB 라우팅" 으로 낮추면 같은 질의 능력을 유지하면서 digest lifecycle 하나에
얹힌다.

## 4. 함의 / Consequences

- **`knowledge.md`** — origin↔digest N:M 이 §1·§2 의 기반 어휘가 되고, I16~I23 이
  신설된다. 구조화 분기·DuckDB 캐시·결정적 변환·description 자동생성이 이 spec 소관으로 들어온다.
- **`xl2sql.md`** — 삭제. 이 파일을 가리키던 참조는 `knowledge.md` 로 옮긴다.
- **`federation.md`** — (후속) EK 의 DuckDB 물질화가 federation 의 참여자가 되는 경로는
  ADR 0005 가 소유한다. 본 결정은 그 참여 대상(구조화 digest)이 존재하게 만든 쪽이다.

**이 결정 위에 선 후속 ADR.** EK 의 이후 결정은 전부 여기서 정한 origin↔digest 축을 전제한다 —
drift 정비 agent 통합(ADR 0028), digest 의 DuckDB catalog projection(ADR 0041), digest 이력·
버전(ADR 0042), content-addressed blob 재편(ADR 0064). **origin↔digest 가 무엇인지 모르면 그
넷을 읽을 수 없다.**

## 5. 의도된 비대칭 / 예외

- **구조화(표)와 비정형(문서)이 같은 origin 개념을 공유하되 digest 결과물이 다르다.** 구조화는
  DuckDB 테이블로, 비정형은 digest body 텍스트로 착지한다. 도메인을 가르지 않고 digester 안에서
  분기시킨 것이 본 결정의 요지다 — 두 갈래를 별도 도메인으로 보는 시각(구 xl2sql)이 기각된 자리다.

## Appendix

### Changelog
- **2026-08-02** — backfill 작성. 원문 출처 = `docs/spec/knowledge.md` 헤더의
  2026-05-31 항목 2건(N:M 모델 개정 / xl2sql 흡수). 두 건은 같은 날 같은 spec 의 한 개정이라
  하나의 ADR 로 묶었다. spec 헤더의 해당 항목은 이 ADR 로 대체하고 제거한다.
