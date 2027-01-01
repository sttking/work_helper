/**
 * Query Guard core — 선택된 DB connection 상태 + connection-scoped 캐시 무효화 프로토콜.
 *
 * 연결(DB connection) 전환 시 탭별 connection-scoped 캐시를 한 곳에서 일괄 무효화한다.
 * 각 탭은 자기 모듈에서 자기 캐시를 비우는 핸들러를 registerConnectionReset() 으로 등록한다
 * — 상태와 무효화 로직의 co-location 유지 (coordinator 는 순회만, 탭 내부를 알지 않는다).
 */

let selectedDbConnectionId = null;

const connectionResetHandlers = [];

export function getSelectedDbConnectionId() {
    return selectedDbConnectionId;
}

export function registerConnectionReset(handler) {
    connectionResetHandlers.push(handler);
}

// 연결이 실제로 바뀔 때만 등록된 reset 핸들러를 모두 fire.
// 모든 selectedDbConnectionId 쓰기는 반드시 이 함수를 경유한다 (단일 무효화 프로토콜).
export function setSelectedDbConnection(newId) {
    const changed = selectedDbConnectionId !== newId;
    selectedDbConnectionId = newId;
    if (changed) {
        connectionResetHandlers.forEach(function (h) {
            try { h(); } catch (e) { console.error('[Query Guard] connection reset handler failed:', e); }
        });
    }
}
