// Purpose: incident — web_quvi 의 Eval Runs·Eval Run 화면 모양 시험을 앱의 markup(index.html)·CSS 로 옮긴 것:
// EvalRunsBulkbarAtBottomTest · EvalRunHeadNotTranslatedTest(Rule: UX-I17) · eval-run-head-meta-in-view ·
// eval-run-why-cell-min-width · eval-run-why-two-lines · eval-time-labels 의 머리 칸 · EvalRunPresetStaysVisibleTest
// 의 「단계 없이 돈 Run 의 까닭」. 날짜와 증상은 각 시험 곁에 적는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { screenMarkup, RUNS_ROOT, RUN_ROOT } from './eval-page.mjs';
import { MESSAGES } from '../admin/shared/messages.js';

const read = (path) => fs.readFileSync(new URL('../admin/' + path, import.meta.url), 'utf8');
const css = read('css/pages/eval.css').replace(/\/\*[\s\S]*?\*\//g, '');
const parts = read('css/components.css').replace(/\/\*[\s\S]*?\*\//g, '');
const runs = screenMarkup(RUNS_ROOT);
const run = screenMarkup(RUN_ROOT);
const phone = [...css.matchAll(/@media \(max-width: 767px\) \{([\s\S]*?)\n\}/g)].map(m => m[1]).join('\n');
const block = (sheet, selector) => {
    const m = new RegExp('(?:^|\\n)' + selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\s*\\{([^}]*)\\}').exec(sheet);
    assert.ok(m, selector);
    return m[1];
};

// 고른 것 줄을 표 위에 끼우면 고르는 순간 표가 내려가 이어 누르려던 자리가 다른 행이 된다.
test('Eval Run 목록의 고른 것 줄은 표 뒤의 바닥 줄이다', () => {
    const table = runs.indexOf('class="admin-table-wrapper"');
    const bar = runs.indexOf('id="evalRunsBulkbar"');
    assert.ok(table > 0, '표');
    assert.ok(bar > table, '고른 것 줄');
    assert.match(runs.slice(runs.lastIndexOf('<div', bar), bar), /admin-bulkbar--bottom/);
});

// 돌아가기 링크·제목·Eval Cases 로 가는 단추가 Eval Run·Eval Case 를 담고 있어, 위 탭 줄만 빠지고 이 줄이 번역되면 같은 화면에서 용어가 갈린다.
test('Eval Run 하나의 제목 줄은 브라우저 번역기에서 빠진다', () => {
    const head = /<div\b[^>]*class="[^"]*\beval__run-head\b[^"]*"[^>]*>/.exec(run);
    assert.ok(head, 'Eval Run 제목 줄');
    assert.match(head[0], /translate="no"/);
});

// 2026-11 상세 머리의 실행 정보가 목록 행의 폰 전용 줄과 클래스를 같이 써서 넓은 폭에서 숨었고, 폰 폭에서는 24rem 최소 폭에 잘렸다(UX-1126-14).
test('상세 머리의 실행 정보에 걸린 클래스는 어느 규칙에서도 숨지 않고, 폰 폭에서는 줄을 바꿔 선다', () => {
    const meta = /<span class="([^"]*)" id="evalRunMeta"/.exec(run);
    assert.ok(meta, 'evalRunMeta');
    for (const cls of meta[1].split(/\s+/)) {
        const rules = [...css.matchAll(/([^{}]+)\{([^}]*)\}/g)]
            .filter(r => r[1].split(',').some(sel => new RegExp('\\.' + cls + '\\s*$').test(sel.trim())));
        for (const r of rules) assert.doesNotMatch(r[2], /display:\s*none/, r[0].trim());
    }
    const left = /\.eval__run-head \.admin-page-header__left \{([^}]*)\}/.exec(phone);
    assert.ok(left, phone);
    assert.match(left[1], /min-width: 0;/);
    assert.match(left[1], /flex-wrap: wrap;/);
    const metaRule = /\.eval__run-head \.eval__run-meta \{([^}]*)\}/.exec(phone);
    assert.ok(metaRule, phone);
    assert.match(metaRule[1], /white-space: normal;/);
});

// 2026-11 사유 칸이 질문 칸에 밀려 61px 로 눌렸고 '사유 기록 없음' 이 낱말 중간에서 갈렸다(#7982, UX-1123-21).
// 2026-12 1280 폭에서 사유가 앞 열 글자만 보였고 툴팁은 한 줄로 화면 밖까지 이어졌다(UX-1203-14).
test('사유 칸은 두 줄이 읽히는 최소 폭을 갖고 어절 사이에서만 줄을 바꾸며, 툴팁은 상한 폭에서 꺾인다', () => {
    const rem = (body) => Number(/min-width: ([\d.]+)rem;/.exec(body)[1]);
    const why = rem(block(css, '.admin-table td.eval__why'));
    const question = rem(block(css, '.admin-table td.eval__question'));
    assert.ok(why >= 8, `min-width ${why}rem < 8rem`);
    assert.ok(why * 2 > question, `why ${why}rem vs question ${question}rem`);
    assert.match(block(css, '.admin-table td.eval__why .eval__muted'), /word-break: keep-all;/);
    assert.match(block(css, '.eval__clamp'), /-webkit-line-clamp: 2;/);
    const tip = block(parts, '[data-tooltip]::after');
    assert.doesNotMatch(tip, /white-space: nowrap;/);
    assert.match(tip, /max-width: min\([^;]*100vw[^;]*\);/);
    assert.match(tip, /width: max-content;/);
});

test('목록 머리의 시간 칸은 정렬 손잡이 옆에 i 가 형제로 서고, 손잡이 안에 i 가 들지 않는다', () => {
    const th = /<th class="eval__col-tip" data-sort="time"[^>]*>([\s\S]*?)<\/th>/.exec(runs);
    assert.ok(th, 'time th');
    assert.match(th[1], /^<button type="button" class="admin-table__sort"[^>]*>[^<]*<\/button><span data-info-tip="eval_run\.list\.durationTooltip"><\/span>$/);
});

// 2026-12-09 (#9764): 단계를 골라 돌린 Eval Run 상세가 '단계 없음' 으로 적혀 고른 단계가 쓰였는지 가를 수 없었다.
test('단계 없이 돈 Run 은 그 까닭을 두 언어로 말한다', () => {
    for (const lang of ['ko', 'en']) assert.ok(MESSAGES[lang]['eval_run.page.effortPreset.none.hint'], lang);
    assert.match(read('eval/eval-run-page.js'), /eval_run\.page\.effortPreset\.none\.hint/);
});

test('비교 대상 칸은 목록이 와도 넓어지지 않게 폭이 정해져 있고, 질문 칸의 최소 폭은 16rem 을 넘지 않는다', () => {
    assert.match(block(css, '.eval__base-select'), /(^|[\s;])width: 16rem;/);
    const min = /min-width: ([\d.]+)rem;/.exec(block(css, '.admin-table td.eval__question'));
    assert.ok(min && Number(min[1]) <= 16, min && min[1]);
});
