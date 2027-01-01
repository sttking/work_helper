// 게이트 차단 기준 (차단 임계 · 차단 시작 최소 건수) — 실험과 저장을 같은 컨트롤이 겸한다.
// 슬라이더를 움직이면 서버가 그 값을 비교값으로 다시 보이고(미저장), 그대로 저장할 수 있다.
// 차단 임계는 판정마다 기록될 뿐 PASS·BLOCK 을 바꾸지 않는다 — Verdict 가 정한다.
//
// 저장하면 다음 판정부터 즉시 적용된다 — resolver 가 연결별 값을 캐시하지 않기 때문이고, 그
// 결정의 근거가 이 화면이다("운영자가 바꾼 차단 기준이 반영되지 않는" 조용한 오류를 피한다).
//
// 저장 전 확인 다이얼로그는 두지 않는다 — 관례상 confirm 은 삭제 전용이다.
import { fetchJson } from '../core/query-guard-helpers.js';
import { resolveDbConnectionId, noConnectionMessage } from '../core/query-guard-connection.js';
import { probeEl } from './probe-dom.js';
import { runProbeSearch, hasProbe } from './probe.js';
import { loadPoolSummary } from './summary.js';

/**
 * 서버에 <b>저장된</b> 차단 기준 + 공통 기본값. 컨트롤의 현재 값과 비교해 dirty 를 판단하므로
 * 저장 성공 후에만 갱신한다 — 실험값으로 덮으면 "저장 안 된 변경"이 저장된 것처럼 보인다.
 */
let savedOp = null;

/** 연결이 바뀌면 버린다 — 이전 연결 값을 남겨두면 그 값으로 저장할 수 있다. */
export function clearSavedOp() { savedOp = null; }

/** 서버가 준 유효값으로 컨트롤을 채운다. 슬라이더의 "저장값"은 이 함수가 단독으로 소유한다. */
export async function loadOperatingPoint() {
    const connId = await resolveDbConnectionId();
    if (connId == null) return;
    try {
        savedOp = await fetchJson('/api/query-guard/connection-setting/' + connId);
    } catch (e) {
        // 차단 기준을 못 읽어도 목록·프로브는 쓸 수 있어야 하므로 탭 로드를 막지 않는다.
        console.warn('[Query Guard] block criteria lookup failed — controls disabled:', e);
        savedOp = null;
        renderOpState();
        return;
    }
    syncOpControls();
    renderOpState();
}

/** 컨트롤을 savedOp 의 유효값으로 채운다 — 로드·되돌리기·저장 직후가 모두 이 한 곳을 쓴다. */
function syncOpControls() {
    probeEl('probe-threshold').value = savedOp.similarityBlockThreshold;
    probeEl('probe-threshold-value').textContent = Number(savedOp.similarityBlockThreshold).toFixed(2);
    probeEl('probe-min-pool').value = savedOp.minSafePoolSize;
}

/**
 * 컨트롤의 현재 값. 최소 건수 <b>빈 칸은 "그대로"</b>(키 자체를 안 보냄)이지 해제가 아니다 —
 * 해제는 "공통값으로 되돌리기" 버튼 하나가 담당한다. 빈 칸에 해제 의미까지 주면 숫자를 지우다 만
 * 순간에 이 연결 전용 값이 날아간다.
 */
function currentOp() {
    const raw = (probeEl('probe-min-pool').value || '').trim();
    const op = { similarityBlockThreshold: parseFloat(probeEl('probe-threshold').value) };
    if (raw !== '') op.minSafePoolSize = parseInt(raw, 10);
    return op;
}

// 빈 칸(키 없음)은 "그대로"라 유효하다.
function isValidMinPool(v) {
    return v == null || (!isNaN(v) && v >= 0);
}

/** 슬라이더가 저장값과 다르면 그 시험값, 같거나 저장값을 못 읽었으면 undefined(서버가 저장값으로 판정한다). */
export function trialThreshold() {
    if (!savedOp) return undefined;
    const value = currentOp().similarityBlockThreshold;
    return Math.abs(value - Number(savedOp.similarityBlockThreshold)) > 1e-9 ? value : undefined;
}

function isOpDirty() {
    if (!savedOp) return false;
    const cur = currentOp();
    if (!isValidMinPool(cur.minSafePoolSize)) return false;
    if (trialThreshold() !== undefined) return true;
    // 빈 칸(키 없음)은 변경이 아니다.
    return cur.minSafePoolSize != null && cur.minSafePoolSize !== Number(savedOp.minSafePoolSize);
}

/**
 * 3상태 — 저장된 값인가 / 그 값이 이 연결 것인가 / 지금 화면 값이 저장 전인가.
 * 같은 0.50 이라도 공통 기본값이 흘러온 값인지 이 연결에 박은 값인지에 따라 운영자가 할 일이 다르다
 * (유사도 모델 교체 시 recalibrate 대상인지).
 */
export function renderOpState() {
    const stateEl = probeEl('probe-op-state');
    const saveBtn = probeEl('probe-op-save');
    const clearBtn = probeEl('probe-op-clear');
    if (!stateEl || !saveBtn || !clearBtn) return;

    if (!savedOp) {
        stateEl.textContent = I18n.t('query_guard.pool.op.loadFailed');
        saveBtn.disabled = true;
        clearBtn.hidden = true;
        return;
    }
    const overridden = savedOp.similarityBlockThresholdOverridden || savedOp.minSafePoolSizeOverridden;
    const dirty = isOpDirty();

    stateEl.textContent = dirty
        ? I18n.t('query_guard.pool.op.trial')
        : (overridden ? I18n.t('query_guard.pool.op.savedConnection') : I18n.t('query_guard.pool.op.savedGlobal'));
    saveBtn.disabled = !dirty;
    // 되돌릴 전용 값이 실제로 있을 때만 노출 — 공통값 상태에서 "되돌리기"는 아무 일도 안 한다.
    clearBtn.hidden = !overridden;
}

/** 컨트롤을 저장된 값으로 되돌리고 그 값으로 재판정. */
export function resetOpToSaved() {
    if (!savedOp) return;
    syncOpControls();
    renderOpState();
    if (hasProbe()) runProbeSearch();  // override 없이 = 저장된 차단 기준으로 재판정
}

export async function saveOperatingPoint() {
    const cur = currentOp();
    if (!isValidMinPool(cur.minSafePoolSize)) {
        SemanticUtils.showAlert(I18n.t('query_guard.pool.op.minPoolInvalid'), 'error');
        return;
    }
    await postOperatingPoint(cur, probeEl('probe-op-save'));
}

/** 이 연결 전용 값을 해제한다. null 은 "미변경"이 아니라 "해제"다 — 서버는 <b>키의 유무</b>로 미변경을 구분한다. */
export async function clearOperatingPoint() {
    await postOperatingPoint({ similarityBlockThreshold: null, minSafePoolSize: null }, probeEl('probe-op-clear'));
}

async function postOperatingPoint(body, pressed) {
    const connId = await resolveDbConnectionId();
    if (connId == null) {
        SemanticUtils.showAlert(noConnectionMessage('query_guard.common.noConnection'), 'error');
        return;
    }
    const saveBtn = probeEl('probe-op-save');
    const clearBtn = probeEl('probe-op-clear');
    saveBtn.disabled = true;
    clearBtn.disabled = true;
    Loading.button(pressed, true);
    try {
        savedOp = await fetchJson('/api/query-guard/connection-setting/' + connId, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        syncOpControls();
        SemanticUtils.showAlert(I18n.t('query_guard.pool.op.saved'));
        // 최소 건수를 바꾸면 Safe Pool 이 그 위로 올라가 담당자가 바뀔 수 있다 — [지금 실행]과 경고가 그 사실을 따라야 한다.
        loadPoolSummary();
        if (hasProbe()) await runProbeSearch();  // 저장값으로 재판정 — thresholdOverridden 표시 해소
    } catch (e) {
        SemanticUtils.showAlert(I18n.t('query_guard.pool.op.saveFailed', e && e.message ? e.message : e), 'error');
    } finally {
        Loading.button(pressed, false);
        clearBtn.disabled = false;
        renderOpState();  // 성공이면 dirty 해소로 다시 disabled, 실패면 재시도 가능
    }
}
