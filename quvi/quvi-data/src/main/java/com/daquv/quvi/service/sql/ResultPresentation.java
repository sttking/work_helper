package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.TemporalDisplay;
import com.fasterxml.jackson.core.io.JsonStringEncoder;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQL 결과를 ExecuteSql 도구 응답(LLM 프롬프트 표면)으로 변환하는 유일한 렌더러.
 *
 * <p>응답은 결과의 한 page 다 — agent 가 나머지 행을 이어 읽는다. page 크기는 전부 {@link PresentationConfig} 에서
 * 오며 이 클래스 본문에 숫자/규칙 리터럴을 박지 않는다.
 *
 * <p>입력은 SQL 결과 캐리어({@link SqlResult}) — header + positional row-array 이고, 출력도 같은 모양이다:
 * {@code columns}(이름 목록) 한 번과 {@code rows}(columns 순서의 배열). 컬럼 이름을 행마다 되풀이하지 않아 같은 예산에
 * 행이 더 든다. 운영자 agent·MCP 의 {@code ExecuteSql} 과 {@code /nl2sql} wire 가 이미 이 모양이다.
 */
@Slf4j
public final class ResultPresentation {

    private ResultPresentation() {}

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    // 0행을 받은 agent 는 같은 SQL 을 되풀이하거나 확인 없이 이유를 지어냈다 — 정상 결과임과 다음 한 걸음을 첫 응답에 싣는다.
    public static final String ZERO_ROWS_NOTICE = "조건에 맞는 행이 없습니다. 오류가 아니라 정상 결과이니 같은 SQL 을 다시 보내지 않습니다. "
            + "질문상 행이 있어야 한다면 조건 하나(JOIN·날짜·코드)를 뺀 조회를 한 번만 더 실행해 어느 조건이 행을 "
            + "없애는지 확인합니다. 그렇지 않으면 이 조건에 해당하는 행이 없다고 답하되, 확인한 것만 말하고 "
            + "이유를 추측하지 않습니다.";

    // 받은 행으로 전체를 세거나 합하면 틀린 답이 된다 — 행 수만으로는 agent 가 그것이 전부인 줄 안다.
    public static String sourceTruncatedNotice(int received) {
        return "DB Source 가 앞 " + received + "행만 돌려주었습니다 — 뒤에 행이 더 있어 rowCount 는 전체 행 수가 아닙니다. "
                + "이 행으로 전체를 세거나 합하지 말고, 전체가 필요하면 조건이나 집계를 SQL 에 넣어 다시 실행합니다.";
    }

    /**
     * ExecuteSql 응답 한 page — {@code fromOffset} 은 결과의 {@code offset} 자리부터의 행이고, 그 앞쪽에서 page 예산만큼
     * 싣는다. 예산은 {@code fullViewMaxChars}(글자, 최소 한 행)이고 꺼져 있으면 {@code 2×sampleSize} 행이다. 예산이
     * 남은 입력에 맞춰 줄어든 것이면 예산을 넘는 첫 행도 싣지 않는다 — 한 행이 입력창을 넘길 수 있어서다.
     * {@code reachable} 은 이어 읽기로 닿는 행의 끝(배타) — 그 너머는 다음 page 를 내지 않고 그렇다고 밝힌다.
     * 남은 행이 있으면 {@code notice} 문장으로도 밝힌다 — 숫자({@code rowCount}·{@code nextOffset})만으로는 agent 가
     * 앞 page 만 보고 답할 수 있다. 결과 전부가 한 page 에 들면 page 표시 없는 봉투다.
     */
    public static Map<String, Object> renderPageMap(SqlResult fromOffset, int offset, int totalCount, int reachable,
            PresentationConfig cfg) {
        SqlResult r = fromOffset != null ? fromOffset : SqlResult.empty(List.of());
        List<String> columnNames = r.columnNames();
        int budget = cfg.getFullViewMaxChars();
        int maxRows = budget > 0 ? Integer.MAX_VALUE : Math.max(1, 2 * cfg.getSampleSize());
        int end = Math.min(totalCount, reachable);
        List<Object[]> shown = new ArrayList<>();
        long used = 0;
        // 행마다 재고 넘는 순간 멈춘다 — 수천 행 결과를 통째로 직렬화하고 나서 버리지 않게.
        for (Object[] row : r.rows()) {
            if (offset + shown.size() >= end || shown.size() >= maxRows) {
                break;
            }
            Object[] obj = displayRow(columnNames, row);
            if (budget > 0) {
                used += serializedLength(obj);
                if (used > budget && (!shown.isEmpty() || cfg.isPageClampedByInput())) {
                    break;
                }
            }
            shown.add(obj);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("columns", columnNames);
        response.put("rows", shown);
        response.put("rowCount", totalCount);
        int next = offset + shown.size();
        if (totalCount == 0 && offset == 0) {
            response.put("notice", ZERO_ROWS_NOTICE);
            return response;
        }
        if (offset == 0 && next >= totalCount) {
            return response;
        }
        response.put("offset", offset);
        if (shown.isEmpty() && offset < end) {
            // 더 부르게 하지 않는다 — 다음 호출이 입력창을 넘겨 답을 쓸 자리가 없어진다.
            response.put("notice", "이번 질문에서 쓸 수 있는 입력이 거의 찼습니다 — 남은 " + (totalCount - offset)
                    + "행은 싣지 않습니다. 더 읽지 말고 지금까지 읽은 행으로 답합니다.");
        } else if (next < end) {
            response.put("nextOffset", next);
            // 숫자만이 아니라 "이 page 가 전체의 어디인가" 를 문장으로 — 약한 모델은 첫 page 를 전체로 알고 답했다.
            response.put("notice", shownRange(offset, next, totalCount) + " — 나머지 " + (totalCount - next)
                    + "행은 sql 대신 이 결과의 resultIndex 와 offset=" + next + " 을 넣어 이어 읽습니다.");
        } else if (next < totalCount) {
            response.put("notice", shownRange(offset, next, totalCount) + " — 이어 읽기는 앞 " + end
                    + "행까지라 나머지 " + (totalCount - end) + "행은 이 결과에서 읽을 수 없습니다.");
        }
        return response;
    }

    private static String shownRange(int offset, int next, int totalCount) {
        return "rows 는 전체 " + totalCount + "행 중 " + (offset + 1) + "~" + next + "행입니다";
    }

    public static String renderPage(SqlResult fromOffset, int offset, int totalCount, int reachable,
            PresentationConfig cfg) {
        try {
            return MAPPER.writeValueAsString(renderPageMap(fromOffset, offset, totalCount, reachable, cfg));
        } catch (Exception e) {
            log.error("결과 JSON 직렬화 실패", e);
            return renderFailure(fromOffset, totalCount);
        }
    }

    // 빈 rows 에 rowCount 0 을 주면 agent 는 행이 없다고 답한다 — 실제 행 수와 표시하지 못한 사실을 함께 싣는다.
    private static String renderFailure(SqlResult fromOffset, int totalCount) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("columns", fromOffset != null ? fromOffset.columnNames() : List.of());
        response.put("rows", List.of());
        response.put("rowCount", totalCount);
        response.put("notice", "SQL 은 실행됐고 결과는 전체 " + totalCount + "행이지만 표시하지 못한 값이 있어 rows 를 싣지 "
                + "못했습니다 — 행이 없다는 뜻이 아닙니다. 문자열·숫자·날짜가 아닌 컬럼을 문자열로 CAST 해 다시 실행합니다.");
        try {
            return MAPPER.writeValueAsString(response);
        } catch (Exception e) {
            // 이름 문자열과 숫자뿐이라 닿지 않는다 — 닿아도 0행 봉투로 떨어지지 않게 막는다.
            throw new IllegalStateException("결과 표시 실패 봉투 직렬화 실패", e);
        }
    }

    private static long serializedLength(Object[] rowObject) {
        try {
            return MAPPER.writeValueAsString(rowObject).length();
        } catch (Exception e) {
            // 못 재는 행은 예산을 넘긴 것으로 친다 — 표본 경로가 같은 행을 다시 만나 판정한다.
            return Long.MAX_VALUE / 2;
        }
    }

    // 컬럼 수에 맞춘 한 행 — 짧은 행은 null 로 채운다(열 순서가 곧 의미라 자리가 밀리면 안 된다).
    private static Object[] displayRow(List<String> columnNames, Object[] row) {
        Object[] out = new Object[columnNames.size()];
        if (row == null) {
            return out;
        }
        for (int i = 0; i < columnNames.size(); i++) {
            out[i] = i < row.length ? displayCell(row[i]) : null;
        }
        return out;
    }

    /**
     * 날짜/시각과 binary 만 표시 문자열로 바꾼다 — 나머지 값은 JVM scalar 그대로 두어 Jackson 이 직렬화한다. 숫자는 정규화하지
     * 않는다.
     *
     * <p><b>왜 여기서 바꾸나</b>: 이 표면의 mapper 는 설정 없는 {@link JsonMappers#DEFAULT} 라
     * {@code Timestamp} 가 <b>에폭 밀리초 정수</b>로 나갔다 — 헤더 타입은 이 봉투에 실리지 않으므로
     * LLM 은 그 정수가 날짜인 줄도 모르고 기간 라벨을 지어냈다. mapper 를 갈면
     * 다른 소비자까지 흔들리고 UTC 재해석으로 날짜가 하루 밀리므로, 셀 단위로 바꾼다.
     *
     * <p>덤: {@code JavaTimeModule} 이 없어 직렬화 자체가 던지던 java.time 값(PROXY 의
     * {@code TIMESTAMP_TZ}/{@code TIME_TZ} 복원형)도 여기서 걸린다 — 던지면
     * {@link #renderPage} 의 catch 가 행을 하나도 싣지 못한다.
     */
    public static Object displayCell(Object value) {
        // page 는 tool 메시지가 되어 생성 기록·대화 기록과 함께 text store 에 남는다 — byte[] 를 그대로 두면 Jackson 이
        // base64 로 적는다. 결과 행 저장소·미리보기·내보내기와 같은 크기 표시로 바꾼다.
        if (value instanceof byte[] bytes) {
            return "<binary " + bytes.length + " bytes>";
        }
        String display = TemporalDisplay.format(value);
        return display != null ? display : value;
    }

    /** 이 셀이 page 에 적히는 글자 — agent 가 읽고 답에 옮겨 적는 꼴이다. null 이면 null. */
    public static String cellText(Object value) {
        if (value == null) {
            return null;
        }
        Object shown = displayCell(value);
        // MAPPER 가 WRITE_BIGDECIMAL_AS_PLAIN 이라 Oracle NUMBER 의 scale<0 값(3.5E+7)을 35000000 으로 적는다 — 그 설정과 같이 간다.
        return shown instanceof BigDecimal decimal ? decimal.toPlainString() : String.valueOf(shown);
    }

    /** 글자가 page 의 JSON 문자열 안에 적히는 꼴 — 따옴표·역슬래시·줄바꿈·탭은 escape 된다. null 이면 null. */
    public static String escapedOnPage(String text) {
        // MAPPER 의 기본 escape 표와 같은 것을 쓴다 — MAPPER 에 CharacterEscapes 를 걸면 이것도 같이 바꾼다.
        return text == null ? null : new String(JsonStringEncoder.getInstance().quoteAsString(text));
    }
}
