package com.daquv.quvi.dto.savedsql;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SavedSqlBindingSaveRequest {
    private String sqlTemplate;
    private String originalSql;
    private String formatFieldsJson;
    private String originalQuestion;
    /**
     * 이 SQL 이 <b>실제로 돈</b> 소스의 binding id. 저장 시점 좌표로 그대로 박히므로, 어디서 돌았는지
     * 아는 호출자만 채운다 — 모르면 비우고 유도에 맡긴다(소스가 하나일 때만 답이 나온다).
     * 다른 Universe 의 binding 이면 거부된다.
     */
    private Long universeSourceId;

    /**
     * 이 데이터셋이 나온 답변 turn. null 은 결측이 아니라 <b>turn 출처 없음</b>이다.
     * 보고서 하나가 여러 turn 의 데이터셋을 모으므로 이 좌표는 보고서가 아니라 여기 붙는다.
     */
    private String workflowId;

    /** 그 turn 의 SQL 을 고쳐서 실어 가는가. */
    private Boolean sqlEdited;

    /** 그 SQL 이 나온 응답 항목 번호. 자립 판정에만 쓰고 저장하지 않는다. */
    private Integer sourceIndex;

    /** 자리를 누가 정했나 — null 이면 분석. */
    private ParameterOrigin parameterOrigin;

    public SavedSqlBindingSaveRequest(String sqlTemplate, String originalSql, String formatFieldsJson,
                                      String originalQuestion, Long universeSourceId, String workflowId,
                                      Boolean sqlEdited, Integer sourceIndex) {
        this(sqlTemplate, originalSql, formatFieldsJson, originalQuestion, universeSourceId, workflowId, sqlEdited,
                sourceIndex, null);
    }
}
