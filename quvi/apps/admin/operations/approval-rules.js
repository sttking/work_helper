/**
 * 범위의 Approval Rule — 승인이 필요한 동작마다 승인 방식·승인할 사람·Permit 의 최장 기간.
 *
 * 동작 목록은 quvi-data 가 준다(지금은 Masking Release 하나) — 동작이 더해져도 이 창은 줄만 늘어난다. 규칙이 없는 동작은 신청할 수
 * 없다는 사실이 줄에 그대로 보인다. 값의 판정(External 은 배포가 승인 endpoint 를 정했을 때만, Custom Role 은 있는 것만,
 * 기간은 1~90일)은 quvi-data 가 하고, 여기서 External 을 잠그는 것은 눌러도 거절될 선택을 미리 막는 편의다.
 *
 * 자기가 선 범위에서만 열린다(Semantic Layer 승인과 같다). 판정은 quvi-data 가 다시 한다.
 */
import { guard, notify, esc, clipCell, formModal, listModal, confirmAction } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/universes-api.js';

// web_quvi operations/approval-rules.js 의 사본 — 읽기·쓰기만 REST 대신 도구(core/universes-api.js의 approvalRules 영역)이고, 저장·지우기는
// 사람이 카드에서 정한다. Custom Role 목록은 그 영역의 값이 함께 싣는다.

const DEFAULT_DAYS = 7;
/** quvi-data 의 MAX_DAYS_CEILING 을 따라 적은 값 — 저기가 바뀌면 함께 바꾼다. */
const MAX_DAYS = 90;

/** 칸에서 승인할 사람 둘을 가르는 값 — quvi-data 의 ApproverKind 와 같은 글자다. */
const UNIVERSE_ADMIN = 'UNIVERSE_ADMIN';
const CUSTOM_ROLE = 'CUSTOM_ROLE';
const BUILT_IN = 'BUILT_IN';
const EXTERNAL = 'EXTERNAL';

// 못 읽은 Custom Role 목록은 던진다 — 빈 목록으로 칸을 그리면 지금 승인할 사람이 Custom Role 인 규칙을 저장하는 순간 Universe Admin 으로 바뀐다.
async function readCustomRoles() {
    return (await apiGet('/api/custom-roles')) || [];
}

const actionLabel = action => I18n.has && I18n.has('resources.approval.action.' + action)
    ? I18n.t('resources.approval.action.' + action) : action;

function deciderCell(rule) {
    if (rule.source === EXTERNAL) return esc(I18n.t('resources.approval.decider.external'));
    if (rule.approverKind === CUSTOM_ROLE) {
        return `<span class="pill pill--neutral">${esc(I18n.t('resources.approval.decider.CUSTOM_ROLE'))}</span> ${clipCell(rule.customRoleName || '#' + rule.customRoleId)}`;
    }
    return esc(I18n.t('resources.approval.decider.' + rule.approverKind));
}

function rowsMarkup(state) {
    return (state.actions || []).map(action => {
        const rule = (state.rules || []).find(r => r.action === action);
        const head = `<td>${esc(actionLabel(action))}</td>`;
        if (!rule) {
            return `<tr data-id="${esc(action)}">${head}
                <td colspan="3"><span class="status-badge status-badge--neutral">${esc(I18n.t('resources.approval.none'))}</span></td>
                <td class="admin-table__actions"><button type="button" class="button button--xs button--primary" data-act="edit">${esc(I18n.t('resources.approval.set'))}</button></td>
            </tr>`;
        }
        return `<tr data-id="${esc(action)}">${head}
            <td><span class="pill pill--neutral">${esc(I18n.t('resources.approval.source.' + rule.source))}</span></td>
            <td class="cell-wrap cell-wrap--min">${deciderCell(rule)}</td>
            <td>${esc(I18n.t('resources.approval.days', rule.maxDays))}</td>
            <td class="admin-table__actions">
                <button type="button" class="button button--xs button--dark" data-act="edit">${esc(I18n.t('ops.edit'))}</button>
                <button type="button" class="button button--xs button--danger" data-act="delete">${esc(I18n.t('ops.delete'))}</button>
            </td>
        </tr>`;
    }).join('');
}

function tableMarkup(state) {
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll">
        <table class="admin-table admin-table--inert-rows">
          <thead><tr>
            <th>${esc(I18n.t('resources.approval.col.action'))}</th>
            <th>${esc(I18n.t('resources.approval.col.source'))}</th>
            <th>${esc(I18n.t('resources.approval.col.decider'))}</th>
            <th>${esc(I18n.t('resources.approval.col.maxDays'))}</th>
            <th class="admin-table__actions"></th>
          </tr></thead>
          <tbody>${rowsMarkup(state)}</tbody>
        </table></div></div>`;
}

/** 칸 값 → quvi-data 에 보낼 규칙. External 은 승인할 사람을 quvi 안에서 가리지 않으므로 Universe Admin 자리표시로 보낸다. */
export function ruleBody(action, v) {
    const external = v.source === EXTERNAL;
    const kind = external ? UNIVERSE_ADMIN : v.approverKind;
    return {
        action,
        source: v.source,
        approverKind: kind,
        customRoleId: kind === CUSTOM_ROLE ? Number(v.customRoleId) : null,
        maxDays: Number(v.maxDays),
    };
}

export async function openApprovalRules(universeId, universeName) {
    const base = '/universes/' + universeId + '/approval-rules';
    let state = await guard(() => apiGet(base), I18n.t('resources.approval.loadFailed'));
    if (!state) return;

    async function edit(action) {
        const roles = await guard(readCustomRoles, I18n.t('resources.approval.customRolesLoadFailed'));
        if (roles === undefined) return;
        const rule = (state.rules || []).find(r => r.action === action);
        const external = !!state.externalAvailable;
        // 지금 규칙이 가리키는 Custom Role 은 목록에 없어도 칸에 둔다 — 칸에 없는 값은 폼이 읽지 못해 저장하면 Universe Admin 으로 바뀐다.
        const roleOptions = roles.map(r => ({ value: String(r.id), label: r.name }));
        if (rule && rule.customRoleId != null && !roleOptions.some(o => o.value === String(rule.customRoleId))) {
            roleOptions.push({ value: String(rule.customRoleId), label: rule.customRoleName || '#' + rule.customRoleId });
        }
        const kindOptions = [
            { value: UNIVERSE_ADMIN, label: I18n.t('resources.approval.decider.UNIVERSE_ADMIN') },
            { value: CUSTOM_ROLE, label: I18n.t(roleOptions.length ? 'resources.approval.decider.CUSTOM_ROLE' : 'resources.approval.decider.customRoleOff'),
              disabled: roleOptions.length === 0 },
        ];
        const builtIn = v => v.source !== EXTERNAL;
        const chosenRole = v => builtIn(v) && v.approverKind === CUSTOM_ROLE;
        const values = await formModal({
            title: I18n.t('resources.approval.edit.title', actionLabel(action)),
            submitLabel: I18n.t('ops.save'),
            fields: [
                { key: 'action', type: 'static', label: I18n.t('resources.approval.f.action'), html: esc(actionLabel(action)) },
                { key: 'source', type: 'select', label: I18n.t('resources.approval.f.source'),
                  hint: I18n.t('resources.approval.f.source.hint'),
                  options: [
                      { value: BUILT_IN, label: I18n.t('resources.approval.source.BUILT_IN') },
                      { value: EXTERNAL, label: I18n.t(external ? 'resources.approval.source.EXTERNAL' : 'resources.approval.source.externalOff'), disabled: !external },
                  ] },
                { key: 'approverKind', type: 'select', label: I18n.t('resources.approval.f.decider'),
                  hint: I18n.t('resources.approval.f.decider.hint'), options: kindOptions, visibleWhen: builtIn },
                { key: 'customRoleId', type: 'select', label: I18n.t('resources.approval.f.customRole'),
                  options: roleOptions.length ? roleOptions : [{ value: '', label: I18n.t('resources.approval.f.customRole.none') }],
                  visibleWhen: chosenRole },
                { key: 'maxDays', type: 'number', label: I18n.t('resources.approval.f.maxDays'), min: 1, max: MAX_DAYS, required: true,
                  hint: I18n.t('resources.approval.f.maxDays.hint') },
            ],
            values: {
                // 배포가 승인 endpoint 를 잃은 External 규칙도 External 로 서 있다 — 조용히 Built-in 으로 바꿔 저장하지 않고 quvi-data 의 거절을 보인다.
                source: rule ? rule.source : BUILT_IN,
                approverKind: rule && rule.approverKind === CUSTOM_ROLE ? CUSTOM_ROLE : UNIVERSE_ADMIN,
                customRoleId: rule && rule.customRoleId != null ? String(rule.customRoleId) : (roleOptions[0] ? roleOptions[0].value : ''),
                maxDays: rule ? rule.maxDays : DEFAULT_DAYS,
            },
            check: v => {
                if (chosenRole(v) && !v.customRoleId) return { error: I18n.t('resources.approval.customRoleRequired'), field: 'customRoleId' };
                // 비운 칸은 0 으로 실려 quvi-data 가 거절하지만, 그 거절은 칸을 짚지 못한다 — 보내기 전에 칸을 짚어 둔다.
                if (!Number.isInteger(v.maxDays) || v.maxDays < 1 || v.maxDays > MAX_DAYS) {
                    return { error: I18n.t('resources.approval.maxDaysRange'), field: 'maxDays' };
                }
                return null;
            },
            save: async v => { await apiPost(base, ruleBody(action, v)); },
            failureLabel: I18n.t('resources.approval.saveFailed'),
        });
        if (values) notify(I18n.t('resources.approval.saved'), 'success');
    }

    async function remove(action) {
        if (!await confirmAction(I18n.t('resources.approval.delete.confirm', actionLabel(action)),
            { danger: true, confirmLabel: I18n.t('ops.delete') })) return;
        const done = await guard(() => apiPost(base + '/' + encodeURIComponent(action) + '/delete', {}),
            I18n.t('resources.approval.deleteFailed'));
        if (done === undefined) return;
        notify(I18n.t('resources.approval.deleted'), 'success');
    }

    // 처음은 방금 읽은 것으로 그린다 — 열자마자 다시 읽으면 창이 빈 본문으로 섰다가 표가 오며 커져 자리를 옮긴다.
    let justRead = true;
    await listModal({
        title: I18n.t('resources.approval.title') + ' — ' + (universeName || ''),
        help: I18n.t('resources.approval.help'),
        // 쓴 뒤마다 다시 읽는다 — 화면이 자기 추측으로 줄을 고치지 않는다.
        render: async () => {
            if (justRead) {
                justRead = false;
                return tableMarkup(state);
            }
            try {
                state = await apiGet(base);
            } catch (e) {
                return Loading.failHtml(e && e.message ? e.message : String(e));
            }
            return tableMarkup(state);
        },
        onAction: async (act, action) => {
            if (act === 'edit') await edit(action);
            else if (act === 'delete') await remove(action);
        },
    });
}
