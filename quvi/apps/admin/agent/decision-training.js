/**
 * Decision Training — 판정 Node 의 Decision Head 안쪽 탭(Agent By node)에 서는 판. Training Set(판정 입력과 사람이 고른 답) ·
 * Training Run(학습과 held-out 측정) · Decision Head(만든 head 와 이 Version 의 사용). 어느 Node 인지는 Agent 의 Node 탭이 정하고
 * {@link mountDecisionTraining} 으로 건넨다.
 *
 * 읽기만 하는 판이다 — Training Example·Training Run·Decision Head 의 쓰기는 operator tool 이 한다. 여기에 쓰기 손잡이를 다시 두지 않는다.
 * 참고 칸은 Trace 에서 가져올 때 Node 가 생성한 판정이고 답이 아니다.
 */
import { guard, el, esc, clipCell, formModal, textModal, listModal, setQuery, infoTip, personNameHtml, instantOf } from '../shared/ops-common.js';
import { apiGet } from '../core/agent-api.js';
import { bindTabs } from '../shared/bind-tabs.js';
import { frameLocation } from '../core/frame-history.js';
import { shortTime } from '../shared/schedule-form.js';
import { resolveScope, moveScope } from './agent-scope.js';
import { linkingSections, nodeKey } from './decision-linking.js';
import { onFork } from '../core/branch-write.js';
import { pageBar } from '../shared/paged-list.js';

const BASE = '/decision-training';
const SIZE = 50;
const POLL_MS = 3000;
const HASH_SHOWN = 8;
// quvi-data 가 Node 의 선택지·입력 칸을 못 준 때의 자리 — 처음 판정한 Node(LABEL_REVIEW)의 것이다.
const FALLBACK_CHOICES = ['asis', 'reword', 'hold'];
const FALLBACK_FIELDS = ['column', 'label', 'question', 'columns', 'sql', 'semanticReferences'];
// 분류 칩 — 답은 성패가 아니라 무엇을 고른 것인가다.
const ANSWER_PILL = { asis: 'blue', reword: 'amber', hold: 'purple',
    not_analysis: 'neutral', analysis: 'indigo',
    true: 'green', false: 'neutral' };
// 판정 입력 칸의 이름과 그리는 모양 — 짧은 값은 한 줄, prompt 에 실리는 모양 그대로인 긴 값은 block 이다.
const FIELD_LABEL = {
    column: 'decision_training.set.col.column', label: 'decision_training.set.col.label',
    question: 'decision_training.set.col.question', columns: 'decision_training.edit.columns',
    sql: 'decision_training.edit.sql', semanticReferences: 'decision_training.edit.semanticReferences',
    earlierQuestions: 'decision_training.edit.earlierQuestions', earlierAnswer: 'decision_training.edit.earlierAnswer',
    table: 'decision_training.set.col.table', expression: 'decision_training.set.col.expression',
    description: 'decision_training.edit.description'
};
// 이름만으로는 무엇이 실리는지 모르는 맥락 칸의 i
const FIELD_HELP = { earlierAnswer: 'decision_training.edit.earlierAnswer.help' };
const SHORT_FIELDS = ['column', 'label', 'table', 'expression'];
const SOURCE_PILL = { TRACE: 'indigo', MANUAL: 'neutral', SAMPLE: 'purple', TESTCASE: 'blue' };
const RUN_BADGE = { RUNNING: 'warning', DONE: 'success', FAILED: 'error' };
const STATUSES = ['USED', 'EXCLUDED'];
// 답이 없는 예제를 거르는 값 — quvi-data 가 "답 없음" 으로 받는다.
const NONE = 'none';

const root = el('decision-training-content');

let nodes = [];
let nodeType = null;
let scope = { versionId: null, branchName: null, readVersionId: null };
let tabs = null;
let activeTab = null;
// Agent 화면이 건네는 것 — 이 Version 의 Agent 에서 Node 가 켜졌는가.
let hooks = { isNodeOn: () => true };
let mounted = false;

const set = { status: '', answer: '', page: 0, items: [], total: 0, distribution: null, failed: false, seq: 0 };
let setPager = null;
const runList = { items: [], failed: false, seq: 0, timer: null };

// ── 표시 ──

function muted(text) {
    return `<span class="dt-muted">${esc(text)}</span>`;
}

function dash() {
    return muted(I18n.t('decision_training.dash'));
}

function currentNode() {
    return nodes.find(n => n.nodeType === nodeType) || null;
}

function choices() {
    const node = currentNode();
    const list = node && Array.isArray(node.choices) ? node.choices.map(c => c.meaning).filter(Boolean) : [];
    return list.length ? list : FALLBACK_CHOICES;
}

function fields() {
    const node = currentNode();
    return node && Array.isArray(node.fields) && node.fields.length ? node.fields : FALLBACK_FIELDS;
}

// 결과 column 하나마다 판정하는 Node 만 column·label 칸을 갖는다
function hasColumn() {
    return fields().includes('column');
}

function fieldLabel(key) {
    return FIELD_LABEL[key] ? I18n.t(nodeText(FIELD_LABEL[key])) : key;
}

function nodeText(key) {
    return nodeKey(key, nodeType);
}

function answerLabel(answer) {
    if (!answer) return I18n.t('decision_training.answer.none');
    return I18n.has('decision_training.answer.' + answer) ? I18n.t('decision_training.answer.' + answer) : String(answer);
}

function answerPill(answer) {
    if (!answer) return dash();
    return `<span class="pill pill--${ANSWER_PILL[answer] || 'neutral'}">${esc(answerLabel(answer))}</span>`;
}

function answerOptions() {
    return choices().map(a => ({ value: a, label: answerLabel(a) }));
}

function sourcePill(source) {
    const known = SOURCE_PILL[source];
    return known ? `<span class="pill pill--${known}" translate="no">${esc(I18n.t('decision_training.set.source.' + source))}</span>` : esc(source || '');
}

function statusBadge(status) {
    if (status === 'EXCLUDED') return `<span class="status-badge status-badge--neutral">${esc(I18n.t('decision_training.set.status.EXCLUDED'))}</span>`;
    return `<span class="status-badge status-badge--success">${esc(I18n.t('decision_training.set.status.USED'))}</span>`;
}

function runBadge(status) {
    const kind = RUN_BADGE[status] || 'neutral';
    const label = RUN_BADGE[status] ? I18n.t('decision_training.run.status.' + status) : String(status || '');
    return `<span class="status-badge status-badge--${kind}">${esc(label)}</span>`;
}

/** 0~1 의 비율도, 0~100 의 백분율도 받는다 — 소수 한 자리까지. */
function percent(value) {
    if (value === null || value === undefined || value === '' || isNaN(Number(value))) return null;
    const n = Number(value);
    const pct = n <= 1 ? n * 100 : n;
    return I18n.t('decision_training.percent', String(Math.round(pct * 10) / 10));
}

function percentCell(value) {
    const text = percent(value);
    return text === null ? dash() : esc(text);
}

function hashCell(hash) {
    if (!hash) return dash();
    return `<code class="code-preview code-preview--inline" title="${esc(hash)}">${esc(String(hash).slice(0, HASH_SHOWN))}</code>`;
}

function timeCell(value) {
    return value ? `<span class="dt-time">${esc(shortTime(value))}</span>` : dash();
}

/** 판정 입력의 긴 칸(결과 column 목록·SQL·Semantic Layer 참조)은 prompt 에 실리는 글이다 — 글이 아니면 JSON 으로 보인다. */
function asText(value) {
    if (value === null || value === undefined) return '';
    return typeof value === 'string' ? value : JSON.stringify(value, null, 2);
}

function block(value) {
    const text = asText(value);
    return text.trim() ? `<pre class="code-preview code-preview--block">${esc(text)}</pre>` : muted(I18n.t('decision_training.edit.empty'));
}

function inputOf(example) {
    return (example && example.input) || {};
}

// ── 머리 줄 ──

function versionName() {
    return scope.branchName || I18n.t('decision_training.scope.main');
}

// 학습·head 는 지금 보는 Version 의 모델과 prompt 를 좌표로 한다 — main 위에서는 main 의 id 를 싣는다.
/** 맞는지(fits)를 지금 고른 Version 에 대어 돌려받게 한다 — 빼면 main 에 대어 본다. */
function versionQs() {
    return versionId() ? '?versionId=' + encodeURIComponent(versionId()) : '';
}

function versionId() {
    return scope.versionId || scope.readVersionId || null;
}

function renderScope() {
    el('dtScope').textContent = I18n.t('decision_training.scope', versionName());
}

const nodeOn = type => !type || hooks.isNodeOn(type);

/** 판정 Node 의 선택지·입력 칸 — 어느 Node 를 보일지는 Agent 가 정한다. quvi-data 가 Decision Training 을 모르는 Node 면 판을 비운다. */
async function loadNodes(wanted) {
    const list = await guard(() => apiGet(BASE + '/nodes'), I18n.t('decision_training.node.loadFailed'));
    nodes = Array.isArray(list) ? list : [];
    nodeType = nodes.some(n => n.nodeType === wanted) ? wanted : null;
    el('dtNoNodeText').textContent = list === undefined ? I18n.t('decision_training.node.loadFailed') : I18n.t('decision_training.node.none');
    el('dtNoNode').hidden = !!nodeType;
    renderAnswerFilter();
}

/** 이 Version 의 Agent 에 없는 Node 는 예제와 head 를 읽을 수는 있어도 Training Run 은 시작하지 못한다 — quvi-data 가 거절하는 것을 미리 말한다. */
function renderNodeState() {
    const off = !nodeOn(nodeType);
    el('dtNodeOff').hidden = !off;
    if (off) el('dtNodeOffText').textContent = I18n.t('decision_training.node.offNotice', nodeType);
}

function chooseNode(value) {
    nodeType = nodes.some(n => n.nodeType === value) ? value : null;
    el('dtNoNode').hidden = !!nodeType;
    set.page = 0;
    renderAnswerFilter();
    writeSetAddress();
    renderNodeState();
    return loadTab(activeTab);
}

function renderAnswerFilter() {
    const select = el('dtAnswer');
    const options = [{ value: '', label: I18n.t('decision_training.set.filter.answer.all') }, ...answerOptions(), { value: NONE, label: I18n.t('decision_training.answer.none') }];
    select.innerHTML = options.map(o => `<option value="${esc(o.value)}">${esc(o.label)}</option>`).join('');
    select.value = options.some(o => o.value === set.answer) ? set.answer : '';
    set.answer = select.value;
}

// ── Training Set ──

async function loadSet() {
    if (!nodeType) return renderSet();
    const mine = ++set.seq;
    const qs = new URLSearchParams({ nodeType, page: String(set.page), size: String(SIZE) });
    if (set.status) qs.set('status', set.status);
    if (set.answer) qs.set('answer', set.answer);
    if (versionId()) qs.set('versionId', versionId());
    const data = await guard(() => apiGet(BASE + '/examples?' + qs), I18n.t('decision_training.set.loadFailed'));
    if (mine !== set.seq) return;
    set.failed = data === undefined;
    set.items = (data && Array.isArray(data.items)) ? data.items : [];
    set.total = (data && data.total) || 0;
    set.distribution = (data && data.distribution) || null;
    if (setPager.settle(Math.ceil(set.total / SIZE))) {
        writeSetAddress();
        return loadSet();
    }
    renderSet();
}

function writeSetAddress() {
    setQuery({ status: set.status, answer: set.answer, page: set.page || null });
}

function renderDistribution() {
    const d = set.distribution;
    if (!d || set.failed) return '';
    return [...choices(), NONE].map(a => {
        const count = Number(d[a] || 0).toLocaleString();
        const color = a === NONE ? 'neutral' : (ANSWER_PILL[a] || 'neutral');
        return `<span class="pill pill--${color} pill--rounded">${esc(answerLabel(a === NONE ? null : a))} <strong>${esc(count)}</strong></span>`;
    }).join('');
}

// 후보 여럿을 한 prompt 로 판정하는 Node(Linking) — Training Set 을 turn(또는 Eval Case)마다 묶어 보인다
function groupsByTurn() {
    return fields().includes('table') || fields().includes('expression');
}

/** 이어진 같은 turn 의 예제를 한 묶음으로 — turn 이 없는 예제는 저마다 한 묶음이다. 목록은 최근 것부터라 한 turn 의 예제가 이어 선다. */
function turnGroups(items) {
    const groups = [];
    items.forEach(example => {
        const last = groups[groups.length - 1];
        if (example.sourceWorkflowId && last && last.workflowId === example.sourceWorkflowId) last.items.push(example);
        else groups.push({ workflowId: example.sourceWorkflowId || null, items: [example] });
    });
    return groups;
}

function visibleColumns() {
    return [...root.querySelectorAll('#dtPanel-set thead th')].filter(th => !th.hidden).length;
}

function turnRowHtml(group) {
    const first = group.items[0];
    const question = inputOf(first).question || '';
    const counts = {};
    group.items.forEach(x => { const a = x.answer || NONE; counts[a] = (counts[a] || 0) + 1; });
    const tally = [...choices(), NONE].filter(a => counts[a]).map(a => `<span class="pill pill--${a === NONE ? 'neutral' : (ANSWER_PILL[a] || 'neutral')} pill--rounded">${
        esc(answerLabel(a === NONE ? null : a))} <strong>${esc(counts[a])}</strong></span>`).join(' ');
    return `<tr class="dt-turn">
        <td colspan="${visibleColumns()}"><div class="dt-turn__head"><strong class="dt-turn__question">${clipCell(question)}</strong>
            <span class="dt-muted">${esc(I18n.t('decision_training.group.candidates', group.items.length))}</span>${tally}${sourcePill(first.source)}
            ${timeCell(first.updatedAt || first.createdAt)}</div></td>
    </tr>`;
}

function setBodyHtml(items) {
    if (!groupsByTurn()) return items.map(x => setRowHtml(x)).join('');
    return turnGroups(items).map(g => g.workflowId && g.items.length > 1
        ? turnRowHtml(g) + g.items.map(x => setRowHtml(x, true)).join('')
        : g.items.map(x => setRowHtml(x)).join('')).join('');
}

/** @param inTurn 위 묶음 줄이 질문을 보이는 후보 줄 — 질문을 되풀이하지 않는다 */
/** @param inTurn 위 묶음 줄이 질문을 보이는 후보 줄 — 질문을 되풀이하지 않는다 */
function setRowHtml(example, inTurn = false) {
    const input = inputOf(example);
    const id = String(example.id);
    return `<tr data-id="${esc(id)}"${inTurn ? ' class="dt-turn__item"' : ''}>
        ${hasColumn() ? `<td><code class="code-preview code-preview--inline">${esc(input.column || '')}</code></td>
        <td class="cell-wrap cell-wrap--min">${clipCell(input.label || '')}</td>` : ''}
        ${fields().includes('table') ? `<td${inTurn ? ' class="dt-turn__table"' : ''}><code class="code-preview code-preview--inline">${esc(input.table || '')}</code></td>` : ''}
        ${fields().includes('expression') ? `<td${inTurn ? ' class="dt-turn__table"' : ''}><code class="code-preview code-preview--inline">${esc(input.expression || '')}</code></td>` : ''}
        <td class="cell-wrap cell-wrap--min cell-fill">${inTurn ? '' : clipCell(input.question || '')}</td>
        <td>${answerPill(example.answer)}</td>
        <td>${example.reference ? referenceHtml(example) : dash()}</td>
        <td>${sourcePill(example.source)}</td>
        <td>${statusBadge(example.status)}</td>
        <td>${timeCell(example.updatedAt || example.createdAt)}</td>
        <td class="admin-table__actions"><button type="button" class="button button--xs button--dark" data-open="${esc(id)}">${
            esc(I18n.t('decision_training.set.view'))}</button></td>
    </tr>`;
}

function renderSet() {
    root.querySelectorAll('[data-node-field]').forEach(th => { th.hidden = !fields().includes(th.getAttribute('data-node-field')); });
    el('dtSetTotal').textContent = set.failed ? '—' : String(set.total);
    el('dtDistribution').innerHTML = renderDistribution();
    root.querySelectorAll('#dtStatus [data-status]').forEach(b => {
        const on = b.getAttribute('data-status') === set.status;
        b.classList.toggle('segmented__option--active', on);
        b.setAttribute('aria-checked', String(on));
    });
    const empty = el('dtSetEmpty');
    empty.hidden = set.items.length > 0;
    empty.textContent = set.failed ? I18n.t('decision_training.set.loadFailed')
        : !nodeType ? I18n.t('decision_training.node.none')
        : (set.status || set.answer) ? I18n.t('decision_training.set.emptyFiltered')
        : I18n.t('decision_training.set.emptyReadOnly');
    el('dtSetBody').innerHTML = setBodyHtml(set.items);
}

// 판정할 대상 — 답 고르기 제목 아래 제 판에 먼저 선다. 나머지 입력은 그 판정의 맥락이라 판 아래로 내려간다(SQL 을 지나 스크롤해야 답에 닿지 않게)
function subjectKeys() {
    const keys = hasColumn() ? ['column', 'label'] : ['question', 'earlierQuestions', 'table', 'expression'];
    return fields().filter(k => keys.includes(k));
}

function emptyText() {
    return muted(I18n.t('decision_training.edit.empty'));
}

function subjectItem(key, valueHtml, help, tagHtml) {
    const label = `<span class="dt-subject__label">${esc(fieldLabel(key))}</span>`;
    return `<div class="dt-subject__item">${help ? `<span class="info-tip-head">${label}${infoTip(help)}${tagHtml || ''}</span>` : label}${valueHtml}</div>`;
}

function earlierQuestionsHtml(value) {
    const lines = asText(value).split('\n').map(l => l.replace(/^\s*[-·•]\s*/, '').trim()).filter(Boolean);
    return lines.length ? `<ul class="dt-subject__list">${lines.map(l => `<li>${clipCell(l)}</li>`).join('')}</ul>` : emptyText();
}

// 앞 교환이 붙지 않는 ANALYSIS_INTENT 예제(사람이 쓴 것·Eval Case·head 가 판정하지 않은 turn)는 질문만으로 학습한다. 입력에 앞선 질문이 있어도 사람이 답을 고르는 참고일 뿐이다
function earlierQuestionsTag() {
    return `<span class="pill pill--neutral dt-subject__tag">${esc(I18n.t('decision_training.edit.earlierQuestions.untrained'))}</span>`;
}

function earlierQuestionsUntrained(input, example) {
    return !!example && example.nodeType === 'ANALYSIS_INTENT' && example.source !== 'SAMPLE' && !!asText(input.earlierQuestions).trim();
}

// 운영 표본과 가져온 Trace 예제는 Training Run 이 질문 앞에 붙이는 앞 교환을 서버가 따로 준다. 질문 뒤의 답은 그때 Decision Head 가 고른 것이고, 예제에 답을 고르기 전에는 가려 온다
function earlierExchangesHtml(example) {
    const rows = example.earlierExchanges;
    if (!rows.length) return emptyText();
    const list = rows.map(r => {
        const picked = r.answer
            ? ' ' + muted('· ' + I18n.t('decision_training.edit.earlierQuestions.picked', answerLabel(r.answer))) : '';
        const text = r.question ? clipCell(r.question) : dash();
        const question = r.question && r.workflowId
            ? `<a class="link-button" href="/admin/trace/workflows/${encodeURIComponent(r.workflowId)}" target="_blank" rel="noopener" title="${esc(I18n.t('decision_training.edit.earlierQuestions.openTrace'))}">${text}</a>`
            : text;
        return `<li>${question}${picked}</li>`;
    }).join('');
    return `<ul class="dt-subject__list">${list}</ul>${example.referenceHidden
        ? muted(I18n.t('decision_training.edit.earlierQuestions.hidden')) : ''}`;
}

function showsEarlierExchanges(example) {
    return example.nodeType === 'ANALYSIS_INTENT' && (example.source === 'SAMPLE' || example.source === 'TRACE');
}

function subjectHtml(input, example) {
    const keys = subjectKeys();
    if (hasColumn()) {
        // 판정하는 것은 라벨이라 column 보다 굵다.
        // 이름 줄과 값 줄을 따로 세운다 — 두 값이 한 줄(같은 크기·같은 기준선)에 서야 「이 column 에 이 라벨」로 읽힌다
        const label = key => `<span class="dt-subject__label">${esc(fieldLabel(key))}</span>`;
        const value = (key, cls) => input[key] ? `<span class="${cls}">${esc(input[key])}</span>` : emptyText();
        return `<div class="dt-subject__pair">${label('column')}<span></span>${label('label')}${
            value('column', 'dt-subject__value dt-subject__value--quiet')}<span class="dt-subject__arrow" aria-hidden="true">→</span>${
            value('label', 'dt-subject__value')}</div>`;
    }
    return `<div class="dt-subject">${keys.map(key => {
        const value = input[key];
        if (key === 'question') return subjectItem(key, value ? `<strong class="dt-subject__value">${esc(value)}</strong>` : emptyText());
        if (key === 'earlierQuestions') {
            // 가져온 Trace 예제인데 붙는 앞 교환이 없으면(생성이 판정한 turn) 질문만 학습한다 — 입력의 앞선 질문은 참고로만 보인다
            if (example && Array.isArray(example.earlierExchanges)
                && (example.earlierExchanges.length || !earlierQuestionsUntrained(input, example))) {
                return subjectItem(key, earlierExchangesHtml(example), I18n.t('decision_training.edit.earlierQuestions.help'));
            }
            return earlierQuestionsUntrained(input, example)
                ? subjectItem(key, earlierQuestionsHtml(value), I18n.t('decision_training.edit.earlierQuestions.untrained.help'), earlierQuestionsTag())
                : subjectItem(key, earlierQuestionsHtml(value));
        }
        return subjectItem(key, value ? `<code class="code-preview code-preview--inline">${esc(value)}</code>` : emptyText());
    }).join('')}</div>`;
}

// 결과 column 목록은 prompt 에 실리는 줄 글이다(ColumnLabelReviewService#formatColumns) — 그 꼴이면 표로, 아니면 글 그대로 보인다
const COLUMN_LINE = /^- column: (.*?), label from this turn: (.*?), type: (.*?)(?:, label an earlier turn left unsaved \(not a decision\): (.*?))?(?:, rejected labels: (.*))?$/;

function columnsHtml(value, current) {
    const lines = asText(value).split('\n').map(l => l.trim()).filter(Boolean);
    const rows = lines.map(l => COLUMN_LINE.exec(l));
    if (!rows.length || rows.some(r => !r)) return block(value);
    const held = rows.some(r => r[4]);
    const rejected = rows.some(r => r[5]);
    const head = ['column', 'label', 'type'].concat(held ? ['held'] : [], rejected ? ['rejected'] : []);
    const cell = v => v && v !== '-' ? esc(v) : dash();
    return `<div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows dt-columns">
        <thead><tr>${head.map(h => `<th>${esc(I18n.t('decision_training.edit.columns.' + h))}</th>`).join('')}</tr></thead>
        <tbody>${rows.map(r => `<tr${r[1] === current ? ' class="dt-columns__current"' : ''}><td>${esc(r[1])}</td><td>${cell(r[2])}</td><td>${cell(r[3])}</td>${
            held ? `<td>${cell(r[4])}</td>` : ''}${rejected ? `<td>${cell(r[5])}</td>` : ''}</tr>`).join('')}</tbody>
    </table></div>`;
}

// 맥락 — 칸마다 한 줄이고, 이름 열과 값 열이 줄마다 같은 자리에 선다. 짧은 값(질문)은 줄에 바로 서고, 긴 값은 접는 줄이다.
// 접힌 줄의 값 칸에는 펼치지 않고 알 수 있는 요약(열 개수)만 둔다 — 글의 첫 줄은 잘린 채 읽히지 않고 펼친 본문과 겹친다.
// 펼칠 수 없는 줄도 펼침 표시 자리를 비워 두어, 표시가 있는 줄이 하위 항목처럼 들여 보이지 않게 한다
// 이름 뒤 i 는 summary 안에 서도 펼침을 건드리지 않는다 — 누름은 가장 가까운 button(i)의 것이다
function contextRow(key, valueHtml, body, open, help) {
    const name = `<span class="dt-context__label">${esc(fieldLabel(key))}</span>`;
    const cells = `<span class="dt-context__marker" aria-hidden="true"></span>${help ? `<span class="info-tip-head">${name}${infoTip(help)}</span>` : name}<span class="dt-context__value">${valueHtml}</span>`;
    if (!body) return `<div class="dt-context__row">${cells}</div>`;
    return `<details class="dt-context__fold"${open ? ' open' : ''}><summary class="dt-context__row">${cells}</summary><div class="dt-context__body">${body}</div></details>`;
}

function contextHtml(input) {
    const subject = subjectKeys();
    const isShort = k => SHORT_FIELDS.includes(k) || k === 'question';
    const keys = fields().filter(k => !subject.includes(k));
    return keys.filter(isShort).concat(keys.filter(k => !isShort(k))).map(key => {
        const value = input[key];
        const text = asText(value).trim();
        const help = FIELD_HELP[key] ? I18n.t(FIELD_HELP[key]) : null;
        if (!text) return contextRow(key, emptyText(), null, false, help);
        // 질문은 맥락의 첫 카드 — 접는 줄들 사이에 한 줄로 서면 줄 머리의 이름과 섞여 읽힌다
        if (key === 'question') return `<div class="dt-context__card"><span class="dt-subject__label">${esc(fieldLabel(key))}</span><span class="dt-subject__text">${esc(text)}</span></div>`;
        if (isShort(key)) return contextRow(key, esc(text));
        if (key === 'columns') {
            const count = text.split('\n').filter(l => l.trim()).length;
            return contextRow(key, muted(I18n.t('decision_training.edit.columns.count', count)), columnsHtml(value, input.column), true,
                I18n.t('decision_training.edit.columns.help'));
        }
        // SQL 만 코드다 — 설명·참조 글을 고정폭으로 두면 한국어가 띄엄띄엄 읽힌다
        return contextRow(key, '', key === 'sql' ? block(value) : `<p class="dt-context__text">${esc(text)}</p>`, false, help);
    }).join('');
}

// 참고는 답 아래 한 줄 — 답 칩보다 조용하게 서고, 무엇인지를 i 없이 그 줄에서 말한다
function referenceLine(example) {
    const name = `<span class="dt-reference__name">${esc(I18n.t('decision_training.set.col.reference'))}</span>`;
    let body;
    if (example.reference) {
        const note = I18n.t(example.source === 'SAMPLE' ? 'decision_training.edit.reference.served' : 'decision_training.edit.reference.note');
        body = referenceHtml(example) + ' ' + muted('— ' + note);
    } else {
        body = muted(I18n.t(example.referenceHidden ? 'decision_training.edit.reference.hidden' : 'decision_training.edit.empty'));
    }
    return `<div class="dt-reference">${name}${body}</div>`;
}

function exampleFields(example) {
    const input = inputOf(example);
    const panel = I18n.t('decision_training.edit.panel');
    const views = [
        { key: 'subject', type: 'static', panel, html: subjectHtml(input, example) },
        { key: 'answer', label: I18n.t('decision_training.set.col.answer'), type: 'static', panel, panelBreak: true, html: answerPill(example.answer) },
        { key: 'reference', type: 'static', panel, html: referenceLine(example) },
        { key: 'memo', label: I18n.t('decision_training.edit.memo'), type: 'static', panel, html: example.memo ? esc(example.memo) : emptyText() },
        { key: 'status', label: I18n.t('ops.status'), type: 'static', panel, html: statusBadge(example.status) }
    ];
    const context = contextHtml(input);
    if (context) views.push({ key: 'context', label: I18n.t('decision_training.edit.context'), type: 'static', html: `<div class="dt-context">${context}</div>` });
    return views;
}

async function openExample(id) {
    let example = set.items.find(x => String(x.id) === String(id));
    // 목록의 행에는 앞 교환이 없다. 앞 교환을 보이는 예제는 단건을 불러 받는다
    if (!example || !example.input || (showsEarlierExchanges(example) && !Array.isArray(example.earlierExchanges))) {
        example = await guard(() => apiGet(BASE + '/examples/' + encodeURIComponent(id) + versionQs()), I18n.t('decision_training.set.loadFailed'));
        if (!example) return;
    }
    await formModal({
        title: I18n.t('decision_training.edit.title'),
        fields: exampleFields(example),
        values: {},
        submitLabel: I18n.t('ops.close')
    });
}

// ── Training Run ──

async function loadRuns() {
    clearTimeout(runList.timer);
    if (!nodeType) return renderRuns();
    const mine = ++runList.seq;
    const list = await guard(() => apiGet(BASE + '/runs?nodeType=' + encodeURIComponent(nodeType)), I18n.t('decision_training.run.loadFailed'));
    if (mine !== runList.seq) return;
    runList.failed = list === undefined;
    runList.items = Array.isArray(list) ? list : [];
    renderRuns();
    schedulePoll();
}

// 도는 Training Run 이 있는 동안만, 이 탭이 열려 있는 동안만 다시 읽는다. 한 번 못 읽었다고 토스트를 쌓지 않는다.
function schedulePoll() {
    clearTimeout(runList.timer);
    if (activeTab !== 'run' || !runList.items.some(r => r.status === 'RUNNING')) return;
    runList.timer = setTimeout(async () => {
        const mine = ++runList.seq;
        try {
            // polled — 저절로 다시 읽는 것은 Audit Log 에 줄을 더하지 않는다(처음 읽기만 남는다).
            const list = await apiGet(BASE + '/runs?nodeType=' + encodeURIComponent(nodeType) + '&polled=true');
            if (mine !== runList.seq) return;
            runList.failed = false;
            runList.items = Array.isArray(list) ? list : [];
            renderRuns();
        } catch (e) {
            console.warn('[Decision Training] failed to refresh the Training Runs:', e);
        }
        if (mine === runList.seq) schedulePoll();
    }, POLL_MS);
}

function runRowHtml(run) {
    // 떼어 둔 몫은 옛 run 에만 있다 — 지금 run 은 전부로 학습하고 교차 검증으로 잰다
    const share = run.heldOutShare > 0 ? percent(run.heldOutShare) : null;
    return `<tr data-id="${esc(run.id)}">
        <td>${esc(run.id)}</td>
        <td>${runBadge(run.status)}</td>
        <td class="admin-table__num">${esc(run.exampleCount != null ? run.exampleCount : '—')}</td>
        <td class="admin-table__num">${esc(run.heldOutCount != null ? run.heldOutCount : '—')}${share ? ' ' + muted('(' + share + ')') : ''}</td>
        <td class="cell-wrap">${run.modelName ? clipCell(run.modelName) : dash()}</td>
        <td>${hashCell(run.promptHash)}</td>
        <td>${timeCell(run.createdAt)}</td>
        <td>${run.createdBy ? personNameHtml(run.createdBy, run.createdByName) : dash()}</td>
        <td class="admin-table__actions"><button type="button" class="button button--xs button--dark" data-run="${esc(run.id)}">${
            esc(I18n.t('decision_training.run.open'))}</button></td>
    </tr>`;
}

function renderRuns() {
    el('dtRunTotal').textContent = runList.failed ? '—' : String(runList.items.length);
    const empty = el('dtRunEmpty');
    empty.hidden = runList.items.length > 0;
    empty.textContent = runList.failed ? I18n.t('decision_training.run.loadFailed') : !nodeType ? I18n.t('decision_training.node.none') : I18n.t('decision_training.run.empty');
    el('dtRunBody').innerHTML = runList.items.map(runRowHtml).join('');
}

/** 참고 판정과, 그것이 운영 중 Decision Head 의 판정이면 그 표시 — 생성 판정과 섞어 읽지 않게 한다. */
function referenceHtml(example) {
    const byHead = example.referenceBackend === 'HEAD'
        ? ' <span class="pill pill--blue" translate="no">' + esc(I18n.t('decision_training.result.head')) + '</span>' : '';
    return muted(answerLabel(example.reference)) + byHead;
}

function referenceAccuracy(value, count) {
    return value === null || value === undefined
        ? muted(I18n.t('decision_training.result.reference.none'))
        : esc(percent(value)) + (count != null ? ' ' + muted(I18n.t('decision_training.result.reference.count', count)) : '');
}

/** Provider Decision 을 잰 run 의 정확도 — 학습이 없어 provider 가 고른 것 하나뿐이다. */
function providerAccuracyHtml(result) {
    const a = result.accuracy || {};
    return `<div class="info-tip-head"><span class="form__label">${esc(I18n.t('decision_training.result.provider.accuracy'))}</span>${
        infoTip(I18n.t('decision_training.result.provider.accuracy.help'))}</div>
        <p class="dt-counts"><strong>${percentCell(a.provider)}</strong></p>`;
}

function accuracyHtml(result) {
    const a = result.accuracy || {};
    const served = referenceAccuracy(a.servedHead, a.servedHeadCount);
    return `<div class="info-tip-head"><span class="form__label">${esc(I18n.t(result.folds != null
        ? 'decision_training.result.accuracy' : 'decision_training.result.accuracy.heldOut'))}</span>${infoTip(I18n.t('decision_training.result.accuracy.help'))}</div>
        <table class="admin-table admin-table--inert-rows dt-result">
            <thead><tr><th translate="no">${esc(I18n.t('decision_training.result.head'))}</th><th translate="no">${esc(I18n.t('decision_training.result.readout'))}</th>
                <th>${esc(I18n.t('decision_training.result.servedHead'))}</th></tr></thead>
            <tbody><tr><td><strong>${percentCell(a.head)}</strong></td><td>${percentCell(a.readout)}</td><td>${served}</td></tr></tbody>
        </table>`;
}

/** 후보를 나열하는 node 의 평가 — 후보 하나가 아니라 Eval Case 하나가 고른 set 이 정답 set 과 얼마나 맞는지. */
function setsHtml(sets) {
    if (!sets || !sets.groups) return '';
    return `<table class="admin-table admin-table--inert-rows dt-result">
        <thead><tr><th>${esc(I18n.t('decision_training.result.sets.groups'))}</th><th>${esc(I18n.t('decision_training.result.sets.exact'))}</th>
            <th>${esc(I18n.t('decision_training.result.sets.recall'))}</th><th>${esc(I18n.t('decision_training.result.sets.precision'))}</th></tr></thead>
        <tbody><tr><td>${esc(sets.groups)}</td><td><strong>${percentCell(sets.exactMatch)}</strong></td><td>${percentCell(sets.recall)}</td><td>${percentCell(sets.precision)}</td></tr></tbody>
    </table>`;
}

/** 줄은 사람이 고른 답, 칸은 Decision Head(Provider Decision 을 잰 run 이면 provider)가 고른 것이다. 대각선이 맞힌 수다. */
function confusionHtml(confusion, provider = false) {
    const labels = (confusion && Array.isArray(confusion.choices)) ? confusion.choices : [];
    const rows = (confusion && Array.isArray(confusion.rows)) ? confusion.rows : [];
    if (!labels.length) return '';
    return `<table class="admin-table admin-table--inert-rows dt-result dt-confusion">
        <thead><tr><th>${esc(I18n.t(provider ? 'decision_training.result.confusion.corner.provider' : 'decision_training.result.confusion.corner'))}</th>${labels.map(c => `<th class="admin-table__num">${esc(answerLabel(c))}</th>`).join('')}</tr></thead>
        <tbody>${labels.map((answer, i) => `<tr><th scope="row">${esc(answerLabel(answer))}</th>${labels.map((_, j) => {
            const n = rows[i] && rows[i][j] != null ? rows[i][j] : 0;
            return `<td class="admin-table__num${i === j ? ' dt-confusion__hit' : ''}">${esc(n)}</td>`;
        }).join('')}</tr>`).join('')}</tbody>
    </table>`;
}

function resultSections(run) {
    const sections = [];
    if (run.status === 'FAILED') {
        sections.push({ label: I18n.t('decision_training.result.error'), html: `<div class="alert alert--error alert--compact"><div class="alert__content"><p class="alert__message">${
            esc(run.error || I18n.t('decision_training.run.status.FAILED'))}</p></div></div>` });
    }
    if (run.status === 'RUNNING' || (!run.result && run.status !== 'FAILED')) {
        sections.push({ html: Loading.html({ text: I18n.t('decision_training.result.running') }) });
    }
    const r = run.result;
    // node 의 provider 에 판정 API 가 있어 학습 없이 그 확률을 잰 run — 결과가 스스로 말한다
    const provider = !!r && r.backend === 'PROVIDER';
    if (r && provider) {
        sections.push({ html: `<p class="dt-counts"><span class="pill pill--indigo" translate="no">Provider Decision</span> ${esc(I18n.t(
            'decision_training.result.provider.counts', r.evaluatedCount != null ? r.evaluatedCount : '—',
            r.requests != null ? r.requests : '—', r.failures != null ? r.failures : 0))}</p>` });
        if (r.linking) {
            sections.push(...linkingSections(r.linking, nodeType, true));
        } else {
            sections.push({ html: providerAccuracyHtml(r) });
            const confusion = confusionHtml(r.confusion, true);
            if (confusion) sections.push({ label: I18n.t('decision_training.result.confusion.provider'), html: confusion });
        }
    } else if (r) {
        // folds 가 없으면 떼어 둔 몫으로 잰 옛 run 이다
        const counts = r.folds != null
            ? I18n.t('decision_training.result.counts', r.trainCount != null ? r.trainCount : '—', r.folds, r.failures != null ? r.failures : 0)
            : I18n.t('decision_training.result.counts.heldOut', r.trainCount != null ? r.trainCount : '—',
                r.heldOutCount != null ? r.heldOutCount : '—', r.failures != null ? r.failures : 0);
        sections.push({ html: `<p class="dt-counts">${r.linking ? `<span class="pill pill--indigo" translate="no">Linking</span> ` : ''}${esc(counts)}</p>` });
        const untrained = Array.isArray(r.untrainedChoices) ? r.untrainedChoices : [];
        if (untrained.length) {
            sections.push({ html: `<div class="alert alert--warning alert--compact"><div class="alert__content"><p class="alert__message">${
                esc(I18n.t('decision_training.result.untrained', untrained.map(answerLabel).join(', ')))}</p></div></div>` });
        }
        if (r.linking) {
            // Linking 은 후보 하나를 맞힌 수가 아니라 질문의 Gold 를 모두 찾았는지로 잰다 — 정확도·혼동표는 싣지 않는다
            sections.push(...linkingSections(r.linking, nodeType));
        } else {
            sections.push({ html: accuracyHtml(r) });
            const sets = setsHtml(r.sets);
            if (sets) sections.push({ label: I18n.t('decision_training.result.sets'), html: sets });
            const confusion = confusionHtml(r.confusion);
            if (confusion) sections.push({ label: I18n.t('decision_training.result.confusion'), html: confusion });
        }
    }
    if (r) {
        const took = durationText(run.createdAt, run.finishedAt);
        if (took) sections.push({ label: I18n.t('decision_training.result.duration'), html: esc(took) });
        const ms = r.latencyMs && r.latencyMs.decision;
        if (ms != null) {
            sections.push({ label: I18n.t(provider ? 'decision_training.result.provider.elapsed' : 'decision_training.result.elapsed'),
                html: esc(I18n.t('decision_training.result.elapsed.value', Math.round(Number(ms) * 10) / 10)) });
        }
    }
    if (run.headId != null) sections.push({ html: `<p class="settings-hint">${esc(I18n.t('decision_training.result.applied', run.headId))}</p>` });
    return sections;
}

function durationText(from, to) {
    if (!from || !to) return null;
    const seconds = Math.round((instantOf(to) - instantOf(from)) / 1000);
    if (!Number.isFinite(seconds) || seconds < 0) return null;
    return I18n.t('decision_training.result.duration.value', Math.floor(seconds / 60), seconds % 60);
}

async function openRun(id) {
    const run = await guard(() => apiGet(BASE + '/runs/' + encodeURIComponent(id)), I18n.t('decision_training.result.loadFailed'));
    if (!run) return;
    await textModal({
        title: I18n.t('decision_training.result.title', run.id),
        sections: resultSections(run)
    });
}

// ── Decision Head ──

function fitsBadge(head) {
    if (head.fits) return `<span class="status-badge status-badge--success">${esc(I18n.t('decision_training.head.fits'))}</span>`;
    const reason = head.fitReason && I18n.has('decision_training.head.fitReason.' + head.fitReason)
        ? I18n.t('decision_training.head.fitReason.' + head.fitReason) : (head.fitReason || '');
    return `<span class="status-badge status-badge--warning"${reason ? ` data-tooltip="${esc(reason)}"` : ''}>${esc(I18n.t('decision_training.head.notFit'))}</span>`;
}

// 학습한 때와 지금 Version 의 Semantic Layer 를 견준 표시 — 판정은 달라지지 않는다. 견줄 수 없으면 대시다
function semanticBadge(head) {
    if (head.semanticLayer === 'SAME') {
        return `<span class="status-badge status-badge--success">${esc(I18n.t('decision_training.head.semantic.same'))}</span>`;
    }
    if (head.semanticLayer === 'CHANGED') {
        return `<span class="status-badge status-badge--warning" data-tooltip="${esc(I18n.t('decision_training.head.semantic.changed.tip'))}">${
            esc(I18n.t('decision_training.head.semantic.changed'))}</span>`;
    }
    return `<span class="dt-muted" data-tooltip="${esc(I18n.t('decision_training.head.semantic.unknown.tip'))}">—</span>`;
}

// 이 head 를 판정 방식으로 가리키는 Version — 열린 것은 이름으로, 지난 것(병합·닫힘)은 수로만 말한다. 지난 Version 이 가리켜도 head 는 지워지지 않는다
function usedByCell(head) {
    const uses = Array.isArray(head.usedBy) ? head.usedBy : [];
    if (!uses.length) return dash();
    const open = uses.filter(u => u.main || u.status === 'ACTIVE' || u.status === 'PR_OPEN');
    const past = uses.length - open.length;
    const names = open.map(u => u.main
        ? `<span class="pill pill--blue" translate="no">${esc(I18n.t('decision_training.scope.main'))}</span>`
        : `<span class="pill pill--neutral" translate="no">${esc(u.branchName)}</span>`);
    if (past) names.push(`<span class="dt-muted" data-tooltip="${esc(I18n.t('decision_training.head.usedBy.past.tip'))}">${
        esc(I18n.t('decision_training.head.usedBy.past', past))}</span>`);
    return names.join(' ');
}

function servedCell(head) {
    const s = head.served;
    if (!s || !s.count) return muted(I18n.t('decision_training.served.none'));
    const q = s.questions;
    return `<button type="button" class="button button--xs button--ghost" data-head-served="${esc(head.id)}">${
        esc(percent(s.agreed / s.count))} ${muted(I18n.t('decision_training.served.count', s.agreed, s.count))}${
        q && q.count ? ' ' + muted('· ' + I18n.t('decision_training.served.questions.cell', q.covered, q.count)) : ''}</button>`;
}

// 주는 월요일에 시작한다 — 시작일 하나만 적으면 표본을 뽑은 날과 달라 보인다
function weekText(monday) {
    const start = new Date(String(monday) + 'T00:00:00Z');
    if (isNaN(start)) return String(monday);
    const end = new Date(start.getTime() + 6 * 86400000);
    return I18n.t('decision_training.served.week', start.toISOString().slice(0, 10), end.toISOString().slice(5, 10));
}

/** 후보를 한 prompt 로 판정하는 Node 의 질문 Coverage — Training Run 의 잣대로 운영을 잰 것이다. */
function servedQuestionsHtml(q) {
    if (!q || !q.count) return '';
    return `<div class="info-tip-head dt-counts"><span>${esc(I18n.t('decision_training.served.questions'))} <strong>${
        esc(I18n.t('decision_training.served.questions.value', percent(q.covered / q.count), q.covered, q.count))}</strong></span>${
        infoTip(I18n.t(nodeText('decision_training.served.questions.help')))}</div>`;
}

/** 주마다의 운영 정확도와, head 가 고른 선택지마다의 정확도 — 적용할 때의 held-out 정확도와 나란히 본다. */
function servedHtml(head) {
    const s = head.served || { weeks: [], byPick: {} };
    const weeks = (s.weeks || []).map(w => `<tr><td>${esc(weekText(w.week))}</td><td class="admin-table__num">${esc(percent(w.agreed / w.count))}</td>
        <td class="admin-table__num">${esc(I18n.t('decision_training.served.count', w.agreed, w.count))}</td></tr>`).join('');
    const picks = Object.entries(s.byPick || {}).map(([pick, t]) => `<tr><td>${esc(answerLabel(pick))}</td>
        <td class="admin-table__num">${esc(percent(t.agreed / t.count))}</td>
        <td class="admin-table__num">${esc(I18n.t('decision_training.served.count', t.agreed, t.count))}</td></tr>`).join('');
    return `<p class="dt-counts">${esc(I18n.t('decision_training.served.heldOut'))} <strong>${percentCell(head.accuracy)}</strong></p>
        ${servedQuestionsHtml(s.questions)}
        <div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows dt-result">
            <thead><tr><th>${esc(I18n.t('decision_training.served.col.week'))}</th><th class="admin-table__num">${esc(I18n.t('decision_training.served.col.accuracy'))}</th>
                <th class="admin-table__num">${esc(I18n.t('decision_training.served.col.count'))}</th></tr></thead>
            <tbody>${weeks}</tbody>
        </table></div>
        <div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows dt-result">
            <thead><tr><th>${esc(I18n.t('decision_training.served.col.pick'))}</th><th class="admin-table__num">${esc(I18n.t('decision_training.served.col.accuracy'))}</th>
                <th class="admin-table__num">${esc(I18n.t('decision_training.served.col.count'))}</th></tr></thead>
            <tbody>${picks}</tbody>
        </table></div>`;
}

/** 운영에서 이 head 가 고른 것의 정확도 — 위 카드의 표에서 연다. */
export async function openServedHead(head) {
    if (!head) return;
    await listModal({
        title: I18n.t('decision_training.served.title', head.id),
        help: I18n.t('decision_training.served.help'),
        render: () => servedHtml(head),
        onAction: async () => {}
    });
}

/**
 * 위 판정 방식 카드가 "쓸 head" 고르기 자리에 넣는 표 — 이 Node 의 head 마다 한 줄, 맨 앞 칸이 이 Version 이 쓸 head 를 고르는 단추다.
 * 고르기는 카드의 배선(ov_decisionHeadId)이라 Apply 로 Branch 에 저장된다.
 *
 * @param opts.chosenId  고르던 head(저장 전 값)
 * @param opts.choosable 고를 수 있는가 — 판정 방식이 Decision Head 이고 배선을 고칠 수 있을 때
 */
export function headTableHtml(heads, { chosenId = '', choosable = false } = {}) {
    const rows = (heads || []).map(head => {
        const on = String(head.id) === String(chosenId);
        return `<tr data-id="${esc(head.id)}">
            <td class="admin-table__pick"><input type="radio" name="plDmHeadPick" value="${esc(head.id)}" data-wire="ov_decisionHeadId"
                data-wire-card="decision" aria-label="${esc(I18n.t('decision_training.head.pick', head.id))}"${on ? ' checked' : ''}${choosable ? '' : ' disabled'}></td>
            <td>${esc(head.id)}</td>
            <td class="cell-wrap">${head.modelName ? clipCell(head.modelName) : dash()}</td>
            <td>${hashCell(head.promptHash)}</td>
            <td class="admin-table__num">${percentCell(head.accuracy)}</td>
            <td class="admin-table__num">${servedCell(head)}</td>
            <td>${fitsBadge(head)}</td>
            <td>${semanticBadge(head)}</td>
            <td class="cell-wrap">${usedByCell(head)}</td>
            <td>${head.runId != null ? esc('#' + head.runId) : dash()}</td>
            <td>${timeCell(head.createdAt)}</td>
        </tr>`;
    }).join('');
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll admin-table-scroll--edges"><table class="admin-table admin-table--inert-rows">
        <thead><tr>
            <th class="admin-table__pick">${esc(I18n.t('decision_training.head.col.pick'))}</th><th>#</th>
            <th>${esc(I18n.t('decision_training.run.col.model'))}</th><th>${esc(I18n.t('decision_training.run.col.promptHash'))}</th>
            <th class="admin-table__num">${esc(I18n.t('decision_training.head.col.accuracy'))}</th>
            <th class="admin-table__num">${esc(I18n.t('decision_training.head.col.served'))}</th>
            <th>${esc(I18n.t('decision_training.head.col.fits'))}</th>
            <th><div class="info-tip-head"><span translate="no">Semantic Layer</span>${infoTip(I18n.t('decision_training.head.col.semantic.help'))}</div></th>
            <th>${esc(I18n.t('decision_training.head.col.usedBy'))}</th><th>${esc(I18n.t('decision_training.tab.run'))}</th>
            <th>${esc(I18n.t('decision_training.run.col.created'))}</th>
        </tr></thead>
        <tbody>${rows || `<tr><td colspan="11" class="admin-table-empty">${esc(I18n.t('decision_training.head.empty'))}</td></tr>`}</tbody>
    </table></div></div>`;
}

// ── Branch ──

// 이 화면 밖의 쓰기(Agent 카드의 Apply 등)가 main 에서 Branch 를 판 때 — 판도 그 Branch 를 읽는다.
let adopting = null;
function adopt(branch) {
    if (adopting && adopting.versionId === branch.versionId) return adopting.done;
    const done = (async () => {
        moveScope(scope, branch);
        renderScope();
        await loadTab(activeTab);
    })();
    adopting = { versionId: branch.versionId, done };
    return done;
}
onFork(adopt);

// ── 시작 ──

function loadTab(tab) {
    if (tab === 'set') return loadSet();
    if (tab === 'run') return loadRuns();
    return undefined;
}

function wireSet() {
    el('dtStatus').addEventListener('click', ev => {
        const option = ev.target.closest('[data-status]');
        if (!option) return;
        set.status = option.getAttribute('data-status');
        set.page = 0;
        writeSetAddress();
        loadSet();
    });
    el('dtAnswer').addEventListener('change', () => {
        set.answer = el('dtAnswer').value;
        set.page = 0;
        writeSetAddress();
        loadSet();
    });
    el('dtSetRefresh').addEventListener('click', loadSet);
    el('dtSetBody').addEventListener('click', ev => {
        const open = ev.target.closest('[data-open]');
        if (open) openExample(open.getAttribute('data-open'));
    });
    setPager = pageBar('dtSet', {
        get: () => set.page,
        set: n => { set.page = n; writeSetAddress(); },
        reload: loadSet,
        scroll: el('dtSetBody').closest('.admin-table-scroll')
    });
}

function wireRun() {
    el('dtRunRefresh').addEventListener('click', loadRuns);
    el('dtRunBody').addEventListener('click', ev => {
        const open = ev.target.closest('[data-run]');
        if (open) openRun(open.getAttribute('data-run'));
    });
}

function readSetAddress() {
    const p = new URLSearchParams(frameLocation.search);
    const status = p.get('status') || '';
    set.status = STATUSES.includes(status) ? status : '';
    set.answer = p.get('answer') || '';
    const page = parseInt(p.get('page') || '0', 10);
    set.page = Number.isInteger(page) && page > 0 ? page : 0;
}

/**
 * Decision Head 안쪽 탭을 처음 열 때 한 번 만들고, 다시 열 때는 건넨 Node 의 판을 다시 읽는다 — 그 사이 위 카드가 방식이나 head 를
 * 바꿨을 수 있다. 다른 Node 로 바뀌면 조건(상태·답·page)은 처음으로 돌아간다.
 *
 * @param options.nodeType  보일 판정 Node
 * @param options.isNodeOn  이 Version 의 Agent 에서 Node 가 켜졌는가
 */
export async function mountDecisionTraining(options = {}) {
    hooks = { ...hooks, ...options };
    if (mounted) {
        // 앱의 Agent 화면은 다시 열릴 때(version 줄이 Branch 를 바꾼 뒤 등) 문서를 다시 읽지 않는다 — web_quvi 가 page 를 새로 열며 다시
        // 정하던 Version 을 여기서 다시 정한다.
        scope = await resolveScope();
        renderScope();
        if (options.nodeType && options.nodeType !== nodeType) return chooseNode(options.nodeType);
        renderNodeState();
        return loadTab(activeTab);
    }
    mounted = true;
    readSetAddress();
    Loading.into(el('dtSetEmpty'));
    Loading.into(el('dtRunEmpty'));
    wireSet();
    wireRun();
    const [resolved] = await Promise.all([resolveScope(), loadNodes(options.nodeType)]);
    scope = resolved;
    renderScope();
    renderNodeState();
    tabs = bindTabs(el('dtTabs'), {
        panels: root,
        panelAttr: 'data-section',
        param: 'section',
        storage: 'query',
        onActivate: tab => {
            activeTab = tab;
            if (tab !== 'run') clearTimeout(runList.timer);
            return loadTab(tab);
        }
    });
    await tabs.activate(tabs.fromAddress() || tabs.first());
}

/** 다른 탭으로 떠날 때 — 보이지 않는 Training Run 목록을 계속 읽지 않게 한다. */
export function leaveDecisionTraining() {
    clearTimeout(runList.timer);
}
