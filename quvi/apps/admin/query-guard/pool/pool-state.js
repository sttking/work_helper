// Pool 탭이 공유하는 상태와 좌표. 모듈이 서로를 가져오지 않고 이 하나만 보게 한다.
// 탭·상태·page 는 주소(core/query-guard-nav.js S)가 쥔다 — 여기는 주소에 없는 것만.

export const PAGE_SIZE = 20;

// safe/candidate/blocked 는 별개 자원이 아니라 한 자원의 state 다 — 경로 하나에 state 만 다르다.
export const SQL_API = '/api/query-guard/sql';

/**
 * 지금 보이는 목록에서 고른 id. 조작은 행 버튼이 아니라 고른 것이 있을 때만 서는 bulkbar 가 받는다.
 *
 * <p>목록을 다시 읽으면(상태·page 를 바꾸거나 조작 뒤) 비운다: 화면에 없는 id 를 들고 있으면 "3건 삭제"가
 * 무엇을 지우는지 운영자가 확인할 수 없다.</p>
 */
export const selected = new Set();

/**
 * 검증 유효기간 — 마지막 안전 검증 이후 이 일수가 지나면 재검증 대상이다(안전은 `(SQL, 데이터 상태)` 의
 * 함수라 어제 안전했다는 사실이 오늘의 보장이 아니다). 화면에서는 기간을 넘긴 항목을 눈에 띄게
 * 표시하는 용도로만 쓴다 — 제외는 야간 재검증이 한다. 기준값은 서버 summary 가 준다.
 */
let safetyTtlDays = 30;

export function getSafetyTtlDays() { return safetyTtlDays; }
export function setSafetyTtlDays(v) { safetyTtlDays = v; }
