package com.daquv.quvi.dto.introspection;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DbTableMetadataDto {
    private String tableName;
    private String tableSchema;
    /** 방언별 raw 값 (예: "BASE TABLE", "VIEW", "MATERIALIZED_VIEW", "API"). */
    private String tableType;
    /** 정규화된 객체 종류: TABLE, VIEW, FUNCTION, API. UI 그룹/탭 분류용. */
    private String objectType;
    private Long rowCount;
    private String comment;
    /** comment 조회가 실패해 {@code comment} 가 빈 것이면 true — "comment 없음" 이 아니라 모르는 것이다. */
    @JsonIgnore
    private boolean commentUnread;
}
