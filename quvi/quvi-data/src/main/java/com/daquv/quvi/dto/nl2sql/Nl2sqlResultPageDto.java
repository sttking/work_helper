package com.daquv.quvi.dto.nl2sql;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 행 경로({@code GET /workflow/{workflowId}/sqls/{index}/rows}) 응답 — 응답 항목과 같은 모양의 컬럼 + 행 배열.
 * {@code limit} 은 실제 적용값이다(inline 임계를 넘는 요청은 깎인다).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Nl2sqlResultPageDto {
    private String workflowId;
    private int index;
    private int offset;
    private int limit;
    /**
     * 결과의 행 수 — 소스가 앞 행만 준 항목이면 받은 행 수이고, 그 뒤 행은 {@code hasMore} 로만 안다. 물은 사람이 아닌 사람의
     * 신원으로 다시 읽은 page 면 없다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer rowCount;
    /** 이 page 뒤에 행이 더 있다 — 다음 page 는 {@code offset} 에 받은 행 수를 더해 부른다. */
    private boolean hasMore;
    private List<Nl2sqlSqlItem.Column> columns;
    private List<Object[]> rows;
    private LocalDateTime createdAt;
    /** 이 page 를 문장으로 다시 읽은 시각 — 저장본 page 면 없다. 다시 읽은 행은 turn 의 행과 다를 수 있다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private LocalDateTime requeriedAt;
    /**
     * 다시 읽은 page 에 이 요청자로 새로 건 셰이핑의 고지({@code AccessNotices}) — 화면에 그대로 싣는 완성 문장이다. 저장본 page
     * 면 없다: 그 행의 고지는 그 turn 의 답에 실려 있다.
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<String> accessNotices;
    /** 다시 읽은 page 의 문장에 실제로 들어간 Access Rule 의 사용자용 사본({@code AccessDisclosure}). */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Map<String, Object>> accessRules;
}
