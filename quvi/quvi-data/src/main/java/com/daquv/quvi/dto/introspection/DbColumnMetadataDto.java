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
public class DbColumnMetadataDto {
    private String columnName;
    private String dataType;
    private String mappedType;
    private Boolean isNullable;
    private Integer ordinalPosition;
    private String columnDefault;
    private Integer characterMaxLength;
    private Integer numericPrecision;
    private Integer numericScale;
    private String comment;
    /** comment 조회가 실패해 {@code comment} 가 빈 것이면 true — "comment 없음" 이 아니라 모르는 것이다. */
    @JsonIgnore
    private boolean commentUnread;
}
