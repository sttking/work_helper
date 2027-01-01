/**
 * Query Guard core — 현재 DB connection 해소 헬퍼. 여러 탭이 공유.
 * 기본 DB Source 를 정하는 것은 entry(query-guard.js initConnection) 한 곳이다 — 여기서 다시 정하지 않는다.
 *
 * 연결을 화면에 <b>가리켜 보일 때</b>는 내부 id 가 아니라 카탈로그가 준 라벨(접속 좌표 한 줄)을 쓴다 —
 * Query Guard Schedule 은 연결마다 한 번씩 돌아 결과가 연결별로 갈리는데, 숫자 id 로는 어느 DB 인지 알 수 없다.
 */
import { getSelectedDbConnectionId } from './query-guard-state.js';
import { fetchJson } from './query-guard-helpers.js';

// null 이면 entry 가 고를 소스가 없었던 것(미매핑·조회 실패) — 호출부가 noConnectionMessage() 로 자기 자리에서 안내한다.
// 여기서 current-connection 을 다시 부르지 않는다: 규칙이 둘이 되어 entry 와 다른 소스를 고르게 된다.
export async function resolveDbConnectionId() {
    return getSelectedDbConnectionId();
}

// 조회 실패를 미매핑 안내로 덮으면 운영자는 멀쩡한 매핑을 고치러 간다 — 서버·세션 문제인데.
let lookupFailed = false;

export function markConnectionLookupFailed(failed) {
    lookupFailed = !!failed;
}

/** resolveDbConnectionId() 가 null 일 때의 문구 — entry 의 조회가 실패했으면 notMappedKey 대신 조회 실패 안내. */
export function noConnectionMessage(notMappedKey) {
    return I18n.t(lookupFailed ? 'query_guard.common.connectionLookupFailed' : notMappedKey);
}

// id → 라벨·DB 종류. 카탈로그 한 번 읽어 캐시한다(배포당 수십 행 규모).
let labelsById = null;
let dbTypesById = {};
// 카탈로그를 끝까지 받았나 — 다 받았는데 없는 id 와 못 받았거나 뒤 페이지라 없는 id 는 다르게 불러야 한다.
let catalogComplete = false;

export async function loadConnectionLabels() {
    if (labelsById) return labelsById;
    const map = {};
    const types = {};
    try {
        const page = await fetchJson('/api/db-connections?page=0&size=100');
        const content = page && page.content ? page.content : [];
        content.forEach(function (c) {
            if (!c || c.id == null) return;
            if (c.label) map[String(c.id)] = c.label;
            if (c.dbType) types[String(c.id)] = c.dbType;
        });
        // 첫 페이지만 읽는다 — 뒤에 더 있으면 없는 id 가 읽을 수 있는 DB Source 일 수 있어 「읽을 수 없다」고 단정하지 않는다.
        catalogComplete = !!page && (page.last === true
            || (page.totalElements != null && content.length >= page.totalElements));
    } catch (_) {
        // 못 받으면 라벨 없이 간다 — 호출부가 id 로 degrade 한다. 이 조회 실패로 화면이 죽으면 안 된다.
    }
    labelsById = map;
    dbTypesById = types;
    return labelsById;
}

/** 라벨을 아직 못 받았거나 없는 id 면 빈 문자열 — 호출부가 id 로 degrade 한다. */
export function connectionLabel(dbConnectionId) {
    if (!labelsById || dbConnectionId == null) return '';
    return labelsById[String(dbConnectionId)] || '';
}

/**
 * 사람에게 DB Source 를 가리킬 때의 이름. 카탈로그는 이 사람이 읽을 수 있는 DB Source 만 주므로(System Admin 이
 * 아니면 자기 Universe 가 묶은 것만, 누구든 활성만) 끝까지 받은 카탈로그에 없는 id 는 이 사람이 읽을 수
 * 없는 DB Source 다(다른 Universe 에 묶였거나 비활성화됨) — 내부 번호를 보이면 다른 화면에서 맞춰 볼 수도 없다.
 * 카탈로그를 못 받았거나 첫 페이지에 다 들지 않았을 때만 id 로 degrade 한다.
 */
export function connectionName(dbConnectionId) {
    const label = connectionLabel(dbConnectionId);
    if (label) return label;
    return catalogComplete ? I18n.t('query_guard.common.dbSourceOutOfView') : ('db=' + dbConnectionId);
}

/** {@link connectionName} 이 이름 대신 「읽을 수 없는 DB Source」라고 부른 id 인가. */
export function connectionOutOfView(dbConnectionId) {
    return catalogComplete && !connectionLabel(dbConnectionId);
}

/** 카탈로그를 못 받았거나 없는 id 면 빈 문자열. */
export function connectionDbType(dbConnectionId) {
    if (dbConnectionId == null) return '';
    return dbTypesById[String(dbConnectionId)] || '';
}
