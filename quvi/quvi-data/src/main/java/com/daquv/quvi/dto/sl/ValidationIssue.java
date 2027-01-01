package com.daquv.quvi.dto.sl;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class ValidationIssue {

    public enum Severity { WARN, ERROR }

    public enum IssueType {
        // Semantic Table 이름 축 (논리 name 이 다른 semantic table 의 물리 tableName 을 가리는 경우)
        TABLE_NAME_SHADOWS_PHYSICAL_TABLE,
        // Join
        JOIN_PARSE_ERROR,
        JOIN_TABLE_NOT_FOUND,
        JOIN_COLUMN_NOT_FOUND,
        JOIN_COLUMN_INACTIVE,
        // Expression
        EXPRESSION_PARSE_ERROR,
        EXPRESSION_TABLE_NOT_FOUND,
        EXPRESSION_COLUMN_NOT_FOUND,
        EXPRESSION_COLUMN_INACTIVE,
        // EXPRESSION('name') — 부르는 쪽이 가리킬 것이 없거나 대소문자만 다른 둘 이상에 맞거나 켜지지 않았거나, 고리·깊이를
        // 넘거나, 켠 본문이 부를 수 없는 모양
        EXPRESSION_CALL_BROKEN,
        EXPRESSION_CALL_AMBIGUOUS,
        EXPRESSION_CALL_NOT_REFERENCEABLE,
        EXPRESSION_CALL_CYCLE,
        EXPRESSION_REFERENCEABLE_INVALID,
        // EvalCase goldSql ↔ catalog cross-check
        TEST_PARSE_ERROR,
        TEST_TABLE_NOT_FOUND,
        TEST_COLUMN_NOT_FOUND,
        TEST_COLUMN_INACTIVE,
        // SQL 을 읽는 것 자체가 실패 (파싱 이전)
        ANALYSIS_FAILED,
        // 설명(테이블·컬럼·expression·join) 속 인용 — 붙은 자리는 entityKind 가 말한다
        DESCRIPTION_UNCITED_NAME,
        DESCRIPTION_CITATION_BROKEN,
        DESCRIPTION_CITATION_INACTIVE
    }

    private final Severity severity;
    private final IssueType type;
    private final String message;
    private final Long entityId;
    private final String entityName;
    /** DESCRIPTION_* 에만 — 설명이 붙은 자리(TABLE·COLUMN·EXPRESSION·JOIN). 나머지는 type 접두가 자리를 말한다. */
    private final String entityKind;
}
