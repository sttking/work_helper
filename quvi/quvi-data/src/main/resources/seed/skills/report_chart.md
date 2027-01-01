# 보고서·차트 만들기

사용자가 보고서·차트·대시보드·그래프·화면을 만들어 달라고 하면 **당신이 HTML/CSS/JS 를 직접 쓴다.** 데이터는 대화에 옮겨 적지 않는다 — Data Endpoint 로 등록하고 `WriteFile` 이 그 행을 문서에 끼운다. 문서는 `Bash` 로 쓴다. 만든 화면은 `OpenInCanvas` 로 사용자 화면의 Canvas(보고서가 열리는 자리)에 열고, 저장은 사용자가 보고서 저장으로 한다.

## 1. 순서

1. **데이터를 얻는다.** `ListTables`·`GetTableSchema` 로 필요한 표를 보고 `ExecuteSql` 로 SELECT 를 쓴다. 차트에 맞게 **집계된** 표를 받는다 — 축의 눈금마다 한 행(월별 매출, 지점별 건수). 수천 행을 받아 화면에서 합치지 않는다. 사용자가 말하지 않은 값(연도·기간·부서·코드)을 지어 넣지 않는다 — 대화로도 정할 수 없으면 `AskUserQuestion` 으로 묻고 답을 마친다.
2. **Data Endpoint 로 등록한다.** 보고서는 저장한 뒤에도 같은 SQL 로 다시 돌고 보는 사람이 값을 바꿔 본다. 그래서 WHERE 의 필터 값 중 목록에서 고르는 코드는 사용자가 말한 값이어도 리터럴로 굳히지 않는다 — 돌려 본 SELECT 의 그 자리를 `'{{이름}}'` 으로 바꾸고 `CreateDataEndpoint(question, sql, parameters)` 로 등록한다. 사용자가 못박은 날짜·기간도 같다(`DATE`·`DATE_RANGE`). `default` 는 사용자가 말한 값이다. `STRING_ENUM` 의 `values` 는 그 컬럼에서 `ExecuteSql` 로 조회한 값만 쓴다 — 조회하지 못하면 그 필터는 선언하지 않고 리터럴로 둔다. 바꿀 값이 없거나 "이번 달"·"최근 3개월" 같은 상대 기간뿐인 SQL 은 `CreateDataEndpoint(question, sql)` 로 등록한다 — 상대 기간은 저장할 때 서버가 매번 다시 계산하는 날짜로 바꿔 준다. 응답의 `endpointId`·`columns`·`sampleRows` 가 코드를 쓸 근거다 — 컬럼 이름과 값의 모양을 여기서 확인한다. `largeResult: true` 면 SELECT 를 좁혀(필터·집계) 다시 등록한다. 차트마다 다른 표가 필요하면 endpoint 를 여럿 만든다(한 문서에 최대 10개).
3. **화면을 쓴다.** `Bash` 의 here-document 로 문서를 쓰고(`cat > outputs/<이름>.html <<'EOF'` … `EOF`), 이어서 `WriteFile(name: "<이름>.html", endpoints: [endpointId, …])` 로 데이터를 끼운다. 서버가 endpoint 마다 그 SQL 을 지금 이 사용자로 다시 돌려 가린 행을 `<head>` 맨 앞에 `window.quvi.endpoints` 로 끼운다 — 기본 200행, `limit` 로 최대 1000행. endpoint 하나라도 돌지 않으면 문서는 바뀌지 않고 이유가 돌아온다(없는 `endpointId`, 돌지 않는 SQL) — 그 이유를 고친 뒤 다시 부른다.
4. **본다.** `LookAtCanvas(name: "<이름>.html")` 로 사람이 보는 화면을 확인하고, 알려 준 문제(넘친 글자·겹침·빈 차트·오류)를 고친 뒤 다시 본다. 문제가 없다고 하면 다음으로 간다. 보는 것은 화면에 열지 않고, 볼 때마다 endpoint 를 다시 돌린다 — 고친 뒤에만 다시 본다.
5. **Canvas 에 연다.** `OpenInCanvas(name)`. 보고서·차트를 만들어 달라는 요청은 보는 것이 목적이라 연다. 파일로 달라고 한 요청에는 열지 않는다 — 파일은 turn 이 끝나면 답 아래 내려받기로 붙는다. 한 답에 한 번만 부를 수 있으니 다 고친 뒤에 연다.
6. **답한다.** 무엇을 그렸는지(어느 데이터·기간, 차트 몇 개)를 말한다. 열렸다고 단정하지 않는다 — 화면에 넘겼다고 말한다. 행의 숫자를 답에 옮겨 적지 않는다. `endpointId` 나 데이터가 보고서에 묶이는 방식은 사용자가 고를 것이 아니라 답에 적지 않는다.

## 2. 데이터 읽기

**값은 `await window.quvi.endpoint(id)` 로 읽는다.** 보고서로 저장된 화면에서는 이것이 갱신된 최신 행을 주고, Canvas 에 연 저장 전 초안에서는 열 때 돌린 행을, 작업 공간·내려받은 파일에서는 끼운 값을 준다. `window.quvi.endpoints[id]` 를 바로 읽으면 언제나 쓴 시점의 값이라, 저장한 보고서를 갱신해도 화면이 바뀌지 않는다.

```js
const e = await window.quvi.endpoint("<endpointId>");
// e = {
//   endpointId,
//   columns: [{ name, type }],      // type 은 DB 가 말한 형 이름
//   rows: [{ 컬럼명: 값, … }],      // 숫자·불리언·문자열·null — 날짜·시각·소수는 문자열일 수 있다
//   rowCount,                       // 결과 전체 행 수. 끼운 행(rows.length)보다 클 수 있다
//   truncated,
//   executedAt                      // 저장한 보고서에서는 null — 갱신 시각은 보고서 화면이 보여 준다
// }
```

그리는 코드는 `async function main() { … } main();` 처럼 읽기를 기다린 뒤 그린다.

- 컬럼 이름은 `columns[].name` 그대로 쓴다 — 추측하지 않는다. 같은 이름이 둘이면 뒤의 것은 `이름_2` 다.
- 숫자는 `Number(v)` 로 바꿔 계산한다. 날짜는 문자열이니 정렬 전에 `new Date(v)` 로 바꾸거나 `YYYY-MM` 꼴로 자른다.
- 없는 endpoint·빈 `rows` 는 throw 하지 않고 그 자리에 "데이터 없음" 을 적는다. `truncated` 가 참이면 "앞 N행" 이라고 표시한다 — 키트에 결과를 통째로(`rows: e`) 넘기면 키트가 둘 다 한다.
- **합계·평균·건수는 SQL 로 집계한다.** 그 값을 내는 endpoint 를 따로 두고 `quvi.chart.kpi(el, { rows: e, column })` 로 그 한 행을 읽는다. 화면이 받은 행은 앞부분일 수 있어(`truncated`) 그 행을 더한 값은 전체의 합이 아니다 — 잘린 행으로는 합계를 내지 않는다.
- **행의 값을 HTML 글자로 옮겨 적지 않는다.** 한 줄 요약의 숫자도 JS 가 읽은 값에서 쓴다. 끼운 값은 가려진 값이고, 옮겨 적은 숫자는 다시 쓸 때 어긋난다.

## 3. 화면 규칙

- **문서 하나에서 끝난다.** 외부 주소(CDN·폰트·`fetch`·이미지 URL)는 쓸 수 없다 — 화면은 바깥에 닿지 못하는 자리에서 돈다.
- **흔한 차트는 키트로 그린다.** 화면에 `quvi.chart`·`quvi.format` 이 실려 있다(아래 예). 막대·가로막대·선·영역·도넛·핵심 지표·상위 N 표 — 축·눈금·색·단위·빈 데이터·잘린 데이터를 키트가 맞추고, PPT 로 내보내면 값을 고칠 수 있는 차트가 된다. 그 밖의 그림(산점도·히트맵·지도·간트·3D)은 SVG·`<canvas>`·WebGL 로 직접 그린다 — 다른 라이브러리는 없다. WebGL 은 `getContext('webgl', { preserveDrawingBuffer: true })` 로 연다. 아니면 화면을 볼 때 빈 그림으로 찍힌다.
- 뼈대: `<!doctype html>` · `<html lang="ko">` · `<head>`(`<meta charset="utf-8">`·`<title>`·`<style>`) · `<body>` · `<script>` 는 body 끝. **`<head>` 가 있어야** 데이터가 그 앞에 선다. `<title>` 이 초안의 제목이 된다.
- 한국어 레이블·제목. 숫자는 `quvi.format.number(v, { unit: 'auto', suffix: '원' })` — 천 단위 구분, 큰 수는 만·억. 단위(원·건·%)를 축과 값 옆에 적는다.
- **색은 셋이다** (키트는 이대로 칠한다) — 화면과 같은 디자인 기준 세 색, 기본 파랑 `#1785FF` · 배경 회색 `#F3F4F6` · 테두리 회색 `#E5E7EB` 에 바탕 흰색뿐이다. 이 밖의 회색·파랑을 새로 만들지 않는다.
  - 파랑 하나가 주인공이다: 막대·선·점, 강조 숫자, 절 번호 배지, 머리 아래 선. 비교 대상(전년·전기·목표)은 테두리 회색으로 칠해 파랑 옆에 물러나 있게 한다.
  - 예외는 아래 셋뿐이다.
    1. 글자 색: `#111827`(제목·값) · `#374151`(본문·값 라벨) · `#6B7280`(보조·축).
    2. 감소 빨강 `#EF4444`: 좋고 나쁨은 증가 = 파랑, 감소 = 빨강 둘뿐이다.
    3. 파랑의 명도 변주: 계열이 셋 이상인 차트에서만 `#1785FF` `#5DAAFF` `#A3CFFF` `#0B5CC2`, 그다음 `#9CA3AF`. 계열마다 다른 색상(초록·보라…)을 늘어놓지 않는다.
- **구성** — 위에서 아래로:
  1. 머리: 제목(24px 굵게) → 기준 정보 한 줄(11px 보조 글 — 기준일·기간·비교 기간, 데이터에서 계산) → 그 아래 폭 전체 2px 파랑 선.
  2. 요약 박스: 배경 회색 바탕, 왼쪽 4px 파랑 띠, 8px 둥글게, 13px 본문. 문장 속 숫자·기간은 파랑 굵게.
  3. 절마다: 번호 배지(22px 파랑 정사각에 12px 흰 숫자, 6px 둥글게) + 절 제목(17px 굵게) → 한 줄 설명(12px 보조 글).
  4. 핵심 지표 타일 2~4개 한 줄: 흰 바탕, 1px 테두리 회색, 10px 둥글게. 이름(11px 보조) → 값(18px 굵게) → 변화(11px, 증가 파랑·감소 빨강).
  5. 차트 카드: 타일과 같은 테두리·둥글기, 왼쪽 위에 카드 제목(13px 굵게) 아래 키트 차트. 여럿이면 두 개씩 가로 그리드, 하나면 넓게.
  6. 필요할 때만 상위 N 표(`quvi.chart.table`). **전 행을 뿌리는 표는 두지 않는다.**
- 여백: 바깥 여백 24px. 머리 영역(제목·기준 정보·요약 박스)은 카드 **안 글자**와 같은 왼쪽 선에서 시작한다 — 카드 안쪽 여백을 CSS 변수 하나(`--pad`)로 정해 머리 영역에도 같은 값을 준다.
- 너비 900~1900px 에서 깨지지 않게 — `max-width: 1600px; margin: 0 auto`, 타일은 `grid-template-columns: repeat(auto-fit, minmax(200px, 1fr))`, 차트 카드는 `repeat(auto-fit, minmax(420px, 1fr))`. 직접 그린 SVG 는 `viewBox` + `width: 100%`.
- 글꼴은 `font-family: Pretendard, -apple-system, 'Apple SD Gothic Neo', 'Malgun Gothic', sans-serif` — 깔린 것을 쓰고 부르지 않는다. 본문 글자는 13px.
- 여러 파일로 나눌 때는 한 폴더에 나란히 두고(`report/index.html`·`report/style.css`·`report/app.js`) 같은 폴더 기준 상대 경로로 부른다 — `OpenInCanvas` 가 하나로 합쳐 넘긴다. 한 파일로 끝나면 한 파일로 쓴다.

뼈대 CSS — 이름은 바꿔도 되지만 값은 이대로 둔다:

```css
:root { --blue: #1785FF; --bg-gray: #F3F4F6; --line: #E5E7EB; --down: #EF4444;
        --ink: #111827; --text: #374151; --sub: #6B7280; --pad: 16px; }
body { margin: 0; padding: 24px; background: #fff; color: var(--text); font-size: 13px;
       font-family: Pretendard, -apple-system, 'Apple SD Gothic Neo', 'Malgun Gothic', sans-serif; }
.page { max-width: 1600px; margin: 0 auto; }
.head { padding: 0 var(--pad) 12px; border-bottom: 2px solid var(--blue); }
.head h1 { margin: 0 0 6px; font-size: 24px; color: var(--ink); }
.head .meta { font-size: 11px; color: var(--sub); }
.summary { margin: 20px 0; padding: 14px var(--pad); background: var(--bg-gray); border-left: 4px solid var(--blue);
           border-radius: 8px; font-size: 13px; line-height: 1.7; }
.summary b, .em { color: var(--blue); font-weight: 700; }
.sec-title { display: flex; align-items: center; gap: 10px; margin: 28px 0 4px; font-size: 17px; color: var(--ink); }
.sec-no { width: 22px; height: 22px; border-radius: 6px; background: var(--blue); color: #fff;
          font-size: 12px; display: inline-flex; align-items: center; justify-content: center; }
.sec-desc { margin: 0 0 14px; font-size: 12px; color: var(--sub); }
.tiles { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.card { background: #fff; border: 1px solid var(--line); border-radius: 10px; padding: var(--pad); }
.tile .name { font-size: 11px; color: var(--sub); }
.tile .value { margin: 8px 0 6px; font-size: 18px; font-weight: 700; color: var(--ink); }
.tile .delta { font-size: 11px; color: var(--blue); }  .tile .delta.down { color: var(--down); }
.charts { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 12px; margin-top: 12px; }
.card h3 { margin: 0 0 12px; font-size: 13px; color: var(--ink); }
```

키트로 그린다 — `rows` 에는 endpoint 결과를 통째로 넘긴다(그래야 `truncated` 를 본다):

```js
async function main() {
  const monthly = await window.quvi.endpoint("<월별 매출 endpointId>");
  const total = await window.quvi.endpoint("<매출 합계 endpointId>");   // SQL 이 집계한 한 행
  const won = { unit: 'auto', suffix: '원' };
  quvi.chart.kpi(document.getElementById('kpi-sales'), { rows: total, column: 'total_sales', label: '총매출', format: won });
  quvi.chart.bar(document.getElementById('monthly'), { rows: monthly, x: 'month', y: 'sales', format: won });
  quvi.chart.line(document.getElementById('trend'), { rows: monthly, x: 'month', y: ['sales', 'sales_prev'],
                  names: { sales: '올해', sales_prev: '작년' }, format: won });
}
main();
```

- `bar`·`line`·`area(el, { rows, x, y, series, names, stacked, horizontal, format, height })` — `y` 는 열 하나 또는 여럿(열마다 한 계열), `series` 는 긴 표에서 계열을 가르는 열. 계열이 둘이면 둘째가 비교 대상(회색)이다. **한 점 = 한 행** — 키트는 행을 더하지 않으니 SQL 이 점마다 한 행으로 집계한다. `horizontal` 은 막대만.
- `donut(el, { rows, x, y, format })` · `kpi(el, { rows, column, label, format, delta, deltaLabel })` 또는 `kpi(el, { value, label })` · `table(el, { rows, columns, top })` — `columns` 는 `[{ name, label, format }]`, `top` 기본 10.
- `quvi.format.number(v, { unit, digits, suffix })` — `unit`: `'auto'`·`'만'`·`'억'`, 없으면 천 단위 구분만.

## 4. 고치기

- **열기 전에 `LookAtCanvas(name)` 로 화면을 보고, 알려 준 것을 고친다.** 문제가 없다고 하면 그대로 연다.
- **화면이 깨졌다·비었다는 말이 나오면 `LoadFromCanvas` 부터 부른다** — 사용자 브라우저에서 난 오류(`runtimeErrors`)가 돌아온다. `Bash`·`WriteFile` 은 바꾼 `.html`·`.js` 의 구문 오류(`syntaxErrors`)를 쓴 직후 돌려주니 그 줄부터 고친다. 둘 다 없다는 것은 문제가 없다는 뜻이 아니다 — 못 알린 것일 수 있다.
- 사용자가 Canvas 에 열어 둔 보고서·초안을 고치자고 하면 `LoadFromCanvas` → `Bash` 로 고칠 곳을 찾고(`grep -n`) 그 언저리만 읽은 뒤(`sed -n 'A,Bp'`) 그곳만 고친다(`sed -i` 나 here-document) → `OpenInCanvas`. 긴 문서를 처음부터 끝까지 읽지 않는다. 열린 것이 저장된 보고서이고 그 보고서에 데이터를 더하거나 고쳐 달라는 요청이면(새 보고서를 만들어 달라는 말이 없으면) `OpenInCanvas(name, intoOpenReport: true)` — 그 보고서 위에 열려 저장하면 그 보고서가 바뀐다. 이미 끼운 endpoint 는 다시 쓸 때도 같은 endpointId 로 끼운다 — 그래야 그 보고서의 데이터를 그대로 읽는다. 저장된 보고서에 곧바로 덮어쓰지 않는다 — 저장은 사용자가 한다. 작업 공간 밖에서 만든 저장 전 초안(`UNSAVED_DRAFT`)은 먼저 저장해 달라고 알린다.
- **열린 보고서에 데이터를 더할 때는 문서를 다시 쓰지 않는다.** 새 데이터의 endpoint 를 만들어 `WriteFile(name, endpoints: [새 endpointId])` 로 끼우고, 그 데이터를 그릴 자리만 `Bash` 로 고친다 — 이미 끼운 endpoint 는 그대로 남고 새 것은 그 뒤에 붙어, 보고서의 기존 데이터가 번호를 지킨다. 그다음 `OpenInCanvas(name, intoOpenReport: true)`.
- `WriteFile` 의 `endpoints` 는 준 것만 지금 다시 돌려 끼운다 — 이미 있던 것은 제자리에서 새 행으로, 주지 않은 것은 그대로다. 끼운 데이터는 `<head>` 맨 앞의 `<script>` 하나라, 문서를 `Bash` 로 통째로 다시 쓰면 함께 사라진다 — 그때는 다시 쓴 뒤 그 문서가 쓰는 endpointId 를 모두, 처음 끼운 순서대로 `WriteFile` 에 준다.
- 가져온 보고서 파일에는 행이 없다 — 화면은 그 보고서의 데이터를 읽으니 끼운 endpoint 는 지우지 않는다.

## 5. 하지 않는 것

- 행을 대화로 받아 HTML 에 박기 — `endpoints` 가 그 일을 한다. `ExecuteSql` 이 돌려준 앞 몇 행은 표본일 뿐이라 그 행을 페이지에 옮겨 적지 않는다.
- 조회 없이 숫자를 지어 넣기, 데이터가 없는데 보고서를 만들기 — 먼저 묻는다.
- 외부 스크립트·스타일·폰트를 부르기.
