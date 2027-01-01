package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;

import java.util.List;
import java.util.Map;

/**
 * Import from DB 가 읽은 DB — 그 가져오기가 Branch 에 쓴 것과 상관없이, 그 table 들의 지금 모습이다. {@code tables} 는 comment 까지
 * 읽은 table 만, {@code columnsByTable} 의 key 는 {@code tables} 의 이름이다. {@code schema} 는 비었으면 null.
 */
public record TablesImportedFromDb(Long versionId, Long universeSourceId, String schema, List<DbTableMetadataDto> tables,
                                   Map<String, List<DbColumnMetadataDto>> columnsByTable) {
}
