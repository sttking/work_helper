/**
 * ORCHESTRATOR node 의 답변 본문 규칙(CHARSET_PENALTY)과 template 규칙 — 이 Version 에 하나씩이다. Node 설정 카드 뒤에 카드로 서고, Decoding
 * Rule 을 고칠 수 있는 사람에게만 [고치기]·[지우기]가 선다. 어느 모델에 실리는지는 LLM 을 부르는 쪽만 안다 — 카드는 말하지 않는다.
 */
import { guard, notify, esc, formModal, confirmAction, infoTip } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/agent-api.js';

export const CHARSETS = ['HAN', 'TRADITIONAL', 'SIMPLIFIED', 'SHINJITAI', 'HIRAGANA', 'KATAKANA', 'CYRILLIC'];
const KIND = 'CHARSET_PENALTY';
const TEMPLATE_KIND = 'TEMPLATE_GRAMMAR';
const t = (key, ...args) => I18n.t(key, ...args);
const versionQs = versionId => (versionId ? '?versionId=' + encodeURIComponent(versionId) : '');

/** 그 Version 의 답변 본문 규칙과 template 규칙 — 못 읽으면 null(카드를 세우지 않는다). */
export async function loadAnswerTextRule(versionId) {
    try {
        const rules = await apiGet('/decoding-rules' + versionQs(versionId));
        return { rule: (rules || []).find(r => r.kind === KIND) || null,
            templateRule: (rules || []).find(r => r.kind === TEMPLATE_KIND) || null };
    } catch (e) {
        console.warn('[Agent] failed to read the answer text rule:', e);
        return null;
    }
}

const setsOf = rule => String(rule?.params?.sets || '').split(',').map(s => s.trim()).filter(Boolean);

export function ruleText(rule) {
    if (!rule) return t('agent.atr.none');
    const sets = setsOf(rule).map(s => t('agent.atr.set.' + s)).join(', ');
    return t('agent.atr.summary', sets, rule.params?.strength ?? '') + (rule.enabled ? '' : ' · ' + t('ops.off'));
}

export function answerTextCard(state, canEdit) {
    if (!state) return '';
    const actions = canEdit ? `<div class="card__actions">
        <button type="button" class="button button--xs button--dark" data-atr="edit">${esc(t(state.rule ? 'ops.edit' : 'agent.atr.add'))}</button>
        ${state.rule ? `<button type="button" class="button button--xs button--danger" data-atr="remove">${esc(t('ops.delete'))}</button>` : ''}
    </div>` : '';
    return `<section class="card pl-card" data-card="answer-text">
        <div class="card__header card__header--bar">
            <div class="info-tip-head"><h3 class="card__title">${esc(t('agent.atr.title'))}</h3>${infoTip(t('agent.atr.hint'))}</div>
            <span class="card__subtitle">${esc(ruleText(state.rule))}</span>
            ${actions}
        </div>
    </section>`;
}

/** 카드의 버튼을 잇는다 — 바꾼 뒤 {@code reload} 로 카드를 다시 그린다. */
export function bindAnswerTextCard(card, state, versionId, reload) {
    card?.querySelector('[data-atr="edit"]')?.addEventListener('click', () => editRule(state.rule, versionId, reload));
    card?.querySelector('[data-atr="remove"]')?.addEventListener('click', () => removeRule(state.rule, 'agent.atr', reload));
}

async function editRule(rule, versionId, reload) {
    let saved;
    const values = await formModal({
        title: t('agent.atr.title'),
        fields: [
            { key: 'sets', label: t('agent.atr.sets'), type: 'multiselect', required: true, hint: t('agent.atr.sets.hint'),
              options: CHARSETS.map(s => ({ value: s, label: t('agent.atr.set.' + s) })) },
            { key: 'strength', label: t('agent.atr.strength'), type: 'number', min: 0, max: 10, required: true,
              hint: t('agent.atr.strength.hint') },
            { key: 'enabled', label: t('agent.atr.enabled'), type: 'checkbox' }
        ],
        values: { sets: rule ? setsOf(rule) : ['HAN'], strength: rule?.params?.strength ?? 0, enabled: rule ? !!rule.enabled : true },
        submitLabel: t('ops.save'),
        check: v => ((v.sets || []).length ? null : { error: t('agent.atr.sets.required') }),
        save: async v => {
            const body = { kind: KIND, enabled: !!v.enabled,
                params: { sets: (v.sets || []).join(','), strength: String(v.strength) } };
            saved = rule ? await apiPost('/decoding-rules/' + encodeURIComponent(rule.id), body)
                : await apiPost('/decoding-rules' + versionQs(versionId), body);
        },
        failureLabel: t('agent.atr.saveFailed')
    });
    if (!values || !saved) return;
    notify(t('agent.atr.saved'), 'success');
    reload();
}

/** 두 카드가 함께 쓴다 — {@code words} 는 지우는 규칙의 문장이 있는 key 앞머리다. */
async function removeRule(rule, words, reload) {
    if (!rule || !await confirmAction(t(words + '.removeConfirm'), { danger: true, confirmLabel: t('ops.delete') })) return;
    const done = await guard(() => apiPost('/decoding-rules/' + encodeURIComponent(rule.id) + '/delete', {}), t(words + '.removeFailed'));
    if (done === undefined) return;
    reload();
}

// ── MakeDataResponse template 의 구멍 문법(TEMPLATE_GRAMMAR) — 막을 것은 문법이 정하고 규칙은 강도만 갖는다. ──

export function templateRuleText(rule) {
    if (!rule) return t('agent.atr.none');
    return t('agent.tgr.summary', rule.params?.strength ?? '') + (rule.enabled ? '' : ' · ' + t('ops.off'));
}

export function templateCard(state, canEdit) {
    if (!state) return '';
    const rule = state.templateRule;
    const actions = canEdit ? `<div class="card__actions">
        <button type="button" class="button button--xs button--dark" data-tgr="edit">${esc(t(rule ? 'ops.edit' : 'agent.atr.add'))}</button>
        ${rule ? `<button type="button" class="button button--xs button--danger" data-tgr="remove">${esc(t('ops.delete'))}</button>` : ''}
    </div>` : '';
    return `<section class="card pl-card" data-card="template-grammar">
        <div class="card__header card__header--bar">
            <div class="info-tip-head"><h3 class="card__title">${esc(t('agent.tgr.title'))}</h3>${infoTip(t('agent.tgr.hint'))}</div>
            <span class="card__subtitle">${esc(templateRuleText(rule))}</span>
            ${actions}
        </div>
    </section>`;
}

export function bindTemplateCard(card, state, versionId, reload) {
    card?.querySelector('[data-tgr="edit"]')?.addEventListener('click', () => editTemplateRule(state.templateRule, versionId, reload));
    card?.querySelector('[data-tgr="remove"]')?.addEventListener('click', () => removeRule(state.templateRule, 'agent.tgr', reload));
}

async function editTemplateRule(rule, versionId, reload) {
    let saved;
    const values = await formModal({
        title: t('agent.tgr.title'),
        fields: [
            { key: 'strength', label: t('agent.atr.strength'), type: 'number', min: 0, max: 10, required: true,
              hint: t('agent.atr.strength.hint') },
            { key: 'enabled', label: t('agent.atr.enabled'), type: 'checkbox' }
        ],
        values: { strength: rule?.params?.strength ?? 0, enabled: rule ? !!rule.enabled : true },
        submitLabel: t('ops.save'),
        save: async v => {
            const body = { kind: TEMPLATE_KIND, enabled: !!v.enabled, params: { strength: String(v.strength) } };
            saved = rule ? await apiPost('/decoding-rules/' + encodeURIComponent(rule.id), body)
                : await apiPost('/decoding-rules' + versionQs(versionId), body);
        },
        failureLabel: t('agent.tgr.saveFailed')
    });
    if (!values || !saved) return;
    notify(t('agent.atr.saved'), 'success');
    reload();
}
