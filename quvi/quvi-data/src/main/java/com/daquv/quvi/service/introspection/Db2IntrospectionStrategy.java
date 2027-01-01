package com.daquv.quvi.service.introspection;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Db2 직결(jcc) introspection — LUW 기준이다. Db2 에 붙어 본 적이 없어 SYSCAT 질의를 추측으로 쓰지 않고
 * 메타데이터 API 를 읽는다(근거는 {@link MetaDataIntrospectionStrategy}).
 */
@Component
public class Db2IntrospectionStrategy extends MetaDataIntrospectionStrategy {

    /** jcc 는 SYSCAT 등을 {@code VIEW} 로 보고하므로, 스키마를 안 고르면 사용자 테이블 사이에 섞인다. */
    private static final Set<String> SYSTEM_SCHEMAS_LOWER = Set.of(
            "sysibm", "syscat", "sysstat", "systools", "sysproc", "sysfun", "sysibmadm", "sysibminternal",
            "sysibmts", "syspublic", "sysinstallobjects", "sysdebug", "nullid", "sqlj");

    public Db2IntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.DB2);
    }

    /** 기본 스키마를 지어내지 않는다 — Db2 의 기본은 접속 계정 이름이라 URL 의 database 와 무관하다. */
    @Override
    public String defaultSchema(DbSource conn) {
        return null;
    }

    @Override
    protected Set<String> systemSchemasLower() {
        return SYSTEM_SCHEMAS_LOWER;
    }
}
