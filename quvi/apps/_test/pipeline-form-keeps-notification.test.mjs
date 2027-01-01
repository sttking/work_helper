// Purpose: incident — 2026-12-13 (#10206): Universe 목록을 못 읽었거나 알림의 Universe 가 목록에 없을 때 Pipeline 고치기 창의 알림
// Universe 칸이 '보내지 않음'에 서서, cron 만 고친 저장이 알림(받는 사람·실패·신선도 알림)을 말없이 지웠다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 저장은 EditPipelines op update 이고, 알림은 그 도구의 칸(notification)이다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { pipelinesPage, host, read, decided, listRead, toasts, TOOL_FIELDS } from './pipelines-page.mjs';

const doc = await pipelinesPage();
const { openDefinitionForm } = await import('../admin/operations/pipeline-form.js');
const { apiGet } = await import('../admin/core/pipelines-api.js');

const tick = () => host.settle();

let universesFail = false;

beforeEach(() => {
    host.calls.length = 0;
    toasts.length = 0;
    universesFail = false;
    host.tools.ReadPipelines = () => listRead([], TOOL_FIELDS);
    host.tools.ReadResources = (a) => read(a.area, {
        value: a.area === 'dbSources'
            ? [{ id: '1', label: 'warehouse', connectionType: 'DIRECT', active: true }]
            : [{ id: '1', label: 'warehouse', connectionType: 'DIRECT', enabled: true }]
    });
    host.tools.ReadUniverses = () => (universesFail ? host.toolError('down') : read('universes', [{ universeId: 3, name: 'Sales' }]));
    host.tools.EditPipelines = (a) => decided({ id: '9', name: a.values && a.values.name });
});

const saves = () => host.calls.filter(c => c.name === 'EditPipelines').map(c => c.arguments);

const notification = { universeId: 5, recipient: 'user1', onFailure: true, afterFailures: 2, onStale: true };
const view = {
    id: 9, name: 'items', sourceKind: 'HTTP', targetDbSourceId: 1, targetSchema: null, scheduleCron: '0 0 2 * * *',
    upstreamPipelineId: null, operatorUserId: 'user1', notification, freshnessMinutes: 60, enabled: true,
    definition: { http: { method: 'GET', url: 'https://api.example.com/items' }, streams: [] }
};

async function submitted() {
    const before = doc.body.children.length;
    const done = openDefinitionForm({ view, pipelines: [] });
    await tick();
    const overlay = doc.body.children[doc.body.children.length - 1];
    assert.equal(doc.body.children.length, before + 1, 'the form opened');
    const field = overlay.querySelector('[data-field="notifyUniverseId"]');
    const shown = field ? field.value : null;
    doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await tick();
    await done;
    return shown;
}

test('알림의 Universe 가 목록에 없어도 손대지 않은 저장은 알림을 그대로 보낸다', async () => {
    await apiGet('/pipelines');
    host.calls.length = 0;
    assert.equal(await submitted(), '5');

    assert.equal(saves().length, 1);
    assert.equal(saves()[0].op, 'update');
    assert.equal(saves()[0].id, '9');
    assert.deepEqual(saves()[0].values.notification, notification);
});

test('Universe 목록을 못 읽으면 창을 열지 않고 아무것도 보내지 않는다', async () => {
    universesFail = true;
    const before = doc.body.children.length;
    const done = openDefinitionForm({ view, pipelines: [] });
    await tick();
    const opened = doc.body.children.length > before;
    // 창이 열렸으면 닫아 둔다 — 열린 창을 기다리면 실패 대신 멈춘다.
    if (opened) doc.dispatch('click', doc.body.children[doc.body.children.length - 1].querySelector('[data-act="cancel"]'));

    assert.equal(opened, false, 'no form opened');
    assert.equal(await done, null);
    assert.deepEqual(saves(), []);
    assert.ok(toasts.some(t => t.type === 'error' && t.message.startsWith('pipeline.universes.loadFailed')), 'the failed load was reported');
});
