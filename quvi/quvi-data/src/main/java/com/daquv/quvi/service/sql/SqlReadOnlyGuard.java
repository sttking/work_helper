package com.daquv.quvi.service.sql;

import java.util.List;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.CompileSqlResult;

import lombok.extern.slf4j.Slf4j;

/**
 * 읽기 전용 · 단일 문장 판정 — 어휘와 무관하게 모든 실행 경로에 걸리는 단 하나의 구현.
 *
 * <p>문구를 바꾸지 않으므로 후처리가 아니다. 그래서 SEMANTIC/PHYSICAL 어느 갈래에도 같은 판정이
 * 걸린다 — 갈래를 가르는 것은 "무엇으로 쓰였는가" 이고, 이 판정은 그것과 무관하게 "쓰기가
 * 아닌가" 만 묻는다.
 *
 * <p>여기 모으기 전에는 구현이 셋이었고 서로 달랐다 — 판정값이 없을 때 통과시키는 쪽과 막는 쪽,
 * 예외를 올리는 쪽과 사유로 돌려주는 쪽이 갈려 있었다. 갈린 판정은 어느 표면이 더 헐거운지를
 * 아무도 모르는 상태로 남긴다.
 */
@Slf4j
public final class SqlReadOnlyGuard {

    private SqlReadOnlyGuard() {
    }

    /**
     * @param reason        통과면 null. 통과하지 못한 사유는 그대로 사용자·에이전트에게 나간다
     * @param analyzable    판정을 실제로 수행했는가. {@code false} 는 <b>못 봤다</b>는 뜻이고 그것이
     *                      {@code reason} 과 짝지어 세 가지를 가른다: (통과 → true·null, 문장이
     *                      거부됨 → true·사유, 판정을 못 함(분석기 없음 포함) → false·사유). 뒤의 둘을
     *                      묶으면 분석기가 흔들리는 밤에 멀쩡한 문장이 문장 탓으로 처분된다
     * @param outputColumns 파싱이 읽어 낸 출력 컬럼. 실행 없는 모드의 미리보기 뼈대다
     * @param write         읽기 전용이 아니라고 판정했다 — 못 읽은 글·여러 문장·쓰기 동사·잠금·실행되는 주석·부작용 함수.
     *                      사람에게 물을 수 있는 것은 이것뿐이다. 판정을 못 한 것(analyzable=false)과 그 밖의 거부는 묻지 않는다
     * @param row           {@code write} 일 때 그렇게 가른 SX-C3 의 줄. 0 은 줄을 가리지 않았다
     */
    public record Verdict(String reason, boolean analyzable, List<String> outputColumns, boolean write, int row) {

        public Verdict {
            outputColumns = outputColumns == null ? List.of() : List.copyOf(outputColumns);
        }

        public Verdict(String reason, boolean analyzable, List<String> outputColumns, boolean write) {
            this(reason, analyzable, outputColumns, write, 0);
        }

        public Verdict(String reason, boolean analyzable, List<String> outputColumns) {
            this(reason, analyzable, outputColumns, false, 0);
        }

        public boolean passed() {
            return reason == null;
        }

        static Verdict rejected(String reason) {
            return new Verdict(reason, true, List.of());
        }

        static Verdict write(int row, String reason) {
            return new Verdict(reason, true, List.of(), true, row);
        }

        /** 판정을 <b>시도했으나 못 했다</b> — 통과는 아니지만 문장 탓도 아니다. */
        static Verdict unjudged(String reason) {
            return new Verdict(reason, false, List.of());
        }
    }

    /**
     * @param analyzer null 이면 실행하지 않는다(판정 못 함). 운영 DB 연결은 읽기 전용이 아니라 이 판정이
     *                 쓰기를 막는 유일한 겹이다 — 건너뛰면 그 자리가 곧 쓰기 통로다
     */
    public static Verdict check(SqlAnalysisService analyzer, String sql) {
        if (analyzer == null) {
            // 분석기는 연결의 방언만 있으면 만들어진다 — null 은 연결의 db_type 이 비었거나 연결이 없는 경우다.
            log.warn("SQL 검증기를 만들지 못함 — 읽기 전용 판정 없이 실행하지 않는다");
            return Verdict.unjudged("SQL 검증기를 만들지 못해 실행하지 않았습니다. DB Source 의 DB 종류 설정을 확인하세요.");
        }
        CompileSqlResult result;
        try {
            result = analyzer.compile(sql);
        } catch (Exception e) {
            // 판정 자체를 못 했으면 통과가 아니다 — 검증 안 된 문장을 실행하면 그 자리가 곧 쓰기 통로다.
            // 다만 문장이 거부된 것과는 가른다: 이쪽은 분석기가 답을 못 준 것이라 재시도로 뒤집힌다.
            // 예외를 보는 자리는 여기뿐이다 — 사유 문자열만 넘기면 분석기 고장의 타입·stack 이 사라진다.
            log.warn("읽기 전용 판정 중 분석기 예외 — 실행하지 않는다", e);
            return Verdict.unjudged("SQL 검증에 실패해 실행하지 않았습니다: " + e.getMessage());
        }
        if (!result.isValid()) {
            String msg = result.getErrorMessage();
            // 빈 글은 못 읽은 문장이 아니라 문장이 없는 것이다 — 물을 것이 없다.
            return Integer.valueOf(0).equals(result.getStatementCount())
                    ? Verdict.rejected(SqlFailures.parseFailure(msg))
                    : Verdict.write(1, SqlFailures.parseFailure(msg));
        }
        // 판정값이 없으면(null) 통과시키지 않는다. 지금 분석기는 파싱 성공 시 statement_count 를 항상
        // 싣지만, 그 사실은 분석 결과 형상에 있고 여기 코드엔 없다 — 형상이 바뀌면 조용히 fail-open 이 된다.
        Integer count = result.getStatementCount();
        if (count == null) {
            return Verdict.rejected("Only a single SQL statement is allowed.");
        }
        if (count != 1) {
            return Verdict.write(1, "Only a single SQL statement is allowed. Found " + count + " statements.");
        }
        if (!Boolean.TRUE.equals(result.isReadOnly())) {
            String type = result.getStatementType();
            // 조회 모양인데 막힌 문장은 "Found: SELECT" 만으로는 왜인지 모른다 — 판정이 준 이유를 붙인다.
            String why = result.getErrorMessage();
            return Verdict.write(result.getRow(), "Only read-only queries are allowed. Found: "
                    + (type != null ? type : "non-read-only statement")
                    + (why != null ? " (" + why + ")" : ""));
        }
        return new Verdict(null, true, result.getOutputColumns());
    }
}
