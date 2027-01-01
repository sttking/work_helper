# niyxlw. API 응답에 싣는 마스킹 정책명 — API 응답에 실어 보내고 가리는 것은 호출자가 한다 — Decision Record

> Date: 2026-10-23
> 영향 도메인: display_masking(I8), semantic_layer(§3.2 API 응답에 싣는 마스킹 정책명 · export 칸)
> 관계: `lzle9m`(Masking Format 규칙)·`p3aeqk`(Hide on screens) 와 같은 날 나왔다. quvi 가 가리는 길은 그대로 두고 API 호출자가
>   가리는 길을 나란히 더한다.

## 1. 맥락 / Context

quvi API 를 자기 화면에 붙이는 고객사 시스템이 여럿 있다. 은행권 구축 건에서 그런 시스템 하나가 방안을 보내왔다(2026-10-23):
quvi 는 마스킹 대상 column 과 정책명만 관리하고, 호출한 쪽이 그 정보를 받아 자기 함수로 가린다. 형식은 `columnMetadata` 에
`"mask": "Y"`, `"maskPolicy": "<정책명>"` 을 더하는 것이었다.

그런데 그런 시스템은 API key 로 부르고 quvi 는 그 호출을 일반 사용자로 보아 이미 가린 값을 낸다 — 그대로 두면 호출자 함수가 `***` 에 걸린다.

## 2. 결정 / Decision

1. element 에 **API 응답에 싣는 마스킹 정책명**(자유 입력, 200자)을 둔다. 특정 호출자를 전제로 하지 않는다 — 정책명의 뜻은 호출자가 정한다.
   quvi 의 Masking(누구에게·어디까지·Format)과 독립이라 둘 다 둘 수 있다.
2. 그 column 에서 온 결과 column 의 메타데이터에 `mask: "Y"`·`maskPolicy` 를 싣는다. 판정은 Masking 과 같은 lineage·fail-closed 규칙이고,
   되짚지 못한 파생 column 은 `mask: "Y"` 만 싣는다.
3. **API 응답** — chat 화면 표시 header(`X-Quvi-Chat-Screen`)가 없는 `/nl2sql` 응답과 결과 page API — 에는 정책명이 붙은 column 을 원본으로 낸다.
   창 밖 page 는 원본으로 다시 읽어 저장분과 같은 판정에서 그 column 만 뺀 판정으로 가린다.
4. quvi 화면(chat·운영자 화면)·MCP·내려받기 파일은 정책명과 무관하게 quvi 의 Masking 을 따른다. web_quvi chat 은 결과 page 를 부를 때도
   header 를 싣는다.

버린 접근:

- *정책명을 Masking Format 목록과 짝짓는다* — 정책명은 호출자 쪽 함수 이름이라 quvi 가 어휘를 정할 수 없고, 호출자마다 다르다.
- *정책명이 있으면 quvi 는 어디서도 가리지 않는다* — quvi 화면에서는 quvi 가 가리고 싶은 배포가 있다. 둘을 독립으로 두면 고를 수 있다.

## 3. 근거 / Why

Encryption 정책명(gateway 가 해석)과 같은 모양이다 — 해석하는 쪽이 따로 있는 이름을 quvi 는 나르기만 한다. 이 길에서 값을 지키는
것은 호출자이고, quvi 의 몫은 대상과 정책을 빠짐없이 표시하는 것이다. 그래서 판정을 Masking 과 같은 규칙으로 두었다 — 별칭·파생식에서
표시가 빠지면 호출자는 원본을 그대로 낸다.

## 4. 함의 / Consequences

- **`display_masking.md`** — I8.
- **`semantic_layer.md`** — §3.2 의 칸, export payload 의 `maskPolicy`.

## 5. 의도된 비대칭 / 예외

- **chat 화면 header 가 없는 호출은 모두 API 호출자로 본다.** 그 header 는 web_quvi chat 이 싣는다 — 다른 사람 화면이 quvi REST 를 직접 부르면
  정책 column 을 원본으로 받는다.
- **답변 문장은 API 응답에서도 quvi 가 가린 그대로다.** 호출자 함수는 표의 값만 가린다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
