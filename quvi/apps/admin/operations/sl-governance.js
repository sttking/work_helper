/**
 * 범위의 Semantic Layer 승인 — Semantic Table Owner.
 *
 * 규칙(남의 PR 은 승인 한 명, 자기 PR 은 Maintainer 만, 오너가 있는 Semantic Table 이 바뀌면 오너 승인)은 고르는 값이
 * 아니라서 여기 칸이 없다 — 창 위에 사실로 적기만 한다. 둘째 사람을 요구할지는 Universe 설정이 아니라 사람에게
 * 준 역할(Approver·Maintainer)이 정한다. 고르는 것은 Semantic Table 마다 누가 오너인가뿐이다.
 *
 * 자기가 선 범위에서만 열린다(범위 안의 내용물은 역할이 아니라 범위로 갈린다). 판정은 quvi-data 가 다시 한다.
 */
import { guard, notify, esc, infoTip, formModal, personNameHtml } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/universes-api.js';

// web_quvi operations/sl-governance.js 의 사본 — 읽기·쓰기만 REST 대신 도구(core/universes-api.js 의 tableOwners·users 영역)이고, 오너
// 저장은 사람이 카드에서 정한다. 저장 뒤의 표는 영역을 다시 읽은 것이다(web_quvi 는 저장 응답이 표 전체였다).

let users = null;

// 못 읽은 목록은 담아 두지 않고 던진다 — 빈 목록으로 오너 칸을 그리면 지금 오너가 체크되지 않은 채 저장되어 지워진다.
async function loadUsers() {
    if (users === null) {
        users = (await apiGet('/api/users')) || [];
    }
    return users;
}

// 지금 오너는 목록에 없어도(비활성·범위 밖) 칸에 둔다 — 칸에 없는 값은 폼이 읽지 못해 저장하면 그 오너가 지워진다.
function ownerOptions(people, current) {
    const options = new Map(people.map(u => [u.userId, (u.userNm || u.userId) + ' (' + u.userId + ')']));
    current.forEach(o => {
        if (!options.has(o.userId)) options.set(o.userId, (o.userNm || o.userId) + ' (' + o.userId + ')');
    });
    return Array.from(options, ([value, label]) => ({ value, label }));
}

// 한 소스에 같은 이름 테이블이 여럿(다른 schema)이면 그 줄들에 database·schema 를 단다 — 이름만으로는 어느
// 테이블의 오너인지 가릴 수 없다. 비어 있으면 그 소스의 기본값이다.
function sharedTableNames(models) {
    const count = new Map();
    (models || []).forEach(m => {
        const k = m.sourceId + '\u0000' + String(m.tableName || '').toLowerCase();
        count.set(k, (count.get(k) || 0) + 1);
    });
    return m => count.get(m.sourceId + '\u0000' + String(m.tableName || '').toLowerCase()) > 1;
}

function tableLocation(m) {
    const parts = [m.dbName, m.schemaName].filter(Boolean);
    return parts.length ? parts.join('.') + '.' + m.tableName : m.tableName + ' (' + I18n.t('resources.gov.defaultSchema') + ')';
}

function modelLabel(m, shared) {
    const name = m.semanticTableName || m.tableName;
    return shared(m) ? name + ' — ' + tableLocation(m) : name;
}

function ownerNames(owners, kind) {
    const list = (owners || []).filter(o => o.kind === kind);
    return list.length ? list.map(o => personNameHtml(o.userId, o.userNm)).join(', ') : '—';
}

export async function openSlGovernance(universeId, universeName) {
    let gov = await guard(() => apiGet('/universes/' + universeId + '/sl-governance'), I18n.t('resources.gov.loadFailed'));
    if (!gov) return;

    const restoreTo = document.activeElement;
    const overlay = document.createElement('div');
    overlay.className = 'modal modal--scroll';
    document.body.appendChild(overlay);

    const close = () => {
        overlay.remove();
        if (restoreTo && document.contains(restoreTo)) restoreTo.focus();
    };

    const render = () => {
        const shared = sharedTableNames(gov.tables);
        overlay.innerHTML = `
          <div class="modal__container modal__container--xl" role="dialog" aria-modal="true" aria-label="${esc(I18n.t('resources.gov.title'))}">
            <div class="modal__header modal__header--bar">
              <h2 class="modal__title">${esc(I18n.t('resources.gov.title'))} — ${esc(universeName || '')}</h2>
              <button type="button" class="modal__close" data-act="close" aria-label="${esc(I18n.t('ops.close'))}">&times;</button>
            </div>
            <div class="modal__body">
              <div class="alert alert--info alert--compact"><div class="alert__content"><div class="alert__message">
                ${esc(I18n.t('resources.gov.rules'))}
              </div></div></div>
              <div class="info-tip-head"><h3 class="form__label" style="margin:16px 0 8px;">${esc(I18n.t('resources.gov.owner.title'))}</h3>${infoTip(I18n.t('resources.gov.owner.hint'))}</div>
              <div class="admin-table-wrapper"><div class="admin-table-scroll">
                <table class="admin-table admin-table--inert-rows">
                  <thead><tr>
                    <th>${esc(I18n.t('resources.gov.col.model'))}</th>
                    <th>${esc(I18n.t('resources.gov.owner.business'))}</th>
                    <th>${esc(I18n.t('resources.gov.owner.it'))}</th>
                    <th class="admin-table__actions"></th>
                  </tr></thead>
                  <tbody>${(gov.tables || []).map((m, i) => `
                    <tr>
                      <td class="cell-wrap">${esc(modelLabel(m, shared))}${m.semanticTableName ? '' : ` <span class="pill pill--neutral">${esc(I18n.t('resources.gov.notInMain'))}</span>`}</td>
                      <td>${ownerNames(m.owners, 'BUSINESS')}</td>
                      <td>${ownerNames(m.owners, 'IT')}</td>
                      <td class="admin-table__actions"><button type="button" class="button button--xs button--dark" data-edit="${i}">${esc(I18n.t('ops.edit'))}</button></td>
                    </tr>`).join('') || `<tr><td colspan="4" class="admin-table-empty">${esc(I18n.t('resources.gov.noModels'))}</td></tr>`}
                  </tbody>
                </table>
              </div></div>
            </div>
            <div class="modal__footer">
              <div class="modal__footer-right">
                <button type="button" class="button button--sm button--dark" data-act="close">${esc(I18n.t('ops.close'))}</button>
              </div>
            </div>
          </div>`;
        overlay.querySelectorAll('[data-act="close"]').forEach(b => b.addEventListener('click', close));
        overlay.querySelectorAll('[data-edit]').forEach(b => b.addEventListener('click',
            () => editOwners(gov.tables[Number(b.getAttribute('data-edit'))], shared)));
    };

    async function editOwners(model, shared) {
        const people = await guard(loadUsers, I18n.t('resources.gov.usersLoadFailed'));
        if (!people) return;
        const current = model.owners || [];
        const options = ownerOptions(people, current);
        let next;
        const values = await formModal({
            title: I18n.t('resources.gov.owner.title') + ' — ' + modelLabel(model, shared),
            submitLabel: I18n.t('ops.save'),
            fields: [
                { key: 'business', label: I18n.t('resources.gov.owner.business'), type: 'multiselect', options },
                { key: 'it', label: I18n.t('resources.gov.owner.it'), type: 'multiselect', options,
                  hint: I18n.t('resources.gov.owner.hint') }
            ],
            values: {
                business: current.filter(o => o.kind === 'BUSINESS').map(o => o.userId),
                it: current.filter(o => o.kind === 'IT').map(o => o.userId)
            },
            save: async v => {
                const owners = (v.business || []).map(id => ({ userId: id, kind: 'BUSINESS' }))
                    .concat((v.it || []).filter(id => !(v.business || []).includes(id)).map(id => ({ userId: id, kind: 'IT' })));
                next = await apiPost('/universes/' + universeId + '/table-owners',
                    { sourceId: model.sourceId, dbName: model.dbName, schemaName: model.schemaName, tableName: model.tableName, owners });
            },
            failureLabel: I18n.t('resources.gov.saveFailed')
        });
        if (!values) return;
        gov = next;
        notify(I18n.t('resources.gov.saved'), 'success');
        render();
    }

    overlay.addEventListener('keydown', ev => { if (ev.key === 'Escape') close(); });
    render();
}
