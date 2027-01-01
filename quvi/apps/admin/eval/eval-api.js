/**
 * Eval 화면의 module 들이 같이 쓰는 판정 bucket 표 — web_quvi eval/eval/eval-api.js 의 사본. 그 파일의 읽기(`getJson`)는
 * 호스트를 거치는 도구가 되어 core/eval-api.js 에 산다.
 */
export const BUCKET_CLASS = { PASS: 'success', GRAIN: 'warning', RANGE: 'warning', UNDECIDABLE: 'neutral', FAIL: 'error', NOT_JUDGED: 'neutral' };
export const BUCKET_KEY = { PASS: 'pass', GRAIN: 'grain', RANGE: 'range', UNDECIDABLE: 'undecidable', FAIL: 'fail', NOT_JUDGED: 'notJudged' };
