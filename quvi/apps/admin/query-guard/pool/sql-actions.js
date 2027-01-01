// 상태를 바꾸는 조작 — 건별(demote/requeue/delete) · 고른 것 일괄 · 직접 등록.
//
// demote/requeue 에 note 를 싣지 않는다. 운영자가 했다는 사실은 전이 사유(HUMAN_DECLARE_SLOW·HUMAN_REQUEUE)가
// 이미 말하고 상세가 그것을 화면 언어로 읽어 준다. 고정 문구를 note 로 실으면 누른 사람의 화면 언어가 DB 에
// 박혀 다른 언어의 운영자가 그것을 읽는다.
import { fetchJson, postForm } from '../core/query-guard-helpers.js';
import { resolveDbConnectionId, noConnectionMessage } from '../core/query-guard-connection.js';
import { formModal } from '../../shared/ops-common.js';
import { S, go } from '../core/query-guard-nav.js';
import { SQL_API, selected } from './pool-state.js';
import { syncBulkControls } from './row-select.js';
import { reloadPoolIfShown } from './list.js';
import { loadPoolSummary } from './summary.js';

function post() { return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' }; }

/** 한 건을 바꾼 뒤 — page 를 떠나 목록으로(주소에서 sql 이 걷힌다), 바뀐 목록과 건수를 다시 읽는다. */
function afterChange() {
    // sql-page.js 를 가져오지 않고 주소만 고친다 — 그쪽이 이 모듈을 가져오므로 순환 import 가 된다.
    // replace 라 바뀐(또는 지운) SQL 이 뒤로 가기에 남지 않는다.
    if (S.sql != null) go({ sql: null }, false);
    reloadPoolIfShown();
    loadPoolSummary();
}

/**
 * 한 건에 조작을 건다 — 문구·경로·실패 키는 일괄과 같은 BULK_PLANS 에서 읽는다.
 * ConfirmDialog 는 메시지를 escape 한다 — 마크업 없이 평문으로.
 */
async function runOne(kind, id, state) {
    const plan = BULK_PLANS[kind];
    const ok = await ConfirmDialog.show(plan.rowConfirm(id, state), plan.dialog());
    if (!ok) return;
    try {
        await fetchJson(SQL_API + '/' + id + plan.path, post());
        SemanticUtils.showAlert(plan.rowDone(id));
        afterChange();
    } catch (e) {
        SemanticUtils.showAlert(I18n.t(plan.failedKey, e.message), 'error');
    }
}

// demote 는 행을 지우지 않고 상태만 바꾼다 — 확인 문구가 이력 삭제를 말하면 사실이 아니다.
export function demoteSafe(id) { return runOne('demote', id); }

/**
 * CANDIDATE 로 옮겨 야간 실측이 재심하게 하고, 통과해야 SAFE 가 된다. 처리 표시만 남기고 차단을
 * 그대로 두면 운영자가 무엇을 바꿨는지 말할 수 없으므로 상태 자체를 바꾼다.
 */
export function requeueBlocked(id) { return runOne('requeue', id); }

/**
 * 완전 삭제 — 행과 이력을 함께 지운다. demote/requeue 와 성격이 다르다: 그 둘은 "상태가 틀렸다"의
 * 교정이고 이력이 남지만, 여기는 "이 행은 애초에 없어야 한다"라 남는 게 없다(잘못 등록한 SQL).
 * 그래서 confirm 문구가 되돌릴 수 없음과 이력까지 사라짐을 둘 다 말한다.
 *
 * <p>SAFE 행을 지우면 유사도 기준점이 줄어 비슷한 질의가 차단될 수 있다 — 잘못 등록한 SQL 을
 * 치우는 것이 목적이므로 그게 의도지만, 문구로 알려 주지 않으면 부작용을 모르고 누른다.</p>
 */
export function deleteSql(key, id) { return runOne('delete', id, key); }

/**
 * 고른 항목에 조작을 건다. 삭제는 서버가 <b>한 트랜잭션</b>으로 받으므로(bulk/delete) 절반만
 * 지워지지 않는다. demote/requeue 는 건별 API 를 순차 호출한다 — 상태 전이는 각자 전제 조건을
 * 검사하고(예: BLOCKED 만 requeue 가능) 한 건이 걸려도 나머지는 진행하는 게 맞다.
 */
export async function runBulk(kind) {
    const ids = Array.from(selected);
    if (ids.length === 0) return;
    const n = ids.length;
    const plan = BULK_PLANS[kind];
    const ok = await ConfirmDialog.show(plan.confirm(n, S.state), plan.dialog());
    if (!ok) return;

    const count = document.getElementById('poolPicked');
    const pressed = document.querySelector('#poolBulk [data-bulk="' + kind + '"]');
    document.querySelectorAll('#poolBulk [data-bulk]').forEach(function (b) { b.disabled = true; });
    Loading.button(pressed, true);
    try {
        let done = 0;
        const failures = [];
        if (kind === 'delete') {
            const res = await fetchJson(SQL_API + '/bulk/delete', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ ids: ids })
            });
            done = (res && res.deleted != null) ? Number(res.deleted) : n;
        } else {
            for (const id of ids) {
                if (count) count.textContent = I18n.t('query_guard.pool.bulk.processing', done + failures.length + 1, n);
                try {
                    await fetchJson(SQL_API + '/' + id + plan.path, post());
                    done++;
                } catch (e) {
                    failures.push({ id: id, message: e && e.message ? e.message : String(e) });
                }
            }
        }
        if (failures.length) console.warn('[Query Guard] bulk ' + kind + ' failures:', failures);
        SemanticUtils.showAlert(plan.done(done) + (failures.length ? ' · ' + failedSummary(failures) : ''),
            failures.length ? 'info' : 'success');
    } catch (e) {
        SemanticUtils.showAlert(I18n.t(plan.failedKey, e.message), 'error');
    } finally {
        // 목록 재조회가 실패해도 bulkbar 는 풀어 준다 — loadPool 안의 sync 에만 맡기면 잠긴 채 남는다.
        Loading.button(pressed, false);
        selected.clear();
        syncBulkControls();
        reloadPoolIfShown();
        loadPoolSummary();
    }
}

// toast 는 앞쪽 몇 건의 id 와 첫 사유만 — 전체 목록은 console 에 남긴다.
const FAILED_IDS_SHOWN = 5;
function failedSummary(failures) {
    const ids = failures.slice(0, FAILED_IDS_SHOWN).map(function (f) { return f.id; }).join(', #');
    return I18n.t('query_guard.pool.bulk.failedCount', failures.length,
        ids + (failures.length > FAILED_IDS_SHOWN ? ' …' : ''), failures[0].message);
}

/** 조작별로 다른 것: 확인 문구·경로·완료 문구(건별 rowConfirm/rowDone · 일괄 confirm/done). 전이된 행은 다른 상태로 가므로 지금 목록에서 빠진다. */
const BULK_PLANS = {
    demote: {
        failedKey: 'query_guard.pool.demote.failed',
        path: '/demote',
        dialog: function () { return { title: I18n.t('query_guard.pool.demote.dialogTitle'), confirmLabel: I18n.t('query_guard.pool.action.demote'), danger: true }; },
        rowConfirm: function (id) { return I18n.t('query_guard.pool.demote.confirm', id); },
        rowDone: function (id) { return I18n.t('query_guard.pool.demote.done', id); },
        confirm: function (n) { return I18n.t('query_guard.pool.demote.bulkConfirm', n); },
        done: function (n) { return I18n.t('query_guard.pool.demote.bulkDone', n); },
    },
    requeue: {
        failedKey: 'query_guard.pool.requeue.failed',
        path: '/requeue',
        dialog: function () { return { title: I18n.t('query_guard.pool.requeue.dialogTitle'), confirmLabel: I18n.t('query_guard.pool.action.requeue') }; },
        rowConfirm: function (id) { return I18n.t('query_guard.pool.requeue.confirm', id); },
        rowDone: function (id) { return I18n.t('query_guard.pool.requeue.done', id); },
        confirm: function (n) { return I18n.t('query_guard.pool.requeue.bulkConfirm', n); },
        done: function (n) { return I18n.t('query_guard.pool.requeue.bulkDone', n); },
    },
    delete: {
        failedKey: 'query_guard.pool.delete.failed',
        path: '/delete',
        dialog: function () { return { title: I18n.t('query_guard.pool.delete.dialogTitle'), confirmLabel: I18n.t('query_guard.common.delete'), danger: true }; },
        rowConfirm: function (id, state) {
            return I18n.t('query_guard.pool.delete.confirm', id)
                + (state === 'safe' ? ' ' + I18n.t('query_guard.pool.delete.safeNote') : '');
        },
        rowDone: function (id) { return I18n.t('query_guard.pool.delete.done', id); },
        confirm: function (n, state) {
            return I18n.t('query_guard.pool.delete.bulkConfirm', n)
                + (state === 'safe' ? ' ' + I18n.t('query_guard.pool.delete.safeNote') : '');
        },
        done: function (n) { return I18n.t('query_guard.pool.delete.bulkDone', n); },
    }
};

/** @return 등록됐으면 true — 실패면 false 라 부르는 쪽이 고치던 값을 다시 띄운다. */
export async function injectSafe(sql) {
    const connId = await resolveDbConnectionId();
    if (connId == null) {
        SemanticUtils.showAlert(noConnectionMessage('query_guard.common.noConnection'), 'error');
        return false;
    }
    try {
        const res = await fetchJson(SQL_API + '/inject', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ dbConnectionId: connId, sql: sql })
        });
        // 같은 SQL 은 해시로 한 행이라 재등록은 아무것도 바꾸지 않는다 — 그때 "등록되었습니다"라고
        // 하면 거짓이고, 운영자는 목록 건수가 늘지 않는 것을 보고 기능이 고장났다고 읽는다.
        const outcome = res && res.outcome;
        if (outcome === 'ALREADY_SAFE') {
            SemanticUtils.showAlert(I18n.t('query_guard.pool.inject.alreadySafe', res.id != null ? res.id : '?'), 'info');
        } else if (outcome === 'PROMOTED') {
            SemanticUtils.showAlert(I18n.t('query_guard.pool.inject.promoted', res.id));
        } else {
            SemanticUtils.showAlert(I18n.t('query_guard.pool.inject.added'));
        }
        reloadPoolIfShown();
        loadPoolSummary();
        return true;
    } catch (e) {
        SemanticUtils.showAlert(I18n.t('query_guard.pool.inject.failed', e.message), 'error');
        return false;
    }
}

/**
 * 사람이 직접 등록(HUMAN_INJECTION) — SQL 한 건이나 파일 하나. 파일이 있으면 파일이 이긴다 — 둘 다 채운 채
 * 누르면 어느 쪽이 들어갔는지 모호해지므로 확인 문구가 무엇으로 처리하는지 못박는다.
 * 실패하면 고치던 SQL·고른 파일을 든 채 열려 있다 — 사유는 submitBulkInject·injectSafe 가 띄운다.
 */
export async function openInjectForm() {
    await formModal({
        title: I18n.t('query_guard.pool.action.addSafeSql'),
        submitLabel: I18n.t('query_guard.common.add'),
        values: {},
        fields: [
            // 편집기·자동완성이 아직 없는 이유는 Similarity Probe 칸의 주석과 같다(fragments/pool.html).
            { key: 'sql', label: 'SQL', type: 'textarea', placeholder: 'SELECT ...' },
            // 일괄 업로드 — 게이트는 안전 SQL 이 최소 건수에 닿아야 차단을 시작하므로, 한 건씩
            // 넣게 하면 신규 연결에서 기능이 켜지지 않는다(Q-024 cold-start seed).
            { key: 'file', label: I18n.t('query_guard.pool.inject.bulkUpload'), type: 'file', accept: '.xlsx,.xls,.csv',
              title: I18n.t('query_guard.pool.inject.uploadTitle'), subtitle: I18n.t('query_guard.pool.inject.uploadSubtitle') },
        ],
        check: function (v) {
            if (v.file) return { warn: I18n.t('query_guard.pool.inject.bulkConfirm', v.file.name) };
            if (!v.sql || !v.sql.trim()) return { error: I18n.t('query_guard.pool.inject.enterSqlOrFile') };
            return { warn: I18n.t('query_guard.pool.inject.confirm') };
        },
        save: async v => (v.file ? await submitBulkInject(v.file) : await injectSafe(v.sql.trim())) ? undefined : false,
    });
}

/** 일괄 등록 — 파일을 그대로 서버로 올린다(파싱은 web_quvi 의 SpreadsheetParser). */
async function submitBulkInject(file) {
    const connId = await resolveDbConnectionId();
    if (connId == null) {
        SemanticUtils.showAlert(noConnectionMessage('query_guard.common.noConnection'), 'error');
        return false;
    }
    const form = new FormData();
    form.append('file', file);
    form.append('dbConnectionId', connId);
    try {
        const data = await postForm(SQL_API + '/inject/bulk', form) || {};
        const skipped = data.skipped || [];
        const created = Number(data.created || 0);
        const promoted = Number(data.promoted || 0);
        const already = Number(data.alreadySafe || 0);
        const dupInFile = Number(data.duplicateInFile || 0);
        // "N건 등록"으로 뭉치면 재업로드에도 같은 숫자가 나와 운영자가 "등록이 안 된다"고 읽는다.
        // pool 은 물리 SQL 정확-일치 단위라 같은 SQL 은 행이 늘지 않는 것이 정상 — 그 사실을 말해 준다.
        const parts = [I18n.t('query_guard.pool.inject.newlyAdded', created)];
        if (promoted) parts.push(I18n.t('query_guard.pool.inject.stateChanged', promoted));
        if (already) parts.push(I18n.t('query_guard.pool.inject.alreadyInPool', already));
        if (dupInFile) parts.push(I18n.t('query_guard.pool.inject.dupInFile', dupInFile));
        // 걸러진 줄은 숫자만 주면 파일에서 못 찾는다 — 시트의 행 번호(헤더가 1행)를 그대로 보여준다.
        if (skipped.length) {
            parts.push(I18n.t('query_guard.pool.inject.skipped', skipped.length,
                skipped.map(function (s) { return s.line; }).join(', ')));
        }
        SemanticUtils.showAlert(parts.join(' · '),
            (created === 0 || skipped.length) ? 'warning' : 'success');
        reloadPoolIfShown();
        loadPoolSummary();
        return true;
    } catch (e) {
        SemanticUtils.showAlert(I18n.t('query_guard.pool.inject.bulkFailed', e.message), 'error');
        return false;
    }
}
