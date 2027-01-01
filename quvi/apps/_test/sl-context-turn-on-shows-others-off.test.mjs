// Purpose: incident — 2026-12-14 (#10367) Semantic Context 에서 Memory 를 켜면 같은 Node 의 다른 Memory 가 꺼지는데, 켠 직후 목록은
// 옛 모습(기본 Memory 가 켜진 채)이고 상세는 비어 있었고, 그 사실을 알리는 토스트는 화면에 잡히지 않았다. 응답을 받은 자리에서
// 목록을 고치고, 함께 꺼진 Memory 의 이름은 그 항목 상세 위에 남는 한 줄로 말한다.
// web_quvi src/test/js/sl-context-turn-on-shows-others-off.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call 로. 켜기는
// EditContext 의 area semanticContext enable 이고, 그 답은 함께 꺼진 것을 싣지 않아 앱이 켠 뒤의 목록을 한 번 읽어 센다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const alerts = [];
const doc = await explorerPage(undefined, (key, ...args) => [key, ...args].join(':'));
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push({ msg, type }) };
globalThis.NodeFilter = { SHOW_TEXT: 4 };
doc.createTreeWalker = () => ({ nextNode: () => false });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

const memory = (id, title, active) => ({ id, kind: 'MEMORY', title, body: 'text', active, citations: [], nodes: ['SQL_AGENT'] });
let server = [memory(1, 'product-default', true), memory(2, 'mine', false)];
const copy = () => server.map(c => Object.assign({}, c));
let holdReload = false;
let releaseReload = null;
let afterWrite = 0;

host.reads.ListSemanticTables = () => ({ tables: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = async () => {
    // 켠 뒤 첫 읽기는 함께 꺼진 것을 세는 앱의 읽기, 둘째가 탐색기의 다시 읽기다 — 그것을 붙잡는다.
    if (afterWrite > 0 && ++afterWrite > 2 && holdReload) await new Promise(r => { releaseReload = r; });
    return { items: copy() };
};
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();
host.tools.EditContext = (args) => {
    const on = args.op === 'enable';
    server.forEach(c => {
        if (c.title === args.id) c.active = on;
        else if (on && c.active) c.active = false;
    });
    afterWrite = 1;
    return { success: true, data: { message: 'applied' } };
};

SlExplorer.mount();
await SlExplorer.load('pinned', true, { name: 'b1', isMain: false });
await host.settle();

test('켜기 응답을 받으면 다시 읽기를 기다리지 않고 목록과 상세가 고쳐지고, 함께 꺼진 Memory 는 상세 위 한 줄로 남는다', async () => {
    go('?tab=context&item=mine', true);
    await host.settle();
    alerts.length = 0;
    holdReload = true;
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    for (let i = 0; i < 40 && !releaseReload; i++) await new Promise(r => setTimeout(r, 0));
    assert.ok(releaseReload, '다시 읽기는 아직 끝나지 않았다');
    assert.deepEqual(host.calls.filter(c => c.name === 'EditContext').map(c => c.arguments), [{ area: 'semanticContext', op: 'enable', id: 'mine' }]);
    const nav = doc.querySelector('#slNavList').innerHTML;
    const navItem = title => nav.split('<a ').filter(x => x.includes('>' + title + '<') || x.includes(title))[0] || '';
    assert.ok(navItem('product-default').includes('explorer__item--muted'), '함께 꺼진 Memory 가 목록에서 꺼진 모습이다');
    assert.ok(!navItem('mine').includes('explorer__item--muted'), '켠 Memory 가 목록에서 켜진 모습이다');
    const detail = doc.querySelector('#slDetailInner').innerHTML;
    assert.ok(detail.includes('ctx.turnOff'), '상세가 켜진 모습으로 서 있다');
    assert.ok(detail.includes('ctx.turnedOnOthersOff:product-default'), '함께 꺼진 Memory 가 상세 위 한 줄로 남는다');
    assert.equal(alerts.length, 0, '알림으로 흘리지 않는다');
    releaseReload();
    holdReload = false;
    await host.settle();
    assert.ok(doc.querySelector('#slDetailInner').innerHTML.includes('ctx.turnedOnOthersOff:product-default'));
});

test('함께 꺼진 것이 없으면 줄을 남기지 않고 알림으로 말한다', async () => {
    afterWrite = 0;
    go('?tab=context&item=mine', true);
    await host.settle();
    alerts.length = 0;
    doc.querySelector('#slDetailInner [data-act="sc-toggle"]').click();
    await host.settle();
    assert.ok(!doc.querySelector('#slDetailInner').innerHTML.includes('ctx.turnedOnOthersOff'));
    assert.deepEqual(alerts.map(a => a.msg), ['semantic_layer.explorer.ctx.turnedOff']);
});
