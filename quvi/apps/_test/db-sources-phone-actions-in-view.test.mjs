// Purpose: incident — 2026-11 폰 폭(390px)에서 DB Source 목록은 종류·접속 좌표·계정·쓰이는 범위·상태 칸이 다 서서 편집·비활성화 버튼이
// 오른쪽 717px 밖에 섰다(UX-1124-04). 폰 폭에서는 그 칸들을 접어 값을 이름 아래 줄로 보이며, 넓은 폭에서는 그 줄이 숨는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 머리줄은 앱의 index.html, 꾸밈은 앱의 css/pages/db-sources.css(index.html 이
// 싣는다)에서 읽는다. 쓰는 Universe 는 목록 읽기(ReadResources area dbSources)의 행에 실려 온다. 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { db, dbSourcesPage } from './db-sources-page.mjs';
import { screenMarkup } from './curation-page.mjs';

db.sources = [{ id: 7, label: 'postgresql://pg.example:5432/salesdb', dbType: 'POSTGRESQL', connectionType: 'JDBC', host: 'pg.example',
    port: 5432, databaseName: 'salesdb', schemaName: 'public', dbUserId: 'reader', active: true, usedByUniverseIds: [1, 2] }];

const { doc } = await dbSourcesPage();

const tr = () => doc.querySelector('tr[data-id="7"]');
const css = () => fs.readFileSync(new URL('../admin/css/pages/db-sources.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

test('이름과 버튼 칸만 폰 폭에서 남고, 나머지 다섯 칸은 접힌다', () => {
    const cells = tr().querySelectorAll('td');
    const wide = cells.filter(td => td.classList.contains('db-sources__col-wide'));
    assert.equal(wide.length, 5, tr().outerHTML);
    const kept = cells.filter(td => !td.classList.contains('db-sources__col-wide'));
    assert.equal(kept.length, 2, tr().outerHTML);
    assert.ok(kept[0].textContent.includes('postgresql://pg.example:5432/salesdb'), tr().outerHTML);
    assert.ok(kept[1].querySelector('[data-act="edit"]') && kept[1].querySelector('[data-act="toggle"]'), tr().outerHTML);
});

test('접힌 칸의 값은 이름 아래 줄에 같은 값으로 든다', () => {
    const meta = tr().querySelector('.db-sources__row-meta');
    assert.ok(meta, tr().outerHTML);
    for (const v of ['POSTGRESQL', 'public · reader', 'resources.db.active', 'resources.db.col.usedBy 2']) {
        assert.ok(meta.textContent.includes(v), v + ' / ' + meta.outerHTML);
    }
});

test('머리줄도 같은 다섯 칸이 접힌다', () => {
    const html = screenMarkup('db-sources-content');
    assert.equal((html.match(/<th class="db-sources__col-wide"/g) || []).length, 5);
    assert.doesNotMatch(html, /<th class="db-sources__col-wide" data-sort="name"/);
});

test('폰 폭에서만 칸이 접히고 아래 줄이 서며, 넓은 폭에서는 아래 줄이 숨는다', () => {
    const sheet = css();
    const at = sheet.indexOf('@media (max-width: 767px)');
    const phone = sheet.slice(at);
    assert.match(phone, /\.db-sources__col-wide \{\s*display: none;/);
    assert.match(phone, /\.db-sources__row-meta \{\s*display: block;/);
    assert.match(sheet, /^\.db-sources__row-meta \{\s*display: none;/m);
    assert.equal(sheet.slice(0, at).includes('db-sources__col-wide'), false);
    const index = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
    assert.match(index, /<link rel="stylesheet" href="\.\/css\/pages\/db-sources\.css" \/>/);
});

// Purpose: incident — 2026-11 노트북 폭(1366px)에서 DB Source 목록의 [비활성화] 버튼이 표 오른쪽 끝에서 잘렸다(UX-1120-07).
// 접속 좌표 칸들이 12rem 까지 제 폭을 지켜 버튼 열을 밀었다. 이 칸들은 최소 폭 0 으로 먼저 줄어야 한다.
test('스키마·계정 칸은 최소 폭 0 으로 줄어 버튼 열을 온전히 둔다', () => {
    assert.match(css(), /td\.db-sources__col-shrink \{\s*max-width: 0;/);
    const shrink = tr().querySelectorAll('td').filter(td => td.classList.contains('db-sources__col-shrink'));
    assert.equal(shrink.length, 2, tr().outerHTML);
    assert.ok(shrink.every(td => !td.classList.contains('cell-clip') && !td.classList.contains('cell-fill')), tr().outerHTML);
});

// Purpose: incident — 2026-11 넓은 폭의 DB Source 목록에서 이름(접속 좌표 한 줄)이 192px 에서 앞 스무 자만 보여 소스끼리 구별되지
// 않았고, 옆 Endpoint·DB 칸이 같은 좌표를 다시 잘린 채 보였다(#7982). 이름은 줄을 바꿔 온전히 보이고, 좌표는 칸으로 되풀이하지 않는다.
test('이름은 자르지 않고 펼치며, 이름에 든 Host·Port·DB 를 다른 칸이 되풀이하지 않는다', () => {
    const name = tr().querySelector('td.db-sources__name');
    assert.ok(name.classList.contains('cell-wrap') && !name.classList.contains('cell-clip'), name.outerHTML);
    const others = tr().querySelectorAll('td').filter(td => td !== name);
    for (const v of ['pg.example', '5432', 'salesdb']) {
        assert.ok(others.every(td => !td.textContent.includes(v)), v + ' / ' + tr().outerHTML);
    }
});
