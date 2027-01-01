package com.daquv.quvi.agent.nl2sql.tool;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;


/**
 * ExecuteSql 응답 한 건의 해석 결과.
 *
 * <p>이 도구만 {@code ToolResponse} envelope 를 쓰지 않고 {@code {columns, rows, rowCount}} raw 모양을
 * LLM 표면에 그대로 노출한다(의도된 비대칭 — {@code ExecuteSqlHandler}). 그래서 응답을 읽는 쪽마다
 * 파싱이 갈리기 쉽다. 해석은 여기 한 벌만 두고 소비자는 어떤 값을 어떻게 취급할지만 고른다.
 *
 * <p><b>계약: 실패는 {@link #REJECTED}·{@link #TOOL_ERROR} 둘뿐이다.</b> 나머지는 "실패가 아님"이지
 * "성공"이 아니다 — {@link #STORED}(federation 추출)은 정상 진전이지만 답이 나온 것도 아니라
 * 양쪽 질문에 모두 아니라고 답한다. 그래서 실패 판정과 {@link #hasResultSet()} 은 서로의 부정이 아니다.
 */
public enum ExecuteSqlOutcome {

    /** 결과 행이 실렸다. */
    ROWS,

    /** {@code rows: []} — 조건에 맞는 행이 없을 뿐 정상 응답이다. */
    EMPTY_ROWS,

    /**
     * federation 추출 — {@code loadedTable} 또는 보관 거부 {@code load} 가 실렸다. 조회 행이 함께 실려도 그 묶음의 몫일 뿐
     * 결합 SELECT 가 남았으므로 결과 집합으로 세지 않는다.
     */
    STORED,

    /** {@code rejected} — compile/RLS/cross-source/federation/timeout gate 의 거부. */
    REJECTED,

    /** {@code success:false} — 도구가 예외로 끝났다(SQL 실행 오류 등). */
    TOOL_ERROR,

    /** 파싱 불가. 실패로도 성공으로도 세지 않는다 — 모르는 것을 실패로 세면 예산이 엉뚱하게 깎인다. */
    UNPARSEABLE;

    private static final Logger log = LoggerFactory.getLogger(ExecuteSqlOutcome.class);
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** 종료·렌더 판정용 — "결과 집합이 돌아왔나"(0행 포함). */
    public boolean hasResultSet() {
        return this == ROWS || this == EMPTY_ROWS;
    }

    public static ExecuteSqlOutcome of(String toolResponse) {
        if (toolResponse == null) {
            return UNPARSEABLE;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = MAPPER.readValue(toolResponse, Map.class);
            return of(response);
        } catch (Exception e) {
            // 예외 메시지는 파서가 응답(SQL 문·조건 값 포함) 조각을 되풀이할 수 있어 클래스 이름과 길이만 남긴다.
            log.warn("ExecuteSql 응답 파싱 실패: {} (length={})", e.getClass().getSimpleName(), bodyLength(toolResponse));
            return UNPARSEABLE;
        }
    }

    /**
     * 거부는 결과 행 자리가 아니라 {@code rejected} 에 따로 온다 — 행이 위치 배열이라, 예전처럼 {@code error} 라는 이름의
     * 결과 컬럼과 거부 행을 {@code rowCount} 로 가를 일이 없다.
     */
    public static ExecuteSqlOutcome of(Map<String, Object> response) {
        if (response == null) {
            return UNPARSEABLE;
        }
        if (Boolean.FALSE.equals(response.get("success"))) {
            return TOOL_ERROR;
        }
        if (response.get("rejected") instanceof Map<?, ?>) {
            return REJECTED;
        }
        // 추출 응답에도 rows 가 실린다 — rows 보다 먼저 봐야 첫 묶음을 보관한 회차가 first-success 종료로 답이 되지 않는다.
        if (response.containsKey("loadedTable") || response.get("load") instanceof Map<?, ?>
                || !(response.get("rows") instanceof List<?> rows)) {
            return STORED;
        }
        return rows.isEmpty() ? EMPTY_ROWS : ROWS;
    }

    /** 로그에는 본문이 아니라 길이만 싣는다. null 은 0. */
    private static int bodyLength(String body) {
        return body == null ? 0 : body.length();
    }
}
