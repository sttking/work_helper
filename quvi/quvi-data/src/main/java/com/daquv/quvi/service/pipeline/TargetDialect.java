package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.entity.DbType;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 대상 dialect 가 Pipeline 의 적재를 어떻게 쓰는가 — 중립 type 의 이름, 이름 접기, 바꿔 끼우기, 스키마 만들기. 여기 없는 dialect 는
 * 저장이 거절한다(DP-C3 row 2): 그 엔진에서 한 번도 돌려 보지 않은 DDL 을 사람 없는 밤에 처음 내지 않는다.
 */
public enum TargetDialect {
    POSTGRESQL('"', Fold.LOWER, true),
    MYSQL('`', Fold.LOWER, true),
    ORACLE('"', Fold.UPPER, true),
    MSSQL('"', Fold.LOWER, true),
    DB2('"', Fold.UPPER, true),
    CUBRID('`', Fold.LOWER, true),
    // 트랜잭션 DML 이 없어 full refresh overwrite 만 싣는다(DP-C3 row 3).
    CLICKHOUSE('"', Fold.LOWER, false);

    enum Fold { LOWER, UPPER }

    private final char quote;
    private final Fold fold;
    private final boolean transactionalDml;

    TargetDialect(char quote, Fold fold, boolean transactionalDml) {
        this.quote = quote;
        this.fold = fold;
        this.transactionalDml = transactionalDml;
    }

    public static Optional<TargetDialect> of(DbType type) {
        if (type == null) return Optional.empty();
        return Optional.ofNullable(switch (type) {
            case POSTGRESQL -> POSTGRESQL;
            case MYSQL, MARIA -> MYSQL;
            case ORACLE, TIBERO -> ORACLE;
            case MSSQL -> MSSQL;
            case DB2 -> DB2;
            case CUBRID -> CUBRID;
            case CLICKHOUSE -> CLICKHOUSE;
            default -> null;
        });
    }

    public boolean transactionalDml() {
        return transactionalDml;
    }

    // quvi 가 적재의 테이블·칸 이름을 적어 두는 칸의 너비(pipeline_object.object_name 등) — 엔진이 더 긴 이름을 받아도 여기까지다.
    private static final int KEPT_NAME_LENGTH = 128;

    /**
     * 한 식별자 길이의 상한 — 바꿔 끼우기가 붙이는 접미사(4자)까지 들어가야 한다. 이름은 영문 소문자·숫자·밑줄뿐이라 byte 로 세는
     * 엔진에서도 글자 수가 곧 byte 수다.
     */
    public int maxNameLength() {
        return Math.min(KEPT_NAME_LENGTH, switch (this) {
            // MySQL Reference Manual "Identifier Length Limits": database·table·column 64 characters. MariaDB
            // "Identifier Names" 도 같다.
            case MYSQL -> 64;
            // PostgreSQL "SQL Syntax — Identifiers and Key Words": NAMEDATALEN-1 = 63 bytes; 더 긴 이름은 오류 없이
            // 잘리므로 여기서 걸러야 한다.
            case POSTGRESQL -> 63;
            // SQL Server "Database identifiers": 1–128 characters.
            case MSSQL -> 128;
            // CUBRID Manual "Identifier": 11.2 부터 table 222 bytes(그 전 254), column 254 bytes — 짧은 쪽.
            case CUBRID -> 222;
            // Oracle "Database Object Naming Rules": 12.2(COMPATIBLE 12.2) 부터 128 bytes, 그 전은 30 bytes — 대상의 version 을
            // 알지 못해 30. Tibero 도 여기로 온다.
            case ORACLE -> 30;
            // Db2 for z/OS "Limits in Db2 for z/OS": column name 30 bytes(LUW 는 128) — 플랫폼을 알지 못해 30.
            case DB2 -> 30;
            // ClickHouse 의 문서는 식별자 길이의 상한을 적지 않는다(테이블 이름은 파일 시스템의 파일 이름 길이에 걸린다) — 확인된 값이
            // 없어 가장 짧은 엔진의 값에 둔다.
            case CLICKHOUSE -> 30;
        });
    }

    /**
     * 저장된 이름(소문자)을 이 dialect 가 따옴표 없이 쓴 것과 같은 이름으로 바꾼다. 따옴표로 감싸되 접은 이름이라, 사람은 따옴표 없이도
     * 같은 테이블을 부른다.
     */
    public String name(String stored) {
        return fold == Fold.UPPER ? stored.toUpperCase(Locale.ROOT) : stored.toLowerCase(Locale.ROOT);
    }

    public String quote(String stored) {
        return quote + name(stored) + quote;
    }

    public String qualified(String schema, String table) {
        return schema == null || schema.isBlank() ? quote(table) : quote(schema) + "." + quote(table);
    }

    public String typeOf(Column c) {
        return switch (c.type()) {
            case TEXT -> text(c.length() == null ? 255 : c.length());
            case INTEGER -> this == CLICKHOUSE ? "Int32" : "INTEGER";
            case BIGINT -> switch (this) {
                case ORACLE -> "NUMBER(19)";
                case CLICKHOUSE -> "Int64";
                default -> "BIGINT";
            };
            case DECIMAL -> {
                int p = c.precision() == null ? 18 : c.precision();
                int s = c.scale() == null ? 0 : c.scale();
                yield switch (this) {
                    case ORACLE -> "NUMBER(" + p + "," + s + ")";
                    case CLICKHOUSE -> "Decimal(" + p + "," + s + ")";
                    default -> "DECIMAL(" + p + "," + s + ")";
                };
            }
            case DOUBLE -> switch (this) {
                case POSTGRESQL -> "DOUBLE PRECISION";
                case ORACLE -> "BINARY_DOUBLE";
                case MSSQL -> "FLOAT";
                case CLICKHOUSE -> "Float64";
                default -> "DOUBLE";
            };
            case BOOLEAN -> switch (this) {
                case POSTGRESQL, MYSQL -> "BOOLEAN";
                case MSSQL -> "BIT";
                case CLICKHOUSE -> "Bool";
                case ORACLE -> "NUMBER(1)";
                default -> "SMALLINT";
            };
            case DATE -> this == CLICKHOUSE ? "Date32" : "DATE";
            case TIMESTAMP -> switch (this) {
                case MYSQL, CUBRID -> "DATETIME";
                case MSSQL -> "DATETIME2";
                case CLICKHOUSE -> "DateTime64(3)";
                default -> "TIMESTAMP";
            };
        };
    }

    // 글자 수로 센다 — 바이트로 세는 엔진(Oracle·DB2)에서 한글 값이 길이의 1/3 에서 잘리지 않게.
    private String text(int length) {
        return switch (this) {
            case ORACLE -> "VARCHAR2(" + length + " CHAR)";
            case DB2 -> "VARCHAR(" + length + " CODEUNITS32)";
            case MSSQL -> "NVARCHAR(" + length + ")";
            case CLICKHOUSE -> "String";
            default -> "VARCHAR(" + length + ")";
        };
    }

    /** 값을 정수로 싣는 BOOLEAN 인가 — 그런 칸에는 true/false 대신 1/0 을 binding 한다. */
    public boolean booleanAsNumber() {
        return this == ORACLE || this == DB2 || this == CUBRID;
    }

    /** 글 칸에 공백 아닌 글이 있는가를 묻는 조건 — 빈 글을 NULL 로 보는 엔진(Oracle·Tibero)에서 {@code <> ''} 는 참이 되지 않아 길이로 잰다. */
    public String holdsText(String quotedName) {
        return (this == MSSQL ? "LEN" : "LENGTH") + "(TRIM(" + quotedName + ")) > 0";
    }

    public String createTable(String qualified, List<String> columnDefs) {
        StringBuilder sb = new StringBuilder("CREATE TABLE ").append(qualified).append(" (");
        sb.append(String.join(", ", columnDefs)).append(")");
        if (this == CLICKHOUSE) {
            sb.append(" ENGINE = MergeTree ORDER BY tuple()");
        }
        return sb.toString();
    }

    public String columnDef(String quotedName, String type) {
        // ClickHouse 는 칸이 기본으로 NULL 을 받지 않는다 — 빈 값이 들어올 칸은 Nullable 로 감싼다.
        return this == CLICKHOUSE ? quotedName + " Nullable(" + type + ")" : quotedName + " " + type;
    }

    /** 있는 테이블에 칸 하나를 더하는 문장 — {@code columnDef} 는 {@link #columnDef} 가 지은 것이다. */
    public String addColumn(String qualified, String columnDef) {
        // ClickHouse 는 COLUMN 을 꼭 받고, SQL Server 는 받지 않는다 — 나머지는 둘 다 받는다.
        return "ALTER TABLE " + qualified + (this == CLICKHOUSE ? " ADD COLUMN " : " ADD ") + columnDef;
    }

    /**
     * 대상과 같은 구조(칸·type·engine·정렬 key)의 빈 테이블을 {@code fresh} 로 만드는 문장 — 트랜잭션 없이 이어받은 테이블을 덮어쓰는
     * 엔진에만 있다. 그 엔진에서는 채운 뒤 {@link #atomicSwap} 으로 맞바꾼다.
     */
    public Optional<String> createTableLike(String schema, String target, String fresh) {
        return this == CLICKHOUSE
                ? Optional.of("CREATE TABLE " + qualified(schema, fresh) + " AS " + qualified(schema, target))
                : Optional.empty();
    }

    /**
     * {@code from} 의 칸 {@code quotedColumns} 를 그 type 그대로 가진 빈 테이블 {@code to} 를 만드는 문장. NOT NULL 이 따라오는지는
     * 엔진마다 다르다. ClickHouse 에는 쓰지 않는다 — {@link #createTableLike} 를 쓴다.
     */
    public String createTableOfColumns(String from, String to, List<String> quotedColumns) {
        String cols = String.join(", ", quotedColumns);
        return switch (this) {
            case MSSQL -> "SELECT " + cols + " INTO " + to + " FROM " + from + " WHERE 1 = 0";
            case DB2 -> "CREATE TABLE " + to + " AS (SELECT " + cols + " FROM " + from + ") WITH NO DATA";
            default -> "CREATE TABLE " + to + " AS SELECT " + cols + " FROM " + from + " WHERE 1 = 0";
        };
    }

    public Optional<String> createSchema(String schema) {
        return Optional.of(switch (this) {
            case MYSQL, CLICKHOUSE -> "CREATE DATABASE " + quote(schema);
            // Oracle 의 스키마는 계정이다 — 계정을 만드는 일은 Pipeline 의 것이 아니다.
            case ORACLE, CUBRID -> "";
            default -> "CREATE SCHEMA " + quote(schema);
        }).filter(s -> !s.isEmpty());
    }

    public String dropTable(String qualified) {
        return "DROP TABLE " + qualified;
    }

    public Optional<String> dropSchema(String schema) {
        return createSchema(schema).map(create -> create.replaceFirst("^CREATE", "DROP"));
    }

    /**
     * 새 테이블과 대상을 한 문장으로 맞바꾸는 문장 — 이 문장이 있는 엔진에는 대상이 비는 순간이 없다(DP-A2). MySQL 은 대상을
     * {@code aside} 로 비키고 새 것을 넣는다; ClickHouse 는 둘의 내용을 맞바꿔 새 테이블 이름 쪽에 옛 데이터가 남는다.
     */
    public Optional<String> atomicSwap(String schema, String fresh, String target, String aside) {
        return switch (this) {
            case MYSQL -> Optional.of("RENAME TABLE " + qualified(schema, target) + " TO " + qualified(schema, aside)
                    + ", " + qualified(schema, fresh) + " TO " + qualified(schema, target));
            case CLICKHOUSE -> Optional.of("EXCHANGE TABLES " + qualified(schema, fresh) + " AND "
                    + qualified(schema, target));
            default -> Optional.empty();
        };
    }

    /**
     * 엔진이 "그런 테이블·스키마가 없다" 고 답한 오류인가. 모르는 code 는 false 다 — 권한·연결·잠금 오류를 없음으로 보지 않는다.
     */
    public boolean missingObject(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (!(t instanceof SQLException sql)) continue;
            String state = sql.getSQLState() == null ? "" : sql.getSQLState().toUpperCase(Locale.ROOT);
            // 42P01·3F000 PostgreSQL, 42S02·S0002 X/Open(MySQL·SQL Server), 42704 DB2
            if (MISSING_STATES.contains(state)) return true;
            if (missingCodes().contains(sql.getErrorCode())) return true;
        }
        return false;
    }

    private static final Set<String> MISSING_STATES = Set.of("42P01", "3F000", "42S02", "S0002", "42704");

    // CUBRID 는 없는 표와 권한 없음을 한 code(-494)로 내 code 로 가르지 않는다 — 부르는 쪽이 메타데이터로 다시 본다.
    private Set<Integer> missingCodes() {
        return switch (this) {
            // ORA-00942, Tibero 8033(JDBC 의 부호를 확인하지 못해 둘 다)
            case ORACLE -> Set.of(942, 8033, -8033);
            // 1146 없는 표, 1049 없는 데이터베이스
            case MYSQL -> Set.of(1146, 1049);
            case MSSQL -> Set.of(208);
            case DB2 -> Set.of(-204);
            // UNKNOWN_TABLE, UNKNOWN_DATABASE
            case CLICKHOUSE -> Set.of(60, 81);
            default -> Set.of();
        };
    }

    public String rename(String schema, String from, String to) {
        String f = qualified(schema, from);
        return switch (this) {
            case MYSQL, CLICKHOUSE -> "RENAME TABLE " + f + " TO " + qualified(schema, to);
            case DB2 -> "RENAME TABLE " + f + " TO " + quote(to);
            case CUBRID -> "RENAME TABLE " + f + " AS " + quote(to);
            case MSSQL -> "EXEC sp_rename '" + (schema == null || schema.isBlank() ? "" : name(schema) + ".")
                    + name(from) + "', '" + name(to) + "'";
            default -> "ALTER TABLE " + f + " RENAME TO " + quote(to);
        };
    }
}
