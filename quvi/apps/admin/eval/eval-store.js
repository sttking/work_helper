/**
 * web_quvi eval/eval/eval-store.js 의 사본 — Eval Case 마다 화면에 그린 결과. 결과는 서버에 두지 않고 화면이 든다.
 * 목록을 다시 그려도 module 변수라 남는다.
 *
 * 결과 모양: 저장된 결과(EvalRunResultDto)를 eval-result-map.js 가 옮긴 것 + 화면만의 칸(_detailLoaded·_detailError·stale).
 */
const data = new Map(); // evalCaseId(number) → result

function set(evalCaseId, result) {
    const id = parseInt(evalCaseId, 10);
    if (isNaN(id) || result == null) return;
    data.set(id, result);
}

function get(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    return isNaN(id) ? null : (data.get(id) || null);
}

function has(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    return !isNaN(id) && data.has(id);
}

function clearForTest(evalCaseId) {
    const id = parseInt(evalCaseId, 10);
    if (!isNaN(id)) data.delete(id);
}

function clearAll() {
    data.clear();
}

function keys() {
    return Array.from(data.keys());
}

export const EvalStore = { set, get, has, clearForTest, clearAll, keys };
