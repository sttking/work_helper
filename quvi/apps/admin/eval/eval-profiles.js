/**
 * web_quvi eval/eval/eval-profiles.js 가운데 머리줄 ⋯ 의 목록 창 — Eval Profile 은 Eval Case 를 돌릴 때 실행한 사람 대신
 * 싣는 Request Attribute 묶음이다. 목록은 operator tool ReadEval 이 설정 영역(area evalProfiles)으로 읽는다. 등록·수정·삭제는
 * 채팅에서 에이전트가 EditEval 로 한다 — 이 창은 누구에게나 보기만 한다.
 */
import { esc, listModal } from '../shared/ops-common.js';
import { EvalAPI } from '../core/eval-api.js';

// null 은 "못 읽음" 이다 — 빈 목록(등록된 것이 없음)과 다르다.
async function load() {
    try {
        return (await EvalAPI.evalProfiles()) || [];
    } catch (e) {
        return null;
    }
}

function summary(attributes) {
    return Object.entries(attributes || {})
        .map(([name, value]) => name + ' = ' + (Array.isArray(value) ? '[' + value.join(', ') + ']' : value))
        .join('\n');
}

function tableOf(rows) {
    return `
      <div class="admin-table-wrapper">
        <table class="admin-table admin-table--inert-rows">
          <thead><tr><th>${esc(I18n.t('eval_main.profile.name'))}</th><th>${esc(I18n.t('eval_main.profile.attributes'))}</th></tr></thead>
          <tbody>${rows.map(p => `<tr>
            <td><span class="pill pill--purple">${esc(p.name)}</span></td>
            <td class="cell-wrap"><pre class="code-preview code-preview--block">${esc(summary(p.attributes))}</pre></td>
          </tr>`).join('')}</tbody>
        </table>
      </div>`;
}

export async function renderProfiles() {
    const rows = await load();
    if (rows === null) return `<p class="alert alert--compact alert--error">${esc(I18n.t('eval_main.profile.loadFailed'))}</p>`;
    return `
      <div class="admin-filters">
        <span class="admin-filter-count">${I18n.t('eval_main.profile.count', `<strong>${rows.length}</strong>`)}</span>
      </div>
      ${rows.length === 0
          ? `<p class="admin-table-empty">${esc(I18n.t('eval_main.profile.empty'))}</p>`
          : tableOf(rows)}`;
}

export function openProfiles() {
    return listModal({
        title: I18n.t('eval_main.profile.title'),
        help: I18n.t('eval_main.profile.help'),
        render: renderProfiles
    });
}
