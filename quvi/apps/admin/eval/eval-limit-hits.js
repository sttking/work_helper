/**
 * web_quvi eval/eval/eval-limit-hits.js 의 사본. 상한 사유 — 채점이 남긴 Time·Trajectory 축 사유에서 「무엇이 · 얼마로 · 어느 상한을 넘었나」를 읽어 한 줄로 그린다.
 * Eval Run 상세의 사유 칸과 Eval Case 결과 칸이 같은 줄을 쓴다.
 *
 * 판정에 쓴 상한은 결과의 사유 문자열에만 남는다(run 은 전역 값만 스냅샷에 둔다). 그래서 여기서 그 꼴을 읽는다 —
 * 채점 쪽 문구(`AxisEvaluator`·`EvalComparisonService`)가 바뀌면 읽히지 않은 조각은 날 문자열 그대로 사유 칸에 남는다.
 */
// 채점(EvalComparisonService)이 사유에 붙이는 한국어 조각과 같아야 한다 — 화면 문자열이 아니라 그 꼴을 읽는 열쇠라
// i18n 으로 옮기지 않는다(ScreenStringsLiveInResourcesTest 의 PROTOCOL_LITERALS 에 등록돼 있다).
const TURN = /^턴(\d+): /;
const PARALLEL = ' (병렬 실행 — 대기시간 포함)';
// 상한은 음수도 읽는다 — 저장 검사 전에 음수 상한으로 채점된 run 이 남아 있고, 못 읽으면 그 행만 날 문자열로 남는다.
const TIME = /^(nl2sql_time|sql_exec_time)=(\d+)ms > max (-?\d+)ms$/;
const TOTAL = /^total_tool_calls=(\d+) > max (-?\d+)$/;
const PER_TOOL = /^(.+)=(\d+) > max (-?\d+)$/;
const TIME_KIND = { nl2sql_time: 'nl2sql', sql_exec_time: 'sqlExec' };

/**
 * 계약: 상한에 걸린 조각은 `hits`, 나머지는 원래 순서대로 `rest`(빈 칸이면 null)다. hit 의 `turn` 은 멀티턴일 때만 있고 0 이 첫 질문이다.
 */
export function parseLimitReason(reason) {
    const hits = [];
    const rest = [];
    if (!reason) return { hits, rest: null };
    // 턴은 ` / ` 로, 한 턴 안의 사유는 `; ` 로 잇는다. 병렬 표시는 Time 축 사유 끝에 한 번 붙는다.
    // 기대 Trajectory 사유도 한 턴 안에서 ` / ` 로 이어 접두 없는 조각이 생긴다 — 그 조각은 앞 조각의 턴이다.
    let turn = null;
    reason.split(' / ').forEach(segment => {
        let body = segment;
        const tm = TURN.exec(body);
        if (tm) { turn = Number(tm[1]); body = body.slice(tm[0].length); }
        let parallel = false;
        if (body.endsWith(PARALLEL)) { parallel = true; body = body.slice(0, -PARALLEL.length); }
        const kept = [];
        body.split('; ').forEach(part => {
            const hit = readHit(part);
            if (hit) hits.push(Object.assign(hit, { turn, parallel }));
            else kept.push(part);
        });
        if (kept.length) rest.push((tm ? tm[0] : '') + kept.join('; ') + (parallel ? PARALLEL : ''));
    });
    return { hits, rest: rest.length ? rest.join(' / ') : null };
}

function readHit(part) {
    let m = TIME.exec(part);
    if (m) return { kind: TIME_KIND[m[1]], actual: Number(m[2]), max: Number(m[3]) };
    m = TOTAL.exec(part);
    if (m) return { kind: 'total', actual: Number(m[1]), max: Number(m[2]) };
    m = PER_TOOL.exec(part);
    if (m && !m[1].includes(' ')) return { kind: 'tool', tool: m[1], actual: Number(m[2]), max: Number(m[3]) };
    return null;
}

const GLOBAL_OF = { nl2sql: 'globalMaxNl2sqlTimeMs', sqlExec: 'globalMaxSqlExecTimeMs', total: 'globalMaxTotalToolCalls' };

/**
 * 그 상한을 정한 곳 — 'case' · 'global', 모르면 null(스냅샷이 없는 run, 기준 쪽 행).
 * Tool 별 한도는 Eval Case 에만 있다. 나머지는 Eval Case 값이 먼저라 전역 값과 다르거나 전역이 비어 있으면 Eval Case 가 정한
 * 것이고, 같으면 전역으로 읽는다 — Eval Case 에 같은 값을 적어 둔 것과는 결과로 가를 수 없지만 판정은 같다.
 */
export function limitSource(hit, snapshot) {
    if (hit.kind === 'tool') return 'case';
    if (!snapshot) return null;
    const global = snapshot[GLOBAL_OF[hit.kind]];
    return global != null && Number(global) === hit.max ? 'global' : 'case';
}

const CASE_OF = { nl2sql: 'maxNl2sqlTimeMs', sqlExec: 'maxSqlExecTimeMs', total: 'maxTotalToolCalls' };

/**
 * Eval Case 페이지에서 그 상한을 정한 곳 — 그 Eval Case 의 저장값(`data-eval-case-data` 의 dataset, 빈 칸 = 전역 따름)으로
 * 가린다. 저장값이 걸린 상한과 다르면 결과 뒤에 고친 것이라 모른다(null).
 */
export function caseLimitSource(hit, caseLimits) {
    if (hit.kind === 'tool') return 'case';
    const v = caseLimits ? caseLimits[CASE_OF[hit.kind]] : null;
    if (v == null || v === '') return 'global';
    return Number(v) === hit.max ? 'case' : null;
}

function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
// 1초 미만을 초로 적으면 1ms 상한이 「0.0s」가 되어 상한이 0 인 것처럼 읽힌다 — 그 아래는 ms 로 적는다.
function duration(ms) { return ms == null ? '—' : ms < 1000 ? ms + 'ms' : (ms / 1000).toFixed(1) + 's'; }

export function limitValue(hit, n) {
    return hit.kind === 'nl2sql' || hit.kind === 'sqlExec' ? duration(n) : t('eval_run.page.toolCalls', n);
}

export function sourceLabel(source) {
    return t(source === 'global' ? 'eval_run.page.limitHit.source.global' : 'eval_run.page.limitHit.source.case');
}

// 상한에 걸린 한 줄 — 무엇이 · 잰 값 > 상한 · 그 상한을 정한 곳.
export function limitHitHtml(hit, source) {
    const what = hit.kind === 'tool' ? t('eval_run.page.limitHit.tool', hit.tool) : t('eval_run.page.limitHit.' + hit.kind);
    const turn = hit.turn == null ? ''
        : esc(hit.turn === 0 ? t('eval_result.turn.initial') : t('eval_result.turn.followUp', hit.turn)) + ' · ';
    const pill = source ? ' <span class="pill pill--neutral" data-tooltip="'
        + esc(t(source === 'global' ? 'eval_run.page.limitHit.source.globalTip' : 'eval_run.page.limitHit.source.tip')) + '">'
        + esc(sourceLabel(source)) + '</span>' : '';
    const parallel = hit.parallel ? ' <span class="eval__muted">· ' + esc(t('eval_run.page.limitHit.parallel')) + '</span>' : '';
    return '<span class="eval__limit-hit">' + turn + esc(what) + ' <b>' + esc(limitValue(hit, hit.actual)) + '</b> &gt; '
        + esc(t('eval_run.page.limitHit.max', limitValue(hit, hit.max))) + pill + parallel + '</span>';
}
