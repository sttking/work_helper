package com.daquv.quvi.dto.decoding;

/** Decoding Rule 이 지목하는 Physical Column — {@code universeSourceId} 는 Universe 소스 id 다. 빈 database·schema 는 소스의 기본값. */
public record DecodingRuleTargetDto(Long universeSourceId, String dbName, String schemaName, String tableName,
        String columnName) {
}
