package com.daquv.quvi.dto.sl;

import com.daquv.quvi.service.sl.SlTableOwnerService;

import java.util.List;

/**
 * Semantic Table 하나의 오너 전부 — 빈 목록이면 그 Semantic Table 의 오너가 없어진다. 테이블은 {@code (sourceId, dbName, schemaName,
 * tableName)} 이 가리키고, 빈 dbName·schemaName 은 그 소스의 기본값이다.
 */
public record SlTableOwnersRequest(Long sourceId, String dbName, String schemaName, String tableName,
                                   List<SlTableOwnerService.OwnerInput> owners) {
}
