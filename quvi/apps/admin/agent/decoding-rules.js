/**
 * Decoding Rule 목록 — SQL_AGENT 의 값 자리에 거는 규칙과, 그 규칙이 값을 받아 오는 Column Profile 의 수집 상태.
 * Agent By node 의 SQL_AGENT 탭, Decoding Rule 안쪽 탭에 서고 {@link mountDecodingRules} 로 채운다.
 *
 * 규칙은 version 의 행이라 main 위의 첫 저장은 공용 쓰기 계층(branch-write.js)이 Branch 를 묻고 그리로 다시 보낸다. 행의 켬·끔은
 * 그 대화상자를 띄우지 않으려고 main 에서 잠근다. Column Profile 은 version 밖의 관측이라 지금 수집은 main 에서도 된다.
 *
 * 화면은 판정하지 않는다 — 강도 범위·param·중복은 quvi-data 가 거절하고, 그 문장을 그대로 보인다.
 *
 * web_quvi operations/decoding-rules.js 의 사본이고, 쓰기는 EditDecodingRules 다. 그 도구가 받는 것은 대상·강도·켬뿐이라 창의 Operator·
 * 수집 주기·설명 칸은 앱에서 쓰지 않는다(값은 보인다). Column Profile 지금 수집은 원본 DB 를 읽는 실측이라 앱에 없다 — 채팅에서
 * EditDecodingRules op collectColumnProfile 로 한다.
 */
import { guard, notify, el, esc, clipCell, switchControl, formModal, confirmAction, setQuery, infoTip } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/agent-api.js';
import { targetButtonHtml, mountTargetPicker } from './decoding-rule-target-picker.js';
import { onFork } from '../core/branch-write.js';
import { frameLocation } from '../core/frame-history.js';
import { canEditSl } from '../core/roles.js';
import { resolveScope, versionQs, moveScope } from './agent-scope.js';
import { shortTime, parseSchedule, buildSchedule, describeSchedule, isManualSchedule, DAYS } from '../shared/schedule-form.js';

const NODE = 'SQL_AGENT';
const KIND = 'VALUE_PENALTY';
const SITE = 'VALUE';
const ANY = '*';
const MASK = 10;
// 새 기본 강도 규칙의 처음 값 — 한 단계(×0.1)부터 올려 보며 Eval 로 견준다.
const FIRST_DEFAULT_STRENGTH = '1';
const PROFILE_VALUE_PAGE = 100;
// quvi-data 가 한 profile 에 담는 값의 상한(CP value cap) — 넘으면 일부만 담는다.
const VALUE_CAP = 20000;

const root = el('decoding-rules-content');
// 앱은 부른 사람의 계정을 모른다 — Operator 칸은 규칙의 것을 보이고, 새 규칙은 저장하는 사람(도구를 부른 사람)이 맡는다.
const myUserId = '';
// 화면을 가리는 값이지 권한의 근거가 아니다 — quvi-data 가 다시 잰다.
const canEdit = canEditSl();
// 지금 수집은 원본 DB 를 읽는 실측이라 앱에 없다(채팅의 일). Operator·수집 주기는 EditDecodingRules 가 받지 않아 앱에서 고치지 않는다.
const canCollect = false;
const writesCollection = false;

let rules = [];
// ruleId → Column Profile 요약. `*` 규칙은 column 이 없어 요약도 없다.
let profiles = new Map();
let candidates = [];
let loadFailed = false;
let filter = '';
let scope = { versionId: null, branchName: null, readVersionId: null };
// main 위인가 — CreateBranch 는 판 Branch 의 이름만 말해 판 뒤의 versionId 는 비어 있을 수 있다. 판 것은 forked 가 말한다.
const onMain = () => !scope.versionId && !scope.forked;

const isDefault = r => r && r.targetKey === ANY;
const defaultRule = () => rules.find(isDefault);

function ownStrength(rule) {
    const s = rule && rule.params ? rule.params.strength : null;
    return s === null || s === undefined || String(s).trim() === '' ? null : Number(s);
}

function baseStrength() {
    return ownStrength(defaultRule());
}

// `*` 규칙의 켬은 혼자 걸리는 켬이 아니라 강도를 비운 규칙에 강도를 대 주는지다 — 꺼져 있으면 그 규칙들은 보내지지 않는다.
const defaultOff = () => { const d = defaultRule(); return !!d && d.enabled === false; };
// 기본 강도를 따르는 규칙 — 자기 강도가 없는 켜진 column 규칙.
const followers = () => rules.filter(r => !isDefault(r) && r.enabled !== false && ownStrength(r) == null);
// 기본 강도가 꺼져서 강도를 잃은 줄 — 꺼진 규칙도 강도 칸은 기본 강도를 그리므로 같이 흐린다.
const lostStrength = rule => !isDefault(rule) && ownStrength(rule) == null && defaultOff();

function profileOf(rule) {
    return rule && rule.id != null ? profiles.get(String(rule.id)) : undefined;
}

// target 은 Physical Column 의 위치 다섯이다 — 고를 거리의 값과 규칙을 잇는 열쇠로 쓴다. 빈 database·schema 는 quvi-data 가 null 로 둔다.
function keyOf(target) {
    if (!target) return ANY;
    return JSON.stringify([target.universeSourceId, target.dbName || '', target.schemaName || '', target.tableName || '', target.columnName || '']);
}

function candidateOf(target) {
    const key = keyOf(target);
    return candidates.find(c => keyOf(c.target) === key);
}

function ruleName(rule) {
    return isDefault(rule) ? I18n.t('curation.dr.default.title') : (rule.semanticName || rule.physicalName);
}

const failed = p => !!p && String(p.lastCollectionStatus || '').toUpperCase() === 'FAILED';
// 수집이 한 번이라도 성공해야 valuesComplete 가 찬다 — 첫 수집이 실패한 profile 행은 값 0개가 아니라 모은 적이 없는 것이다.
const collected = p => !!p && p.profileId != null && p.valuesComplete != null;
const partial = p => collected(p) && p.valuesComplete === false;

// ── 표시 ──

/** 한 단계 = 확률 ×1/10. ×10⁻⁸ 같은 거듭제곱은 감이 오지 않아 「1억 분의 1」처럼 읽는 말로 낸다. */
function fraction(strength) {
    return I18n.t('curation.dr.form.strength.fraction.' + strength);
}

function muted(text) {
    return `<span class="dr-muted">${esc(text)}</span>`;
}

function meter(strength, off) {
    const width = strength == null ? 0 : Math.max(0, Math.min(MASK, strength)) * 10;
    const tone = off ? ' dr-meter__fill--off' : strength === MASK ? ' dr-meter__fill--mask' : '';
    return `<span class="dr-meter__bar" aria-hidden="true"><span class="dr-meter__fill${tone}" style="width:${width}%"></span></span>`;
}

function strengthTail(strength) {
    if (strength === 0) return muted(I18n.t('curation.dr.strength.measure'));
    if (strength === MASK) return `<span class="pill pill--red">${esc(I18n.t('curation.dr.strength.mask'))}</span>`;
    return muted(fraction(strength));
}

// 같은 이름의 규칙들은 가장 약한 강도로 함께 보낸다 — quvi-data 는 규칙이 쓰는 강도와 다르게 보낼 때만 sentStrength 를 준다. 그때 막대와
// Mask 표시는 보내는 강도를 따른다: 정한 강도만 보고 Mask 로 읽으면 보내지 않는 Mask 가 된다. 숫자는 정한 강도 그대로다(고치는 값).
const sentStrength = rule => rule.sentStrength == null ? null : Number(rule.sentStrength);

function sentTail(rule) {
    const s = sentStrength(rule);
    return `<span class="dr-muted" data-tooltip="${esc(I18n.t('curation.dr.strength.sent.title', s))}">${
        esc(I18n.t('curation.dr.strength.sent', s))}</span>`;
}

function strengthCell(rule) {
    const own = ownStrength(rule);
    const sent = sentStrength(rule);
    if (own == null && !isDefault(rule)) {
        const base = baseStrength();
        const inherited = I18n.t('curation.dr.strength.inherited', base == null ? '—' : base);
        // 꺼진 기본 강도는 대 주는 강도가 없다 — 막대를 비우고 값을 지워, 같은 줄의 「규칙 안 보냄」과 같은 말을 한다.
        if (defaultOff()) {
            return `<span class="dr-meter">${meter(null)}<s class="dr-muted">${esc(inherited)}</s>${muted(I18n.t('curation.dr.strength.defaultOff'))}</span>`;
        }
        if (sent != null) return `<span class="dr-meter">${meter(sent)}${muted(inherited)}${sentTail(rule)}</span>`;
        return `<span class="dr-meter">${meter(base)}${muted(inherited)}</span>`;
    }
    if (own == null) return muted('—');
    if (sent != null) return `<span class="dr-meter">${meter(sent)}<strong>${esc(own)}</strong>${sentTail(rule)}</span>`;
    return `<span class="dr-meter">${meter(own, isDefault(rule) && rule.enabled === false)}<strong class="${own === MASK ? 'dr-danger' : ''}">${esc(own)}</strong>${strengthTail(own)}</span>`;
}

function targetCell(rule) {
    if (isDefault(rule)) {
        // 밑 문장은 켬·끔이 따르는 규칙에 무엇을 하는지 말한다 — 다른 규칙의 켬과 뜻이 달라 스위치만으로는 드러나지 않는다.
        const n = followers().length;
        const off = rule.enabled === false;
        const badge = off ? ` <span class="status-badge status-badge--neutral">${esc(I18n.t('curation.dr.default.off'))}</span>` : '';
        const sub = off ? I18n.t('curation.dr.default.sub.off', n)
            : n > 0 ? I18n.t('curation.dr.default.sub.followed', n) : I18n.t('curation.dr.default.sub');
        return `<strong>${esc(I18n.t('curation.dr.default.title'))}</strong>${badge}<div class="dr-sub">${esc(sub)}</div>`;
    }
    const c = candidateOf(rule.target);
    const description = (c && c.description) || rule.description || '';
    return targetHtml(rule) + (description ? `<div class="dr-sub">${clipCell(description)}</div>` : '');
}

// 이름은 이 Version 의 semantic 이름 하나가 서고 Physical Column 은 그 이름에 손을 올리면 보인다(규칙 창의 대상 칸과 같다).
// 싣는 semantic column 이 없으면 Physical Column 과 그 사실을 보인다 — 그 규칙은 이 Version 에서 보내지지 않는다.
function targetHtml(rule) {
    if (rule.semanticName) {
        return `<span class="pill pill--indigo" data-tooltip="${esc(rule.physicalName)}">${esc(rule.semanticName)}</span>${leftOutBadge(rule)}`;
    }
    return `<code class="code-preview code-preview--inline">${esc(rule.physicalName)}</code> <span class="status-badge status-badge--warning" data-tooltip="${
        esc(I18n.t('curation.dr.target.unmapped.title'))}">${esc(I18n.t('curation.dr.target.unmapped'))}</span>`;
}

// 켜졌는데 보내지 않는 규칙의 까닭 가운데 다른 칸이 말하지 않는 것만 여기서 말한다. Semantic Layer 에 없음은 바로 위 배지가,
// Column Profile 이 없거나 일부만인 것은 Column Profile 칸이 말한다.
const LEFT_OUT_HERE = ['NAME_UNCOVERED', 'NO_STRENGTH', 'VALUE_CAP'];

function leftOutBadge(rule) {
    if (!LEFT_OUT_HERE.includes(rule.leftOut)) return '';
    return ` <span class="status-badge status-badge--warning" data-tooltip="${
        esc(I18n.t('curation.dr.leftOut.' + rule.leftOut))}">${esc(I18n.t('curation.dr.collected.notSent'))}</span>`;
}

// 모은 값 한 칸 — 윗줄은 규칙이 보내지는지로 읽히는 판정, 아랫줄은 그 근거(개수·시각).
function collectedCell(rule) {
    if (isDefault(rule)) return muted('—');
    const p = profileOf(rule);
    const badge = (kind, text, title) => `<span class="status-badge status-badge--${kind}"${title ? ` title="${esc(title)}"` : ''}>${esc(text)}</span>`;
    const sub = text => `<div class="dr-sub">${esc(text)}</div>`;
    const at = p && p.lastCollectedAt ? I18n.t('curation.dr.profile.collectedAt', shortTime(p.lastCollectedAt)) : '';
    if (!collected(p)) {
        return failed(p) ? badge('error', I18n.t('curation.dr.collected.failed'), p.lastCollectionMessage) + sub(I18n.t('curation.dr.collected.notSent'))
            : badge('neutral', I18n.t('curation.dr.collected.none')) + sub(I18n.t('curation.dr.collected.notSent'));
    }
    const count = Number(p.valueCount).toLocaleString();
    if (failed(p)) {
        return badge('error', I18n.t('curation.dr.collected.failed'), p.lastCollectionMessage)
            + sub(p.valuesComplete === false ? I18n.t('curation.dr.collected.notSent') : I18n.t('curation.dr.collected.failedKeeps', count));
    }
    if (p.valuesComplete === false) {
        return badge('warning', I18n.t('curation.dr.collected.partial'))
            + sub(I18n.t('curation.dr.profile.state.partialSub', count, fmt(p.distinctCount)) + (at ? ' · ' + at : ''));
    }
    return badge('success', I18n.t('curation.dr.collected.all', count)) + (at ? sub(at) : '');
}

function scheduleText(schedule) {
    return isManualSchedule(schedule) ? I18n.t('curation.dr.schedule.manual') : describeSchedule(schedule);
}

function operatorHtml(rule) {
    const operator = (rule.params || {}).operator;
    if (!operator) return `<span class="status-badge status-badge--warning">${esc(I18n.t('curation.dr.operator.missing'))}</span>`;
    return rule.operatorValid === false
        ? `<span class="dr-danger" data-tooltip="${esc(I18n.t('curation.dr.operator.invalid.title'))}">${esc(I18n.t('curation.dr.operator.invalid', operator))}</span>`
        : esc(operator);
}

function operatorCell(rule) {
    if (isDefault(rule)) return muted('—');
    const params = rule.params || {};
    const operator = operatorHtml(rule);
    const schedule = isManualSchedule(params.schedule) ? esc(scheduleText(params.schedule))
        : `<span title="${esc(params.schedule)}">${esc(scheduleText(params.schedule))}</span>`;
    return operator + ' · ' + schedule;
}

function enabledCell(rule) {
    // main 에서 켜고 끄면 행 하나를 위해 Branch 대화상자가 뜬다 — 잠그고 이유를 말한다.
    const locked = onMain();
    const control = switchControl({ id: 'drOn_' + rule.id, attr: 'data-toggle', key: String(rule.id),
        checked: rule.enabled !== false, disabled: !canEdit || locked });
    const shown = canEdit && locked ? `<span data-tooltip="${esc(I18n.t('curation.dr.toggle.mainLocked'))}">${control}</span>` : control;
    if (!isDefault(rule)) return shown;
    return `<span class="dr-toggle">${shown}${muted(I18n.t('curation.dr.default.followers', followers().length))}</span>`;
}

function rowHtml(rule) {
    // 끈 줄은 스위치만으로는 켠 줄과 같아 보인다 — 손잡이(켬·편집) 밖의 칸을 흐린다. 기본 강도 줄도 같다.
    const off = rule.enabled === false ? ' dr-row--off' : '';
    const dim = lostStrength(rule) ? ' dr-cell--dim' : '';
    return `<tr data-id="${esc(rule.id)}" class="${isDefault(rule) ? 'dr-row--default' : ''}${off}">
        <td class="cell-wrap cell-wrap--min${dim}">${targetCell(rule)}</td>
        <td${dim ? ` class="${dim.trim()}"` : ''}>${strengthCell(rule)}</td>
        <td class="cell-wrap">${collectedCell(rule)}</td>
        <td class="cell-wrap">${operatorCell(rule)}</td>
        <td>${enabledCell(rule)}</td>
        <td class="admin-table__actions"><button type="button" class="button button--xs button--dark" data-open="${esc(rule.id)}">${
            esc(I18n.t(canEdit ? 'ops.edit' : 'curation.dr.view'))}</button></td>
    </tr>`;
}

// `*` 규칙이 없을 때 그 자리를 비워 두지 않는다 — 강도를 비운 규칙이 무엇을 따르는지가 이 줄에 달려 있다.
function missingDefaultRow() {
    return `<tr class="dr-row--default">
        <td class="cell-wrap cell-wrap--min"><strong>${esc(I18n.t('curation.dr.default.title'))}</strong><div class="dr-sub">${esc(I18n.t('curation.dr.default.missing'))}</div></td>
        <td colspan="4">${muted('—')}</td>
        <td class="admin-table__actions">${canEdit ? `<button type="button" class="button button--xs button--dark" data-create-default>${
            esc(I18n.t('curation.dr.default.create'))}</button>` : ''}</td>
    </tr>`;
}

function matches(rule, f) {
    const p = profileOf(rule);
    switch (f) {
        case 'failed': return !isDefault(rule) && failed(p);
        case 'partial': return !isDefault(rule) && partial(p);
        case 'off': return rule.enabled === false;
        // 켜졌는데 보내지 않는 규칙 — quvi-data 가 요청을 조립하는 판정의 사유를 그대로 읽는다. 「규칙 안 보냄」 배지, Semantic Layer 에
        // 없음 배지, Column Profile 칸이 없거나 일부만이라 보내지 않는다고 하는 것이 모두 이 하나에 든다. 화면이 다시 판정하지 않는다.
        case 'notSent': return !!rule.leftOut;
        default: return true;
    }
}

// quvi-data 와 같은 순서 — `*` 규칙, semantic 이름 순, 이 Version 에서 싣는 semantic column 이 없는 규칙은 맨 뒤에 Physical Column 순.
function ordered(list) {
    return list.slice().sort((a, b) => (isDefault(b) - isDefault(a))
        || (!a.semanticName - !b.semanticName)
        || String(a.semanticName || '').localeCompare(String(b.semanticName || ''))
        || String(a.physicalName || '').localeCompare(String(b.physicalName || '')));
}

function render() {
    root.querySelectorAll('[data-filter-count]').forEach(n => {
        const count = loadFailed ? null : rules.filter(r => matches(r, n.getAttribute('data-filter-count'))).length;
        // 못 읽으면 0 이 아니라 기다림(–) — 칸을 비우면 칩이 줄어 뒤의 단추가 옮겨 간다.
        n.textContent = count === null ? '–' : String(count);
        n.closest('[data-filter]')?.classList.toggle('dr-filter--empty', count === 0);
    });
    root.querySelectorAll('#drFilter [data-filter]').forEach(b => {
        const on = b.getAttribute('data-filter') === filter;
        b.classList.toggle('segmented__option--active', on);
        b.setAttribute('aria-checked', String(on));
    });
    const list = ordered(rules.filter(r => matches(r, filter)));
    const body = el('drBody');
    const empty = el('drEmpty');
    const offerDefault = !loadFailed && !filter && !defaultRule();
    empty.hidden = list.length > 0 || offerDefault;
    if (loadFailed) empty.textContent = I18n.t('curation.dr.loadFailed');
    else if (list.length === 0) empty.textContent = filter ? I18n.t('curation.dr.emptyFiltered') : I18n.t('curation.dr.empty');
    body.innerHTML = loadFailed ? '' : (offerDefault ? missingDefaultRow() : '') + list.map(rowHtml).join('');
    // 스위치는 이름을 안 받는다 — 표에서는 열 머리가 이름이라 그것을 읽어 준다.
    body.querySelectorAll('[data-toggle]').forEach(input => input.setAttribute('aria-label', I18n.t('curation.dr.col.enabled')));
}

// ── 읽기 ──

async function load() {
    // 셋은 서로를 안 기다린다 — 후보는 편집 창의 고를 거리이고 Column Profile 은 칸 하나라 목록을 붙잡을 이유가 없다.
    const [list, summaries, columns] = await Promise.all([
        guard(() => apiGet('/decoding-rules' + versionQs(scope)), I18n.t('curation.dr.loadFailed')),
        guard(() => apiGet('/column-profiles' + versionQs(scope)), I18n.t('curation.dr.profilesFailed')),
        guard(() => apiGet('/decoding-rules/candidate-columns' + versionQs(scope)), I18n.t('curation.dr.candidatesFailed'))
    ]);
    // 못 읽은 목록을 "규칙이 없다" 로 그리지 않는다 — 기본 강도를 다시 만들게 된다.
    loadFailed = list === undefined;
    // 이 화면은 SQL agent 의 값 규칙만 다룬다 — 다른 kind 의 규칙(`*` 하나인 것도 있다)은 기본 강도 규칙으로 읽히면 안 된다.
    rules = (list || []).filter(r => r.kind === KIND);
    profiles = new Map((summaries || []).filter(p => p.ruleId != null).map(p => [String(p.ruleId), p]));
    candidates = columns || [];
    render();
}

// ── 쓰기 ──

/** 보낼 몸 — 규칙의 자연키(node·kind·site·target)와 사람이 고친 것. 행 id·version 은 주소가 말한다. */
function ruleBody(rule, patch) {
    return Object.assign({
        nodeType: NODE, kind: KIND, site: SITE,
        target: rule.target || null,
        enabled: rule.enabled !== false,
        description: rule.description || null,
        params: Object.assign({}, rule.params || {})
    }, patch || {});
}

// 기본 강도를 끄면 따르는 규칙이 모두 빠진다 — 무엇이 빠지고 무엇이 남는지 이름으로 보이고 묻는다. 따르는 규칙이 없으면 묻지 않는다.
async function confirmDefaultOff() {
    const follow = followers();
    if (!follow.length) return true;
    const own = rules.filter(r => !isDefault(r) && r.enabled !== false && ownStrength(r) != null).length;
    const names = ordered(follow).map(r => '· ' + ruleName(r)).join('\n');
    const message = I18n.t('curation.dr.default.offConfirm', follow.length) + '\n\n' + names
        + (own > 0 ? '\n\n' + I18n.t('curation.dr.default.offConfirm.own', own) : '');
    return confirmAction(message, { title: I18n.t('curation.dr.default.offConfirm.title'), danger: true,
        confirmLabel: I18n.t('curation.dr.default.offConfirm.ok') });
}

async function toggle(input) {
    const rule = rules.find(r => String(r.id) === input.getAttribute('data-toggle'));
    if (!rule) return;
    const enabled = input.checked;
    if (isDefault(rule) && !enabled && !await confirmDefaultOff()) {
        input.checked = true;
        return;
    }
    input.disabled = true;
    const saved = await guard(() => apiPost('/decoding-rules/' + encodeURIComponent(rule.id), ruleBody(rule, { enabled })),
        I18n.t('curation.dr.toggle.failed'));
    input.disabled = false;
    if (saved === undefined) {
        input.checked = !enabled;
        return;
    }
    rule.enabled = enabled;
    render();
}

// main 위의 쓰기가 판 Branch 로 판을 옮긴다 — 쓰기는 규칙을 이름(column)으로 겨누므로 id 를 다시 보내지 않는다. Branch 마다 한 번만 돈다.
let adopting = null;
function adopt(branch) {
    if (adopting && adopting.versionId === branch.versionId) return adopting.done;
    const before = rules.slice();
    const done = (async () => {
        moveScope(scope, branch);
        el('drMainNotice').hidden = true;
        await load();
        return before;
    })();
    adopting = { versionId: branch.versionId, done };
    return done;
}
onFork(adopt);


// ── 편집 창 ──

const SCHEDULE_KINDS = ['interval', 'daily', 'weekly', 'monthly', 'cron'];

// 강도를 한 문장으로 — 0·10 은 이름으로, 그 사이는 없는 값이 나올 확률이 몇 분의 1 이 되는지로.
function strengthSummary(value) {
    const s = Number(value);
    if (s === 0) return I18n.t('curation.dr.form.strength.measure');
    if (s === MASK) return I18n.t('curation.dr.form.strength.mask');
    return I18n.t('curation.dr.form.strength.penalty', fraction(s));
}

// 이 Version 에서 싣는 semantic column 이 없는 규칙은 칸에 Physical Column 이 선다 — 칸이 말없이 비거나 다른 column 으로 옮겨 서지 않게.
function targetText(rule) {
    return rule ? (rule.semanticName || rule.physicalName || '') : '';
}

/** 칸의 글 → 보낼 target. 규칙이 이미 있는 column 도 그대로 돌려준다 — 중복은 quvi-data 가 거절한다. */
function targetOfText(text, rule) {
    const name = String(text || '').trim();
    if (!name) return null;
    if (rule && (name === rule.semanticName || name === rule.physicalName)) return rule.target;
    const c = candidates.find(x => x.semanticName === name);
    return c ? c.target : null;
}

function scheduleValues(schedule) {
    const s = parseSchedule(schedule);
    return {
        auto: s.on,
        scheduleKind: s.on ? s.kind : 'daily',
        hours: s.hours || 6,
        dow: s.dow || 'MON',
        dom: s.dom || 1,
        time: s.time || '03:00',
        cron: s.cron || '0 0 3 * * *'
    };
}

function scheduleOf(v) {
    return buildSchedule({ on: v.auto, kind: v.scheduleKind, hours: v.hours, dow: v.dow, dom: v.dom, time: v.time, cron: v.cron });
}

// 수집 설정 칸 — 규칙이 아니라 Column Profile 을 모으는 일의 설정이라 창 오른쪽 Column Profile 머리의 설정 창에 선다.
const COLLECT_KEYS = ['operatorShown', 'takeOver', 'auto', 'scheduleKind', 'hours', 'dow', 'dom', 'time', 'cron', 'scheduleNote'];

function scheduleFields() {
    const when = (...kinds) => v => v.auto && kinds.includes(v.scheduleKind);
    return [
        { key: 'auto', label: I18n.t('curation.cmd.auto.on'), type: 'checkbox', hint: I18n.t('curation.cmd.auto.on.desc') },
        { key: 'scheduleKind', label: I18n.t('curation.cmd.auto.when'), type: 'select', visibleWhen: v => v.auto,
          options: SCHEDULE_KINDS.map(k => ({ value: k, label: I18n.t('curation.cm.schedule.kind.' + k) })) },
        { key: 'hours', label: I18n.t('curation.dr.form.everyHours'), type: 'number',
          min: 1, max: 23, visibleWhen: when('interval') },
        { key: 'dow', label: I18n.t('curation.cmd.auto.dayOfWeek'), type: 'select', visibleWhen: when('weekly'),
          options: DAYS.map(d => ({ value: d, label: I18n.t('curation.cm.schedule.day.' + d) })) },
        { key: 'dom', label: I18n.t('curation.cmd.auto.dayOfMonth'), type: 'number', min: 1, max: 28, visibleWhen: when('monthly') },
        { key: 'time', label: I18n.t('curation.cmd.auto.time'), type: 'time', visibleWhen: when('daily', 'weekly', 'monthly') },
        { key: 'cron', label: 'cron', type: 'text', hint: I18n.t('curation.cmd.auto.cron.desc'), visibleWhen: when('cron') },
        // 주기는 규칙과 함께 version 에 산다 — 자동 수집은 active main 의 주기만 돈다.
        { key: 'scheduleNote', type: 'static', visibleWhen: v => v.auto && !onMain(),
          html: muted(I18n.t('curation.cmd.auto.branchNote')) }
    ];
}

/** 읽기만 하는 사람의 창 — 칸 대신 글로 선다. */
function readOnlyFields(rule) {
    const own = ownStrength(rule);
    const fields = [
        { key: 'target', label: I18n.t('curation.dr.form.target'), type: 'static',
          html: isDefault(rule) ? esc(I18n.t('curation.dr.form.target.default')) : targetHtml(rule) },
        { key: 'strength', label: I18n.t('curation.dr.form.strength'), type: 'static',
          html: own == null ? esc(I18n.t('curation.dr.strength.inherited', baseStrength() == null ? '—' : baseStrength())) : esc(own + ' — ' + strengthSummary(own)) }
    ];
    if (!isDefault(rule)) {
        fields.push({ key: 'operator', label: I18n.t('curation.cm.operator'), type: 'static', html: operatorCell(rule) });
    }
    if (rule.description) fields.push({ key: 'description', label: I18n.t('curation.cm.description'), type: 'static', html: esc(rule.description) });
    return fields;
}

// 기본 강도를 따르는데 켜진 `*` 규칙이 없으면 quvi-data 는 이 규칙을 보내지 않는다. 저장은 되므로 눈에 남는 경고로 알린다. 따를 값이
// 있으면 강도 카드가 말하므로 여기는 비운다.
function baseNote() {
    const def = defaultRule();
    const base = baseStrength();
    if (def && def.enabled !== false && base != null) return '';
    const text = def && base != null ? I18n.t('curation.dr.form.strengthFrom.off', base) : I18n.t('curation.dr.form.strengthFrom.missing');
    return `<div class="alert alert--${def && base != null ? 'warning' : 'info'} alert--compact"><div class="alert__content"><p class="alert__message">${esc(text)}</p></div></div>`;
}

// 기본 강도가 없거나 꺼져 있으면 이 창에서 만들고 켠다 — 목록으로 돌아가 「기본 강도」 줄을 먼저 손보게 하지 않는다.
const baseMissing = () => { const def = defaultRule(); return !def || baseStrength() == null; };
const baseOff = () => { const def = defaultRule(); return !!def && baseStrength() != null && def.enabled === false; };

// ── 강도 카드 ──

// 카드가 보이는 강도 — 직접 정했으면 바의 값, 기본을 따르면 `*` 규칙의 값(없으면 null: 카드 대신 경고만 선다).
function cardStrength(v, asDefault) {
    if (asDefault || v.strengthFrom === 'own') return Number(v.strength);
    if (baseMissing()) return Number(v.baseNew);
    return baseOff() && !v.baseTurnOn ? null : baseStrength();
}

function strengthTopHtml(v, asDefault) {
    const s = cardStrength(v, asDefault);
    if (s == null || Number.isNaN(s)) return '';
    // 클래스 이름은 통째로 적는다 — 이어 붙이면 CSS 클래스 대조(check_css_classes)가 따라가지 못한다.
    const level = s === 0 ? 'dr-strength__num--zero' : s === MASK ? 'dr-strength__num--mask' : 'dr-strength__num--mid';
    const text = s === 0 || s === MASK ? esc(strengthSummary(s))
        : esc(I18n.t('curation.dr.form.strength.penalty', '\u0000')).replace('\u0000', `<b>${esc(fraction(s))}</b>`);
    const sub = asDefault ? I18n.t('curation.dr.default.sub')
        : v.strengthFrom === 'own' ? I18n.t('curation.dr.form.strength.own')
        : baseMissing() ? I18n.t('curation.dr.form.base.new') : I18n.t('curation.dr.form.strengthFrom.follows');
    return `<div class="dr-strength__top"><span class="dr-strength__num ${level}">${s}</span>
        <span><span class="dr-strength__text">${text}</span><span class="dr-strength__sub">${esc(sub)}</span></span></div>`;
}

function pct(x) {
    if (x >= 1) return '100%';
    if (x <= 0) return '0%';
    if (1 - x < 0.0001) return '≈ 100%';
    if (x < 0.0001) return '≈ 0%';
    const p = x * 100;
    if (p >= 99.5) return (Math.floor(p * 10) / 10) + '%';
    return (p >= 10 ? p.toFixed(0) : p >= 1 ? p.toFixed(1) : p.toPrecision(2)) + '%';
}

// 예시 — 질문에 없는 말(Profile 에 없는 값)을 60%, Profile 의 값을 40% 로 쓰려던 모델이 이 강도에서 어떻게 바뀌는지. 계산은 decoding
// processor 와 같다: 없는 값 쪽 확률에 ε = 10^-강도 를 곱하고 둘을 다시 1 로 맞춘다. 실제로는 값의 글자마다 걸려 이보다 세다.
const EXAMPLE_OUT = 0.6;

function exampleHtml(v, asDefault) {
    const s = cardStrength(v, asDefault);
    if (s == null || Number.isNaN(s)) return '';
    const eps = s <= 0 ? 1 : s >= MASK ? 0 : 10 ** -s;
    const out = EXAMPLE_OUT * eps / (EXAMPLE_OUT * eps + (1 - EXAMPLE_OUT));
    const row = (inProfile, value, before, after) => {
        const mark = inProfile ? 'dr-example__mark--in' : 'dr-example__mark--out';
        const val = inProfile ? 'dr-example__value--in' : 'dr-example__value--out';
        const fill = inProfile ? 'dr-example__fill--in' : 'dr-example__fill--out';
        return `<div class="dr-example__row">
            <span class="dr-example__mark ${mark}" aria-hidden="true">${inProfile ? '✓' : '✕'}</span>
            <code class="dr-example__sql">STORE_NM = <span class="dr-example__value ${val}">'${esc(value)}'</span></code>
            <span class="dr-example__bar"><span class="dr-example__fill ${fill}" style="width:${after > 0 ? Math.max(2, after * 100) : 0}%"></span></span>
            <span class="dr-example__num">${pct(before)} → <b>${pct(after)}</b></span></div>`;
    };
    return `<div class="dr-example">
        <div class="dr-example__q">${esc(I18n.t('curation.dr.form.example.question'))}</div>
        ${row(true, I18n.t('curation.dr.form.example.in'), 1 - EXAMPLE_OUT, 1 - out)}
        ${row(false, I18n.t('curation.dr.form.example.out'), EXAMPLE_OUT, out)}
        <div class="dr-example__legend"><span class="dr-example__mark dr-example__mark--in" aria-hidden="true">✓</span>${esc(I18n.t('curation.dr.form.example.legendIn'))}
            <span class="dr-example__mark dr-example__mark--out" aria-hidden="true">✕</span>${esc(I18n.t('curation.dr.form.example.legendOut'))}
            · ${esc(I18n.t('curation.dr.form.example.note'))}</div>
    </div>`;
}

function strengthFields(asDefault) {
    const base = baseStrength();
    const fields = [];
    if (!asDefault) {
        fields.push({ key: 'strengthFrom', label: I18n.t('curation.dr.form.strength'), type: 'segmented', hint: I18n.t('curation.dr.form.strength.hint'),
            options: [
                { value: 'base', label: base == null ? I18n.t('curation.dr.form.strengthFrom.base.none') : I18n.t('curation.dr.form.strengthFrom.base', base) },
                { value: 'own', label: I18n.t('curation.dr.form.strengthFrom.own') }
            ] });
        fields.push({ key: 'baseNote', type: 'static', visibleWhen: v => v.strengthFrom === 'base', html: baseNote() });
        if (baseOff()) {
            fields.push({ key: 'baseTurnOn', type: 'checkbox', label: I18n.t('curation.dr.form.base.turnOn'), visibleWhen: v => v.strengthFrom === 'base' });
        }
    }
    // 카드 셋(윗줄·바·예시)은 칸이 셋이라 CSS 가 한 덩어리로 붙인다. 기본 강도 창은 고르는 줄이 없어 윗줄이 이름표와 i 를 갖는다.
    fields.push({ key: 'strengthCard', type: 'static', label: asDefault ? I18n.t('curation.dr.form.strength') : undefined,
        hint: asDefault ? I18n.t('curation.dr.form.strength.hint') : undefined, render: v => strengthTopHtml(v, asDefault) });
    fields.push({ key: 'strength', type: 'range', min: 0, max: MASK, step: 1, visibleWhen: v => asDefault || v.strengthFrom === 'own',
        ticks: Array.from({ length: MASK + 1 }, (_, s) => ({ label: String(s), danger: s === MASK })) });
    if (!asDefault && baseMissing()) {
        fields.push({ key: 'baseNew', type: 'range', min: 0, max: MASK, step: 1, visibleWhen: v => v.strengthFrom === 'base',
            ticks: Array.from({ length: MASK + 1 }, (_, s) => ({ label: String(s), danger: s === MASK })) });
    }
    fields.push({ key: 'strengthExample', type: 'static', render: v => exampleHtml(v, asDefault) });
    return fields;
}

function editFields(rule, asDefault) {
    const fields = [];
    if (asDefault) {
        fields.push({ key: 'target', label: I18n.t('curation.dr.form.target'), type: 'static', html: esc(I18n.t('curation.dr.form.target.default')) });
    } else if (rule) {
        // EditDecodingRules 는 규칙을 그 column 으로 겨누고 강도·켬만 바꾼다 — 다른 column 으로 옮기지 못하므로 있는 규칙의 대상은 글로 선다.
        // 숨은 칸이 대상을 쥐어야 check·bodyFrom·Column Profile 이 고른 창과 같이 읽는다.
        fields.push({ key: 'target', label: I18n.t('curation.dr.form.target'), type: 'static',
            html: `<input type="hidden" data-field="target" value="${esc(targetText(rule))}">${targetHtml(rule)}` });
    } else {
        fields.push({ key: 'target', label: I18n.t('curation.dr.form.target'), type: 'static', hint: I18n.t('curation.dr.form.target.hint'),
            render: v => targetButtonHtml('target', v.target, candidates.find(c => c.semanticName === v.target), I18n.t('curation.dr.form.target.pick')) });
    }
    fields.push(...strengthFields(asDefault));
    if (!asDefault) {
        // 다른 사람을 고르는 칸은 없다 — quvi-data 가 저장하는 사람이나 지금의 Operator 만 받는다(Code Mapping 수집과 같다). 지금 사람을
        // 보이고, 내가 아니면 맡는 스위치를 둔다.
        const current = rule && (rule.params || {}).operator;
        if (writesCollection) fields.push({ key: 'operatorShown', label: I18n.t('curation.cm.operator'), type: 'static', hint: I18n.t('curation.dr.form.operator.hint'),
            aside: true, html: rule ? operatorHtml(rule) : esc(myUserId || I18n.t('curation.dr.form.operator.me')) });
        if (writesCollection && rule && current !== myUserId) {
            fields.push({ key: 'takeOver', type: 'checkbox', label: I18n.t('curation.dr.form.operator.takeOver'), aside: true });
        }
        if (writesCollection) fields.push(...scheduleFields().map(f => Object.assign(f, { aside: true })));
    }
    if (writesCollection) {
        fields.push({ key: 'description', label: I18n.t('curation.cm.description'), type: 'textarea', placeholder: I18n.t('curation.dr.form.description.placeholder') });
    } else if (rule && rule.description) {
        fields.push({ key: 'description', label: I18n.t('curation.cm.description'), type: 'static', html: esc(rule.description) });
    }
    return fields;
}

function formValues(rule, asDefault) {
    const params = (rule && rule.params) || {};
    const own = ownStrength(rule);
    const base = baseStrength();
    return Object.assign({
        target: asDefault ? ANY : targetText(rule),
        strengthFrom: !asDefault && own == null ? 'base' : 'own',
        strength: String(own != null ? own : (base != null ? base : FIRST_DEFAULT_STRENGTH)),
        takeOver: false,
        baseNew: FIRST_DEFAULT_STRENGTH,
        baseTurnOn: true,
        description: (rule && rule.description) || ''
    }, scheduleValues(params.schedule));
}

function bodyFrom(v, rule, asDefault) {
    const params = asDefault ? { strength: String(v.strength) }
        : Object.assign(operatorParam(v, rule), { schedule: scheduleOf(v) }, v.strengthFrom === 'base' ? {} : { strength: String(v.strength) });
    return ruleBody({ target: asDefault ? null : targetOfText(v.target, rule), enabled: rule ? rule.enabled !== false : true }, {
        kind: KIND,
        description: (v.description || '').trim() || null,
        params
    });
}

// params 는 통째로 바뀐다 — Operator 를 빼면 지워진다. 새 규칙·맡기는 나를, 아니면 지금 사람을 그대로 싣는다. 내 id 를 모르면
// 빼서 보낸다: 비운 Operator 는 저장하는 사람이 맡는다.
function operatorOf(v, rule) {
    const current = rule && (rule.params || {}).operator;
    return !rule || v.takeOver || !current ? myUserId : current;
}

function operatorParam(v, rule) {
    const operator = operatorOf(v, rule);
    return operator ? { operator } : {};
}

function check(v, rule, asDefault) {
    if (asDefault) return null;
    if (!targetOfText(v.target, rule)) return { error: I18n.t('curation.dr.form.target.required'), field: 'target' };
    if (v.auto && !scheduleOf(v)) return { error: I18n.t('curation.cmd.auto.cronRequired') };
    return null;
}

// quvi-data 의 거절 문장은 토스트로 띄우고 창은 친 값을 든 채 남긴다 — `notified` 가 붙은 오류는 모달이 다시 적지 않는다.
async function write(fn, failureLabel) {
    try {
        return await fn();
    } catch (e) {
        if (!(e && e.notified)) notify(failureLabel + ': ' + (e && e.message ? e.message : e), 'error');
        const silenced = e instanceof Error ? e : new Error(String(e));
        silenced.notified = true;
        throw silenced;
    }
}

// ── 창 안의 Column Profile ──

function draftQuery(src) {
    const t = src.target;
    const parts = [['versionId', scope.readVersionId], ['ruleId', src.ruleId], ['universeSourceId', t.universeSourceId],
        ['dbName', t.dbName], ['schemaName', t.schemaName], ['tableName', t.tableName], ['columnName', t.columnName]];
    return parts.filter(([, v]) => v !== null && v !== undefined && v !== '')
        .map(([k, v]) => k + '=' + encodeURIComponent(v)).join('&');
}

/**
 * 창 오른쪽 열의 Column Profile. 보는 profile 은 칸의 대상·Operator 가 정한다 — 저장된 규칙의 대상 그대로면 그 규칙의 것, 새 규칙이거나
 * 대상을 바꿨으면 아직 저장 전 column 의 것이다(저장 전에도 값을 모아 보고 강도를 정한다). 칸의 몸은 다른 칸이 바뀔 때마다
 * formModal 이 다시 그리므로(render) 상태를 여기 들고, 값 목록만 따로 다시 그린다 — 검색칸까지 다시 그리면 치는 중에 포커스가 빠진다.
 */
function profilePanel(rule) {
    const state = { v: {}, values: undefined, valuesFor: null, query: '', seq: 0, timer: null, busy: false };
    // 저장 전 column 의 줄 — 키는 위치와 Operator. 값은 줄, 못 읽었으면 { loadFailed: true }.
    const drafts = new Map();
    const loading = new Set();
    const group = () => document.querySelector('.modal [data-group="drProfile"]');

    function source(v) {
        const target = !canEdit ? (rule ? rule.target : null) : targetOfText(v.target, rule);
        if (!target) return null;
        const current = rule && (rule.params || {}).operator;
        const operator = canEdit ? operatorOf(v, rule) : current;
        const saved = !!rule && keyOf(rule.target) === keyOf(target) && operator === current;
        return { target, operator, saved, ruleId: rule && operator === current ? rule.id : null, key: keyOf(target) + '|' + operator };
    }

    function summaryOf(src) {
        if (src.saved) return profileOf(rule) || {};
        if (drafts.has(src.key)) return drafts.get(src.key);
        loadDraft(src);
        return undefined;
    }

    async function loadDraft(src) {
        if (loading.has(src.key)) return;
        loading.add(src.key);
        let got;
        try {
            got = await apiGet('/column-profiles/draft?' + draftQuery(src));
        } catch (e) {
            got = { loadFailed: true, message: e && e.message ? e.message : String(e) };
        }
        loading.delete(src.key);
        drafts.set(src.key, got || {});
        paintAll();
    }

    // 창의 칸이 정한 주기 — 읽기만 하는 창에는 칸이 없어 규칙의 것을 읽는다.
    function schedule() {
        return canEdit && writesCollection ? scheduleOf(state.v) : ((rule && rule.params) || {}).schedule;
    }

    function statsHtml(p) {
        const stat = (k, value, small) => `<div class="dr-pp__stat"><div class="dr-pp__stat-k">${esc(I18n.t(k))}</div><div class="dr-pp__stat-v">${value}${
            small ? `<small>${esc(small)}</small>` : ''}</div></div>`;
        return `<div class="dr-pp__stats">${stat('curation.dr.profile.stat.rows', fmt(p.rowCount))}${stat('curation.dr.profile.stat.nulls', fmt(p.nullCount))}${
            stat('curation.dr.profile.stat.distinct', fmt(p.distinctCount))}${
            stat('curation.dr.profile.stat.last', p.lastCollectedAt ? esc(shortTime(p.lastCollectedAt)) : '—', scheduleText(schedule() || 'manual'))}</div>`;
    }

    function stateHtml(p) {
        const count = Number(p.valueCount || 0).toLocaleString();
        const line = (kind, title, sub) => `<div class="dr-pp__state ${kind}"><span class="dr-pp__dot" aria-hidden="true"></span><div>
            <div class="dr-pp__state-t">${esc(title)}</div>${sub ? `<div class="dr-pp__state-d">${esc(sub)}</div>` : ''}</div></div>`;
        if (failed(p)) {
            return line('dr-pp__state--error', I18n.t('curation.dr.profile.state.failed'),
                collected(p) && p.valuesComplete !== false ? I18n.t('curation.dr.profile.state.failedKeeps', count) : I18n.t('curation.dr.collected.notSent'));
        }
        if (p.valuesComplete === false) {
            return line('dr-pp__state--warning', I18n.t('curation.dr.profile.state.partial'), I18n.t('curation.dr.profile.state.partialSub', count, fmt(p.distinctCount)));
        }
        return line('dr-pp__state--success', I18n.t('curation.dr.profile.state.complete', count), I18n.t('curation.dr.profile.state.completeSub'));
    }

    function callout(kind, title, body) {
        return `<div class="alert alert--${kind} alert--compact dr-pp__callout"><div class="alert__content">${
            title ? `<p class="alert__title">${esc(title)}</p>` : ''}<p class="alert__message">${esc(body)}</p></div></div>`;
    }

    function valuesHtml() {
        if (state.values === undefined) return Loading.html();
        if (state.values === null) return Loading.failHtml();
        const items = state.values.items || [];
        if (!items.length) return `<div class="dr-pp__empty-list">${esc(I18n.t('curation.dr.profile.noValues'))}</div>`;
        const max = Math.max(1, ...items.map(i => Number(i.frequency || 0)));
        return items.map(i => {
            const n = Number(i.frequency || 0);
            return `<div class="dr-pp__row"><span class="dr-pp__fill" style="width:${Math.max(3, Math.round(n / max * 100))}%"></span>
                <span class="dr-pp__value">${esc(i.itemValue)}</span><span class="dr-pp__freq">${esc(I18n.t('curation.dr.profile.frequency', n.toLocaleString()))}</span></div>`;
        }).join('');
    }

    function listCountText() {
        if (!state.values) return '';
        const shown = (state.values.items || []).length;
        return I18n.t('curation.dr.profile.list.count', Number(state.values.total || shown).toLocaleString(), shown.toLocaleString());
    }

    function collectButton(label, primary) {
        if (!canCollect) return '';
        return state.busy
            ? `<button type="button" class="button button--xs ${primary ? 'button--primary' : 'button--dark'} button--busy" disabled>${esc(label)}</button>`
            : `<button type="button" class="button button--xs ${primary ? 'button--primary' : 'button--dark'}" data-field-action="collect">${esc(label)}</button>`;
    }

    function metaHtml(src) {
        const operator = (src && src.operator) || '—';
        const text = I18n.t('curation.dr.profile.meta', operator, scheduleText(schedule() || 'manual'));
        const avatar = `<span class="dr-pp__avatar" aria-hidden="true">${esc(String(operator).charAt(0).toUpperCase())}</span>`;
        if (!canEdit || !writesCollection) return `<span class="dr-pp__meta">${avatar}${esc(text)}</span>`;
        return `<button type="button" class="dr-pp__meta dr-pp__meta--button" data-dr-cset-toggle aria-haspopup="dialog"
            title="${esc(I18n.t('curation.dr.cset.title'))}">${avatar}${esc(text)}<span class="dr-pp__gear" aria-hidden="true">⚙</span></button>`;
    }

    function html(v) {
        state.v = v || {};
        const src = source(state.v);
        const head = button => `<div class="dr-pp__head"><span class="dr-pp__title">${esc(I18n.t('curation.dr.profile.title'))}</span>${
            src ? metaHtml(src) : ''}${button || ''}</div>`;
        if (!src) {
            return `<div class="dr-pp">${head()}<div class="dr-pp__empty"><div class="dr-pp__empty-t">${esc(I18n.t('curation.dr.profile.pickFirst.title'))}</div>${
                esc(I18n.t('curation.dr.profile.pickFirst.body'))}</div></div>`;
        }
        const p = summaryOf(src);
        if (p === undefined) return `<div class="dr-pp">${head()}<div class="dr-pp__empty">${Loading.html()}</div></div>`;
        if (p.loadFailed) return `<div class="dr-pp">${head()}${callout('error', '', I18n.t('curation.dr.profilesFailed') + ': ' + p.message)}</div>`;
        const unmapped = src.saved && p.resolved === false ? callout('warning', '', I18n.t('curation.dr.target.unmapped.title')) : '';
        if (!collected(p) && !failed(p)) {
            return `<div class="dr-pp">${head()}${unmapped}<div class="dr-pp__empty"><div class="dr-pp__empty-t">${esc(I18n.t('curation.dr.profile.none.title'))}</div>${
                esc(I18n.t('curation.dr.profile.none.body'))}<div class="dr-pp__empty-act">${collectButton(I18n.t('curation.dr.profile.collect'), true)}</div></div></div>`;
        }
        const extra = failed(p) ? callout('error', I18n.t('curation.dr.profile.failed.title', p.lastCollectedAt ? shortTime(p.lastCollectedAt) : '—'), p.lastCollectionMessage || '')
            : p.valuesComplete === false ? callout('warning', I18n.t('curation.dr.profile.partial.title'), I18n.t('curation.dr.profile.partial.body', VALUE_CAP.toLocaleString()))
            : '';
        // 값 목록은 그 profile 이 바뀌면 다시 읽는다 — 그리기가 끝난 뒤에.
        if (collected(p) && state.valuesFor !== p.profileId) {
            state.valuesFor = p.profileId;
            state.values = undefined;
            setTimeout(loadValues, 0);
        }
        const values = collected(p) ? `<div class="dr-pp__values">
            <input type="search" class="settings-input" data-profile-search value="${esc(state.query)}"
                   placeholder="${esc(I18n.t('curation.dr.profile.search'))}" aria-label="${esc(I18n.t('curation.dr.profile.search'))}">
            <div class="dr-pp__list"><div class="dr-pp__list-head"><span>${esc(I18n.t('curation.dr.profile.list.head'))}</span><span data-profile-count>${esc(listCountText())}</span></div>
            <div class="dr-pp__list-body" data-profile-values>${valuesHtml()}</div></div></div>` : '';
        return `<div class="dr-pp">${head(collectButton(I18n.t('curation.dr.profile.recollect'), false))}${unmapped}
            <div class="dr-pp__card">${stateHtml(p)}${collected(p) ? statsHtml(p) : ''}</div>${extra}${values}</div>`;
    }

    function paintValues() {
        const node = group();
        if (!node) return;
        const list = node.querySelector('[data-profile-values]');
        if (list) list.innerHTML = valuesHtml();
        const count = node.querySelector('[data-profile-count]');
        if (count) count.textContent = listCountText();
    }

    function paintAll() {
        const node = group() && group().querySelector('[data-static-body]');
        if (node) node.innerHTML = html(state.v);
    }

    async function loadValues() {
        const profileId = state.valuesFor;
        if (profileId == null) return;
        const mine = ++state.seq;
        const q = state.query.trim();
        let page;
        try {
            page = await apiGet('/column-profiles/' + encodeURIComponent(profileId) + '/values?page=0&size=' + PROFILE_VALUE_PAGE
                + (q ? '&query=' + encodeURIComponent(q) : ''));
        } catch (e) {
            page = null;
            notify(I18n.t('curation.dr.profile.valuesFailed') + ': ' + (e && e.message ? e.message : e), 'error');
        }
        if (mine !== state.seq) return;
        state.values = page || null;
        paintValues();
    }

    async function collect() {
        const src = source(state.v);
        if (!src) return;
        state.busy = true;
        paintAll();
        const updated = await guard(() => src.saved
            ? apiPost('/column-profiles/collect?ruleId=' + encodeURIComponent(rule.id), {})
            : apiPost('/column-profiles/draft/collect?' + draftQuery({ target: {}, ruleId: src.ruleId }), src.target),
            I18n.t('curation.dr.profile.collect.failed'));
        state.busy = false;
        if (updated) {
            if (src.saved) profiles.set(String(rule.id), updated);
            else drafts.set(src.key, updated);
            notify(failed(updated) ? I18n.t('curation.dr.profile.collect.failedResult') : I18n.t('curation.dr.profile.collect.done'),
                failed(updated) ? 'warning' : 'success');
        }
        state.valuesFor = null;
        paintAll();
    }

    // 창이 붙은 뒤에 부른다. 검색칸은 값이 아니라 보기를 좁히는 칸이라 저장(Enter)·다시 그리기(change)에 끼지 않는다.
    function wire() {
        const node = group();
        if (!node) return;
        node.addEventListener('keydown', ev => {
            if (ev.target.matches('[data-profile-search]') && ev.key === 'Enter') ev.preventDefault();
        });
        node.addEventListener('change', ev => {
            if (ev.target.matches('[data-profile-search]')) ev.stopPropagation();
        });
        node.addEventListener('input', ev => {
            if (!ev.target.matches('[data-profile-search]')) return;
            ev.stopPropagation();
            state.query = ev.target.value;
            clearTimeout(state.timer);
            state.timer = setTimeout(loadValues, 300);
        });
    }

    const field = { key: 'drProfile', type: 'static', aside: true, render: v => html(v),
        actions: [{ id: 'collect', inline: true, run: collect }] };
    return { field, wire };
}

function fmt(n) {
    return n == null ? '—' : Number(n).toLocaleString();
}

// 수집 설정 창 — 칸은 폼의 칸 그대로 옮겨 담는다(formModal 이 값을 읽고 보이기를 정하는 것은 overlay 안이면 어디든 같다).
function mountCollectSettings(overlay) {
    const aside = overlay.querySelector('.modal__aside');
    if (!aside) return;
    const pop = document.createElement('div');
    pop.className = 'dr-cset';
    pop.hidden = true;
    pop.setAttribute('role', 'dialog');
    pop.setAttribute('aria-label', I18n.t('curation.dr.cset.title'));
    pop.innerHTML = `<div class="dr-cset__title">${esc(I18n.t('curation.dr.cset.title'))}</div>`;
    COLLECT_KEYS.forEach(k => {
        const g = overlay.querySelector(`[data-group="${k}"]`);
        if (g) pop.appendChild(g);
    });
    aside.appendChild(pop);
    const setOpen = open => {
        pop.hidden = !open;
        overlay.querySelectorAll('[data-dr-cset-toggle]').forEach(b => b.setAttribute('aria-expanded', String(open)));
    };
    overlay.addEventListener('click', ev => {
        if (ev.target.closest('[data-dr-cset-toggle]')) setOpen(pop.hidden);
    });
    overlay.addEventListener('mousedown', ev => {
        if (!pop.hidden && !pop.contains(ev.target) && !ev.target.closest('[data-dr-cset-toggle]')) setOpen(false);
    });
    pop.addEventListener('keydown', ev => {
        if (ev.key !== 'Escape') return;
        ev.preventDefault();
        ev.stopPropagation();
        setOpen(false);
    });
}

// 규칙 종류는 지금 하나뿐이라 고르는 칸 대신 제목 옆 칩으로 선다. 종류가 늘면 고르는 칸으로 되돌린다.
function addKindChip(overlay) {
    const title = overlay.querySelector('.modal__title');
    if (!title) return;
    title.insertAdjacentHTML('afterend', `<span class="dr-kind"><span class="pill pill--blue">${esc(I18n.t('curation.dr.form.kind.value'))}</span>${
        infoTip(I18n.t('curation.dr.form.kind.summary') + ' ' + I18n.t('curation.dr.form.kind.site') + ' ' + I18n.t('curation.dr.form.kind.hint'))}</span>`);
}

function wireStrength(overlay, asDefault) {
    // 바를 끄는 동안(input)에도 카드와 예시가 따라온다 — 놓을 때(change)만 다시 그리면 숫자와 뜻이 어긋나 보인다.
    overlay.addEventListener('input', ev => {
        if (!ev.target.matches('[data-field="strength"], [data-field="baseNew"]')) return;
        const seg = overlay.querySelector('[data-field="strengthFrom"]');
        const read = key => { const n = overlay.querySelector(`[data-field="${key}"]`); return n ? (n.type === 'checkbox' ? n.checked : n.value) : undefined; };
        const v = { strength: read('strength'), baseNew: read('baseNew'), baseTurnOn: read('baseTurnOn'), strengthFrom: seg ? seg.getAttribute('data-value') : 'own' };
        const top = overlay.querySelector('[data-group="strengthCard"] [data-static-body]');
        const ex = overlay.querySelector('[data-group="strengthExample"] [data-static-body]');
        if (top) top.innerHTML = strengthTopHtml(v, asDefault);
        if (ex) ex.innerHTML = exampleHtml(v, asDefault);
    });
}

// 기본을 따르는데 기본 강도가 없으면 먼저 만들고, 꺼져 있으면 켠다. 규칙 저장이 뒤에서 실패해도 기본 강도는 남는다 — 그 자체로
// 맞는 규칙이고, 다시 저장할 때는 있는 것을 따른다. 그래서 쓴 뒤에는 규칙을 다시 읽는다.
async function ensureBase(v, asDefault) {
    if (asDefault || v.strengthFrom !== 'base') return;
    // 앞선 저장이 쓴 뒤 읽지 못했으면 기본 강도가 있는지 모른다 — 없다고 보고 또 만들지 않는다.
    if (loadFailed) await reread();
    const def = defaultRule();
    if (baseMissing() && !def) {
        await write(() => apiPost('/decoding-rules' + versionQs(scope),
            ruleBody({ target: null, enabled: true }, { params: { strength: String(v.baseNew) } })), I18n.t('curation.dr.form.base.failed'));
    } else if (baseMissing()) {
        await write(() => apiPost('/decoding-rules/' + encodeURIComponent(def.id),
            ruleBody(def, { enabled: true, params: Object.assign({}, def.params || {}, { strength: String(v.baseNew) }) })), I18n.t('curation.dr.form.base.failed'));
    } else if (baseOff() && v.baseTurnOn) {
        await write(() => apiPost('/decoding-rules/' + encodeURIComponent(def.id), ruleBody(def, { enabled: true })), I18n.t('curation.dr.form.base.failed'));
    } else {
        return;
    }
    await reread();
}

async function reread() {
    // main 위의 쓰기는 Branch 를 파며 목록을 이미 읽고 있다 — 쓰기 전의 그 답이 나중에 와서 덮지 않게 먼저 끝낸다.
    if (adopting) await adopting.done;
    await load();
    if (!loadFailed) return;
    // 까닭은 load 가 알렸다.
    const err = new Error(I18n.t('curation.dr.loadFailed'));
    err.notified = true;
    throw err;
}

// 규칙 자신의 쓰기 — 이 창이 있는 규칙에서 바꾸는 것은 강도뿐이고, 바뀐 것이 없는 수정은 EditDecodingRules 가 거절하므로 보내지 않는다.
async function saveRule(v, rule, asDefault) {
    const body = bodyFrom(v, rule, asDefault);
    if (rule && ownStrength(body) === ownStrength(rule)) return;
    await write(() => rule
        ? apiPost('/decoding-rules/' + encodeURIComponent(rule.id), body)
        : apiPost('/decoding-rules' + versionQs(scope), body), I18n.t('curation.dr.form.save.failed'));
}

async function openRule(rule, { asDefault = isDefault(rule) } = {}) {
    const title = !canEdit ? I18n.t('curation.dr.form.title.view')
        : asDefault ? I18n.t('curation.dr.form.title.default')
        : rule ? I18n.t('curation.dr.form.title.edit') : I18n.t('curation.dr.form.title.new');
    const fields = canEdit ? editFields(rule, asDefault) : readOnlyFields(rule);
    // column 규칙은 창 오른쪽에 그 column 의 Column Profile 이 선다 — 새 규칙도 대상을 고르면 저장 전에 모아 본다.
    const panel = !asDefault && (canEdit || rule) ? profilePanel(rule) : null;
    if (panel) fields.unshift(panel.field);
    let deleted = false;
    const taken = new Set(rules.filter(r => r !== rule).map(r => keyOf(r.target)));
    const pending = formModal({
        title,
        fields,
        formClass: 'dr-form',
        aside: panel ? { fields: true } : undefined,
        values: canEdit ? formValues(rule, asDefault) : {},
        submitLabel: canEdit ? I18n.t('ops.save') : I18n.t('ops.close'),
        check: canEdit ? v => check(v, rule, asDefault) : undefined,
        save: canEdit ? async v => {
            await ensureBase(v, asDefault);
            // 판 Branch 의 같은 규칙은 id 가 다르다 — 다시 읽은 목록의 것으로 바꿔 쥔다.
            if (rule) rule = rules.find(r => r.targetKey === rule.targetKey) || rule;
            await saveRule(v, rule, asDefault);
        } : undefined,
        extraActions: canEdit && rule ? [{
            id: 'delete', label: I18n.t('ops.delete'), danger: true,
            run: async () => {
                const name = ruleName(rule);
                if (!await confirmAction(I18n.t(!onMain() ? 'curation.dr.delete.confirm' : 'curation.dr.delete.confirmNewBranch', name), { danger: true, confirmLabel: I18n.t('ops.delete') })) return null;
                const done = await guard(() => apiPost('/decoding-rules/' + encodeURIComponent(rule.id) + '/delete', {}),
                    I18n.t('curation.dr.delete.failed'));
                if (done === undefined) return null;
                deleted = true;
                return { close: true };
            }
        }] : undefined
    });
    // formModal 은 창을 동기로 붙인다 — 붙은 창에 고르기·설정 창·검색을 건다.
    const overlays = document.querySelectorAll('.modal');
    const overlay = overlays[overlays.length - 1];
    addKindChip(overlay);
    if (panel) {
        overlay.querySelector('.modal__container').classList.add('dr-modal');
        panel.wire();
    }
    if (canEdit) wireStrength(overlay, asDefault);
    if (canEdit && !asDefault) {
        if (writesCollection) mountCollectSettings(overlay);
        if (!rule) mountTargetPicker(overlay, { fieldKey: 'target', candidates, isTaken: c => taken.has(keyOf(c.target)) });
    }
    const saved = await pending;
    if (deleted) {
        notify(I18n.t('curation.dr.delete.done'), 'success');
        await load();
        return;
    }
    if (!saved || !canEdit) return;
    notify(I18n.t('curation.dr.form.save.done'), 'success');
    await load();
}

// ── 시작 ──

function setFilter(next) {
    filter = next;
    setQuery({ status: filter });
    render();
}

let mounted = false;

/** SQL_AGENT 의 Decoding Rule 안쪽 탭을 처음 열 때 한 번 만들고, 다시 열 때는 목록을 다시 읽는다 — 그 사이 Version 이나 규칙이 바뀌었을 수 있다. */
export async function mountDecodingRules() {
    // 앱의 Agent 화면은 다시 열릴 때 문서를 다시 읽지 않는다 — web_quvi 가 page 를 새로 열며 다시 정하던 Version 을 여기서 다시 정한다.
    if (mounted) {
        scope = await resolveScope();
        el('drMainNotice').hidden = !onMain() || !canEdit;
        return load();
    }
    mounted = true;
    Loading.into(el('drEmpty'));
    el('drCreate').hidden = !canEdit;
    const initial = new URLSearchParams(frameLocation.search).get('status') || '';
    filter = ['notSent', 'off', 'failed', 'partial'].includes(initial) ? initial : '';
    el('drFilter').addEventListener('click', ev => {
        const option = ev.target.closest('[data-filter]');
        if (option) setFilter(option.getAttribute('data-filter'));
    });
    el('drRefresh').addEventListener('click', load);
    el('drCreate').addEventListener('click', () => openRule(null, { asDefault: false }));
    el('drBody').addEventListener('click', ev => {
        const open = ev.target.closest('[data-open]');
        if (open) {
            const rule = rules.find(r => String(r.id) === open.getAttribute('data-open'));
            if (rule) openRule(rule);
            return;
        }
        if (ev.target.closest('[data-create-default]')) openRule(null, { asDefault: true });
    });
    el('drBody').addEventListener('change', ev => {
        if (ev.target.matches('[data-toggle]')) toggle(ev.target);
    });
    scope = await resolveScope();
    el('drMainNotice').hidden = !onMain() || !canEdit;
    await load();
}

/** 판을 떠날 때 — 판의 거르기를 주소에서 걷는다(Decision Training 판도 `status` 를 쓴다). */
export function leaveDecodingRules() {
    setQuery({ status: null });
}
