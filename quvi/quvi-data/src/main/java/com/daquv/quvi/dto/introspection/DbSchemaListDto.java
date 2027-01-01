package com.daquv.quvi.dto.introspection;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DbSchemaListDto {
    /** false 면 이 연결은 schema 목록을 낼 수단이 없다(PROXY) — schemas 는 비고, 화면은 schema 이름을 직접 받는다. */
    private boolean listable;
    private List<DbSchemaSummaryDto> schemas;
}
