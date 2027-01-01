// Purpose: incident — 2026-11-24 Resources Version 기록의 '바뀐 것' 칸이 한 줄로 잘리는데 전문을 볼 title 이 없어, 좁은 폭에서는
// 무엇이 바뀌었는지 첫 낱말만 남았다(#7272). 잘린 줄은 마크업 없는 전문을 title 로 단다.
// web_quvi src/test/js/checkpoint-versions-change-cell-title.test.mjs 에서 옮김 — 흉내만 REST → 호스트의 tools/call(ReadResources area resourcesVersions).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, rv, resourcesVersionsPage } from './resources-versions-page.mjs';

const entry = {
    id: 'e1', at: '2026-11-24T01:00:00Z', actor: 'user1', op: 'UPDATE', group: 'dbSource',
    before: { host: 'old-host.example.com', port: 5432, name: 'a' },
    after: { host: 'new-host.example.com', port: 5433, name: 'b' }
};
rv.list = () => ({ total: 1, items: [{ number: 'V1', group: 'dbSource', entry, restorable: false }] });

const { doc, screen } = await resourcesVersionsPage();
await screen.open();
await host.settle();

test('바뀐 것 줄은 잘려도 마크업 없는 전문을 title 로 보인다', () => {
    const rows = doc.querySelector('[data-cv="rows"]');
    assert.match(rows.innerHTML, /class="clip checkpoint-log__change" title="/, rows.innerHTML);
    const title = /class="clip checkpoint-log__change" title="([^"]*)"/.exec(rows.innerHTML)[1];
    assert.ok(title.includes('old-host.example.com') && title.includes('new-host.example.com'), title);
    assert.ok(title.includes('port') || title.includes('5433'), title);
    assert.ok(!/[<>]/.test(title.replace(/&gt;|&lt;/g, '')), title);
});
