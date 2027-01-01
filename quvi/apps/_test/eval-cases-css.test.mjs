// Purpose: incident — web_quvi 의 Eval Cases 목록·Eval Case 페이지 모양 시험 가운데 CSS 를 읽는 것을 앱의 시트로 옮긴 것:
// FilterRowHoldsPlaceWhileCountLoadsTest(건수 숫자 자리) · FilterRowSegmentedScrollsOnPhoneTest(조건 줄의 하나 고르기) ·
// EvalCaseListCountsKeepSlotTest · EvalCaseVerdictFilterWrapsTest · EvalListFitsPhoneTest · EvalListHeadScrollsOnPhoneTest 의
// CSS 쪽, 그리고 eval-sql-view-page 의 「SQL 보기」가 기대는 보이기 규칙. 날짜와 증상은 각 시험 곁에 적는다.
// markup 쪽은 eval-cases-markup.test.mjs 가 index.html 로 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { MiniDocument } from './mini-dom.mjs';

const CSS_DIR = new URL('../admin/css/', import.meta.url);
const read = (path) => fs.readFileSync(new URL(path, CSS_DIR), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const page = read('pages/eval.css');
const parts = read('components.css');
const admin = read('admin.css');

const RULE = /([^{}]+)\{([^{}]*)\}/g;

/** `@media …` 머리 뒤 첫 `{` 부터 짝이 맞는 `}` 까지의 안쪽. */
function blockAt(css, at) {
    const open = css.indexOf('{', at);
    let depth = 0;
    for (let i = open; i < css.length; i++) {
        if (css[i] === '{') depth++;
        else if (css[i] === '}' && --depth === 0) return css.slice(open + 1, i);
    }
    throw new Error('미디어 블록이 닫히지 않았다');
}

/** 그 머리의 미디어 블록 모두의 안쪽을 잇는다. */
function media(css, head) {
    const out = [];
    for (let at = css.indexOf(head); at >= 0; at = css.indexOf(head, at + 1)) out.push(blockAt(css, at));
    assert.ok(out.length, head + ' 블록이 없다');
    return out.join('\n');
}

function withoutMedia(css) {
    let out = '';
    let from = 0;
    for (let at = css.indexOf('@media', from); at >= 0; at = css.indexOf('@media', from)) {
        out += css.slice(from, at);
        const open = css.indexOf('{', at);
        from = open + blockAt(css, at).length + 2;
    }
    return out + css.slice(from);
}

/** 선택자 목록 가운데 하나가 정확히 `selector` 인 규칙들의 몸을 잇는다. */
function bodyOf(css, selector) {
    const body = [...css.matchAll(RULE)]
        .filter(m => m[1].split(',').some(s => s.trim().replace(/\s+/g, ' ') === selector))
        .map(m => m[2]).join(';');
    assert.ok(body, selector + ' 규칙이 없다');
    return body;
}

const rem = (columns) => [...columns.replace('minmax(0, 1fr)', '').matchAll(/([\d.]+)rem/g)]
    .reduce((sum, m) => sum + Number(m[1]), 0);
const columnsOf = (body) => /grid-template-columns:\s*([^;]+);?/.exec(body)?.[1];

// 2026-12 (#9636 UX-1208-04) 목록 화면을 열자마자 건수가 도착하면 조건 줄의 칸이 옆으로 밀려 누르려던 칸을 빗나갔다.
test('조건 줄의 건수 숫자 자리는 읽기 전부터 폭을 잡는다', () => {
    const body = bodyOf(admin, '.admin-filter-count strong');
    assert.match(body, /display: inline-block/);
    assert.match(body, /min-width:/);
});

// 2026-11 (UX-1126-09) 폰 폭(390×664)의 Eval Run 상세에서 보기 고르기 줄의 끝 칸이 화면 밖에서 잘려 누를 수 없었다.
test('조건 줄의 하나 고르기 줄은 줄 폭을 넘지 않고 옆으로 밀린다', () => {
    const body = bodyOf(admin, '.admin-filters > .segmented');
    assert.match(body, /max-width:\s*100%\s*(;|$)/, '줄바꿈 없는 하나 고르기 줄이 줄 폭을 넘으면 끝 칸이 화면 밖에서 잘린다');
    assert.match(body, /overflow-x:\s*auto\s*(;|$)/);
});

// 2026-12 (UX-1209-02) Eval Case 목록을 열고 건수가 도착하면 판정 칩이 넓어져 거르기 줄의 스위치가 밀려, 열자마자 누르려던 사람이
// 빗나갔다.
test('판정 칩의 건수 자리는 기다림일 때도 폭을 미리 잡는다', () => {
    assert.match(bodyOf(parts, '.segmented__count'), /min-width:\s*\d+ch\s*(;|$)/);
});

// 2026-12 (UX-1207-08) 800 폭의 Eval Case 목록에서 판정 고르기 줄의 끝 칸 '미실행' 이 줄 밖으로 밀려 보이지 않았다.
test('꺾기 하나 고르기 줄은 다음 줄로 꺾이고 높이가 따라 늘어난다', () => {
    const body = bodyOf(parts, '.segmented--wrap');
    assert.match(body, /flex-wrap:\s*wrap\s*(;|$)/, '높이를 못박은 채 꺾으면 둘째 줄이 상자 밖으로 넘친다');
    assert.match(body, /height:\s*auto\s*(;|$)/);
});

// 2026-11 (UX-1125-05) 폰 폭(목록 334px)의 Eval Case 목록에서 고정 칸만 380px 라 질문 칸이 0 으로 눌려 질문이 한 글자씩 세로로 쌓였다.
test('폰 폭에서 질문 칸이 목록 폭을 받고, 넓은 화면의 열은 폰 폭 블록을 덮지 않는다', () => {
    const columns = columnsOf(bodyOf(media(page, '@media (max-width: 1099px)'), '.eval__grid'));
    assert.ok(columns, '폰 폭 블록이 목록의 열을 짜지 않는다');
    assert.match(columns, /minmax\(0, 1fr\)/);
    assert.ok(334 - rem(columns) * 16 >= 140,
        '폰 폭 목록(334px)에서 고정 칸을 빼고 질문이 받는 폭이 140px 보다 좁으면 질문이 몇 글자씩 세로로 쌓인다: ' + columns);
    for (const m of withoutMedia(page).matchAll(RULE)) {
        if (!m[1].includes('.eval__grid')) continue;
        assert.doesNotMatch(m[2], /grid-template-columns/,
            '미디어 블록 밖의 열 정의는 선택자가 더 구체적이라 폰 폭 블록을 덮는다: ' + m[1].trim());
    }
});

// 2026-12 (UX-1206-22) 사이드바가 선 800px 에서도(목록 452px) 넓은 화면의 열이 걸려 질문 칸이 한두 글자 폭으로 눌렸다.
test('넓은 화면의 열이 걸리는 가장 좁은 폭에서도 질문 칸이 폭을 받는다', () => {
    const columns = columnsOf(bodyOf(media(page, '@media (min-width: 1100px)'), '.eval__grid'));
    assert.ok(columns, '넓은 화면 블록이 목록의 열을 짜지 않는다');
    // 사이드바(260px)와 판·목록 여백이 뷰포트에서 348px 를 가져간다 — 800px 뷰포트의 목록이 452px 였다.
    assert.ok(1100 - 348 - rem(columns) * 16 >= 200, '1100px 뷰포트의 목록에서 질문이 받는 폭: ' + columns);
});

// 2026-11 (UX-1126-22) 긴 질문이 질문 칸의 첫 줄을 다 차지해, 평소 보이지 않는 복사 단추가 혼자 다음 줄로 내려가 행마다 빈 줄이 끼었다.
test('폰 폭에서 질문은 복사 단추와 사이 틈 몫만 남기고 첫 줄을 가져 단추가 질문 오른쪽에 선다', () => {
    const question = bodyOf(media(page, '@media (max-width: 1099px)'), '.eval__grid .test__question');
    assert.match(question, /min-width:\s*0/);
    const copyWidth = /(?<![-\w])width:\s*([^;]+);/.exec(bodyOf(withoutMedia(page), '.test__question-copy'))?.[1].trim();
    assert.ok(copyWidth, '복사 단추의 폭이 없다');
    const basis = new RegExp('flex:\\s*1 1 calc\\(100% - ' + copyWidth.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ' - [\\d.]+rem\\)');
    assert.match(question, basis, '질문의 flex-basis 가 복사 단추(' + copyWidth + ')와 사이 틈만 남겨야 한다');
});

// 2026-11 (UX-1126-07) 폰 폭(390×664)에서 거르기 머리가 267px 로 위에 붙어 따라와 목록이 화면 아래 300px 남짓에서만 움직였다.
test('폰 폭에서 거르기 머리는 붙어 서지 않고 목록과 함께 올라간다', () => {
    const body = bodyOf(media(page, '@media (max-width: 767px)'), '.eval__list-head');
    assert.equal(/position:\s*([\w-]+)/.exec(body)?.[1], 'static',
        'sticky 면 여러 줄로 접힌 거르기 머리가 화면 절반을 가린다');
});

// Rule: TI-I33 — Eval Case 의 Gold SQL 은 쓴 그대로 서고, 실행문은 「SQL 보기」로 고른 층에서만 선다. 화면 모듈이 본문에
// data-sql-view 를 걸면 나머지는 이 시트가 정한다(eval-sql-view-page 의 보이기 쪽).
test('「SQL 보기」 — 작성 원문이 기본이고, 실행문 보기는 작성 원문 층을 숨기며, 둘 다 보기는 두 층에 이름표를 단다', () => {
    const doc = new MiniDocument();
    doc.loadDisplayRules(new URL('pages/eval.css', CSS_DIR), sel => /sql-exec|sql-layer|sql-view/.test(sel));
    doc.body.innerHTML = '<div class="eval__case-body">'
        + '<div class="eval__sql-layer-label" data-sql-layer="authored" id="label"></div>'
        + '<div data-sql-layer="authored" class="eval__editor-host" id="authored"></div>'
        + '<div data-sql-layer="authored" id="changes"></div>'
        + '<div class="eval__sql-exec" id="exec"><div class="eval__sql-layer-label" id="execLabel"></div></div>'
        + '</div>';
    const body = doc.querySelector('.eval__case-body');
    const shown = (id) => doc.isShown(doc.getElementById(id));
    const view = (mode) => {
        if (mode) body.setAttribute('data-sql-view', mode);
        return ['label', 'authored', 'changes', 'exec', 'execLabel'].filter(shown);
    };
    assert.deepEqual(view(null), ['authored', 'changes'], '보기를 고르기 전');
    assert.deepEqual(view('authored'), ['authored', 'changes']);
    assert.deepEqual(view('executed'), ['exec'], '실행문 보기 — 작성 원문 층과 그 칩 줄은 숨는다');
    assert.deepEqual(view('both'), ['label', 'authored', 'changes', 'exec', 'execLabel']);
});
