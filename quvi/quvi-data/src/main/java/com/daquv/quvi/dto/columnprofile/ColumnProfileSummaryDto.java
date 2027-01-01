package com.daquv.quvi.dto.columnprofile;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * profile 을 요구하는 규칙 하나와 그 profile 의 지금 상태. {@code profileId} 부터의 profile 칸은 아직 수집하지 않았으면
 * null 이다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColumnProfileSummaryDto {

    private Long ruleId;
    /** 규칙이 지목한 Physical Column 의 {@code db.schema.table.column}(빈 조각은 건너뜀). {@code *} 규칙은 {@code *}. */
    private String target;
    /** 그 version 에서 target 을 싣는 활성 semantic column 의 {@code table.column}. 없으면 null. */
    private String semanticName;
    /** {@code semanticName} 이 있다 — false 면 이 version 에서 그 규칙은 보내지지 않는다. */
    private boolean resolved;
    private Long profileId;
    private Long rowCount;
    private Long nullCount;
    /** {@code valuesComplete} 가 false 면 하한이다. */
    private Long distinctCount;
    private Boolean valuesComplete;
    private Long valueCount;
    private LocalDateTime lastCollectedAt;
    private String lastCollectionStatus;
    private String lastCollectionMessage;
}
