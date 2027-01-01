// Purpose: invariant — MCP Event 의 event 조건 목록이 거르기 없이 비면 아직 시작하지 않은 것이다: 걸 것 없는 건수·거르기·표 머리와
// 조건 줄의 만들기 단추를 걷고 안내 카드 한 곳이 「없음」과 만드는 길(첫 단추는 카드 안)을 말한다. 첫 응답 전에는 기다림 줄만 선다.
// 거르기가 걸린 0 건은 「맞는 것 없음」이라 조건 줄이 남아 거르기를 걷을 수 있고, 하나라도 생기면 카드는 걷힌다. 만들어 둔 빈 폴더는
// 카드와 함께 선다.
// web_quvi src/test/js/empty-list-start-guide.test.mjs 의 MCP Event 몫을 옮긴 것 — markup 은 앱의 index.html 을 읽고(화면 JS 가 거는
// id 가 거기 없으면 여기서 깨진다), 읽기는 REST 대신 호스트의 tools/call(ReadQuFeed 와 그 view folders)로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mcpEventsPage, host, settle } from './mcp-events-page.mjs';
import { frameHistory } from '../admin/core/frame-history.js';

let rows = [];
let folders = [];
let hold = false;
const held = [];
const released = () => held.splice(0).forEach(release => release());
const answer = async value => {
    if (hold) await new Promise(resolve => held.push(resolve));
    return value;
};

const { doc, McpEvents } = await mcpEventsPage({});
const read = (view, body) => ({ success: true, data: { view, body } });
host.tools.ReadQuFeed = (a) => answer(a.view === 'folders' ? read('folders', { folders })
    : a.area === 'eventConditions' ? read(a.area, { value: { conditions: rows, sources: [], approvalRequired: true, savedSql: [] } })
        : read(a.area, { value: { subscriptions: [], recipients: [], conditions: [] } }));

const shown = id => !doc.getElementById(id).hidden;
const visible = id => {
    for (let node = doc.getElementById(id); node; node = node.parentElement) if (node.hidden) return false;
    return true;
};
const BAR = ['meCondEnabled', 'meCondQuery', 'meCondFromSaved', 'meCondCreate'];

test('첫 응답 전에는 조건 줄·표 머리·만들기 단추 없이 기다림만, 빈 줄 알면 카드 하나', async () => {
    rows = [];
    folders = [];
    hold = true;
    const opening = McpEvents.open();
    try {
        await new Promise(r => setTimeout(r, 0));
        ['meCondRefresh', 'meCondCount', 'meCondCreate', 'meCondTable', 'meCondGuide'].forEach(id => assert.ok(!visible(id), id + ' waits for the first response'));
        assert.ok(visible('meCondEmpty') && doc.getElementById('meCondEmpty').querySelector('.loading-status'), 'only the loading line stands');
    } finally {
        hold = false;
        released();
    }
    await opening;
    await settle();
    assert.ok(visible('meCondGuide') && visible('meCondGuideCreate'), 'the guide and its create button stand once the list is known empty');
    ['meCondCreate', 'meCondTable', 'meCondEmpty'].forEach(id => assert.ok(!visible(id), id + ' does not stand beside the guide'));
    assert.ok(visible('meCondRefresh'), 'the filter row stands after the first response');
});

test('거르기 없이 비면 안내 카드 하나, 거르면 조건 줄, 생기면 표', async () => {
    rows = [];
    folders = [];
    frameHistory.replaceState(null, '', '/admin/mcp-events');
    await McpEvents.open();
    await settle();

    assert.ok(shown('meCondGuide'), 'guide stands on an empty list');
    ['meCondGuideCreate', 'meCondGuideFromSaved'].forEach(id => assert.ok(shown(id), id + ' — the first step is a button in the card'));
    assert.ok(!shown('meCondCount'), 'count is cleared');
    BAR.forEach(id => assert.ok(!shown(id), id + ' is cleared while the guide stands'));
    assert.ok(!shown('meCondTable'), 'header-only table is cleared');
    assert.ok(!shown('meCondEmpty'), 'the one-line empty text does not repeat the guide');

    doc.getElementById('meCondQuery').value = 'nothing';
    await doc.dispatch('input', doc.getElementById('meCondQuery'));
    await settle();
    assert.ok(!shown('meCondGuide'), 'a filtered empty list is "nothing matches", not the guide');
    BAR.filter(id => !/Create|FromSaved/.test(id)).forEach(id => assert.ok(shown(id), id + ' stays to clear the filter'));
    assert.ok(shown('meCondEmpty'));

    doc.getElementById('meCondQuery').value = '';
    await doc.dispatch('input', doc.getElementById('meCondQuery'));
    rows = [{ id: 'c1', name: 'low_stock', state: 'ACTIVE', enabled: true, everyMinutes: 5, parameters: [] }];
    await doc.dispatch('click', doc.getElementById('meCondRefresh'));
    await settle();
    assert.ok(!shown('meCondGuide'), 'guide is cleared once there is one');
    assert.ok(shown('meCondTable'));
    assert.ok(shown('meCondCount'));
    assert.equal(doc.querySelectorAll('#meCondBody tr[data-id]').length, 1);

    rows = [];
    folders = [{ id: 'f1', name: 'Team', itemCount: 0, itemIds: [] }];
    await doc.dispatch('click', doc.getElementById('meCondRefresh'));
    await settle();
    assert.ok(shown('meCondGuide'), 'guide stands beside an empty folder');
    assert.ok(shown('meCondTable'), 'the table stays for the empty folder');
    assert.ok(doc.querySelector('#meCondBody [data-folder-head="f1"]'), 'empty folder head stands');
});
