/**
 * MCP Server 등록·새 MCP Server Version 폼 — 목록(등록)과 상세(새 MCP Server Version)가 같은 칸을 쓴다.
 *
 * 등록과 수정은 저장이 아니라 MCP Server Version 요청이다. 승인이 켜진 배포에서는 요청이 승인 대기로 서고, 꺼진 배포에서는 그
 * 자리에서 반영된다 — 어느 쪽인지는 quvi-data 가 목록과 함께 알려 준다(`approvalRequired`).
 *
 * OAuth client secret 은 MCP Server Version 밖이다 — 요청과 같은 본문에 싣지 않고 전용 경로로 따로 보낸다(부분 갱신이 비밀을
 * 지우거나 마스킹 문자열을 저장하지 않게). 비우면 저장된 값을 그대로 둔다.
 *
 * Webhook 도 같은 흐름이다. 정의(URL·헤더·본문 템플릿)는 MCP Server Version 요청이고, 비밀 헤더의 값은 OAuth client secret
 * 처럼 요청에 싣지 않고 전용 경로로 보낸다. 비밀 값은 언제나 `secret` 이라는 이름의 칸에 싣는다 — quvi-data 의 요청 기록이
 * 그 이름의 값을 가린다.
 *
 * web_quvi operations/mcp-server-form.js 의 사본. 다른 것은 넷이다.
 *  - 길: REST 대신 core/mcp-servers-api.js 가 같은 주소를 도구로 보낸다. 등록·새 MCP Server Version·비밀은 부를 때마다 호스트가 사람에게
 *    묻는다.
 *  - 비밀: 폼의 비밀 칸에 친 값은 이 문서 밖으로 나가지 않는다 — 친 것이 있으면 비밀을 바꾸는 카드가 서고, 값은 사람이 그 카드에 친다
 *    (EditResources 의 약속: 비밀 값은 도구 인자로 지나지 않는다).
 *  - 등록 창: Endpoint 곁에서 연결을 시험하고, 주소에서 채운 값과 기본값은 한 상자에 접어 보인다.
 *  - 빠진 단추: Webhook 폼의 [시험 발송] — 저장 전 정의로 실제 POST 하는 도구가 없다(저장된 Webhook 의 시험 발송은 판에 있다).
 */
import { guard, notify, esc, formModal, showTestResult } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/mcp-servers-api.js';
import { nameFromEndpoint, aliasFromName, ALIAS_MAX } from './mcp-server-name.js';

const isOauth = v => v.authMode === 'OAUTH';

// quvi-data 가 저장 때 같은 규칙으로 거절한다 — 여기서 먼저 보는 것은 서버에 다녀오기 전에 알리려는 것뿐이다.
const ALIAS_CHARS = /^[A-Za-z0-9_-]+$/;

function checkAlias(values) {
    const alias = (values.alias || '').trim();
    if (!alias) return null;
    return alias.length > ALIAS_MAX || !ALIAS_CHARS.test(alias) || alias.includes('__')
        ? { error: I18n.t('resources.mcp.alias.invalid', ALIAS_MAX) }
        : null;
}

/** @param aliasAdapt 비운 Alias 가 될 값을 placeholder 로 보이는 adapt — server.json 폼은 이름을 읽지 못해 없다 */
function connectionFields(aliasAdapt) {
    return [
        { key: 'alias', label: I18n.t('resources.mcp.alias'), type: 'text', hint: I18n.t('resources.mcp.alias.hint', ALIAS_MAX),
          adapt: aliasAdapt },
        { key: 'authMode', label: I18n.t('resources.mcp.auth'), type: 'select',
          options: [{ value: 'NONE', label: I18n.t('resources.none') }, { value: 'OAUTH', label: 'OAuth' }] },
        { key: 'oauthIssuer', label: I18n.t('resources.mcp.oauthIssuer'), type: 'text', visibleWhen: isOauth },
        { key: 'oauthClientId', label: I18n.t('resources.mcp.oauthClientId'), type: 'text', visibleWhen: isOauth },
        { key: 'oauthScopes', label: I18n.t('resources.mcp.oauthScopes'), type: 'text', visibleWhen: isOauth },
        { key: 'oauthClientSecret', label: I18n.t('resources.mcp.oauthClientSecret'), type: 'password',
          visibleWhen: isOauth, hint: I18n.t('resources.keepStored') }
    ];
}

function memoField(approvalRequired) {
    return approvalRequired
        ? [{ key: 'memo', label: I18n.t('resources.mcp.memo'), type: 'text', hint: I18n.t('resources.mcp.memo.hint') }]
        : [];
}

/**
 * server.json 없이 칸으로 등록한다 — quvi-data 가 그 칸으로 server.json 을 만든다. 운영자가 가진 Endpoint 가 먼저 서고, 이름은 거기서
 * 채우고 version 은 기본값으로 둔다 — 둘 다 server.json 이 없는 서버라면 지어내야 하는 값이다. 그래서 사람이 쓸 칸(Endpoint·설명)만
 * 세우고 나머지는 접어 지금 값만 보인다.
 */
function fieldsByHand(approvalRequired) {
    const connection = connectionFields(v => ({ placeholder: aliasFromName(v.name) }));
    const filled = [
        { key: 'name', label: I18n.t('resources.mcp.name'), type: 'text', required: true,
          placeholder: 'com.example/doc-search', hint: I18n.t('resources.mcp.name.hint'),
          fill: { value: v => nameFromEndpoint(v.endpoint), note: I18n.t('resources.mcp.name.fromEndpoint') } },
        { key: 'version', label: I18n.t('resources.mcp.activeVersion'), type: 'text', required: true,
          hint: I18n.t('resources.mcp.version.hint') },
        ...connection
    ];
    const authLabel = mode => connection.find(f => f.key === 'authMode').options.find(o => o.value === mode).label;
    const orDefault = (text, isDefault) => (isDefault ? I18n.t('resources.mcp.filled.default', text) : text);
    const fold = {
        title: I18n.t('resources.mcp.filled.title'),
        openLabel: I18n.t('resources.mcp.filled.edit'),
        rows: v => [
            { label: I18n.t('resources.mcp.name'), value: v.name },
            { label: I18n.t('resources.mcp.activeVersion'), value: orDefault(v.version, v.version === DEFAULT_VERSION) },
            { label: I18n.t('resources.mcp.alias'), value: v.alias || aliasFromName(v.name) },
            { label: I18n.t('resources.mcp.auth'), value: orDefault(authLabel(v.authMode), v.authMode === 'NONE') }
        ]
    };
    return [
        { key: 'endpoint', label: I18n.t('resources.endpoint'), type: 'text', required: true, actions: [testBesideEndpoint()] },
        { key: 'description', label: I18n.t('resources.mcp.description'), type: 'text', required: true },
        ...filled.map(f => ({ ...f, fold })),
        ...memoField(approvalRequired)
    ];
}

function fieldsByServerJson(approvalRequired) {
    return [
        { key: 'serverJson', label: 'server.json', type: 'code', language: 'json', required: true },
        ...connectionFields(),
        ...memoField(approvalRequired)
    ];
}

/** server.json 칸 옆 — 읽은 이름·version·좌표와 붙지 않는 헤더 경고. 판정은 quvi-data 가 한다. */
const serverJsonAside = {
    failureLabel: I18n.t('resources.mcp.preview.failed'),
    render: async values => {
        if (!values.serverJson) return `<p class="settings-hint">${esc(I18n.t('resources.mcp.preview.empty'))}</p>`;
        const p = await apiPost('/mcp-servers/server-json/preview', { serverJson: values.serverJson });
        if (p.error) return `<p class="alert alert--compact alert--error">${esc(p.error)}</p>`;
        const row = (k, v) => `<div class="kv-list__row"><span class="kv-list__key">${esc(k)}</span>`
            + `<span class="kv-list__value">${esc(v || '—')}</span></div>`;
        return `<div class="kv-list__title">${esc(I18n.t('resources.mcp.preview.title'))}</div>
            <div class="kv-list">
              ${row(I18n.t('resources.mcp.name'), p.name)}
              ${row(I18n.t('resources.mcp.activeVersion'), p.version)}
              ${row(I18n.t('resources.mcp.description'), p.title ? p.title + ' — ' + p.description : p.description)}
              ${row(I18n.t('resources.endpoint'), p.endpoint)}
            </div>
            ${(p.warnings || []).map(w => `<p class="alert alert--compact alert--warning">${esc(w)}</p>`).join('')}`;
    }
};

/**
 * 저장 전 값으로 붙어 본다. 비밀은 안 보낸다 — 이 시험은 initialize/tools/list 만 하는데 그 둘은 무신원 호출이라
 * OAuth 자격이 실리지 않는다. 시험이 답하는 것은 "이 좌표에 닿는가" 다.
 */
async function testDraft(values, resultNode) {
    const result = await guard(
        () => apiPost('/mcp-servers/test', withoutSecret(values)), I18n.t('resources.testFailed'));
    if (result) showTestResult(resultNode, result);
}

/** server.json 폼의 바닥 손잡이 — 주소가 server.json 안에 있어 곁에 둘 칸이 없다. */
function testAction() {
    return { id: 'test', label: I18n.t('resources.testConnection'), run: testDraft };
}

function testBesideEndpoint() {
    return {
        id: 'test',
        label: I18n.t('resources.testConnection'),
        reads: ['endpoint', 'name', 'alias'],
        run: ({ values, result }) => testDraft(values, result)
    };
}

function withoutSecret(values) {
    const rest = Object.assign({}, values);
    delete rest.oauthClientSecret;
    return rest;
}

async function saveSecret(id, values) {
    if (!values.oauthClientSecret) return true;
    return await guard(() => apiPost('/mcp-servers/' + id + '/oauth-secret',
        { secret: values.oauthClientSecret }), I18n.t('resources.mcp.secret.saveFailed')) !== undefined;
}

/**
 * 요청이 선 뒤 비밀을 보낸다. 비밀이 실패해도 요청은 이미 섰다 — 모달을 연 채 두면 다시 누를 때 요청이 한 번 더 서므로,
 * 결과에 `secretFailed` 를 달아 부른 쪽이 성공이라고 알리지 않게 한다(`notifyRequest`).
 */
async function withSecrets(values, result, send) {
    if (!values || !result) return null;
    return await send(result) ? result : { ...result, secretFailed: true };
}

/** 요청은 섰는데 비밀이 안 섰으면 성공이 아니라 경고다 — OAuth 인데 client secret 이 없는 서버는 성공처럼 보이면 안 된다. */
export function notifyRequest(result, message) {
    if (result.secretFailed) notify(I18n.t('resources.mcp.secret.notSaved', message), 'warning');
    else notify(message, 'success');
}

const DEFAULT_VERSION = '1.0.0';

function submitLabel(approvalRequired) {
    return approvalRequired ? I18n.t('resources.mcp.requestApproval') : I18n.t('ops.save');
}

/**
 * 새 서버를 등록한다. `byServerJson` 이면 server.json 을 붙여 넣는 폼이다.
 *
 * @returns 등록된(또는 승인 대기로 선) 서버, 취소·실패면 null. 비밀을 저장하지 못했으면 `secretFailed` 가 붙는다
 */
export async function registerServer({ approvalRequired, byServerJson }) {
    let created;
    const values = await formModal({
        title: I18n.t(byServerJson ? 'resources.mcp.import.title' : 'resources.mcp.create.title'),
        fields: byServerJson ? fieldsByServerJson(approvalRequired) : fieldsByHand(approvalRequired),
        values: byServerJson ? { authMode: 'NONE' } : { authMode: 'NONE', version: DEFAULT_VERSION },
        submitLabel: submitLabel(approvalRequired),
        extraActions: byServerJson ? [testAction()] : [],
        check: checkAlias,
        aside: byServerJson ? serverJsonAside : undefined,
        save: async v => { created = await apiPost('/mcp-servers', withoutSecret(v)); },
        failureLabel: I18n.t('resources.mcp.create.failed')
    });
    return await withSecrets(values, created, r => saveSecret(r.id, values));
}

/** 지금 쓰는 MCP Server Version 의 server.json·연결 칸을 채운 채 새 MCP Server Version 을 요청한다. */
export async function requestNewVersion(server, { approvalRequired }) {
    let saved;
    const values = await formModal({
        title: I18n.t('resources.mcp.newVersion.title'),
        fields: fieldsByServerJson(approvalRequired),
        values: {
            serverJson: server.serverJson, alias: server.alias, authMode: server.authMode || 'NONE',
            oauthIssuer: server.oauthIssuer, oauthClientId: server.oauthClientId, oauthScopes: server.oauthScopes
        },
        submitLabel: submitLabel(approvalRequired),
        extraActions: [testAction()],
        check: checkAlias,
        aside: serverJsonAside,
        save: async v => { saved = await apiPost('/mcp-servers/' + server.id, withoutSecret(v)); },
        failureLabel: I18n.t('resources.mcp.save.failed')
    });
    return await withSecrets(values, saved, () => saveSecret(server.id, values));
}

/** 목록과 상세가 같은 칩을 그린다 — 상태는 판정이라 status-badge 다. */
export function stateBadges(server) {
    const out = [];
    if (server.state === 'ACTIVE') {
        out.push(server.enabled
            ? badge('success', I18n.t('ops.on'))
            : badge('neutral', I18n.t('ops.off')));
    } else if (server.state === 'PENDING_REGISTRATION') {
        out.push(badge('warning', I18n.t('resources.mcp.state.pendingRegistration')));
    } else {
        out.push(badge('error', I18n.t('resources.mcp.state.rejectedRegistration')));
    }
    if (server.state === 'ACTIVE' && server.pending) {
        out.push(badge('warning', pendingLabel(server.pending)));
    }
    return out.join(' ');
}

export function pendingLabel(head) {
    return I18n.t('resources.mcp.kind.' + head.kind) + ' ' + I18n.t('resources.mcp.status.PENDING')
        + (head.version && head.kind !== 'DELETE' ? ' (' + head.version + ')' : '');
}

function badge(kind, text) {
    return `<span class="status-badge status-badge--${kind}">${esc(text)}</span>`;
}

export async function loadCatalog() {
    return await guard(() => apiGet('/mcp-servers'), I18n.t('resources.mcp.loadFailed'));
}

// ── Webhook ──

const DEFAULT_BODY = '{\n  "text": "[{{event.name}}] {{rows.count}} rows ({{fired_at}})"\n}';
const PLACEHOLDERS = ['event.name', 'subscription.id', 'fired_at', 'rows.count', 'rows.json',
    'notification.subject', 'notification.text'];

function webhookFields(approvalRequired, storedSecrets) {
    return [
        { key: 'name', label: I18n.t('resources.wh.name'), type: 'text', required: true, placeholder: 'routine-daily-sales' },
        { key: 'description', label: I18n.t('resources.wh.description'), type: 'text', required: true },
        { key: 'alias', label: I18n.t('resources.mcp.alias'), type: 'text', required: true, placeholder: 'routine_sales',
          hint: I18n.t('resources.wh.alias.hint') },
        { key: 'url', label: I18n.t('resources.wh.url'), type: 'text', required: true, placeholder: 'https://',
          hint: I18n.t('resources.wh.url.hint'), hintShown: true },
        { key: 'headers', label: I18n.t('resources.wh.headers'), type: 'pairs', hint: I18n.t('resources.wh.headers.hint'),
          addLabel: I18n.t('resources.wh.header.add'), storedSecrets,
          columns: { name: I18n.t('resources.wh.header.name'), value: I18n.t('resources.wh.header.value'),
                     secret: I18n.t('resources.wh.header.secret'), storedPlaceholder: I18n.t('resources.mcp.secret.stored') } },
        { key: 'bodyTemplate', label: I18n.t('resources.wh.body'), type: 'code', language: 'json', required: true,
          hint: I18n.t('resources.wh.body.hint') },
        ...memoField(approvalRequired)
    ];
}

/** 폼 값 → MCP Server Version 에 실을 정의. 비밀 줄의 값은 싣지 않는다. */
function definitionOf(values) {
    return {
        name: values.name, description: values.description, url: values.url, bodyTemplate: values.bodyTemplate,
        headers: (values.headers || []).map(h => ({ name: h.name, value: h.secret ? null : h.value, secret: h.secret }))
    };
}

/** 폼에 친 비밀 값 — 빈 값은 저장된 값을 그대로 둔다는 뜻이라 빠진다. */
function typedSecrets(values) {
    return (values.headers || []).filter(h => h.secret && h.value).map(h => ({ name: h.name, secret: h.value }));
}

/** 본문 템플릿 옆 — 넣을 수 있는 값, 행이 밖으로 나간다는 경고, 가짜 값으로 채운 본문. 판정은 quvi-data 가 한다. */
const webhookAside = {
    failureLabel: I18n.t('resources.wh.preview.failed'),
    render: async values => {
        const list = PLACEHOLDERS.map(p => `<div class="kv-list__row"><span class="kv-list__key"><code>{{${esc(p)}}}</code></span>`
            + `<span class="kv-list__value">${esc(I18n.t('resources.wh.ph.' + p))}</span></div>`).join('');
        const template = values.bodyTemplate || '';
        const warn = /\{\{\s*rows\.json\s*\}\}/.test(template)
            ? `<p class="alert alert--compact alert--warning">${esc(I18n.t('resources.wh.rowsJson.warning'))}</p>` : '';
        let preview = '';
        if (template.trim()) {
            const p = await apiPost('/mcp-servers/webhook-preview', { bodyTemplate: template });
            preview = p.error
                ? `<p class="alert alert--compact alert--error">${esc(p.error)}</p>`
                : `<div class="kv-list__title">${esc(I18n.t('resources.wh.preview.title'))}</div>`
                  + `<pre class="code-preview code-preview--block">${esc(p.body)}</pre>`;
        }
        return `<div class="kv-list__title">${esc(I18n.t('resources.wh.placeholders'))}</div>
            <div class="kv-list">${list}</div>${warn}${preview}`;
    }
};

/** 시험 발송 결과 한 줄 — 상태·걸린 시간, 그리고 응답 본문 앞부분. */
export function webhookResultLine(result) {
    if (!result) return '';
    const line = result.status != null
        ? I18n.t('resources.wh.testSend.ok', result.status, result.latencyMs)
        : I18n.t('resources.wh.testSend.notOk', result.latencyMs, result.error || '');
    const head = result.responseHead ? ' — ' + I18n.t('resources.wh.testSend.head', result.responseHead) : '';
    return line + (result.status != null && !result.ok && result.error ? ' — ' + result.error : '') + head;
}

async function saveWebhookSecrets(id, values) {
    const secrets = typedSecrets(values);
    if (!secrets.length) return true;
    return await guard(() => apiPost('/mcp-servers/' + id + '/webhook-secrets', { secrets }),
        I18n.t('resources.wh.secrets.saveFailed')) !== undefined;
}

/** @returns 등록된(또는 승인 대기로 선) Webhook, 취소·실패면 null. 비밀을 저장하지 못했으면 `secretFailed` 가 붙는다 */
export async function registerWebhook({ approvalRequired }) {
    let created;
    const values = await formModal({
        title: I18n.t('resources.wh.create.title'),
        fields: webhookFields(approvalRequired, []),
        values: { bodyTemplate: DEFAULT_BODY, headers: [] },
        submitLabel: submitLabel(approvalRequired),
        aside: webhookAside,
        save: async v => { created = await apiPost('/mcp-servers', { alias: v.alias, memo: v.memo, webhook: definitionOf(v) }); },
        failureLabel: I18n.t('resources.wh.create.failed')
    });
    return await withSecrets(values, created, r => saveWebhookSecrets(r.id, values));
}

/** 지금 쓰는 정의(승인 전 등록이면 마지막 요청)를 채운 채 새 MCP Server Version 을 요청한다. */
export async function requestNewWebhookVersion(server, { approvalRequired }) {
    const d = server.webhookDefinition || {};
    let saved;
    const values = await formModal({
        title: I18n.t('resources.wh.newVersion.title'),
        fields: webhookFields(approvalRequired, server.storedSecretHeaders || []),
        values: { name: d.name, description: d.description, alias: server.alias, url: d.url,
                  headers: d.headers || [], bodyTemplate: d.bodyTemplate },
        submitLabel: submitLabel(approvalRequired),
        aside: webhookAside,
        save: async v => { saved = await apiPost('/mcp-servers/' + server.id, { alias: v.alias, memo: v.memo, webhook: definitionOf(v) }); },
        failureLabel: I18n.t('resources.wh.save.failed')
    });
    return await withSecrets(values, saved, () => saveWebhookSecrets(server.id, values));
}

/** 비밀 헤더의 값만 바꾼다 — MCP Server Version 밖이라 바로 반영된다. */
export async function changeWebhookSecrets(server) {
    const names = ((server.webhookDefinition || {}).headers || []).filter(h => h.secret).map(h => h.name);
    if (!names.length) {
        notify(I18n.t('resources.wh.secrets.none'), 'info');
        return false;
    }
    const stored = new Set((server.storedSecretHeaders || []).map(n => n.toLowerCase()));
    let secrets = [];
    const values = await formModal({
        title: I18n.t('resources.wh.secrets.change'),
        notice: I18n.t('resources.wh.secrets.hint'),
        fields: names.map((name, i) => ({ key: 's' + i, label: name, type: 'password',
            placeholder: stored.has(name.toLowerCase()) ? I18n.t('resources.mcp.secret.stored') : '' })),
        values: {},
        submitLabel: I18n.t('ops.save'),
        save: async v => {
            secrets = names.map((name, i) => ({ name, secret: v['s' + i] })).filter(x => x.secret);
            if (secrets.length) await apiPost('/mcp-servers/' + server.id + '/webhook-secrets', { secrets });
        },
        failureLabel: I18n.t('resources.wh.secrets.saveFailed')
    });
    if (!values || !secrets.length) return false;
    notify(I18n.t('resources.wh.secrets.done'), 'success');
    return true;
}

/** 저장된 정의로 한 번 보낸다 — 목록과 상세의 [시험 발송]. 행에서 시작한 시험이라 결과는 토스트다. */
export async function testSendStored(id) {
    const result = await guard(() => apiPost('/mcp-servers/' + id + '/webhook-test', {}), I18n.t('resources.wh.testSend.failed'));
    if (result) notify(webhookResultLine(result), result.ok ? 'success' : 'error');
}

/**
 * 저장된 서버로 붙어 본다 — 목록과 상세의 [시험]. 행에서 시작하는 시험이라 결과가 토스트로 뜬다 — 다른 다섯 화면이 인라인
 * 경고를 쓰는 것은 그쪽 시험이 폼 안에서 시작해 값을 고치는 동안 결과를 계속 봐야 하기 때문이고, 여기는 볼 폼이 없다.
 */
export async function testStored(id) {
    const result = await guard(() => apiPost('/mcp-servers/' + id + '/test', {}), I18n.t('resources.testFailed'));
    if (!result) return;
    if (!result.ok) notify(I18n.t('resources.mcp.test.failed', result.message || ''), 'error');
    else if (result.warning) notify(I18n.t('resources.mcp.test.warning', result.latencyMs, result.warning), 'warning');
    else notify(I18n.t('resources.mcp.test.ok', result.latencyMs), 'success');
}

/**
 * tool 을 다시 찾는다 — 목록과 상세의 [tool 다시 찾기]. 이름 규칙에 걸려 싣지 않은 tool 이 있으면 성공이 아니라 경고로 알린다.
 *
 * @returns 그 서버의 발견 `{registered, skipped}`, 실패면 undefined
 */
export async function rediscover(id) {
    const found = await guard(() => apiPost('/mcp-servers/' + id + '/refresh', {}), I18n.t('resources.mcp.rediscover.failed'));
    if (found === undefined) return undefined;
    const skipped = found.skipped || [];
    if (skipped.length) notify(I18n.t('resources.mcp.rediscover.doneSkipped', found.registered, skipped.length), 'warning');
    else notify(I18n.t('resources.mcp.rediscover.done', found.registered), 'success');
    return found;
}

/** 싣지 않은 tool 한 줄의 사유 — 운영자가 Alias 를 고쳐 풀 수 있는지가 갈린다. */
export function skippedReason(skipped) {
    if (skipped.reason === 'TOO_LONG') {
        return skipped.aliasFits > 0
            ? I18n.t('resources.mcp.skipped.TOO_LONG', skipped.aliasFits)
            : I18n.t('resources.mcp.skipped.TOO_LONG_NAME');
    }
    return I18n.t('resources.mcp.skipped.' + skipped.reason);
}

/** 종류는 분류라 pill 이다. */
export function typePill(server) {
    return server.webhook
        ? `<span class="pill pill--purple">${esc(I18n.t('resources.mcp.type.WEBHOOK'))}</span>`
        : `<span class="pill pill--blue">${esc(I18n.t('resources.mcp.type.MCP_SERVER'))}</span>`;
}
