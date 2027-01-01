package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JDBC 기반 방언(ORACLE, InformationSchema) 공통 베이스.
 * - listTables/listColumns에 공통적으로 identifier 검증 + 연결 획득 + 에러 래핑을 제공
 * - 방언별 fetchTables/fetchColumns/populateTableComments/populateColumnComments 훅만 구현하면 됨
 * - DbSource가 hook으로 전달되므로 같은 strategy 내에서도 dbType별로 분기 가능
 */
@Slf4j
public abstract class AbstractJdbcIntrospectionStrategy implements IntrospectionStrategy {

    protected final JdbcTemplateResolver jdbcTemplateResolver;

    // 코멘트 조회는 표마다 다시 돌아 같은 원인(권한 부족·조회 대상 부재)이 표 수만큼 되풀이된다 — 연결·스키마·종류마다
    // 첫 실패만 WARN 하고 나머지는 DEBUG. 성공해도 빼지 않는다: 표 하나만 막힌 연결에서 성공·실패가 번갈아 WARN 이 다시 쏟아진다.
    private final Set<String> warnedCommentFailures = ConcurrentHashMap.newKeySet();

    protected AbstractJdbcIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        this.jdbcTemplateResolver = jdbcTemplateResolver;
    }

    @Override
    public final List<DbTableMetadataDto> listTables(DbSource conn, String schema) {
        IdentifierGuard.check(schema);
        return withJdbc(conn, jdbc -> {
            List<DbTableMetadataDto> tables = fetchTables(jdbc, conn, schema);
            populateTableComments(jdbc, conn, schema, tables);
            return tables;
        }, "테이블 목록", conn.getId(), schema, null);
    }

    @Override
    public final List<DbColumnMetadataDto> listColumns(DbSource conn, String tableName, String schema) {
        IdentifierGuard.check(schema);
        IdentifierGuard.check(tableName);
        return withJdbc(conn, jdbc -> {
            List<DbColumnMetadataDto> cols = fetchColumns(jdbc, conn, tableName, schema);
            populateColumnComments(jdbc, conn, tableName, schema, cols);
            return cols;
        }, "컬럼 목록", conn.getId(), schema, tableName);
    }

    @Override
    public final Optional<List<DbSchemaSummaryDto>> listSchemas(DbSource conn) {
        return Optional.of(withJdbc(conn, jdbc -> fetchSchemas(jdbc, conn), "스키마 목록", conn.getId(), null, null));
    }

    protected abstract List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema) throws SQLException;

    protected abstract List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn, String tableName, String schema) throws SQLException;

    protected abstract List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException;

    /** {@code (schema 이름, 개수)} 두 칸을 내는 집계 SQL 을 읽는다. 이름이 비거나 제외 목록에 든 행은 버린다 — 비교는 대소문자를 가리지 않는다. */
    protected final List<DbSchemaSummaryDto> readSchemaCounts(Connection jdbc, String sql, Set<String> excludedLower)
            throws SQLException {
        List<DbSchemaSummaryDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String name = rs.getString(1);
                if (name == null || name.isBlank() || excludedLower.contains(name.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                result.add(new DbSchemaSummaryDto(name, rs.getInt(2)));
            }
        }
        return result;
    }

    /**
     * 이름·코멘트 칸을 내는 SQL 을 {@code params} 를 차례로 묶어 읽고, 소문자 이름 → 코멘트로 모은다.
     * 이름이 null 이거나 코멘트가 비면 버린다 — 행 하나 때문에 나머지 코멘트까지 잃지 않게.
     */
    protected final Map<String, String> readNameComments(Connection jdbc, String sql, List<String> params,
                                                         String nameColumn, String commentColumn) throws SQLException {
        Map<String, String> result = new LinkedHashMap<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) {
                ps.setString(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(nameColumn);
                    String comment = rs.getString(commentColumn);
                    if (name == null || comment == null || comment.isBlank()) {
                        continue;
                    }
                    result.put(name.toLowerCase(Locale.ROOT), comment);
                }
            }
        }
        return result;
    }

    /**
     * 방언별 코멘트 조회. 기본은 noop. 실패해도 columns 조회 자체는 이어가야 하므로 내부에서 삼키고 {@link #columnCommentsUnread} 로 남긴다.
     */
    protected void populateColumnComments(Connection jdbc, DbSource conn,
                                          String tableName, String schema,
                                          List<DbColumnMetadataDto> columns) {
        // default: no comments
    }

    /**
     * 방언별 테이블 코멘트 조회. 기본은 noop. 실패해도 listTables 자체는 이어가야 하므로 내부에서 삼키고 {@link #tableCommentsUnread} 로 남긴다.
     * 컬럼 코멘트(per-table)와 달리 listTables 결과 전체에 대해 배치 쿼리로 채우는 것이 효율적이므로 list를 그대로 받는다.
     */
    protected void populateTableComments(Connection jdbc, DbSource conn,
                                         String schema,
                                         List<DbTableMetadataDto> tables) {
        // default: no comments
    }

    protected final void columnCommentsUnread(DbSource conn, String schema, String tableName,
                                              List<DbColumnMetadataDto> columns, Exception e) {
        columns.stream().filter(c -> c.getComment() == null).forEach(c -> c.setCommentUnread(true));
        logCommentFailure(conn, schema, "column", tableName, e);
    }

    protected final void tableCommentsUnread(DbSource conn, String schema, List<DbTableMetadataDto> tables, Exception e) {
        tables.stream().filter(t -> t.getComment() == null).forEach(t -> t.setCommentUnread(true));
        logCommentFailure(conn, schema, "table", null, e);
    }

    /** {@code tableName} 은 표 코멘트처럼 표 하나에 묶이지 않는 조회면 null. */
    private void logCommentFailure(DbSource conn, String schema, String kind, String tableName, Exception e) {
        String where = tableName == null ? "" : " for table '" + tableName + "'";
        if (warnedCommentFailures.add(conn.getId() + "|" + schema + "|" + kind)) {
            log.warn("Failed to fetch {} comments{} (connectionId={}, dbType={}, schema={}): {} "
                            + "— further failures for this connection and schema are logged at DEBUG",
                    kind, where, conn.getId(), conn.getDbType(), schema, e.getMessage());
        } else {
            log.debug("Failed to fetch {} comments{} (connectionId={}, schema={}): {}",
                    kind, where, conn.getId(), schema, e.getMessage());
        }
    }

    protected final Integer getIntOrNull(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private <T> T withJdbc(DbSource conn, SqlFn<T> fn, String label,
                           Long connectionId, String schema, String tableName) {
        try {
            return jdbcTemplateResolver.introspect(conn, (ConnectionCallback<T>) fn::apply);
        } catch (BusinessException e) {
            // fetch 훅이 호출자에게 돌려줄 사유(예: 소유자 모호)를 내면 그대로 낸다 — INTERNAL_ERROR 로 감싸면 사유가 500 에 묻힌다.
            throw e;
        } catch (Exception e) {
            StringBuilder msg = new StringBuilder(label).append(" 조회 실패 (connectionId=").append(connectionId);
            if (tableName != null) msg.append(", table=").append(tableName);
            msg.append(", schema=").append(schema).append("): ").append(e.getMessage());
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, msg.toString(), e);
        }
    }

    @FunctionalInterface
    protected interface SqlFn<T> {
        T apply(Connection jdbc) throws SQLException;
    }
}
