package com.daquv.quvi.service.introspection;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Sybase ASE·SAP IQ 직결(jConnect) introspection.
 *
 * <p>같은 jConnect 로 붙는 서버 계열(ASE·IQ)의 시스템 테이블이 서로 다르고
 * ({@code sysobjects}/{@code syscolumns} 대 {@code SYS.SYSTAB}/{@code SYS.SYSTABCOL}), 어느 쪽도 우리가
 * 붙어 본 적이 없다 — 그래서 메타데이터 API 를 읽는다(근거는 {@link MetaDataIntrospectionStrategy}).
 */
@Component
public class SybaseIntrospectionStrategy extends MetaDataIntrospectionStrategy {

    public SybaseIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.SYBASE, DbType.SAP_IQ);
    }

    /**
     * 기본 스키마를 지어내지 않는다 — {@code null}(= 소유자 미한정)이 "이 계정이 볼 수 있는 것 전부" 다.
     * databaseName 은 DB 이름이라 소유자 이름이 아니다.
     */
    @Override
    public String defaultSchema(DbSource conn) {
        return null;
    }
}
