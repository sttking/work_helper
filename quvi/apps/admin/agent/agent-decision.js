/**
 * 고정된 선택지를 고르는 Node 카드의 판정 방식 — 이 Version 이 이 Node 를 생성으로, 어느 Decision Head 로, 또는 Provider Decision 으로
 * 판정할지 정하는 자리다. head 를 학습하고 만드는 곳은 이 화면의 Decision Training 탭이고, 어느 head 를 쓸지는 Version 의 값이라 여기서 고른다. 지금 실제로
 * 무엇이 판정하는지는 quvi-data 가 Node 를 돌리는 것과 같은 길로 내려 준다 — 화면이 다시 판정하지 않는다.
 */
import { esc, infoTip } from '../shared/ops-common.js';
import { apiGet } from '../core/agent-api.js';
import { thresholdText } from './decision-linking.js';

/** 이 Node 의 Decision Training 판 주소 — Agent By node 의 그 Node 탭, Decision Head 안쪽 탭이다. 판을 열면 Training Set 이 선다. */
export function decisionTrainingAddress(nodeType) {
    return '/admin/agent' + (nodeType ? '#' + encodeURIComponent(nodeType) + '/decision' : '');
}

/** 이 요약이 서는 Node. */
export const DECISION_NODES = ['LABEL_REVIEW', 'ANALYSIS_INTENT', 'SCHEMA_LINKING', 'EXPRESSION_LINKING'];
/** 후보 여럿 가운데 필요한 것을 모두 고르는 Node — head 로 고를 때 Threshold 를 정한다. */
export const LINKING_NODES = ['SCHEMA_LINKING', 'EXPRESSION_LINKING'];
/** head 로 판정하지 않을 때 생성이 아니라 lexical 검색이 고르는 Node — 생성으로 고르는 길이 없다. */
export const LEXICAL_NODES = ['EXPRESSION_LINKING'];

/** head 로 판정하지 않을 때의 이름 — 「판정 방식」 선택지와 요약이 같이 쓴다. */
export function withoutHeadLabel(nodeType) {
    return I18n.t(LEXICAL_NODES.includes(nodeType) ? 'agent.dm.method.LEXICAL' : 'agent.dm.method.GENERATION');
}

export function methodHint(nodeType) {
    return I18n.t(LEXICAL_NODES.includes(nodeType) ? 'agent.dm.method.hint.lexical' : 'agent.dm.method.hint');
}

const REASONS = ['MODE_GENERATION', 'NO_PROVIDER_DECISIONS', 'NO_HEAD', 'PROMPT_CHANGED', 'MODEL_CHANGED', 'NOT_VLLM', 'UNKNOWN_FORMAT', 'OLD_PROCESSOR', 'NO_DECODING_PROCESSOR', 'UNCONFIRMED',
    'NO_CAPTURE_DIR', 'RUNNER_UNSUPPORTED', 'SHARDED_SAMPLING', 'UNREADABLE',
    'LINKING_UNSUPPORTED'];

/** 못 읽으면 null — 요약이 없을 뿐 카드는 그대로 선다. */
export async function loadDecisionSummary(nodeType, versionId) {
    try {
        const qs = '?nodeType=' + encodeURIComponent(nodeType) + (versionId ? '&versionId=' + encodeURIComponent(versionId) : '');
        return (await apiGet('/decision-training/summary' + qs)) || null;
    } catch (e) {
        console.warn('[Agent] failed to read the Decision Head summary:', e);
        return null;
    }
}

/** 이 Node 의 head 목록 — 못 읽으면(권한 없음 포함) 빈 목록이다. 고를 head 가 없다는 것과 못 읽은 것을 화면이 가르지 않는다. */
export async function loadDecisionHeads(nodeType, versionId) {
    try {
        const qs = '?nodeType=' + encodeURIComponent(nodeType) + (versionId ? '&versionId=' + encodeURIComponent(versionId) : '');
        const heads = await apiGet('/decision-training/heads' + qs);
        return Array.isArray(heads) ? heads : [];
    } catch (e) {
        console.warn('[Agent] failed to read the Decision Heads:', e);
        return [];
    }
}

function percent(value) {
    if (value === null || value === undefined || value === '' || isNaN(Number(value))) return null;
    const n = Number(value);
    return String(Math.round((n <= 1 ? n * 100 : n) * 10) / 10);
}

export function reasonText(reason) {
    return REASONS.includes(reason) ? I18n.t('agent.dh.reason.' + reason) : '';
}

function headOption(head, selected) {
    const accuracy = percent(head.accuracy);
    const parts = ['#' + head.id];
    if (accuracy !== null) parts.push(I18n.t('agent.dm.head.accuracy', accuracy));
    if (!head.fits) parts.push(I18n.t('agent.dm.head.notFit'));
    return `<option value="${esc(head.id)}"${String(head.id) === String(selected) ? ' selected' : ''}>${esc(parts.join(' · '))}</option>`;
}

function coverageText(value) {
    return String(Math.round(Number(value) * 1000) / 10);
}

function tokenText(value) {
    const n = Number(value);
    return n >= 1000 ? (Math.round(n / 100) / 10) + 'k' : String(Math.round(n));
}

/**
 * 고른 head 의 Threshold — 빈 값은 그 head 의 Training Run 이 정한 기본(quvi-data 가 {@code standard} 로 표시한 점)이다. 저장된 값이 그 head 의 점에 없으면(다른 head 에서
 * 고른 값) 그 값도 선택지로 남긴다 — 말없이 기본으로 바뀌지 않게.
 */
export function thresholdOptions(head, selected) {
    const points = head && Array.isArray(head.thresholds) ? head.thresholds : [];
    const text = p => I18n.t('agent.dm.threshold.point', thresholdText(p.threshold), coverageText(p.questionCoverage),
        tokenText(p.resultTokens), coverageText(p.candidateShare));
    const standard = points.find(p => p.standard) || null;
    const options = [{ value: '', label: standard ? I18n.t('agent.dm.threshold.default', text(standard)) : I18n.t('agent.dm.threshold.former') }];
    points.forEach(p => options.push({ value: String(p.threshold), label: text(p) }));
    const chosen = selected === null || selected === undefined ? '' : String(selected);
    if (chosen && !options.some(o => o.value !== '' && Number(o.value) === Number(chosen))) {
        options.push({ value: chosen, label: thresholdText(chosen) });
    }
    return options.map(o => ({ ...o, selected: o.value === '' ? chosen === '' : chosen !== '' && Number(o.value) === Number(chosen) }));
}

/**
 * Provider Decision 의 Threshold 로 저장할 수 없는 값이면 그 사유, 아니면 ''. 빈 칸은 0.5 라 통과한다.
 * 범위는 quvi-data 가 저장에서 거절하는 범위(0 초과 1 이하)와 같아야 한다 — 좁으면 저장되는 값을 막고, 넓으면 확인 뒤에야 거절된다.
 */
export function thresholdRefusal(value) {
    if (value === null || value === undefined || value === '') return '';
    const n = Number(value);
    return n > 0 && n <= 1 ? '' : I18n.t('agent.dm.threshold.range');
}

/** Threshold 칸을 치는 중에 범위 밖이면 칸과 그 아래 줄로 알린다 — 카드를 다시 그리지 않는다(치던 초점을 지킨다). */
export function markThreshold(input) {
    const refusal = thresholdRefusal(input.value);
    input.closest('.settings-field')?.classList.toggle('form__group--error', !!refusal);
    if (refusal) input.setAttribute('aria-invalid', 'true'); else input.removeAttribute('aria-invalid');
    const line = input.parentElement && input.parentElement.querySelector('[data-threshold-refusal]');
    if (line) { line.textContent = refusal; line.hidden = !refusal; }
}

// 이 카드는 Node 판 폭을 다 쓴다. 컨트롤을 오른쪽 끝에 세우면 라벨에서 너무 멀어 라벨 아래로 내린다
function fieldRow(id, label, hintHtml, noteHtml, control, invalid = false) {
    return `<div class="settings-field settings-field--stacked settings-field--stacked-fit${invalid ? ' form__group--error' : ''}">
        <div class="settings-field__text"><div class="info-tip-head"><label class="settings-field__label" for="${id}">${esc(label)}</label>${hintHtml}</div>
            ${noteHtml ? `<span class="settings-field__note">${noteHtml}</span>` : ''}</div>
        <div class="settings-field__control">${control}</div>
    </div>`;
}

/**
 * @param s        지금 이 Version 에서 실제로 무엇이 판정하는가({@link loadDecisionSummary})
 * @param canOpen  Decision Training 탭을 열 수 있는 사람인가 — 아니면 링크 없이 글만 선다
 * @param edit     { nodeType, mode, headId, heads, canEdit, controls } — 이 Node, 고르던 값(저장 전), 이 Node 의 head 목록, 고칠 수 있는가, Apply 손잡이
 */
export function decisionCard(s, canOpen, edit) {
    if (!s) return '';
    const link = canOpen
        ? `<a class="button button--xs button--dark" href="${esc(decisionTrainingAddress(edit && edit.nodeType))}"
              data-open-decision-training="${esc((edit && edit.nodeType) || '')}">${esc(I18n.t('agent.dh.open'))}</a>`
        : '';
    const heads = (edit && edit.heads) || [];
    const mode = edit && (edit.mode === 'HEAD' || edit.mode === 'PROVIDER') ? edit.mode : 'GENERATION';
    const editable = !!(edit && edit.canEdit);
    const noHead = heads.length === 0;
    const modeSelect = `<select class="settings-input" id="plDmMode" data-wire="ov_decisionMode" data-wire-card="decision"${editable ? '' : ' disabled'}>
        <option value="GENERATION"${mode === 'GENERATION' ? ' selected' : ''}>${esc(withoutHeadLabel(edit && edit.nodeType))}</option>
        <option value="HEAD"${mode === 'HEAD' ? ' selected' : ''}${noHead && mode !== 'HEAD' ? ' disabled' : ''}>${esc(I18n.t('agent.dm.method.HEAD'))}</option>
        <option value="PROVIDER"${mode === 'PROVIDER' ? ' selected' : ''}>${esc(I18n.t('agent.dm.method.PROVIDER'))}</option>
    </select>`;
    const headSelect = `<select class="settings-input" id="plDmHead" data-wire="ov_decisionHeadId" data-wire-card="decision"${
        editable && mode === 'HEAD' && !noHead ? '' : ' disabled'}>
        <option value=""${edit && edit.headId ? '' : ' selected'}>—</option>${heads.map(h => headOption(h, edit && edit.headId)).join('')}</select>`;
    const modeNote = noHead && mode === 'GENERATION' ? esc(I18n.t('agent.dm.noHeads')) : '';
    const picked = mode === 'HEAD' ? heads.find(h => String(h.id) === String(edit && edit.headId)) : null;
    const linking = LINKING_NODES.includes(edit && edit.nodeType);
    // Provider Decision 은 학습하지 않아 Training Run 이 잰 점이 없다 — 사람이 값을 적고, 비우면 0.5 다
    const refusal = mode === 'PROVIDER' && linking ? thresholdRefusal(edit.threshold) : '';
    const thresholdRow = mode === 'HEAD' && linking && picked
        ? fieldRow('plDmThreshold', 'Threshold', infoTip(I18n.t('agent.dm.threshold.hint')), '',
            `<select class="settings-input" id="plDmThreshold" data-wire="ov_decisionThreshold" data-wire-card="decision"${editable ? '' : ' disabled'}>${
                thresholdOptions(picked, edit.threshold).map(o => `<option value="${esc(o.value)}"${o.selected ? ' selected' : ''}>${esc(o.label)}</option>`).join('')}</select>`)
        : mode === 'PROVIDER' && linking
        ? fieldRow('plDmThreshold', 'Threshold', infoTip(I18n.t('agent.dm.threshold.provider.hint')), '',
            `<input type="number" class="settings-input" id="plDmThreshold" data-wire="ov_decisionThreshold" data-wire-card="decision"
                min="0.01" max="1" step="0.01" placeholder="0.5" value="${esc(edit.threshold === null || edit.threshold === undefined ? '' : String(edit.threshold))}"${
                refusal ? ' aria-invalid="true"' : ''}${editable ? '' : ' disabled'}>
            <p class="form__error" data-threshold-refusal${refusal ? '' : ' hidden'}>${esc(refusal)}</p>`, !!refusal)
        : '';
    // head 표가 건네지면(Decision Training 을 읽는 사람) 그 표의 맨 앞 칸이 쓸 head 를 고른다 — 드롭다운은 서지 않는다
    const headTable = edit && edit.headTable;
    const rows = fieldRow('plDmMode', I18n.t('agent.dm.method'), infoTip(methodHint(edit && edit.nodeType)), modeNote, modeSelect)
        + (mode === 'HEAD' && !headTable ? fieldRow('plDmHead', I18n.t('agent.dm.head'), '', '', headSelect) : '') + thresholdRow;
    // 저장된 설정이 head·Provider Decision 인데 지금은 생성으로 돈다 — 그렇게 판정하는 것처럼 보이며 쓰이지 않으므로 경고로 세운다
    const resting = (s.mode === 'HEAD' || s.mode === 'PROVIDER') && s.backend !== s.mode;
    const warning = resting
        ? `<div class="card__body"><div class="alert alert--warning alert--compact"><div class="alert__content">
            <p class="alert__message">${esc(I18n.t(s.mode === 'PROVIDER' ? 'agent.dm.resting.PROVIDER' : 'agent.dm.resting',
                reasonText(s.reason) || I18n.t('agent.dm.resting.unknown')))}</p></div></div></div>`
        : '';
    // 고른 head 를 학습한 뒤 Semantic Layer 가 달라졌다 — 판정은 계속 head 로 하므로 경고가 아니라 알림이다. 쉬는 중이면 그 경고가 먼저다
    const changed = !resting && picked && picked.semanticLayer === 'CHANGED'
        ? `<div class="card__body"><div class="alert alert--info alert--compact"><div class="alert__content">
            <p class="alert__message">${esc(I18n.t('agent.dm.semanticChanged'))}${canOpen
                ? ` <a class="link-button" href="${esc(decisionTrainingAddress(edit.nodeType))}" data-open-decision-training="${esc(edit.nodeType || '')}">${
                    esc(I18n.t('agent.dm.semanticChanged.retrain'))}</a>` : ''}</p></div></div></div>`
        : '';
    const actions = [edit && edit.controls ? edit.controls : '', link].filter(Boolean).join(' ');
    return `<section class="card pl-card" data-card="decision">
        <div class="card__header card__header--bar">
            <div class="info-tip-head"><h3 class="card__title" translate="no">Decision Head</h3>${infoTip(I18n.t('agent.dh.hint'))}</div>
            ${actions ? `<div class="card__actions">${actions}</div>` : ''}
        </div>
        ${warning}${changed}
        <div class="settings-fields${thresholdRow ? ' pl-threshold-fields' : ''}">${rows}</div>
        ${headTable ? `<div class="card__body pl-card__flush" data-head-table>${headTable}</div>` : ''}
    </section>`;
}
