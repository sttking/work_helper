# 0091. KU 는 경계가 아니라 문서다 — `wholeOrigin` 을 걷는다 — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — Clips are retired; a Document, not a knowledge unit, is the thing the agent finds and reads.

> Date: 2026-08-16
> 영향 도메인: knowledge (I38 · I39 · §2 · §4.4.3 · Open questions), knowledge_assay (§5)
> 관계: [0086](0086-ek-membership-as-a-modeled-relation.md) 이 세운 KU 층의 어휘를 정정하고,
>   [0090](0090-ek-knowledge-unit-deletion-for-ungrounded-excerpts.md) D1 의 **두 번째 거부를 철회**한다.
>   0090 은 같은 날 채택됐고, 그 거부의 근거가 그 사이 사라졌다.

## 1. 맥락 / Context

2026-08-16 오전, origin 이 등록될 때 body 없는 KU 하나가 함께 서던 것을 걷었다 — origin 은 KU 를
저절로 갖지 않고, 사람이 만들어야 digest 가 딛을 것이 생긴다(I38).

**만드는 쪽만 끊고 읽는 쪽 이름은 그대로 뒀다.** `ListUnits`·`GetUnit`·`GetDigest`·그래프·어드민이
`wholeOrigin` 을 계속 실어 보냈다. 컬럼이 아니라 파생값이다:

```java
public boolean hasBody() { return this.bodyHash != null; }   // EkKnowledgeUnit
...
!unit.hasBody()   // ← 응답의 wholeOrigin
```

실제 상태는 `bodyHash == null` 하나이고, `wholeOrigin` 은 거기 붙인 **이름**이다. 그리고 그 이름은
상태를 넘어 의미를 주장한다 — "이 KU 는 origin 전체다". 그 주장은 자동 KU 가 있을 때만 참이었다.
걷어낸 지금 그것을 세울 근거가 없고, 남은 대상은 이관 대기 중인 잔여 행뿐이다.

대가가 두 곳에서 나왔다.

- **도구 설명이 유물을 해명한다.** `ListUnits`·`DeleteUnit` 설명에 *"새로 만들어지지 않고 예전에
  그어진 것만 남아 있다"* 를 써 넣어야 했다. 도구 설명은 LLM 컨텍스트에 매번 실린다.
- **0090 D1 의 두 번째 거부가 근거를 잃었다.** *"지우면 KU 없는 origin 이 남아 I38 이 깨진다"* 였는데,
  같은 날 I38 이 바뀌어 **KU 0 개인 origin 이 정상 상태**가 됐다. 거부는 남고 근거만 사라졌다 —
  그 결과 이관 잔여를 치울 수 없다. 새 KU 로 갈아 끼운 뒤에도 옛 행이 영구히 남는다.

어휘 자체도 틀렸다. spec·도구·주석이 KU 를 *"경계를 긋는다"* 로 불러 왔는데, KU 는 origin 안의
구간이 아니라 **자기 텍스트를 든 문서**다 — body 가 origin 에서 연속일 필요가 없어(I38) 좌표로는
표현되지 않고, 그래서 낡음 판정이 origin **전체** 해시로만 선다. 부르는 말이 저장 형태를 반대로
가리키고 있었다.

## 2. 결정 / Decision

### D1. `wholeOrigin` 을 모든 응답에서 걷는다

읽을 본문이 없다는 사실 하나만 남긴다. 원인이 둘(사본을 아예 안 가진 옛 행 / 사본이 저장소에서
사라진 것)이지만 **호출자가 할 일이 같아서** 가르지 않는다 — 사람이 origin 을 다시 읽고 `WriteUnit`
으로 단위를 새로 만든 뒤 `EditDigest` 로 페이지를 옮긴다.

| 표면 | 전 | 후 |
|---|---|---|
| `ListUnits` · `GetUnit` (`UnitView`) | `wholeOrigin` + `bodyMissing` | `bodyMissing` 하나 |
| `ListDigests` · `GetDigest` (`UnitRef`) | `wholeOrigin` | 없음 (문서화된 적 없는 필드였다) |
| 어드민 digest 상세 · 그래프 | `wholeOrigin` / `WHOLE_ORIGIN` | `bodyMissing` / `BODY_MISSING` |

**정밀도가 표면마다 다르고, 그것을 감추지 않는다.** 단위 하나를 읽는 경로는 사본을 실제로 찾아보므로
사라진 사본까지 잡고, 목록 경로는 `bodyHash` 유무만 본다 — 목록 한 번에 단위 수만큼 blob 조회를 붙일
값이 없다.

그래프에서 이 상태는 **평온(calm)에서 주의(attention)로 옮긴다.** 자동 KU 가 있던 시절에는 "아직 아무도
안 만든 정상"이었지만, 지금은 대체되어야 하는 잔여다.

### D2. 0090 D1 의 두 번째 거부를 철회한다 — 거부는 하나만 남는다

`DeleteUnit` 은 **어느 digest 의 units 에든 들어 있으면** 거부한다. 그것 하나다.

본문 없는 옛 행도 그 하나로 족하다: 아무 페이지도 안 딛으면 남길 이유가 없고, 딛고 있으면 같은
거부에 걸린다. 마지막 KU 를 지워 KU 0 개가 되는 것도 막지 않는다 — 그것이 이제 정상 상태다.

### D3. 어휘를 정정한다 — 「경계를 긋다」를 쓰지 않는다

KU 를 만드는 일은 *만든다 · 골라낸다* 로 쓴다. `WriteUnit` 의 판단은 *"그을까"* 가 아니라
**"몇 개로 나눌까"** 이고, 나누지 않는 것이 기본값이다.

영문 표면(seed prompt)의 *draw / boundary* 도 같은 은유라 함께 걷는다 — *write / select*.

## 3. 버린 선택지 / Alternatives

- **`wholeOrigin` 을 남기고 이름만 고친다(`bodyless` 등).** 사실에 충실해지지만 종류 구분은 남는다.
  호출자가 두 값을 갈라 읽을 이유가 없는데 갈라 두면, 다음 사람이 다시 "이건 정상인가" 를 묻는다.
- **`bodyMissing` 을 모든 표면에서 정확히 계산한다.** 목록 한 줄마다 blob 조회가 붙는다. 목록의 용도는
  *무엇을 손봐야 하는지 찾는 것*이라 확실한 것만 표시해도 그 용도를 채운다.
- **0090 D1 의 거부를 존치한다.** 근거가 사라진 거부를 남기는 것이고, 남기면 이관 잔여를 치울 수단이
  없다 — 0090 이 애초에 해결하려던 문제가 잔여 축적이었다.

## 4. 결과 / Consequences

- 이관 잔여(본문 없는 옛 행)를 `WriteUnit` → `EditDigest` → `DeleteUnit` 로 끝까지 치울 수 있다.
- 그 행이 전부 대체되면 `bodyMissing` 이 참인 KU 는 파손된 것만 남는다.
- `EditUnit` 의 거부는 그대로다 — 본문 없는 옛 행에 body 를 채우는 것은 갱신이 아니라 그 KU 를 딛는
  페이지들의 근거를 조용히 좁히는 것이다. 그 근거는 자동 KU 유무와 무관하게 선다.
- `contentHash(origin)` 의 fallback(사본이 없으면 origin 해시)은 남는다 — 내부 대조 경로이고, 옛 행이
  살아 있는 동안 필요하다. 호출자에게 알릴 것은 아니다.
