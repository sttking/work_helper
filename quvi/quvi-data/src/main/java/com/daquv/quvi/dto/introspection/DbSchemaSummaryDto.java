package com.daquv.quvi.dto.introspection;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DbSchemaSummaryDto {
    private String schemaName;
    /** 이 연결 계정에게 보이는 테이블·뷰 수. 세려면 schema 마다 따로 불러야 하는 방언(BigQuery)은 null. */
    private Integer tableCount;
}
