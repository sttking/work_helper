# sab944. custom context 주입 block 은 둘레 prompt 와 같은 markdown 이고, 머리는 모델이 읽는 말이다 — Decision Record

> Date: 2026-10-16
> 영향 도메인: agent_custom_context
> 관계: ADR [`0113`](0113-custom-context-axes-are-owner-and-kind.md) §2 의 8번(주입 block tag 를
>   `<universe_context>`/`<user_context>` 로)을 **대체한다.** 0113 의 나머지는 그대로다.

## 1. 맥락 / Context

`{custom_context}` 한 자리에 실리는 값은 형식이 둘로 갈려 있었다. memory 와 load 된 skill 본문은 XML
tag(`<universe_context>`·`<user_context>`·`<loaded_skills>`)로 감싸고 항목마다 `<item>` 을 두르고 본문을 두 칸
들여썼다. 바로 옆의 skill 목록(`# Available skills`)과 그 자리를 둘러싼 prompt(`# Your Purpose`, `## Step 1`)는
markdown 이었다.

XML 형식은 결정으로 고른 적이 없다. 남은 근거는 "여럿이면 본문이 이어붙어 한 덩어리로 읽힌다" 하나인데, 이것은
경계가 필요한 이유이지 그 경계가 XML 이어야 할 이유가 아니다.

0113 의 8번은 tag 이름을 `<operator_context>` 에서 `<universe_context>` 로 바꿨다. 근거는 "어휘가 코드·spec·화면에서
갈리면 다음 사람이 그 차이를 의미로 읽는다" 였다. 이 근거가 상정한 독자는 코드를 읽는 사람이다. 그런데 이 문자열의
독자는 모델이고, 모델은 Universe 가 무엇인지 모른다. skill 목록의 묶음 머리 `## Universe skills` 도 같다.

`<item>` 은 켜진 memory 가 전부 이어붙던 때의 경계다. ADR 0155 로 memory 는 범위마다 하나를 켜는 것이 되어,
`<item>` 이 가르는 경우는 0155 이전부터 여럿이 켜져 있던 배포뿐이다.

## 2. 결정 / Decision

**주입 block 은 둘레의 prompt 와 같은 markdown 으로 렌더한다. 머리는 md 제목이고, 그 말은 모델이 읽는 말이다.**

1. **memory 의 머리는 `# Organization memory`(universe 소유)·`# User memory`(user 소유)다.** 순서(universe 앞,
   user 뒤)는 그대로다.
2. **본문은 저작된 원문 그대로 싣는다.** 들여쓰지 않고 tag 로 감싸지 않는다.
3. **같은 범위에 memory 가 여럿 켜져 있으면 그 사이는 `---` 한 줄이다.** 이름은 여전히 싣지 않는다(I15).
4. **skill 목록의 묶음 머리는 `## Product skills`·`## Organization skills`·`## User skills` 다.**
5. **load 된 skill 본문은 skill 마다 `# Loaded skill: <이름>` 머리 아래 원문으로 선다.** 이름은 `Skill` 의 인자라
   memory 와 달리 싣는다.
6. **소유 축의 코드 이름(`UNIVERSE`·`USER`)·spec 어휘는 그대로다.** 바뀌는 것은 prompt 에 나가는 문자열뿐이다.

버린 길:
- **XML 을 유지하고 tag 이름만 바꾸기.** 이름 문제는 풀리지만 한 자리 안에 형식이 둘인 것은 남는다. 모델은 둘레
  prompt 와 같은 형식으로 쓰인 지시를 그 prompt 의 일부로 읽는다.
- **머리에 설명 문장 붙이기**("운영자가 이 조직 전체에 건 지시입니다" 등). 머리의 말이 이미 누구의 지시인지를 말하고,
  system 이 산문을 덧붙이지 않는다는 원칙(I15·주입 block 정의)과 부딪힌다.

## 3. 근거 / Why

**이 문자열의 독자는 모델이다.** 독자가 사람인 코드 어휘의 일관성 논리를 그대로 적용하면 모델이 모르는 말이 prompt
에 나간다. tool 의 `description` 이 Javadoc 최소주의를 따르지 않는 것과 같은 판정이다 — 독자가 다르면 답이 다르다.
모델이 알아야 하는 것은 "이 시스템의 운영자가 여기 모두에게 건 지시인가, 묻는 사용자 본인의 지시인가" 뿐이고,
Organization·User 는 그 구분을 일반적인 말로 전한다. 한 배포에 Universe 가 여럿이어도 모델에게는 "운영자가 모두에게
건 지시" 라는 뜻이 같다.

**memory 는 저작된 md 문서다.** 코딩 에이전트의 memory 파일이 그렇듯, 범위마다 머리 하나 아래 문서를 그대로 싣는
모양이 가장 흔하고 둘레 prompt 에 녹아든다. 들여쓰기는 저작자가 쓴 md(목록·코드 블록)의 구조를 바꾼다.

**경계는 남는다.** I15 가 경계를 두는 이유(앞 항목의 조건이 뒤 항목에 걸리는 것)는 형식과 무관하게 유효하고, `---`
가 그 일을 한다.

## 4. 함의 / Consequences

- **`agent_custom_context.md`** — 주입 block 정의(Vocabulary)와 소유 축 표의 주입 block 행, I5d 의 load 된 본문
  block 표기, I15 의 경계 표기가 바뀐다.
- 기존 배포의 운영자가 memory 본문에서 `<universe_context>` 같은 tag 이름을 가리켜 지시를 써 두었다면 그 지시는
  더 이상 가리킬 곳이 없다. 제품이 이 공간에 아무것도 심지 않으므로 그런 본문은 운영자가 직접 쓴 것이다.

## Appendix

### Changelog
- **2026-10-16** — 신규 작성.
