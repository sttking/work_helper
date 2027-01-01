/**
 * License — 이 배포의 License(배포처·기한·남은 날·상태·설명), 읽기만. web_quvi 의 API Key 화면 자리에 선다: v4.0 에서 계약 기한은
 * API Key 가 아니라 License 가 싣는다(#10931). 옮길 원본 화면이 없어 문장은 quvi-data 의 거절 문구(DeploymentLicense#refusal)와
 * System Admin 의 MCP 안내(McpCustomContext#licenseLine)의 뜻을 따른다.
 *
 * 계약: License 가 서비스를 거절하는 동안(만료·없음·틀림)에는 그 읽기(ReadResources area license)도 서버의 관문이 거절 문구로
 * 답한다 — 그 문구가 기한·배포처·할 일을 적으므로 화면은 그것을 오류 줄로 그대로 보인다.
 */
import { el, esc, infoTip } from '../shared/ops-common.js';
import { LicenseAPI } from '../core/license-api.js';

// quvi-data DeploymentLicense.NOTICE_DAYS 와 같아야 한다 — 서버가 매일 로그와 MCP 안내에 남은 날을 싣기 시작하는 날과 화면의 경고가
// 갈리면, 한쪽만 경고한다.
const NOTICE_DAYS = 30;

// 판정 칩의 색 — 서비스하는가로 읽는다. 기한이 가까우면 valid 도 warning 이다.
const TONE = { valid: 'success', development: 'neutral', expired: 'error', missing: 'error', invalid: 'error' };

let openToken = 0;

function soon(license) {
    return license.status === 'valid' && typeof license.daysLeft === 'number' && license.daysLeft <= NOTICE_DAYS;
}

function badgeHtml(license) {
    const tone = soon(license) ? 'warning' : TONE[license.status] || 'neutral';
    return `<span class="status-badge status-badge--${tone}">${esc(I18n.t('resources.license.status.' + license.status))}</span>`;
}

function daysLeftText(days) {
    if (typeof days !== 'number') return '—';
    if (days === 0) return I18n.t('resources.license.daysLeft.lastDay');
    return days > 0 ? I18n.t('resources.license.daysLeft.left', days) : I18n.t('resources.license.daysLeft.past', -days);
}

function alertHtml(tone, text) {
    return `<div class="alert alert--${tone}" role="${tone === 'error' ? 'alert' : 'status'}"><div class="alert__content">`
        + `<div class="alert__message">${esc(text)}</div></div></div>`;
}

// 서비스하지 않는 상태·기한이 가까운 상태는 할 일까지 눈에 남긴다(i 로 접지 않는다). 기한 안에서 넉넉하면 줄이 없다.
function noticeHtml(license) {
    if (soon(license)) {
        return alertHtml('warning', I18n.t('resources.license.notice.soon', license.expires, license.daysLeft, license.deployment));
    }
    switch (license.status) {
        case 'valid': return '';
        case 'development': return alertHtml('info', I18n.t('resources.license.notice.development'));
        case 'expired': return alertHtml('error', I18n.t('resources.license.notice.expired', license.expires, license.deployment));
        case 'missing': return alertHtml('error', I18n.t('resources.license.notice.missing'));
        case 'invalid': return alertHtml('error', I18n.t('resources.license.notice.invalid'));
        default: return '';
    }
}

function rowHtml(key, valueHtml) {
    return `<div class="kv-list__row"><span class="kv-list__key">${esc(I18n.t(key))}</span>`
        + `<span class="kv-list__value">${valueHtml}</span></div>`;
}

function showNotice(html) {
    el('licenseNotice').innerHTML = html;
    el('licenseNotice').hidden = !html;
}

function render(license) {
    const value = v => (v == null || v === '' ? '—' : esc(v));
    showNotice(noticeHtml(license));
    el('licenseFields').innerHTML = [
        rowHtml('resources.license.field.status', badgeHtml(license)),
        rowHtml('resources.license.field.deployment', value(license.deployment)),
        rowHtml('resources.license.field.expires', value(license.expires)),
        rowHtml('resources.license.field.daysLeft', esc(daysLeftText(license.daysLeft))),
        rowHtml('resources.license.field.note', value(license.note)),
        rowHtml('resources.license.field.id', license.id ? `<code>${esc(license.id)}</code>` : '—')
    ].join('');
    el('licenseCard').hidden = false;
}

export const License = {
    mount() {
        el('licenseTip').innerHTML = infoTip(I18n.t('resources.license.hint'));
    },
    /** 화면이 설 때마다 새로 읽는다 — 켜진 채 기한을 넘는 배포가 있다. */
    async open() {
        const mine = ++openToken;
        el('licenseCard').hidden = true;
        showNotice(Loading.html());
        let license;
        try {
            license = await LicenseAPI.get();
        } catch (e) {
            if (mine !== openToken) return;
            // 거절 문구가 곧 이 배포의 상태다 — "불러오지 못했다" 앞말을 붙이지 않는다.
            showNotice(alertHtml('error', e && e.message ? e.message : I18n.t('resources.license.loadFailed')));
            return;
        }
        if (mine !== openToken) return;
        render(license);
    }
};
