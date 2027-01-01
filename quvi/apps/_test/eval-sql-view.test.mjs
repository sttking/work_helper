// Purpose: refactor-safety — 읽기 전용 SQL 칸(sql-view.js)의 Semantic Layer 칠하기는 web_quvi 가 Monaco 로 하던 것과 같은 자리를 칠한다
// (input → output). markRanges 는 Monaco findMatches(낱말 경계 = 같은 WORD_SEP)처럼 대소문자를 가리지 않는 낱말 하나만 잡고, '…' 문자열·
// -- 와 /* */ 주석 안에서 시작하는 자리는 inStrings 가 아니면 건너뛰며, 두 spec 이 한 자리에 걸리면 먼저 온 spec 이 이긴다(치환이 참조색을
// 이긴다). invariant — markHtml 은 칠한 HTML 의 글을 한 글자도 바꾸지 않고, 표시가 토큰 span 의 경계를 넘어도 태그가 엇갈리지 않는다:
// 글자마다 토큰의 class 는 칠하기 전과 같고 표시의 class 는 그 자리 글자에만 붙는다(예: Code Mapping 치환의 from 이 문자열 리터럴
// 'Acme Bank' 이거나 여러 토큰에 걸칠 때). 앱에만 있는 모듈이라 web_quvi 짝이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument, parseFragment } from './mini-dom.mjs';

globalThis.window = globalThis;
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');
await import('../admin/core/sg-sql-highlight.js');
const { markRanges, markHtml } = await import('../admin/eval/sql-view.js');

const doc = new MiniDocument();
const at = (ranges) => ranges.map(r => [r.start, r.end, r.className]);
const spans = (text, ranges) => ranges.map(r => text.slice(r.start, r.end));
const table = (names, extra) => Object.assign({ names, className: 'asql-sem--table', hoverPrefix: 'Table: ' }, extra);
const column = (names, extra) => Object.assign({ names, className: 'asql-sem--column', hoverPrefix: 'Column: ' }, extra);
const subst = (names) => ({ names, className: 'asql-sem--subst', inStrings: true });

// ── markRanges ──

test('대소문자를 가리지 않는 낱말 하나만 잡는다 — 밑줄·한글로 이어진 더 긴 낱말 속은 잡지 않는다', () => {
    const sql = 'SELECT Orders.amount FROM orders JOIN sales_orders ON ORDERS.id = orders_id';
    const ranges = markRanges(sql, [table(['orders'])]);
    assert.deepEqual(spans(sql, ranges), ['Orders', 'orders', 'ORDERS']);
    assert.ok(ranges.every(r => r.title === 'Table: orders'), '머리말에 spec 의 이름을 붙인다');

    const ko = 'SELECT 거래.건수, 거래내역.건수 FROM 거래, 거래내역';
    assert.deepEqual(spans(ko, markRanges(ko, [table(['거래'])])), ['거래', '거래'], '한글은 낱말 글자다');
});

test('점·괄호·연산자는 낱말을 가른다 — schema 가 붙은 이름의 끝 낱말도 잡는다', () => {
    const sql = 'SELECT SUM(fin.trx.amt)+amt FROM fin.trx';
    assert.deepEqual(spans(sql, markRanges(sql, [column(['amt'])])), ['amt', 'amt']);
    assert.deepEqual(spans(sql, markRanges(sql, [table(['trx'])])), ['trx', 'trx']);
});

test("'…' 문자열·-- 주석·/* */ 주석 안은 칠하지 않고, inStrings 면 그 안도 칠한다", () => {
    const sql = "SELECT region FROM t WHERE note = 'it''s region' -- region\n/* region */ AND region > 0";
    const plain = markRanges(sql, [column(['region'])]);
    assert.deepEqual(plain.map(r => r.start), [sql.indexOf('region'), sql.lastIndexOf('region')]);
    const inside = markRanges(sql, [Object.assign(column(['region']), { inStrings: true })]);
    assert.equal(inside.length, 5);
});

test('한 자리에 두 spec 이 걸리면 먼저 온 spec 이 이기고, 일부만 겹쳐도 뒤의 것은 서지 않는다', () => {
    const sql = "SELECT bank_cd FROM fin.trx WHERE bank_nm = 'Acme Bank'";
    const first = markRanges(sql, [subst(['bank_cd']), column(['bank_cd'])]);
    assert.deepEqual(at(first), [[7, 14, 'asql-sem--subst']]);
    const reversed = markRanges(sql, [column(['bank_cd']), subst(['bank_cd'])]);
    assert.deepEqual(at(reversed), [[7, 14, 'asql-sem--column']]);

    // 치환 자리('fin.trx')가 먼저면 그 안의 참조(trx)는 따로 서지 않는다.
    const partial = markRanges(sql, [subst(['fin.trx']), table(['trx'])]);
    assert.deepEqual(spans(sql, partial), ['fin.trx']);
});

test('자리는 글 순서로 돌려준다 — spec 순서와 무관하다', () => {
    const sql = 'SELECT amt FROM trx WHERE amt > 0';
    const ranges = markRanges(sql, [table(['trx']), column(['amt'])]);
    assert.deepEqual(ranges.map(r => r.start), [7, 16, 26]);
});

test('빈 spec·빈 이름은 아무 자리도 만들지 않는다', () => {
    assert.deepEqual(markRanges('SELECT a FROM t', []), []);
    assert.deepEqual(markRanges('SELECT a FROM t', null), []);
    assert.deepEqual(markRanges('SELECT a FROM t', [null, { className: 'x' }, table(['', null])]), []);
});

// ── markHtml ──

/** HTML 을 나무로 읽어 글자마다 그 글자를 감싼 span 들의 class 를 센다. */
function charClasses(html) {
    const out = [];
    const walk = (node, classes) => node.childNodes.forEach(c => {
        if (c.nodeType === 3) { for (const ch of c.data) out.push({ ch, classes }); return; }
        walk(c, classes.concat(c.className.split(/\s+/).filter(Boolean)));
    });
    walk(parseFragment(doc, html), []);
    return out;
}

/** 태그가 짝을 이루는가 — 닫는 태그는 늘 가장 최근에 연 같은 이름을 닫는다. */
function balanced(html) {
    const stack = [];
    for (const m of html.matchAll(/<(\/?)([a-z]+)[^>]*>/g)) {
        if (!m[1]) { stack.push(m[2]); continue; }
        if (stack.pop() !== m[2]) return false;
    }
    return stack.length === 0;
}

function assertMarked(sql, ranges) {
    const plain = window.SgSqlHighlight.toHtml(sql);
    const marked = markHtml(plain, ranges);
    assert.ok(balanced(marked), marked);
    const before = charClasses(plain);
    const after = charClasses(marked);
    assert.equal(after.map(c => c.ch).join(''), sql, '글이 한 글자도 바뀌지 않는다');
    assert.equal(after.length, before.length);
    after.forEach((c, i) => {
        const token = c.classes.filter(k => !k.startsWith('asql-sem'));
        assert.deepEqual(token, before[i].classes, `${i} 번째 글자(${c.ch})의 토큰 class 가 그대로다`);
        const mark = c.classes.filter(k => k.startsWith('asql-sem'));
        const range = ranges.find(r => i >= r.start && i < r.end);
        assert.deepEqual(mark, range ? [range.className] : [], `${i} 번째 글자(${c.ch})의 표시`);
    });
    return marked;
}

test('자리가 없으면 칠한 HTML 을 그대로 돌려준다', () => {
    const html = window.SgSqlHighlight.toHtml('SELECT 1');
    assert.equal(markHtml(html, []), html);
});

test('문자열 리터럴인 Code Mapping 치환(\'Acme Bank\')을 표시해도 글과 토큰이 그대로이고 태그가 엇갈리지 않는다', () => {
    const sql = "SELECT cnt FROM trx WHERE bank_nm = 'Acme Bank' AND d >= 20261001";
    const ranges = markRanges(sql, [subst(["'Acme Bank'"]), table(['trx']), column(['bank_nm', 'cnt'])]);
    assert.deepEqual(spans(sql, ranges), ['cnt', 'trx', 'bank_nm', "'Acme Bank'"]);
    const html = assertMarked(sql, ranges);
    assert.match(html, /<span class="asql-sem--table" title="Table: trx">/);
});

test('표시가 여러 토큰에 걸치면 토큰 경계에서 닫고 다시 열어 글자마다 표시가 남는다', () => {
    const sql = "SELECT * FROM fin.trx WHERE bank_cd = '004528' AND x < 'a&b'";
    assertMarked(sql, markRanges(sql, [subst(["bank_cd = '004528'", "'a&b'"]), table(['fin.trx'])]));
});

test('줄 주석·블록 주석·entity 가 섞인 글도 글자 자리를 원문 자리로 센다', () => {
    const sql = "SELECT a, \"b\" -- a < b\nFROM t /* [[t.a]] & a */ WHERE a <> 'a' AND b >= 1";
    assertMarked(sql, markRanges(sql, [column(['a']), subst(["'a'"]), table(['t'])]));
});
