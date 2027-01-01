// Purpose: incident — 2026-12 Semantic Table 설명의 없는 이름 [[인용]] 이 멀쩡한 인용과 같은 파란 링크 모양으로 서서, 저장 경고
// 토스트가 닫힌 뒤에는 깨졌다는 표시가 어디에도 없고 눌러도 아무 일이 없었다(UX-1206-28). 이 화면이 이름을 다 받았을 때 풀리지
// 않는 인용은 Semantic Context 칩처럼 그어 두고 없다고 말한다. 다 받지 못했으면(읽기 실패) 판정하지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 범위 읽기 화면의 경우(Semantic Context 를 읽지 않는 조립)는 앱에 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage();
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED',
    description: '[[paid]] 와 [[gone]] 과 [[매출 기준]]' }] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [{ expressionId: 5, name: 'paid', expr: 'orders.status = 1' }] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.ListSemanticContext = () => ({ items: [{ id: 9, kind: 'SKILL', title: '매출 기준', active: false, citations: [] }] });
host.reads.GetReferenceGraph = () => host.pending();
host.tools.ListTables = () => host.pending();

const lead = () => doc.querySelector('#slDetailInner .sl-desc--lead');
const cite = name => lead().querySelectorAll('[data-cite]').find(c => c.getAttribute('data-cite') === name);

async function open() {
    SlExplorer.mount();
    await SlExplorer.load(1);
    go('?table=orders', true);
    await host.settle();
}

test('없는 이름의 인용은 링크가 아니라 그어 둔 이름이고, 마우스를 올리면 없다고 말한다', async () => {
    await open();
    const broken = cite('gone');
    assert.equal(broken.localName, 'span');
    assert.match(broken.className, /cite--broken/);
    assert.match(broken.className, /cite--struck/);
    assert.equal(broken.getAttribute('data-tooltip'), 'semantic_layer.explorer.ctx.cite.missing');
    assert.equal(broken.textContent, '[[gone]]');
});

test('가리키는 것이 있는 인용은 꺼진 Skill 이어도 그대로 링크다', async () => {
    await open();
    for (const name of ['paid', '매출 기준']) {
        const c = cite(name);
        assert.equal(c.localName, 'a', name);
        assert.doesNotMatch(c.className, /cite--broken/, name);
    }
});

test('Semantic Context 를 못 받았으면 Skill 인용을 풀 수 없으므로 판정하지 않는다', async () => {
    const real = host.reads.ListSemanticContext;
    host.reads.ListSemanticContext = () => host.toolError('boom');
    try {
        await open();
        for (const name of ['gone', '매출 기준']) assert.doesNotMatch(cite(name).className, /cite--broken/, name);
    } finally {
        host.reads.ListSemanticContext = real;
    }
});
