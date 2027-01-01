package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * DB 방언별 introspection(테이블/컬럼 메타데이터 조회) 전략.
 * 구현체는 Spring @Component로 등록되고 InformationSchemaService가 supportedTypes 기준으로 라우팅한다.
 */
public interface IntrospectionStrategy {

    Set<DbType> supportedTypes();

    /**
     * schemaFilter·conn.schemaName 둘 다 비었을 때의 방언별 기본 스키마. 없으면 null.
     */
    String defaultSchema(DbSource conn);

    List<DbTableMetadataDto> listTables(DbSource conn, String schema);

    List<DbColumnMetadataDto> listColumns(DbSource conn, String tableName, String schema);

    /**
     * 이 연결 계정에게 테이블·뷰가 하나라도 보이는 schema 와 그 수 — 시스템 schema 는 뺀다.
     * 목록을 낼 수단이 없는 연결은 empty 다(빈 목록과 다르다 — 빈 목록은 "보이는 것이 없다").
     */
    default Optional<List<DbSchemaSummaryDto>> listSchemas(DbSource conn) {
        return Optional.empty();
    }
}
