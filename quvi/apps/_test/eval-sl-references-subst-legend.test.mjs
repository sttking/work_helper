// Purpose: invariant — web_quvi eval-sl-references-subst-legend 이식. 치환 자리는 gold·pred, 모든 턴의 SQL 칸에서 주황으로
// 칠해지므로, 칸 위 캡션의 `substituted` 범례는 그 중 어느 한 칸에라도 치환이 있으면 나온다 — turn-0 gold 에 치환이 없어도 범례 없는
// 주황 자리가 생기지 않는다. 앱의 칸은 Monaco 대신 읽기 전용 SQL 칸(sql-view.js)이고 결과는 store 모듈(eval-store.js)에서 읽는다.
// Rule: TI-I33
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { evalPage } from './eval-page.mjs';

const ID = 7;
const SUBST = { from: "'서울'", to: "'11'" };
const INJECTED = { to: 'region_id = 1' };

const { doc } = await evalPage({
    address: '/admin/eval/cases',
    markup: '<div id="eval-detail-' + ID + '"><div id="eval-gold-sql-' + ID + 'Container"></div></div>',
});
const { EvalStore } = await import('../admin/eval/eval-store.js');
const { EvalSlReferences: Refs } = await import('../admin/eval/eval-sl-references.js');

function legendShown() {
    const caption = doc.getElementById('eval-sl-caption-' + ID);
    return !!caption && caption.innerHTML.includes('eval_case.slRefs.substituted');
}

function show(result) {
    EvalStore.set(ID, result);
    Refs.applyVisuals(ID);
}

test('turn-0 gold 에 치환이 있으면 범례가 나온다', () => {
    show({ goldRewrites: [SUBST], predRewrites: [] });
    assert.equal(legendShown(), true);
});

test('범례는 i 로 그 색이 무엇인지 — 무엇으로 바뀌었는지는 어디에 있는지 — 말한다', () => {
    show({ goldRewrites: [SUBST], predRewrites: [] });
    const caption = doc.getElementById('eval-sl-caption-' + ID);
    assert.match(caption.innerHTML, /class="info-tip">eval_case\.slRefs\.substituted\.hint</);
});

test('pred 에만 치환이 있어도 범례가 나온다', () => {
    show({ goldRewrites: [], predRewrites: [SUBST] });
    assert.equal(legendShown(), true);
});

test('후속 턴에만 치환이 있어도 범례가 나온다', () => {
    show({ turnResults: [{ goldRewrites: [], predRewrites: [] }, { goldRewrites: [], predRewrites: [SUBST] }] });
    assert.equal(legendShown(), true);
});

test('자리가 없는 주입뿐이면 칠할 곳이 없어 범례도 없다', () => {
    show({ turnResults: [{ goldRewrites: [INJECTED], predRewrites: [] }, { goldRewrites: [], predRewrites: [INJECTED] }] });
    assert.equal(legendShown(), false);
});
