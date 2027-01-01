// Purpose: incident — 2026-11 폰 폭(390px)에서 Version 의 main 이력은 메시지 칸이 nowrap 인 작성자·일시 칸에 밀려 두 글자 뒤 … 로
// 눌리고, 일시는 화면 밖으로 잘렸다(#5730). 메시지 칸은 최소 폭을 갖고, 작성자·일시는 칸을 따로 두지 않고 Version 아래 한 줄에
// 모은다(#7747·#8149 — 자동 맞춤 메시지는 앞부분이 늘 같아 그 폭과 둘째 줄이 메시지에 가야 바뀐 항목이 보인다).
// web_quvi src/test/js/version-history-phone-message-cell.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call, CSS 는 앱의
// css/pages/versions.css.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { versionsPage, serveVersions } from './versions-page.mjs';

const FORMAT = { 'common.format.date': 'yyyy. MM. dd.', 'common.format.monthDay': 'MM. dd.' };
const doc = await versionsPage({ search: '?tab=history', t: key => FORMAT[key] ?? key });
serveVersions({
    history: [
        { versionId: 2, version: 2, message: 'Revenue metric 정의 수정', createdBy: 'alice', createdAt: '2026-11-19T14:32:00', names: { alice: 'Alice' } },
        { versionId: 1, version: 1, message: 'init', createdBy: 'alice', createdAt: '2026-11-18T09:00:00', names: { alice: 'Alice' } }
    ]
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
await VersionPanel.init(null, 'user1');

const VERSION_COL = 0;
const MESSAGE_COL = 1;
const CSS = () => fs.readFileSync(new URL('../admin/css/pages/versions.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '');

test('메시지 칸은 최소 폭을 가져 nowrap 칸들에 밀려 두세 글자로 눌리지 않는다', () => {
    const message = doc.getElementById('vpRows').querySelector('tr').querySelectorAll('td')[MESSAGE_COL];
    assert.ok(message.textContent.includes('Revenue metric'), message.outerHTML);
    assert.ok(message.classList.contains('cell-wrap--min'), message.outerHTML);
});

test('작성자·일시는 따로 칸을 두지 않고 Version 아래 줄에 든다', () => {
    const row = doc.getElementById('vpRows').querySelector('tr');
    const cells = row.querySelectorAll('td');
    assert.equal(cells.length, 3, row.outerHTML);
    assert.equal(doc.getElementById('vpHead').querySelectorAll('th').length, 3);
    assert.equal(cells[MESSAGE_COL].querySelector('.versions__row-meta'), null, row.outerHTML);
    const meta = cells[VERSION_COL].querySelector('.versions__row-meta');
    assert.ok(meta, row.outerHTML);
    assert.ok(meta.textContent.includes('Alice'), meta.outerHTML);
    // 칸에는 짧은 일시, 전문은 title
    assert.ok(meta.querySelector('span[title]').getAttribute('title').includes('2026'), meta.outerHTML);
});

test('메시지는 한 줄이 아니라 두 줄까지 보인다', () => {
    const message = doc.getElementById('vpRows').querySelector('tr').querySelectorAll('td')[MESSAGE_COL];
    assert.ok(message.querySelector('.versions__message'), message.outerHTML);
    const css = CSS();
    const rule = css.match(/\.versions__message \{([^}]*)\}/);
    assert.ok(rule && /-webkit-line-clamp:\s*2/.test(rule[1]), css);
});

test('작성자·일시 줄은 어느 폭에서나 보인다', () => {
    const rule = CSS().match(/\.versions__row-meta \{([^}]*)\}/g) || [];
    assert.equal(rule.some(r => /display:\s*none/.test(r)), false, rule.join('\n'));
});
