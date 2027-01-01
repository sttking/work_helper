// Purpose: incident — 2026-11-21 Decoding Rule 화면이 active main 을 보고 있을 때 편집 창에서 저장하면 Branch 는 섰지만 다시 보낸
// 쓰기가 main 의 규칙 id 를 겨눠 "이 항목을 그 Branch 로 옮기지 못했습니다" 로 끝났다(#6370). layout 이 공용 쓰기 계층을
// content-hash 가 붙은 주소로 싣고 화면은 해시 없는 상대 import 로 부르니 module 이 두 벌 평가되는데, 화면이 단 손잡이는 fetch 에
// 얹히지 않은 벌에 들어가 있었다.
// web_quvi decoding-rule-fork-moves-row 의 사본. 앱에서 다른 것: 쓰기는 EditDecodingRules 이고 규칙을 id 가 아니라 column 이름으로 겨누며,
// main 위의 쓰기는 거절된 뒤가 아니라 보내기 전에 Branch 를 묻는다(core/branch-write.js). 그래서 main 의 id 를 Branch 의 id 로 옮겨 다시
// 보내는 일(remapIds)이 없고, 두 주소로 싣는 쓰기 계층도 없다. 남는 것을 잠근다 — 묻고 판 뒤 쓰기는 한 번 그 column 을 겨눠 나가고, 판은
// 그 Branch 의 규칙을 읽어 옮겨 가며, 옮겨 간 판의 켬·끔과 삭제는 Branch 를 다시 묻지 않고 같은 column 을 겨눈다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc, alerts } = await panelPage({ panel: 'decoding-rules-content', roles: ['SL_EDITOR'] });

const MAIN = 100;
const BRANCH = 20;
const target = { universeSourceId: 3, dbName: null, schemaName: 'sales', tableName: 'orders', columnName: 'region' };
const rule = (id, versionId) => ({
    id, versionId, nodeType: 'SQL_AGENT', kind: 'VALUE_PENALTY', site: 'VALUE', targetKey: 'k-region', target,
    physicalName: 'sales.orders.region', semanticName: 'orders.region', enabled: true,
    params: { strength: '3', operator: 'user1', schedule: 'manual' }
});
// Branch 로 복사된 규칙은 새 행 id 를 받는다.
const rows = { [MAIN]: [rule(1, MAIN)], [BRANCH]: [rule(2, BRANCH)] };
// 도구는 연결이 선 Version 을 읽고 쓴다 — CreateBranch 가 연결을 그 Branch 로 옮긴다.
let connected = MAIN;
const writes = [];
let asks = 0;
host.reads.ListDecodingRuleRows = () => ({ rules: rows[connected] });
host.tools.CreateBranch = args => {
    asks++;
    connected = BRANCH;
    return { success: true, data: { created: true, branch: args.name } };
};
host.tools.EditDecodingRules = args => {
    writes.push({ versionId: connected, ...args });
    return { raw: true, isError: false, content: [
        { type: 'text', text: JSON.stringify({ success: true, data: { column: args.column } }) },
        { type: 'text', text: JSON.stringify({ branch: { name: 'edit-1', versionId: BRANCH, created: false } }) }
    ] };
};

const { mountDecodingRules } = await import('../admin/agent/decoding-rules.js');
await mountDecodingRules();
await settle();

// 닫힌 창은 사라지는 움직임 뒤에 걷힌다 — 지금 떠 있는 것은 마지막 것이다.
const forkDialog = () => [...doc.querySelectorAll('[aria-labelledby="bfdTitle"]')].filter(d => !d.classList.contains('modal--closing')).pop();
const lastOverlay = () => doc.body.children[doc.body.children.length - 1];

test('main 에서 편집 창을 저장하면 Branch 를 판 뒤 그 Branch 의 같은 규칙으로 저장되고 화면이 그 Branch 로 옮겨 간다', async () => {
    assert.ok(doc.querySelector('tr[data-id="1"]'), 'main rule is listed first');
    await doc.dispatch('click', doc.querySelector('[data-open="1"]'));
    const overlay = lastOverlay();
    overlay.querySelector('[data-field="strength"]').value = '4';
    doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await settle();

    assert.ok(forkDialog(), 'on main the Branch question comes before the write');
    assert.deepEqual(writes, [], 'nothing is written while it is up');
    forkDialog().querySelector('#bfdName').value = 'edit-1';
    await doc.dispatch('click', forkDialog().querySelector('[data-bfd-primary]'));
    await settle();

    assert.equal(asks, 1);
    assert.deepEqual(writes, [{ versionId: BRANCH, op: 'edit', kind: 'VALUE_PENALTY', column: 'orders.region', strength: 4 }],
        'one write, on the Branch, aimed at the rule by its column');
    assert.deepEqual(alerts.filter(a => a[1] === 'error'), []);
    assert.ok(doc.querySelector('tr[data-id="2"]'), 'the screen now lists the Branch row');
    assert.ok(!doc.querySelector('tr[data-id="1"]'));
});

test('옮겨 간 화면의 켬·끔과 삭제는 Branch 의 규칙을 겨눈다', async () => {
    writes.length = 0;
    const toggle = doc.querySelector('[data-toggle="2"]');
    assert.ok(toggle && !toggle.disabled, 'the switch is unlocked on the Branch');
    toggle.checked = false;
    await doc.dispatch('change', toggle);
    await settle();

    await doc.dispatch('click', doc.querySelector('[data-open="2"]'));
    const overlay = lastOverlay();
    await doc.dispatch('click', overlay.querySelector('[data-extra="delete"]'));
    await settle();

    assert.deepEqual(writes, [
        { versionId: BRANCH, op: 'edit', kind: 'VALUE_PENALTY', column: 'orders.region', enabled: false },
        { versionId: BRANCH, op: 'delete', kind: 'VALUE_PENALTY', column: 'orders.region' }
    ]);
    assert.equal(asks, 1, 'no second Branch');
    assert.deepEqual(alerts.filter(a => a[1] === 'error'), []);
});
