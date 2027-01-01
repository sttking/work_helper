// Purpose: incident — 2026-11 폰 폭(390px)에서 Universe 목록은 DB Source·Assignment Condition 칸이 다 서서 Starter Question·Semantic Layer 승인·관리
// 단추가 표를 두 배 가까이 옆으로 밀어야 나오는 오른쪽 끝에 섰다(UX-1124-12). 폰 폭에서는 두 칸을 접어 값을 이름 아래 줄로 보이며,
// 넓은 폭에서는 그 줄이 숨는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 머리줄은 앱의 index.html, 규칙은 앱의 css/pages/universes.css 에서 읽는다. 앱에는
// Starter Question 창이 없어 단추 칸의 꺼낸 단추는 Semantic Layer 승인·Approval Rule 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { universesPage } from './universes-page.mjs';
import { screenMarkup } from './curation-page.mjs';

const doc = await universesPage({
    own: 1,
    views: {
        universes: [{ universeId: 1, name: 'Sales' }],
        sources: [{ label: 'warehouse' }],
        assignmentConditions: { 1: "{{deptCd}} = '0215'" }
    }
});

const tr = () => doc.querySelector('tr[data-id="1"]');

test('이름과 단추 칸만 폰 폭에서 남고, DB Source·조건 칸은 접힌다', () => {
    const cells = tr().querySelectorAll('td');
    const wide = cells.filter(td => td.classList.contains('universes__col-wide'));
    assert.equal(wide.length, 2, tr().outerHTML);
    const kept = cells.filter(td => !td.classList.contains('universes__col-wide'));
    assert.equal(kept.length, 2, tr().outerHTML);
    assert.ok(kept[0].textContent.includes('Sales'), tr().outerHTML);
    assert.ok(kept[1].querySelector('[data-act="governance"]') && kept[1].querySelector('[data-act="approval"]'), tr().outerHTML);
});

test('접힌 칸의 값은 이름 아래 줄에 같은 값으로 든다', () => {
    const meta = tr().querySelector('.universes__row-meta');
    assert.ok(meta, tr().outerHTML);
    assert.ok(meta.textContent.includes('warehouse'), meta.outerHTML);
    assert.ok(meta.textContent.includes("{{deptCd}} = '0215'"), meta.outerHTML);
});

test('머리줄도 같은 두 칸이 접힌다', () => {
    const html = screenMarkup('universes-content');
    assert.equal((html.match(/<th class="universes__col-wide"/g) || []).length, 2);
    assert.doesNotMatch(html, /<th class="universes__col-wide" data-sort="name"/);
});

test('폰 폭에서만 칸이 접히고 아래 줄이 서며, 넓은 폭에서는 아래 줄이 숨는다', () => {
    const css = fs.readFileSync(new URL('../admin/css/pages/universes.css', import.meta.url), 'utf8')
        .replace(/\/\*[\s\S]*?\*\//g, '');
    const at = css.indexOf('@media (max-width: 767px)');
    const phone = css.slice(at);
    assert.match(phone, /\.universes__col-wide \{\s*display: none;/);
    assert.match(phone, /\.universes__row-meta \{\s*display: block;/);
    assert.match(css, /^\.universes__row-meta \{\s*display: none;/m);
    assert.equal(css.slice(0, at).includes('universes__col-wide'), false);
    const index = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
    assert.match(index, /<link rel="stylesheet" href="\.\/css\/pages\/universes\.css" \/>/);
});
