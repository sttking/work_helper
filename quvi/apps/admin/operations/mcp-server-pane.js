/**
 * MCP Servers 목록 틀의 판 하나 — 연 서버의 연결 칸, 내준 tool 과 그 Tool Policy, MCP Server Version 이력, 승인 대기 요청의 승인·반려.
 * 칸을 탭으로 나누지 않고 위에서 아래로 쌓는다. 서버 이름은 위 탭이 말하므로 판에 다시 쓰지 않는다.
 *
 * Webhook 도 이 판이다 — server.json 대신 정의를, 연결 시험 대신 [시험 발송] 을, tool 대신 쓰는 곳을 세운다. 비밀 헤더 값은 어디에도
 * 그리지 않는다(받은 적이 없다).
 *
 * 승인 단추는 요청자 본인에게 서지 않는다. 판정은 quvi-data 가 한 번 더 한다 — 화면은 누를 수 없는 단추를 세우지 않을 뿐이다.
 *
 * web_quvi operations/mcp-server-pane.js 의 사본. 다른 것은 넷이다.
 *  - 길: REST 대신 core/mcp-servers-api.js. 승인·반려·켬/끔·삭제·되돌리기는 부를 때마다 호스트가 사람에게 묻는다.
 *  - server.json 보기: 앱은 Monaco 를 싣지 않는다 — 읽기 전용 편집기 대신 pre 의 글자 그대로다.
 *  - 내려받기: frame 은 파일을 저장하지 못해 호스트에 넘긴다(콘솔이 사람에게 묻고 저장한다).
 *  - 영역이 싣지 않는 칸: 승인 대기 줄의 요청 시각과 server.json 의 title — 사람만, 설명만 선다.
 */
import { guard, notify, esc, clipCell, formModal, textModal, confirmAction, switchControl, userNames, personHtml,
    downloadText, infoTip } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/mcp-servers-api.js';
import { DOWNLOAD_DENIED, HOST_FAILED } from '../host.js';
import { requestNewVersion, notifyRequest, stateBadges, pendingLabel, requestNewWebhookVersion, changeWebhookSecrets, testSendStored,
    testStored, rediscover, skippedReason } from './mcp-server-form.js';
import { connectionRows, connectionHtml } from './mcp-connection-fields.js';
import { policyWhoHtml } from './tool-policy-who.js';

const MORE = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" width="16" height="16"><circle cx="5" cy="12" r="1.8"/>'
    + '<circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>';

function when(value) {
    return value ? String(value).replace('T', ' ').slice(0, 16) : '';
}

function versionLabel(v) {
    const h = v.head || v;
    return 'r' + h.revision + (h.version && !h.untracked ? ' · ' + h.version : '');
}

function kvRow(k, v) {
    return `<div class="kv-list__row"><span class="kv-list__key">${esc(k)}</span>`
        + `<span class="kv-list__value">${esc(v || '—')}</span></div>`;
}

// 싣지 않은 서버의 tool 칸 — 줄이 없으니 기본값(defaultAllow)을 읽을 일도 없다.
const NO_TOOLS = Object.freeze({ tools: [] });

// 이만큼 기다려도 Tool Policy 목록이 오지 않으면 tool 칸을 '아직 받지 못함' 과 [다시 시도] 로 바꾼다 — 응답 상한(분 단위)까지
// 돌게 두면 기다릴지 떠날지 알 수 없다. 그 뒤에라도 답이 오면 그대로 그린다.
const TOOLS_SLOW_MS = 10000;

// 노출을 바꾸는 곳도 MCP Gateway 다 — 여기서는 글로만 읽는다.
function exposureText(t) {
    if (!t.exposable) return '<span class="settings-hint">—</span>';
    return esc(I18n.t(t.policy && t.policy.hidden ? 'resources.gateway.exposure.off' : 'resources.gateway.exposure.on'));
}

// 비밀 헤더는 값 대신 저장 여부만 — 값은 이 화면에 온 적이 없다.
function headerValue(h, stored) {
    if (!h.secret) return h.value;
    return I18n.t(stored.has(String(h.name).toLowerCase()) ? 'resources.wh.secret.stored' : 'resources.wh.secret.missing');
}

function statusBadge(h) {
    const kind = { PENDING: 'warning', ACTIVE: 'success', SUPERSEDED: 'neutral', REJECTED: 'error' }[h.status] || 'neutral';
    return `<span class="status-badge status-badge--${kind}">${esc(I18n.t('resources.mcp.status.' + h.status))}</span>`;
}

function card(title, extra, actions, body, attr) {
    return `<section class="card mcp-pane__card"${attr ? ' ' + attr : ''}>
        <header class="card__header card__header--bar"><h3 class="card__title">${esc(title)}</h3>${extra || ''}
            <span class="card__subtitle"></span>${actions ? `<div class="card__actions">${actions}</div>` : ''}</header>
        <div class="mcp-pane__body">${body}</div></section>`;
}

/**
 * @param linkBase  Tool Policy 로 가는 주소(context path 가 붙은 `/admin/mcp-gateway`)
 * @param onChanged 이 서버의 상태가 바뀌었다(켬/끔·승인·요청) — 목록의 점·꼬리표를 다시 그린다
 * @param onGone    이 서버가 지워졌다 — 목록에서 빼고 탭을 닫는다
 */
export function mcpServerPane({ linkBase, onChanged = () => {}, onGone = () => {} }) {
    // 판은 한 번에 하나다 — 고른 서버가 바뀌면 이 값들을 통째로 갈아 끼운다.
    let pane = null;
    let serverId = null;
    let server = null;
    let versions = [];
    // Webhook 을 고른 곳. 못 읽었으면 null 이다 — 빈 목록으로 두면 "고른 곳이 없습니다" 를 그리고 삭제 확인의 경고가 빠진다.
    let usages = [];
    /** 이 instance 의 마지막 발견 `{registered, skipped}` — 켜진 MCP Server 만 읽는다. */
    let discovered = null;
    // Tool Policy 목록 중 이 서버의 줄. 읽는 중이면 undefined, 못 읽었으면 null 이다 — 기본값을 지어 "모두" 를 그리지 않는다.
    let toolPolicies = null;
    // 읽는 중인 Tool Policy 목록이 TOOLS_SLOW_MS 를 넘겼다.
    let toolsSlow = false;
    // [다시 시도]·[tool 다시 찾기] 로 다시 물으면 앞의 물음의 답은 그리지 않는다.
    let toolsAsk = 0;
    let universes = [];
    /** userId → 이름. 사람 목록을 못 읽으면 비어 있고 화면은 id 를 그린다. */
    let names = new Map();
    // server.json 은 [server.json 보기] 를 눌렀을 때만 편다 — 연결 칸과 거의 같은 값이라 늘 펴 두면 두 번 읽힌다.
    const jsonOpen = new Set();
    // 읽는 사이 다른 서버를 골랐으면 늦게 온 응답으로 그리지 않는다.
    let seq = 0;

    const q = sel => pane.querySelector(sel);

    /** HTML 이다. */
    function who(by, at, untracked) {
        if (untracked) return esc(I18n.t('resources.mcp.untracked'));
        return [by ? personHtml(names, by) : '', esc(when(at))].filter(Boolean).join(' · ');
    }

    // Version 표의 요청·처리 칸 — 사람 아래 시각. 한 줄로 이으면 노트북 폭에서 처리 칸이 시각 중간에 잘리고 뒤 칸이 카드 밖으로 밀린다.
    function whoCell(by, at, untracked) {
        if (untracked) return esc(I18n.t('resources.mcp.untracked'));
        if (!by) return '';
        return `${personHtml(names, by)}<div class="settings-hint">${esc(when(at))}</div>`;
    }

    async function render(id, host) {
        const mine = ++seq;
        // 다른 서버로 바뀌면 앞 서버의 판(켬 스위치·단추)을 곧바로 걷는다 — 남겨 두면 탭은 새 서버인데 누르는 것은 앞 화면이다.
        // 같은 서버를 다시 읽을 때는 내용을 지우지 않는다.
        if (Number(id) !== serverId || host !== pane) Loading.into(host);
        pane = host;
        serverId = Number(id);
        const [detail, list, people] = await Promise.all([
            guard(() => apiGet('/mcp-servers/' + serverId), I18n.t('resources.mcp.loadFailed')),
            guard(() => apiGet('/mcp-servers/' + serverId + '/versions'), I18n.t('resources.mcp.loadFailed')),
            userNames()
        ]);
        if (mine !== seq) return;
        names = people;
        if (!detail) {
            pane.innerHTML = `<div class="empty-state">${esc(I18n.t('resources.mcp.loadFailed'))}</div>`;
            return;
        }
        server = detail;
        versions = list || [];
        if (server.webhook) {
            const read = await guard(() => apiGet('/mcp-servers/' + serverId + '/webhook-usages'), I18n.t('resources.mcp.loadFailed'));
            usages = read === undefined ? null : read || [];
        } else {
            usages = [];
        }
        discovered = !server.webhook && server.state === 'ACTIVE' && server.enabled
            ? await guard(() => apiGet('/mcp-servers/' + serverId + '/tools'), I18n.t('resources.mcp.loadFailed'))
            : null;
        if (mine !== seq) return;
        // Tool Policy 목록은 tool 칸에만 쓰인다 — 그것을 기다려 판 전체를 붙잡지 않고, 판을 먼저 그린 뒤 tool 칸만 채운다.
        if (!server.webhook) toolPolicies = toolsLive() ? undefined : NO_TOOLS;
        draw();
        if (!server.webhook) loadTools(mine);
    }

    async function reload() {
        if (pane && serverId !== null) await render(serverId, pane);
    }

    // 꺼졌거나 승인 전인 서버의 tool 은 quvi-data 가 싣지 않는다 — 물을 것 없이 0 과 안내를 그린다.
    function toolsLive() {
        return server.state === 'ACTIVE' && server.enabled;
    }

    async function loadTools(mine = seq) {
        if (!toolsLive()) {
            toolPolicies = NO_TOOLS;
            renderTools();
            return;
        }
        const ask = ++toolsAsk;
        const current = () => mine === seq && ask === toolsAsk;
        if (toolsSlow) {
            toolsSlow = false;
            renderTools();
        }
        const slow = setTimeout(() => {
            if (!current() || toolPolicies !== undefined) return;
            toolsSlow = true;
            renderTools();
        }, TOOLS_SLOW_MS);
        const [p, u] = await Promise.all([
            guard(() => apiGet('/mcp-gateway/tool-policies?source=' + encodeURIComponent(server.alias || '')),
                I18n.t('resources.gateway.loadFailed')),
            guard(() => apiGet('/universes'), I18n.t('resources.uv.loadFailed'))
        ]);
        clearTimeout(slow);
        if (!current()) return;
        toolsSlow = false;
        toolPolicies = p || null;
        universes = u || [];
        renderTools();
    }

    // ── 그리기 ──────────────────────────────────────────────────────────────

    function draw() {
        const webhook = !!server.webhook;
        document.title = (server.name || server.alias) + ' — ' + I18n.t(webhook ? 'resources.mcp.type.WEBHOOK' : 'resources.mcp.type.MCP_SERVER');
        const title = server.title || server.description || '';
        pane.innerHTML = `<div class="mcp-pane">
            <div class="mcp-pane__head">
                <div class="mcp-pane__lead">
                    ${title ? `<h2 class="mcp-pane__title">${esc(title)}</h2>` : ''}
                    <div class="mcp-pane__state" data-mcp-state>${stateHtml()}</div>
                </div>
                <div class="mcp-pane__actions">${actionsHtml()}</div>
            </div>
            <div data-mcp-pending>${pendingHtml()}</div>
            <div data-mcp-skipped></div>
            ${webhook ? webhookCard() : connectionCard()}
            ${webhook ? usagesCard() : toolsCard()}
            ${versionsCard()}
        </div>`;
        renderSkipped();
        if (!webhook) {
            renderTools();
            if (jsonOpen.has(serverId)) showServerJson();
        }
        wire();
    }

    // 켜진 서버는 스위치와 그 낱말 하나로 상태를 말한다. 등록 승인 대기는 아래 승인 줄이 말하므로 여기 다시 쓰지 않는다.
    function stateHtml() {
        if (server.state === 'ACTIVE') {
            const label = I18n.t(server.enabled ? 'ops.on' : 'ops.off');
            return `<span class="toggle toggle--mini">${switchControl({ attr: 'data-mcp-enabled', key: 'enabled', checked: server.enabled,
                label })}</span><span>${esc(label)}</span>`;
        }
        return server.pending ? '' : stateBadges(server);
    }

    function actionsHtml() {
        const live = server.state === 'ACTIVE';
        const webhook = !!server.webhook;
        const out = [];
        if (live && !webhook) {
            out.push(`<button type="button" class="button button--sm button--secondary" data-mcp-act="test">${esc(I18n.t('resources.mcp.test'))}</button>`);
            out.push(`<button type="button" class="button button--sm button--secondary" data-mcp-act="refresh">${esc(I18n.t('resources.mcp.rediscover'))}</button>`);
        }
        if (live && webhook) {
            out.push(`<button type="button" class="button button--sm button--secondary" data-mcp-act="send">${esc(I18n.t('resources.wh.testSend'))}</button>`);
        }
        if (!server.pending) {
            out.push(`<button type="button" class="button button--sm button--primary" data-mcp-act="newVersion">${esc(I18n.t('resources.mcp.newVersion.title'))}</button>`);
        }
        const more = [];
        if (!webhook) more.push(`<button type="button" class="menu__item" role="menuitem" data-mcp-act="download">${esc(I18n.t('resources.mcp.download'))}</button>`);
        const secrets = webhook && server.state !== 'REJECTED_REGISTRATION'
            && ((server.webhookDefinition || {}).headers || []).some(h => h.secret);
        if (secrets) more.push(`<button type="button" class="menu__item" role="menuitem" data-mcp-act="secrets">${esc(I18n.t('resources.wh.secrets.change'))}</button>`);
        if (!(live && server.pending)) {
            // 붙은 적 없는 등록을 지우는 것은 거두기라 바로 지운다. 그 밖은 승인을 거친다.
            const label = I18n.t(live && server.approvalRequired ? 'resources.mcp.delete.request' : 'ops.delete');
            if (more.length) more.push('<div class="menu__divider" role="separator"></div>');
            more.push(`<button type="button" class="menu__item menu__item--danger" role="menuitem" data-mcp-act="delete">${esc(label)}</button>`);
        }
        if (more.length) {
            const label = I18n.t('resources.mcp.more');
            out.push(`<div class="menu">
                <button type="button" class="button button--sm button--ghost button--square menu__trigger menu__trigger--icon" aria-haspopup="true"
                        aria-expanded="false" aria-label="${esc(label)}" data-tooltip="${esc(label)}" data-mcp-more>${MORE}</button>
                <div class="menu__list" role="menu" hidden>${more.join('')}</div></div>`);
        }
        return out.join('');
    }

    function pendingButtons(head, size) {
        const out = [];
        if (head.kind !== 'REGISTER') {
            out.push(`<button type="button" class="button ${size} button--ghost" data-act="compare" data-rev="${head.revision}">${esc(I18n.t('resources.mcp.compare'))}</button>`);
        }
        out.push(`<button type="button" class="button ${size} button--secondary" data-act="reject" data-rev="${head.revision}">${esc(I18n.t(head.mine ? 'resources.mcp.withdraw' : 'resources.mcp.reject'))}</button>`);
        if (!head.mine) {
            out.push(`<button type="button" class="button ${size} button--primary" data-act="approve" data-rev="${head.revision}">${esc(I18n.t('resources.mcp.approve'))}</button>`);
        }
        return out.join('');
    }

    // 승인 대기 요청 — 한 줄로. 무엇을(종류·Version) · 누가 언제 · 왜, 그리고 그 자리에서 승인·반려.
    function pendingHtml() {
        const p = server.pending;
        if (!p) return '';
        const meta = ['r' + esc(p.revision), I18n.t('resources.mcp.requestedBy', who(p.requestedBy, p.requestedAt)), p.memo ? esc(p.memo) : '']
            .filter(Boolean).join(' · ');
        return `<div class="mcp-pane__pending" role="status">
            <span class="status-badge status-badge--warning">${esc(pendingLabel(p))}</span>
            <span class="mcp-pane__meta">${meta}</span>
            <span class="mcp-pane__pending-acts">${pendingButtons(p, 'button--xs')}</span>
        </div>`;
    }

    function connectionCard() {
        // 비밀은 Version 에 실리지 않는다 — 연결 칸 목록 뒤에 저장 여부만 덧붙인다.
        const secret = server.authMode === 'OAUTH'
            ? kvRow(I18n.t('resources.mcp.oauthClientSecret'), server.oauthClientSecretSet ? I18n.t('resources.mcp.secret.stored') : '')
            : '';
        const open = jsonOpen.has(serverId);
        const toggle = `<button type="button" class="button button--xs button--ghost" data-mcp-act="json" aria-expanded="${open}">${
            esc(I18n.t(open ? 'resources.mcp.serverJson.hide' : 'resources.mcp.serverJson.show'))}</button>`;
        return card(I18n.t('resources.mcp.connection'), '', toggle,
            connectionHtml(connectionRows(server), (k, ...a) => I18n.t(k, ...a), esc, secret)
            + `<div class="mcp-pane__json" data-mcp-json${open ? '' : ' hidden'}><pre class="code-preview code-preview--block" data-copyable="json"></pre></div>`);
    }

    function webhookCard() {
        const d = server.webhookDefinition || {};
        const stored = new Set((server.storedSecretHeaders || []).map(n => n.toLowerCase()));
        const rows = kvRow(I18n.t('resources.mcp.alias'), server.alias)
            + kvRow(I18n.t('resources.wh.url'), d.url ? 'POST ' + d.url : '')
            + (d.headers || []).map(h => kvRow(h.name, headerValue(h, stored))).join('');
        return card(I18n.t('resources.mcp.connection'), '', '', `<div class="kv-list">${rows}</div>
            <div class="mcp-pane__sub">${esc(I18n.t('resources.wh.body'))}</div>
            <pre class="code-preview code-preview--block mcp-pane__json" data-copyable>${esc(d.bodyTemplate || '')}</pre>`);
    }

    function toolsCard() {
        const link = `<a class="mcp-pane__link" data-mcp-policy href="${esc(linkBase)}">${esc(I18n.t('resources.mcp.tools.policyLink'))}</a>`;
        return card(I18n.t('resources.mcp.tools'), '<span class="mcp-pane__count" data-mcp-tool-count></span><span data-mcp-tools-tip></span>', link,
            `<div class="mcp-pane__table"><table class="admin-table admin-table--inert-rows">
                <thead><tr><th>${esc(I18n.t('resources.gateway.col.tool'))}</th><th>${esc(I18n.t('resources.gateway.kind'))}</th>
                    <th>${esc(I18n.t('resources.gateway.who'))}</th><th>${esc(I18n.t('resources.gateway.exposure'))}</th></tr></thead>
                <tbody data-mcp-tools></tbody></table></div>
            <p class="mcp-pane__empty" data-mcp-tools-empty></p>`, 'data-mcp-tools-card');
    }

    // 이 서버가 등록한 tool — Tool Policy 목록에서 출처가 이 Alias 인 줄이다. 판정은 quvi-data 가 하고, 고치는 곳은 MCP Gateway 하나다.
    function renderTools() {
        const alias = server.alias || '';
        const rows = toolPolicies ? toolPolicies.tools.filter(t => t.source === alias) : [];
        q('[data-mcp-tool-count]').textContent = toolPolicies ? String(rows.length) : '—';
        q('[data-mcp-tools-tip]').innerHTML = infoTip(I18n.t('resources.mcp.tools.hint', alias + '__'));
        // 주소에 Tool Policy 탭의 출처 조건만 덧붙인다.
        q('[data-mcp-policy]').setAttribute('href', linkBase + '#policy?source=' + encodeURIComponent(alias));
        const empty = q('[data-mcp-tools-empty]');
        empty.hidden = rows.length > 0;
        if (toolPolicies === undefined && !toolsSlow) empty.innerHTML = Loading.html();
        else if (toolPolicies === undefined) empty.innerHTML = `${esc(I18n.t('resources.mcp.tools.slow'))}
            <button type="button" class="button button--ghost button--xs" data-mcp-tools-retry>${esc(I18n.t('resources.mcp.tools.retry'))}</button>`;
        else if (!toolPolicies) empty.innerHTML = Loading.failHtml();
        else empty.textContent = I18n.t(toolsLive() ? 'resources.mcp.tools.empty' : 'resources.mcp.tools.off');
        const retry = empty.querySelector('[data-mcp-tools-retry]');
        if (retry) retry.addEventListener('click', () => loadTools());
        q('[data-mcp-tools]').closest('table').hidden = rows.length === 0;
        q('[data-mcp-tools]').innerHTML = rows.map(t => `<tr>
                <td>${esc(t.name)}</td>
                <td><span class="pill ${t.operation ? 'pill--amber' : 'pill--neutral'}">${esc(I18n.t(t.operation ? 'resources.gateway.kind.operation' : 'resources.gateway.kind.read'))}</span></td>
                <td>${policyWhoHtml(t, toolPolicies.defaultAllow, universes)}</td>
                <td>${exposureText(t)}</td>
            </tr>`).join('');
    }

    function usagesCard() {
        if (!usages) {
            return card(I18n.t('resources.wh.usages'), '<span class="mcp-pane__count">—</span>', '',
                `<div class="mcp-pane__empty">${Loading.failHtml()}</div>`);
        }
        const body = usages.length
            ? `<div class="mcp-pane__table"><table class="admin-table admin-table--inert-rows">
                <thead><tr><th>${esc(I18n.t('resources.wh.usages.source'))}</th><th>${esc(I18n.t('resources.wh.usages.name'))}</th>
                    <th>${esc(I18n.t('resources.wh.usages.owner'))}</th><th>${esc(I18n.t('resources.wh.usages.arguments'))}</th>
                    <th>${esc(I18n.t('resources.wh.usages.last'))}</th></tr></thead>
                <tbody>${usages.map(u => `<tr>
                    <td>${esc(u.source || '')}</td>
                    <td>${esc(u.name || '')}</td>
                    <td>${u.owner ? personHtml(names, u.owner) : ''}</td>
                    <td class="cell-wrap cell-wrap--min">${u.arguments ? clipCell(u.arguments) : '—'}</td>
                    <td>${esc([when(u.lastSentAt), u.lastStatus].filter(Boolean).join(' · ') || '—')}</td>
                </tr>`).join('')}</tbody></table></div>`
            : `<p class="mcp-pane__empty">${esc(I18n.t('resources.wh.usages.empty'))}</p>`;
        return card(I18n.t('resources.wh.usages'), `<span class="mcp-pane__count">${usages.length}</span>`, '', body);
    }

    function versionsCard() {
        if (!versions.length) {
            return card(I18n.t('resources.mcp.versions'), '', '', `<p class="mcp-pane__empty">${esc(I18n.t('resources.mcp.versions.empty'))}</p>`);
        }
        const rows = versions.map(v => {
            const h = v.head;
            const acts = [`<button type="button" class="button button--xs button--ghost" data-act="view" data-rev="${h.revision}">${esc(I18n.t('resources.mcp.view'))}</button>`];
            if (h.status === 'PENDING') acts.push(pendingButtons(h, 'button--xs'));
            if (h.status === 'SUPERSEDED' && h.kind !== 'DELETE' && !server.pending) {
                acts.push(`<button type="button" class="button button--xs button--ghost" data-act="restore" data-rev="${h.revision}">${esc(I18n.t('resources.mcp.restore'))}</button>`);
            }
            // 종류는 Version 아래, 이유는 행 아래 온 폭 한 줄 — 제 칸으로 두면 노트북 폭에서 뒤 칸이 카드 오른쪽 밖으로 밀린다.
            const reason = [h.memo, h.decisionNote].filter(Boolean).join(' / ');
            return `<tr${reason ? ' class="mcp-pane__row--reasoned"' : ''}>
                <td>${esc(versionLabel(v))}<div class="settings-hint">${esc(I18n.t('resources.mcp.kind.' + h.kind))}</div></td>
                <td>${statusBadge(h)}</td>
                <td>${whoCell(h.requestedBy, h.requestedAt, h.untracked)}</td>
                <td>${whoCell(h.decidedBy, h.decidedAt)}</td>
                <td class="admin-table__actions">${acts.join(' ')}</td>
            </tr>${reason ? `<tr class="mcp-pane__reason"><td colspan="5">${clipCell(reason)}</td></tr>` : ''}`;
        }).join('');
        return card(I18n.t('resources.mcp.versions'), '', '', `<div class="mcp-pane__table"><table class="admin-table admin-table--inert-rows">
            <thead><tr><th>${esc(I18n.t('resources.mcp.version'))}</th><th>${esc(I18n.t('ops.status'))}</th>
                <th>${esc(I18n.t('resources.mcp.requested.col'))}</th><th>${esc(I18n.t('resources.mcp.decided'))}</th>
                <th class="admin-table__actions"></th></tr></thead>
            <tbody>${rows}</tbody></table></div>`);
    }

    /**
     * 이름 규칙에 걸려 싣지 않은 tool — 판에 남는 경고다. 발견은 [tool 다시 찾기] 말고도 원격의 알림·주기 확인으로 저절로 돌아서,
     * 누른 순간의 토스트만으로는 아무도 모른 채 node 에서 tool 이 사라진다.
     */
    function renderSkipped() {
        const skipped = (discovered && discovered.skipped) || [];
        q('[data-mcp-skipped]').innerHTML = skipped.length ? `<div class="alert alert--warning mcp-pane__alert" role="alert">
            <div class="alert__content">
                <div class="alert__summary">${esc(I18n.t('resources.mcp.skipped.summary', skipped.length))}</div>
                <ul class="alert__detail-list">${skipped.map(s => `<li class="alert__detail-item">`
                    + `<span class="alert__detail-row">${esc(s.tool)}</span>`
                    + `<span class="alert__detail-msg">${esc(skippedReason(s))}</span></li>`).join('')}</ul>
            </div></div>` : '';
    }

    // server.json 은 pre 의 글자 그대로 — web_quvi 는 읽기 전용 편집기를 얹었고, 앱은 편집기를 싣지 않는다.
    function showServerJson() {
        const box = q('[data-mcp-json]');
        if (!box) return;
        box.hidden = false;
        box.querySelector('pre').textContent = server.serverJson || '';
    }

    function toggleJson(btn) {
        const open = !jsonOpen.has(serverId);
        if (open) jsonOpen.add(serverId); else jsonOpen.delete(serverId);
        btn.setAttribute('aria-expanded', String(open));
        btn.textContent = I18n.t(open ? 'resources.mcp.serverJson.hide' : 'resources.mcp.serverJson.show');
        if (open) showServerJson(); else q('[data-mcp-json]').hidden = true;
    }

    // ── 손잡이 ──────────────────────────────────────────────────────────────

    function wire() {
        const sw = q('[data-mcp-enabled]');
        if (sw) sw.addEventListener('change', () => setEnabled(sw.checked));
        const more = q('[data-mcp-more]');
        if (more) {
            const list = more.parentNode.querySelector('.menu__list');
            const setOpen = open => {
                list.hidden = !open;
                more.setAttribute('aria-expanded', String(open));
            };
            more.addEventListener('click', ev => {
                ev.stopPropagation();
                setOpen(list.hidden);
            });
            list.addEventListener('click', () => setOpen(false));
            const outside = ev => {
                if (!pane.contains(more)) document.removeEventListener('click', outside);
                else if (!list.hidden && !list.contains(ev.target)) setOpen(false);
            };
            document.addEventListener('click', outside);
        }
        pane.querySelectorAll('[data-mcp-act]').forEach(btn => btn.addEventListener('click', () => {
            const act = btn.getAttribute('data-mcp-act');
            if (act === 'test') testStored(serverId);
            else if (act === 'refresh') refresh();
            else if (act === 'send') testSendStored(serverId);
            else if (act === 'newVersion') newVersion();
            else if (act === 'download') download();
            else if (act === 'secrets') changeSecrets();
            else if (act === 'delete') remove();
            else if (act === 'json') toggleJson(btn);
        }));
        pane.querySelectorAll('[data-act]').forEach(btn => btn.addEventListener('click', () => {
            const rev = Number(btn.getAttribute('data-rev'));
            const act = btn.getAttribute('data-act');
            if (act === 'approve') approve(rev);
            else if (act === 'reject') reject(rev);
            else if (act === 'compare') compare(rev);
            else if (act === 'restore') restore(rev);
            else view(rev);
        }));
    }

    function find(rev) {
        return versions.find(v => v.head.revision === rev);
    }

    // Webhook 의 연결 칸은 Alias 하나다 — 인증 칸은 MCP Server 의 것이다.
    function connectionSection(label, version, before) {
        const rows = connectionRows(version, before).filter(r => !server.webhook || r.key === 'alias');
        return { label: label + ' — ' + I18n.t('resources.mcp.connection'),
            html: connectionHtml(rows, (k, ...a) => I18n.t(k, ...a), esc) };
    }

    // Webhook 의 MCP Server Version 은 정의다. 비밀 헤더는 이름과 표식만 실려 있다 — 값은 MCP Server Version 에 없다.
    function versionSection(label, v) {
        return server.webhook
            ? { label: label ? label + ' — ' + I18n.t('resources.wh.definition') : I18n.t('resources.wh.definition'),
                text: JSON.stringify(v.webhook || {}, null, 2), language: 'json' }
            : { label: label || 'server.json', text: v.serverJson, language: 'json' };
    }

    function view(rev) {
        const v = find(rev);
        if (!v) return;
        textModal({ title: (server.name || server.alias) + ' — ' + versionLabel(v), sections: [
            versionSection(null, v),
            connectionSection(versionLabel(v), v)
        ] });
    }

    /**
     * 쓰는 MCP Server Version 과 대기 MCP Server Version 을 나란히 — 칸마다 자기 이름표로. 연결 칸(alias·인증)은
     * server.json 밖에 있어 따로 세우고, 대기 쪽에 바뀐 칸을 짚는다.
     */
    function compare(rev) {
        const target = find(rev);
        const active = versions.find(v => v.head.status === 'ACTIVE');
        if (!target) return;
        const activeTitle = active && I18n.t('resources.mcp.status.ACTIVE') + ' — ' + versionLabel(active);
        const pendingTitle = I18n.t('resources.mcp.status.PENDING') + ' — ' + versionLabel(target);
        const sections = [];
        if (active) sections.push(versionSection(activeTitle, active));
        sections.push(versionSection(pendingTitle, target));
        if (active) sections.push(connectionSection(activeTitle, active));
        sections.push(connectionSection(pendingTitle, target, active));
        textModal({ title: I18n.t('resources.mcp.compare'), sections });
    }

    /**
     * 아직 이 Alias 를 고른 곳이 있으면 삭제 확인에 그 수를 덧붙인다 — 막지는 않는다(MCP Server 삭제가 그 tool 을 쓰던 node 를 알리고
     * 지우는 것과 같다). URL 을 거둘 권한이 그것을 고른 곳의 주인에게 묶이면 안 된다.
     */
    function inUseNote() {
        if (!server.webhook) return '';
        if (!usages) return ' ' + I18n.t('resources.wh.delete.usagesUnknown');
        return usages.length ? ' ' + I18n.t('resources.wh.delete.inUse', usages.length) : '';
    }

    // 상태가 바뀐 쓰기 뒤 — 판을 다시 읽고 목록의 점·꼬리표도 맞춘다. 서버가 사라졌으면(null) 판을 닫는다.
    async function after(result) {
        if (result === null) {
            onGone(serverId);
            return;
        }
        await reload();
        onChanged(serverId);
    }

    async function approve(rev) {
        const target = find(rev);
        const deleting = target && target.head.kind === 'DELETE';
        const message = deleting
            ? I18n.t(server.webhook ? 'resources.wh.approve.deleteConfirm' : 'resources.mcp.approve.deleteConfirm') + inUseNote()
            : I18n.t('resources.mcp.approve.confirm', 'r' + rev);
        if (!await confirmAction(message, { danger: deleting, confirmLabel: I18n.t('resources.mcp.approve') })) return;
        const result = await guard(() => apiPost('/mcp-servers/' + serverId + '/versions/' + rev + '/approve', {}),
            I18n.t('resources.mcp.approve.failed'));
        if (result === undefined) return;
        if (result !== null) notify(I18n.t('resources.mcp.approve.done'), 'success');
        await after(result);
    }

    async function reject(rev) {
        const mine = find(rev) && find(rev).head.mine;
        const values = await formModal({
            title: I18n.t(mine ? 'resources.mcp.withdraw' : 'resources.mcp.reject') + ' — r' + rev,
            fields: [{ key: 'note', label: I18n.t('resources.mcp.reject.note'), type: 'textarea' }],
            values: {},
            submitLabel: I18n.t(mine ? 'resources.mcp.withdraw' : 'resources.mcp.reject'),
            save: async v => { await apiPost('/mcp-servers/' + serverId + '/versions/' + rev + '/reject', { note: v.note }); },
            failureLabel: I18n.t('resources.mcp.reject.failed')
        });
        if (!values) return;
        notify(I18n.t('resources.mcp.reject.done'), 'success');
        // 등록 요청을 반려·취소하면 서버가 반려로 남거나 사라진다 — 어느 쪽이든 목록을 다시 읽는다.
        await after(undefined);
    }

    async function restore(rev) {
        if (!await confirmAction(I18n.t('resources.mcp.restore.confirm', 'r' + rev))) return;
        const result = await guard(() => apiPost('/mcp-servers/' + serverId + '/versions/' + rev + '/restore', {}),
            I18n.t('resources.mcp.save.failed'));
        if (!result) return;
        notifySaved(result);
        await after(result);
    }

    async function newVersion() {
        const saved = server.webhook
            ? await requestNewWebhookVersion(server, { approvalRequired: server.approvalRequired })
            : await requestNewVersion(server, { approvalRequired: server.approvalRequired });
        if (!saved) return;
        notifySaved(saved);
        await after(saved);
    }

    function notifySaved(result) {
        notifyRequest(result, I18n.t(result.pending ? 'resources.mcp.requested' : 'resources.mcp.save.done'));
    }

    async function setEnabled(enabled) {
        await guard(() => apiPost('/mcp-servers/' + serverId + '/enabled', { enabled }),
            I18n.t('resources.mcp.save.failed'));
        // 실패해도 다시 읽는다 — 이미 넘어간 스위치를 서버의 값으로 되돌린다.
        await after(undefined);
    }

    async function remove() {
        const live = server.state === 'ACTIVE';
        const prefix = server.webhook ? 'resources.wh' : 'resources.mcp';
        const message = (live && server.approvalRequired
            ? I18n.t(prefix + '.delete.requestConfirm') : I18n.t(prefix + '.delete.confirm')) + inUseNote();
        if (!await confirmAction(message, { danger: true,
                confirmLabel: I18n.t(live && server.approvalRequired ? 'resources.mcp.delete.request' : 'common.delete') })) return;
        const result = await guard(() => apiPost('/mcp-servers/' + serverId + '/delete', {}), I18n.t('resources.mcp.delete.failed'));
        if (result === undefined) return;
        if (result !== null) notify(I18n.t('resources.mcp.requested'), 'success');
        await after(result);
    }

    function download() {
        downloadText('server.json', server.serverJson || '', 'application/json').catch(err => {
            // 사람이 물렸거나(DENIED) 콘솔이 저장하지 못한 까닭을 이미 말했다(HOST_FAILED) — 같은 말을 두 번 하지 않는다.
            if (err && (err.code === DOWNLOAD_DENIED || err.code === HOST_FAILED)) return;
            notify(I18n.t('sl_version.dialog.downloadFailed', err && err.message), 'error');
        });
    }

    async function refresh() {
        const found = await rediscover(serverId);
        if (found === undefined) return;
        discovered = found;
        renderSkipped();
        await loadTools();
    }

    async function changeSecrets() {
        if (await changeWebhookSecrets(server)) await reload();
    }

    return { render, reload, current: () => serverId };
}
