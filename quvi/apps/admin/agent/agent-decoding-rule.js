/**
 * SQL_AGENT node 카드의 Decoding Rule 요약 — 읽기 전용이다. 규칙을 고치는 곳은 Decoding Rule 화면 하나라 여기는 수와 그 화면으로 가는
 * 길만 둔다. 규칙이 실리는가의 판정은 quvi-data 가 요청을 조립하는 것과 같은 길로 내려 준다 — 화면이 다시 판정하지 않는다.
 */
import { esc, infoTip } from '../shared/ops-common.js';
import { apiGet } from '../core/agent-api.js';

// SQL_AGENT 의 Decoding Rule 안쪽 탭 — 옛 /admin/decoding-rules 도 이리로 넘어온다.
export const DECODING_RULE_PAGE = '/admin/agent#SQL_AGENT/decoding';

const REASONS = ['NOT_VLLM', 'UNKNOWN_FORMAT', 'OLD_PROCESSOR', 'NO_DECODING_PROCESSOR', 'UNCONFIRMED'];

/** 못 읽으면 null — 요약이 없을 뿐 카드는 그대로 선다. */
export async function loadDecodingRuleSummary(versionId) {
    try {
        const qs = versionId ? '?versionId=' + encodeURIComponent(versionId) : '';
        return (await apiGet('/decoding-rules/summary' + qs)) || null;
    } catch (e) {
        console.warn('[Agent] failed to read the Decoding Rule summary:', e);
        return null;
    }
}

export function summaryText(s) {
    if (!s.ruleCount) return I18n.t('agent.dr.none');
    const strength = s.defaultStrength === null || s.defaultStrength === undefined
        ? I18n.t('agent.dr.noDefault') : String(s.defaultStrength);
    const text = I18n.t('agent.dr.summary', s.ruleCount, strength, s.maskCount);
    const off = s.ruleCount - s.enabledCount;
    // 빠진 까닭이 모두 꺼진 기본 강도일 때만 덧붙인다 — 섞였으면 한 까닭으로 말하면 틀린다.
    const leftOut = s.leftOutCount > 0
        ? ' · ' + I18n.t('agent.dr.leftOut', s.leftOutCount) + (s.leftOutByDefaultOff ? ' ' + I18n.t('agent.dr.leftOut.defaultOff') : '')
        : '';
    return text + (off > 0 ? ' · ' + I18n.t('agent.dr.off', off) : '') + leftOut;
}

/** 안쪽 탭 줄의 한 줄 — 손볼 수만 둔다. 칸이 좁고, 기본 강도·Mask 는 바로 아래 목록이 보인다. */
export function sectionText(s) {
    if (!s.ruleCount) return I18n.t('agent.dr.none');
    const off = s.ruleCount - s.enabledCount;
    return [I18n.t('agent.dr.count', s.ruleCount)]
        .concat(s.leftOutCount > 0 ? [I18n.t('agent.dr.leftOut', s.leftOutCount)] : [])
        .concat(off > 0 ? [I18n.t('agent.dr.off', off)] : [])
        .join(' · ');
}

/** 실리지 않는 까닭 한 줄. 실리면 빈 문자열. */
export function notAppliedText(s) {
    if (s.eligible) return '';
    const reason = REASONS.includes(s.ineligibleReason) ? s.ineligibleReason : 'NOT_VLLM';
    return I18n.t('agent.dr.notApplied', I18n.t('agent.dr.reason.' + reason));
}

/**
 * Decoding Rule 탭의 목록 판 위 한 줄 — 그 탭에는 카드가 서지 않으므로 카드가 하던 경고를 여기서 한다. 실리거나 요약을 못 읽었으면(s 가 null)
 * 숨긴다. 꼴은 카드와 같다 — 켜진 규칙이 있을 때만 경고 띠, 없으면 같은 말을 띠 없이 글로.
 */
export function showNotApplied(box, s) {
    const text = s ? notAppliedText(s) : '';
    box.hidden = !text;
    if (!text) return;
    // 안내 띠(alert--info)로 두면 바로 위아래의 main 안내 띠와 같은 색이라 한 덩어리로 읽힌다 — 경고가 아니면 띠를 걷는다.
    const warn = s.enabledCount > 0;
    for (const name of ['alert', 'alert--compact', 'alert--warning']) box.classList.toggle(name, warn);
    box.classList.toggle('settings-hint', !warn);
    box.querySelector('.alert__message').textContent = text;
}

/**
 * @param canOpen Decoding Rule 화면을 열 수 있는 사람인가 — 아니면 링크 없이 글만 선다
 */
export function decodingRuleCard(s, canOpen) {
    if (!s) return '';
    const link = canOpen
        ? `<div class="card__actions"><a class="button button--xs button--dark" href="${DECODING_RULE_PAGE}">${esc(I18n.t('agent.dr.open'))}</a></div>`
        : '';
    const notApplied = notAppliedText(s);
    // 켜진 규칙이 있는데 모델이 받지 못하면 켜진 것처럼 보이며 아무 일도 하지 않는다 — 그때만 경고로 세우고, 규칙이 없으면 같은 말을 글로 둔다.
    const body = !notApplied ? ''
        : s.enabledCount > 0
            ? `<div class="card__body"><div class="alert alert--warning alert--compact"><div class="alert__content">
                <p class="alert__message">${esc(notApplied)}</p></div></div></div>`
            : `<p class="settings-hint card__body">${esc(notApplied)}</p>`;
    return `<section class="card pl-card" data-card="decoding">
        <div class="card__header card__header--bar">
            <div class="info-tip-head"><h3 class="card__title" translate="no">Decoding Rule</h3>${infoTip(I18n.t('agent.dr.hint'))}</div>
            <span class="card__subtitle">${esc(summaryText(s))}</span>
            ${link}
        </div>
        ${body}
    </section>`;
}
