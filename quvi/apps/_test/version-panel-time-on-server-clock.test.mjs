// Purpose: incident — 2026-12-08 KST 가 아닌 브라우저에서 Version 의 Branch 목록이 시각을 브라우저 시간대로 적어, 같은 순간을 KST 로 적는
// Trace·콘솔 대화 화면과 시간대 차이만큼 어긋났다(UX-1206-50). Version 의 시각은 서버 시계(KST)로 적고 머리에서 시각 KST 라고 말한다.
// web_quvi src/test/js/version-panel-time-on-server-clock.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call, 머리의 KST 칩은
// 앱의 index.html.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { versionsPage, serveVersions } from './versions-page.mjs';

process.env.TZ = 'America/Los_Angeles';

const FORMAT = { 'common.format.date': 'yyyy. MM. dd.', 'common.format.monthDay': 'MM. dd.' };
const doc = await versionsPage({ search: '?tab=branches', t: (key, ...args) => FORMAT[key] ?? [key, ...args.filter(a => a !== undefined)].join('|') });
globalThis.I18n.lang = 'ko';
serveVersions({
    main: { versionId: 1 },
    branches: [{ versionId: 5, branchName: 'user1-fix', sourceVersionId: 1, status: 'ACTIVE', createdAt: '2020-03-04T08:06:07Z' }]
});

const { VersionPanel } = await import('../admin/version/version-panel.js');

test('KST 가 아닌 PC 에서도 Branch 의 시각은 KST 시계로 적힌다', async () => {
    await VersionPanel.init(null, 'user1');

    // 2020-03-04 17:06:07 KST = 08:06:07Z — America/Los_Angeles 로 읽으면 전날 00:06 이다.
    const titles = doc.querySelectorAll('#vpRows span[title]').map(span => span.getAttribute('title'));
    assert.ok(titles.includes('2020. 03. 04. 17:06:07'), titles.join(' | '));
});

test('화면 머리는 시각이 KST 라고 말한다', () => {
    const html = fs.readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
    const screen = html.slice(html.indexOf('id="versions-content"'));
    assert.ok(screen.includes('data-i18n="trace.zone"'));
});
