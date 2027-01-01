// Purpose: boundary — Eval 의 전역 설정(채점 기본값) 창이 web_quvi 의 REST(`GET /api/admin/settings?versionId=`·`/settings/defaults`)
// 대신 호스트에 부르는 도구와 그 인자. 읽기는 ReadVersions {area:'settings'} 하나(저장값은 data.version, 제품 기본값은
// productDefaults·noLimitWhenBlank)다. 못 읽으면 창을 열지 않는다. 쓰는 손잡이가 없는 것은 eval-chat-bound-handles 가 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase, settle } from './eval-cases-page.mjs';

const { doc, alerts } = await casesPage({ roles: ['UNIVERSE_ADMIN', 'SL_EDITOR'], tests: [evalCase(11, 1)], latest: [], settings: {},
    version: { branches: [{ versionId: 205, branchName: 'tune-eval', status: 'ACTIVE' }], pinned: 205 }, versionId: 205 });

const SAVED = { effortPresetEnabled: true, evalGlobalTolerance: null, evalGlobalMaxNl2sqlTimeMs: 5000,
    evalGlobalMaxSqlExecTimeMs: null, evalGlobalMaxTotalToolCalls: null, evalGlobalIgnoreRowOrder: null,
    evalGlobalIgnoreColumnOrder: false, evalGlobalAllowExtraColumn: null, evalGlobalAllowWiderRange: null,
    evalGlobalCodeLabelEquivalent: null };
let read = () => ({ success: true, data: { versionId: 100, version: SAVED,
    productDefaults: { evalGlobalMaxNl2sqlTimeMs: 60000, evalGlobalIgnoreRowOrder: true, evalGlobalIgnoreColumnOrder: false,
        evalGlobalCodeLabelEquivalent: true },
    noLimitWhenBlank: ['evalGlobalMaxTotalToolCalls'] } });
const readVersions = host.tools.ReadVersions;
host.tools.ReadVersions = args => (args.area === 'settings' ? read() : readVersions(args));

const calls = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const top = () => doc.body.children.filter(n => n.classList.contains('modal')).at(-1) || null;
const field = key => top().querySelector('[data-field="' + key + '"]');

async function open() {
    host.calls.length = 0;
    await doc.dispatch('click', doc.getElementById('evalDefaultsBtn'));
    await settle();
    return top();
}

async function cancel() {
    if (!top()) return;
    await doc.dispatch('click', top().querySelector('[data-act="cancel"]'));
    await settle();
}

test('창은 ReadVersions {area:settings} 하나로 그린다 — 숫자의 빈칸은 제품 기본값·「제한 없음」을 placeholder 로, 스위치는 해소값으로', async () => {
    await open();
    assert.deepEqual(calls('ReadVersions'), [{ area: 'settings' }]);
    assert.equal(field('evalGlobalTolerance').value, '');
    assert.equal(field('evalGlobalMaxNl2sqlTimeMs').value, '5000');
    assert.equal(field('evalGlobalMaxNl2sqlTimeMs').getAttribute('placeholder'), '60000');
    assert.equal(field('evalGlobalMaxTotalToolCalls').getAttribute('placeholder'), 'eval_main.defaults.noLimit');
    assert.equal(field('evalGlobalIgnoreRowOrder').checked, true, 'unset — the product default');
    assert.equal(field('evalGlobalIgnoreColumnOrder').checked, false, 'saved off');
    assert.equal(field('evalGlobalAllowWiderRange').value, '');
    await cancel();
});

test('읽지 못하면 창을 열지 않고 그 말로 알린다', async () => {
    const before = read;
    read = () => host.toolError('refused');
    await open();
    assert.ok(!top(), 'closed');
    assert.deepEqual(alerts.at(-1), ['eval_main.defaults.loadFailed: refused', 'error']);
    read = before;
});
