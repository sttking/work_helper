/**
 * Pipelines 화면의 창들 — 정의 저장, Stream 의 칸 처리, 원천 미리보기, 그리고 판의 누름(backfill·다시 받기·되돌리기).
 *
 * 저장은 언제나 정의 전체다 — 저장이 곧 그 정의의 승인이라 부분 수정이 없다(DP-I1). 판정(System Admin 만·저장 검사)은 전부
 * quvi-data 가 한다.
 *
 * web_quvi operations/pipeline-form.js 의 사본. 다른 것은 셋이다.
 *  - 길: REST 대신 core/pipelines-api.js(EditPipelines·ReadPipelines·PreviewPipeline).
 *  - 인증 키: 앱은 키 값을 들지 않는다 — 칸 대신 「카드에서 넣기」를 고르고, 값은 저장 카드에서 사람이 친다. 저장된 키를 지우는 칸은
 *    없다(도구가 빈 키를 받지 않는다).
 *  - 파일 올리기: 파일을 받는 도구가 없어 창(openFileForm)이 없다.
 */
import { guard, notify, esc, formModal, textModal, confirmAction } from '../shared/ops-common.js';
import { apiGet, apiPost, savedFields } from '../core/pipelines-api.js';

export const SYNC_MODES = ['FULL_REFRESH_OVERWRITE', 'FULL_REFRESH_APPEND', 'INCREMENTAL_APPEND', 'INCREMENTAL_DEDUP', 'HISTORY'];
export const HANDLINGS = ['LOAD', 'NOT_LOADED', 'ENCRYPTED'];
const SCHEDULE = 'schedule';
const UPSTREAM = 'upstream';

// 새 Pipeline 의 정의 칸에 서는 꼴 — 칸 이름을 보이는 예시다. 주소·매핑은 사람이 고쳐 저장한다.
const TEMPLATES = {
    HTTP: {
        http: { method: 'GET', url: 'https://api.example.com/items', keyIn: 'NONE', recordsPath: 'items' },
        streams: [{ table: 'items', syncMode: 'FULL_REFRESH_OVERWRITE', columns: [{ name: 'item_id', type: 'TEXT', length: 50, path: 'id' }] }]
    },
    DB: {
        db: { dbSourceId: null, statement: 'SELECT item_id FROM items' },
        streams: [{ table: 'items', syncMode: 'FULL_REFRESH_OVERWRITE', columns: [{ name: 'item_id', type: 'TEXT', length: 50 }] }]
    },
    // 올린 파일은 저장한 Pipeline 에 올려 Stream 에 잇는다 — 처음 저장할 때는 file 이 없다.
    FILE: {
        streams: [{ table: 'items', syncMode: 'FULL_REFRESH_OVERWRITE', columns: [{ name: 'item_id', type: 'TEXT', length: 50 }] }]
    },
    TABLE: {
        streams: [{ table: 'items', syncMode: 'FULL_REFRESH_OVERWRITE',
            constants: { columns: ['id', 'name'], rows: [['1', 'A'], ['2', 'B']] },
            columns: [{ name: 'item_id', type: 'TEXT', length: 50, path: 'id' }, { name: 'item_name', type: 'TEXT', length: 100, path: 'name' }] }]
    }
};

export function label(prefix, value) {
    const key = 'pipeline.' + prefix + '.' + value;
    return value != null && I18n.has(key) ? I18n.t(key) : (value ?? '');
}

/** 고쳐 저장할 정의 — 지금 저장된 것. 켬/끔은 지금 값을 그대로 싣는다 — 빼면 저장이 Pipeline 을 끈다. */
export function currentDocument(view) {
    return {
        name: view.name, sourceKind: view.sourceKind, targetDbSourceId: view.targetDbSourceId, targetSchema: view.targetSchema,
        scheduleCron: view.scheduleCron, upstreamPipelineId: view.upstreamPipelineId, operatorUserId: view.operatorUserId,
        notification: view.notification, freshnessMinutes: view.freshnessMinutes, definition: view.definition || {},
        sourceKey: null, enabled: view.enabled
    };
}

async function save(view, body) {
    return apiPost(view ? '/pipelines/' + view.id : '/pipelines', body);
}

function notifySaved() {
    notify(I18n.t('pipeline.save.done'), 'success');
}

// ── 원천 미리보기 ─────────────────────────────────────────────────────────────

function previewFieldsHtml(result) {
    const rows = (result.fields || []).map(f => {
        const size = f.length ? '(' + f.length + ')' : f.precision ? '(' + f.precision + (f.scale != null ? ',' + f.scale : '') + ')' : '';
        return `<tr><td><code>${esc(f.path)}</code></td><td>${esc((f.type || '') + size)}</td><td>${f.arrayPath ? `<code>${esc(f.arrayPath)}</code>` : '—'}</td></tr>`;
    }).join('');
    if (!rows) return `<p class="settings-hint">${esc(I18n.t('pipeline.preview.noFields'))}</p>`;
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll admin-table-scroll--edges">
        <table class="admin-table admin-table--inert-rows">
            <thead><tr><th>${esc(I18n.t('pipeline.col.sourcePath'))}</th><th>${esc(I18n.t('pipeline.col.type'))}</th>
                <th>${esc(I18n.t('pipeline.preview.array'))}</th></tr></thead>
            <tbody>${rows}</tbody>
        </table></div></div>`;
}

/** 한 쪽을 받아 찾은 모양과 레코드 몇 개를 보인다 — 싣지도 남기지도 않는다(DP-C4). */
export async function previewSource({ pipelineId, stream, definition }) {
    const result = await apiPost('/pipelines/preview', { pipelineId: pipelineId ?? null, stream: stream || null, definition });
    const sample = (result.sample || []).map(s => {
        try {
            return JSON.stringify(JSON.parse(s), null, 2);
        } catch (e) {
            return s;
        }
    }).join('\n\n');
    await textModal({
        title: I18n.t('pipeline.preview.title', result.stream || ''),
        sections: [
            { label: I18n.t('pipeline.preview.fetched', result.fetched ?? 0), html: `<p class="settings-hint">${esc(I18n.t('pipeline.preview.masked'))}</p>` },
            { label: I18n.t('pipeline.preview.fields'), html: previewFieldsHtml(result) },
            { label: I18n.t('pipeline.preview.sample'), text: sample || '[]', language: 'json' }
        ]
    });
}

// ── 정의 저장 ─────────────────────────────────────────────────────────────────

/**
 * @param view      고치는 Pipeline(한 Pipeline 을 읽은 것). null 이면 새것
 * @param pipelines 앞 Pipeline 으로 고를 목록
 * @returns 저장한 Pipeline, 닫았으면 null
 */
export async function openDefinitionForm({ view, pipelines }) {
    const [sources, universes, takes] = await Promise.all([
        guard(() => apiGet('/db-sources?includeInactive=true'), I18n.t('pipeline.dbSources.loadFailed')),
        guard(() => apiGet('/universes'), I18n.t('pipeline.universes.loadFailed')),
        guard(() => savedFields(), I18n.t('pipeline.loadFailed'))
    ]);
    // 저장은 정의 전체라 못 읽은 목록으로 연 창은 저장된 대상·알림을 빈 칸으로 덮어 보낸다 — 창을 열지 않는다.
    if (sources === undefined || universes === undefined || takes === undefined) return null;
    const doc = view ? currentDocument(view) : { sourceKind: 'HTTP', enabled: false, definition: TEMPLATES.HTTP };
    // 대상은 쓰기를 켠 직접 연결 DB Source 만 — 고치는 정의가 가리키는 것은 조건을 잃었어도 남긴다(빠지면 칸이 다른 것으로 조용히 옮겨 선다).
    const keep = doc.targetDbSourceId;
    const targets = (sources || []).filter(s => (s.writesEnabled === true && s.connectionType !== 'PROXY' && s.active !== false)
            || (keep != null && String(s.id) === String(keep)))
        .map(s => ({ value: String(s.id), label: (s.label || '#' + s.id) + (s.writesEnabled === true ? '' : ` (${I18n.t('pipeline.target.writesOff')})`) }));
    const upstreams = (pipelines || []).filter(p => !view || p.id !== view.id)
        .map(p => ({ value: String(p.id), label: p.name }));
    const n = doc.notification || {};
    // 알림의 Universe 가 목록에 없어도(지워졌거나 보이지 않는 것) 칸에 남긴다 — 빠지면 칸이 '보내지 않음'에 서서 손대지 않은 저장이 알림을 지운다.
    const notifyUniverses = (universes || []).map(u => ({ value: String(u.universeId), label: u.name || '#' + u.universeId }));
    if (n.universeId != null && !notifyUniverses.some(o => o.value === String(n.universeId))) {
        notifyUniverses.push({ value: String(n.universeId), label: '#' + n.universeId });
    }
    const http = v => v.sourceKind === 'HTTP';
    const bySchedule = v => v.when !== UPSTREAM;
    const fields = [
        { key: 'name', label: I18n.t('ops.name'), type: 'text', required: true },
        { key: 'sourceKind', label: I18n.t('pipeline.field.sourceKind'), type: 'segmented',
          options: ['HTTP', 'DB', 'FILE', 'TABLE'].map(k => ({ value: k, label: label('sourceKind', k) })) },
        { key: 'targetDbSourceId', label: I18n.t('pipeline.field.target'), type: 'select', required: true,
          options: targets.length ? targets : [{ value: '', label: I18n.t('pipeline.target.none') }],
          hint: I18n.t('pipeline.field.target.hint') },
        { key: 'targetSchema', label: I18n.t('pipeline.field.schema'), type: 'text', hint: I18n.t('pipeline.field.schema.hint') },
        takes.has('sourceKey')
            ? { key: 'sourceKeyOnCard', label: I18n.t('pipeline.field.sourceKeyOnCard'), type: 'checkbox', visibleWhen: http,
                hint: I18n.t('pipeline.field.sourceKeyOnCard.hint') } : null,
        { key: 'definition', label: I18n.t('pipeline.field.definition'), type: 'code', language: 'json', required: true,
          hint: I18n.t('pipeline.field.definition.hint') },
        { key: 'when', label: I18n.t('pipeline.field.when'), type: 'segmented', panel: I18n.t('pipeline.panel.when'),
          options: [{ value: SCHEDULE, label: I18n.t('pipeline.when.schedule') },
              { value: UPSTREAM, label: I18n.t(upstreams.length ? 'pipeline.when.upstream' : 'pipeline.when.upstreamNone') }] },
        { key: 'scheduleCron', label: I18n.t('pipeline.field.cron'), type: 'text', placeholder: '0 0 2 * * *', panel: I18n.t('pipeline.panel.when'),
          visibleWhen: bySchedule, hint: I18n.t('pipeline.field.cron.hint') },
        { key: 'upstreamPipelineId', label: I18n.t('pipeline.field.upstream'), type: 'select', panel: I18n.t('pipeline.panel.when'),
          options: upstreams.length ? upstreams : [{ value: '', label: I18n.t('pipeline.upstream.none') }],
          visibleWhen: v => !bySchedule(v), hint: I18n.t('pipeline.field.upstream.hint') },
        { key: 'freshnessMinutes', label: I18n.t('pipeline.field.freshness'), type: 'number', min: 1, panel: I18n.t('pipeline.panel.when'),
          hint: I18n.t('pipeline.field.freshness.hint') },
        { key: 'operatorUserId', label: 'Operator', type: 'text', panel: I18n.t('pipeline.panel.when'), hint: I18n.t('pipeline.field.operator.hint') },
        { key: 'enabled', label: I18n.t('pipeline.field.enabled'), type: 'checkbox', panel: I18n.t('pipeline.panel.when'),
          hint: I18n.t('pipeline.field.enabled.hint') },
        { key: 'notifyUniverseId', label: 'Universe', type: 'select', panel: I18n.t('pipeline.panel.notify'),
          options: [{ value: '', label: I18n.t('pipeline.notify.off') }].concat(notifyUniverses),
          hint: I18n.t('pipeline.field.notifyUniverse.hint') },
        { key: 'notifyRecipient', label: I18n.t('pipeline.field.recipient'), type: 'text', panel: I18n.t('pipeline.panel.notify'),
          visibleWhen: v => !!v.notifyUniverseId },
        { key: 'notifyOnFailure', label: I18n.t('pipeline.field.onFailure'), type: 'checkbox', panel: I18n.t('pipeline.panel.notify'),
          visibleWhen: v => !!v.notifyUniverseId },
        { key: 'notifyAfterFailures', label: I18n.t('pipeline.field.afterFailures'), type: 'number', min: 0, panel: I18n.t('pipeline.panel.notify'),
          visibleWhen: v => !!v.notifyUniverseId, hint: I18n.t('pipeline.field.afterFailures.hint') },
        { key: 'notifyOnStale', label: I18n.t('pipeline.field.onStale'), type: 'checkbox', panel: I18n.t('pipeline.panel.notify'),
          visibleWhen: v => !!v.notifyUniverseId }
    ].filter(Boolean);
    const values = {
        name: doc.name || '', sourceKind: doc.sourceKind || 'HTTP',
        targetDbSourceId: doc.targetDbSourceId != null ? String(doc.targetDbSourceId) : (targets[0] ? targets[0].value : ''),
        targetSchema: doc.targetSchema || '', sourceKeyOnCard: !(view && view.sourceKeySet),
        definition: JSON.stringify(doc.definition || {}, null, 2),
        when: doc.upstreamPipelineId != null ? UPSTREAM : SCHEDULE, scheduleCron: doc.scheduleCron || '',
        upstreamPipelineId: doc.upstreamPipelineId != null ? String(doc.upstreamPipelineId) : (upstreams[0] ? upstreams[0].value : ''),
        freshnessMinutes: doc.freshnessMinutes ?? null, operatorUserId: doc.operatorUserId || '', enabled: doc.enabled === true,
        notifyUniverseId: n.universeId != null ? String(n.universeId) : '', notifyRecipient: n.recipient || '',
        notifyOnFailure: n.onFailure === true, notifyAfterFailures: n.afterFailures ?? null, notifyOnStale: n.onStale === true
    };
    const bodyOf = v => {
        const definition = JSON.parse(v.definition);
        const notifying = !!v.notifyUniverseId;
        return {
            name: v.name, sourceKind: v.sourceKind,
            targetDbSourceId: v.targetDbSourceId ? Number(v.targetDbSourceId) : null,
            targetSchema: v.targetSchema || null,
            scheduleCron: bySchedule(v) ? (v.scheduleCron || null) : null,
            upstreamPipelineId: !bySchedule(v) && v.upstreamPipelineId ? Number(v.upstreamPipelineId) : null,
            freshnessMinutes: v.freshnessMinutes || null,
            operatorUserId: v.operatorUserId || null,
            enabled: v.enabled === true,
            notification: notifying ? {
                universeId: Number(v.notifyUniverseId), recipient: v.notifyRecipient || null,
                onFailure: v.notifyOnFailure === true, afterFailures: v.notifyAfterFailures || null, onStale: v.notifyOnStale === true
            } : null,
            definition,
            // true 는 「카드에서 새 키를 넣는다」, null 은 저장된 키를 그대로 둔다 — 키 값은 앱을 지나지 않는다.
            sourceKey: http(v) && v.sourceKeyOnCard === true ? true : null
        };
    };
    const checkDefinition = v => {
        try {
            const parsed = JSON.parse(v.definition || '');
            // 정의는 객체 하나다 — 배열·글 하나는 JSON 이어도 quvi-data 가 읽을 칸이 없다.
            if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('{ }');
        } catch (e) {
            return { error: I18n.t('pipeline.definition.invalid', e.message), field: 'definition' };
        }
        return null;
    };
    let saved = null;
    const done = await formModal({
        title: view ? I18n.t('pipeline.edit.title') : I18n.t('pipeline.new'),
        fields, values,
        submitLabel: I18n.t('pipeline.save.submit'),
        submitNote: { text: I18n.t('pipeline.save.note'), tip: I18n.t('pipeline.save.tip') },
        extraActions: [{
            id: 'preview', label: I18n.t('pipeline.action.preview'),
            run: async (v, message) => {
                const bad = checkDefinition(v);
                if (bad) {
                    message.textContent = bad.error;
                    message.className = 'alert alert--compact alert--error';
                    message.hidden = false;
                    return;
                }
                message.hidden = true;
                try {
                    await previewSource({ pipelineId: view ? view.id : null, definition: bodyOf(v) });
                } catch (e) {
                    message.textContent = I18n.t('pipeline.preview.failed') + ': ' + (e && e.message ? e.message : e);
                    message.className = 'alert alert--compact alert--error';
                    message.hidden = false;
                }
            }
        }],
        check: checkDefinition,
        save: async v => { saved = await save(view, bodyOf(v)); },
        failureLabel: I18n.t('pipeline.save.failed')
    });
    if (!done) return null;
    notifySaved();
    return saved;
}

// ── Stream 의 칸 처리 ─────────────────────────────────────────────────────────

/**
 * 한 Stream 의 칸마다 싣기·싣지 않기·암호화해 싣기와, 이미 있는 테이블에 싣는지(adoptTable)를 정한다 — 저장은 정의 전체이고,
 * 저장하면 바로 든다.
 */
export async function openHandlingForm({ view, table }) {
    const doc = currentDocument(view);
    const streams = ((doc.definition || {}).streams || []);
    const stream = streams.find(s => s.table === table);
    if (!stream) {
        notify(I18n.t('pipeline.stream.notFound', table), 'error');
        return null;
    }
    const sources = await guard(() => apiGet('/db-sources?includeInactive=true'), I18n.t('pipeline.dbSources.loadFailed'));
    if (sources === undefined) return null;
    const gateways = (sources || []).filter(s => s.connectionType === 'PROXY')
        .map(s => ({ value: String(s.id), label: s.label || '#' + s.id }));
    const rows = (stream.columns || []).map(c => ({
        name: c.name, handling: c.handling || 'LOAD', encryptionKeyName: c.encryptionKeyName || '',
        gatewayDbSourceId: c.gatewayDbSourceId != null ? String(c.gatewayDbSourceId) : ''
    }));
    let saved = null;
    const done = await formModal({
        title: I18n.t('pipeline.handling.title', table),
        fields: [{
            key: 'adoptTable', type: 'checkbox', label: I18n.t('pipeline.field.adoptTable'), hint: I18n.t('pipeline.field.adoptTable.hint')
        }, {
            key: 'columns', type: 'rows', label: I18n.t('pipeline.handling.columns'), rowKey: 'name', rowLabel: I18n.t('pipeline.col.targetColumn'),
            hint: I18n.t('pipeline.handling.hint'),
            columns: [
                { key: 'handling', label: I18n.t('pipeline.col.handling'), type: 'select',
                  options: HANDLINGS.map(h => ({ value: h, label: label('handling', h) })) },
                { key: 'encryptionKeyName', label: 'Encryption Key Name', narrow: true },
                { key: 'gatewayDbSourceId', label: I18n.t('pipeline.col.gateway'), type: 'select',
                  options: [{ value: '', label: '—' }].concat(gateways) }
            ]
        }],
        values: { columns: rows, adoptTable: stream.adoptTable === true },
        submitLabel: I18n.t('pipeline.save.submit'),
        submitNote: { text: I18n.t('pipeline.save.note'), tip: I18n.t('pipeline.save.tip') },
        check: v => {
            const bad = (v.columns || []).find(r => r.handling === 'ENCRYPTED' && (!r.encryptionKeyName || !r.gatewayDbSourceId));
            return bad ? { error: I18n.t('pipeline.handling.encryptNeeds', bad.name), field: 'columns' } : null;
        },
        save: async v => {
            const byName = new Map((v.columns || []).map(r => [r.name, r]));
            const columns = (stream.columns || []).map(c => {
                const r = byName.get(c.name) || {};
                const encrypted = r.handling === 'ENCRYPTED';
                return { ...c, handling: r.handling === 'LOAD' ? null : r.handling,
                    encryptionKeyName: encrypted ? r.encryptionKeyName : null,
                    gatewayDbSourceId: encrypted && r.gatewayDbSourceId ? Number(r.gatewayDbSourceId) : null };
            });
            const adoptTable = v.adoptTable === true ? true : null;
            const definition = { ...doc.definition, streams: streams.map(s => (s.table === table ? { ...s, columns, adoptTable } : s)) };
            saved = await save(view, { ...doc, definition });
        },
        failureLabel: I18n.t('pipeline.save.failed')
    });
    if (!done) return null;
    notifySaved();
    return saved;
}

// ── 판의 누름 ─────────────────────────────────────────────────────────────────

const streamOptions = list => list.map(s => ({ value: s.table, label: s.table + ' · ' + label('syncMode', s.syncMode) }));

/** 지난 기간으로 지금 실행 — history·full refresh overwrite Stream 은 quvi-data 가 거절한다(DP-C5). */
export async function backfill(view) {
    let run = null;
    const done = await formModal({
        title: I18n.t('pipeline.backfill.title', view.name),
        fields: [
            { key: 'from', label: I18n.t('pipeline.backfill.from'), type: 'date', required: true },
            { key: 'to', label: I18n.t('pipeline.backfill.to'), type: 'date', required: true, hint: I18n.t('pipeline.backfill.hint') }
        ],
        values: {},
        submitLabel: I18n.t('pipeline.action.backfill'),
        check: v => (!v.from || !v.to ? { error: I18n.t('pipeline.backfill.needPeriod'), field: v.from ? 'to' : 'from' }
            : v.from > v.to ? { error: I18n.t('pipeline.backfill.order'), field: 'to' } : null),
        save: async v => { run = await apiPost('/pipelines/' + view.id + '/backfill', { from: v.from, to: v.to }); },
        failureLabel: I18n.t('pipeline.backfill.failed')
    });
    if (done) notify(I18n.t('pipeline.run.started', run && run.runId != null ? run.runId : ''), 'success');
    return !!done;
}

/** 다시 받기 — 증분 Stream 의 cursor 를 지우고 처음부터 받는다(DP-C5). */
export async function reset(view) {
    const incremental = (view.streams || []).filter(s => s.syncMode === 'INCREMENTAL_APPEND' || s.syncMode === 'INCREMENTAL_DEDUP');
    if (!incremental.length) {
        notify(I18n.t('pipeline.reset.none'), 'warning');
        return false;
    }
    const done = await formModal({
        title: I18n.t('pipeline.reset.title', view.name),
        notice: { text: I18n.t('pipeline.reset.notice'), type: 'warning' },
        fields: [{ key: 'stream', label: 'Stream', type: 'select', options: streamOptions(incremental) }],
        values: { stream: incremental[0].table },
        submitLabel: I18n.t('pipeline.action.reset'),
        save: async v => { await apiPost('/pipelines/' + view.id + '/reset', { stream: v.stream }); },
        failureLabel: I18n.t('pipeline.reset.failed')
    });
    if (done) notify(I18n.t('pipeline.run.startedPlain'), 'success');
    return !!done;
}

/** 되돌리기 — 직전 세대를 그 자리로 바꿔 끼운다. 다시 되돌리면 앞의 것이 돌아온다(DP-I12). */
export async function revert(view, table) {
    const withGenerations = (view.streams || []).filter(s => (s.generations || []).length);
    if (!withGenerations.length) {
        notify(I18n.t('pipeline.revert.none'), 'warning');
        return false;
    }
    let chosen = table;
    if (!chosen) {
        const picked = await formModal({
            title: I18n.t('pipeline.revert.title', view.name),
            fields: [{ key: 'stream', label: 'Stream', type: 'select', options: streamOptions(withGenerations) }],
            values: { stream: withGenerations[0].table },
            submitLabel: I18n.t('pipeline.action.revert')
        });
        if (!picked) return false;
        chosen = picked.stream;
    }
    const s = withGenerations.find(x => x.table === chosen);
    const at = s && s.generations[0] ? TimeText.text(s.generations[0]) : '';
    if (!await confirmAction(I18n.t('pipeline.revert.confirm', chosen, at), { confirmLabel: I18n.t('pipeline.action.revert') })) return false;
    if (await guard(() => apiPost('/pipelines/' + view.id + '/streams/' + encodeURIComponent(chosen) + '/revert'),
        I18n.t('pipeline.revert.failed')) === undefined) return false;
    notify(I18n.t('pipeline.revert.done', chosen), 'success');
    return true;
}
