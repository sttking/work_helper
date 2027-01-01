package com.daquv.quvi.sqlast;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 우리가 <b>붙을 수 있다고 말하는 DBMS</b> 전부가 실제로 읽힌다.
 *
 * <p>이 다리가 끊기는 방식은 조용하다: {@code DbType} 에 상수를 하나 늘리면서 방언 토큰만
 * 정하고 파서를 안 늘리면, 그 소스는 연결 설정까지 통과한 뒤 <b>질의를 읽을 때</b> 처음
 * 실패한다. 여기서 잡는다.
 *
 * <p>이 테스트가 {@code sqlast} 와 {@code entity} 를 한 자리에서 import 하는 유일한 곳이다 —
 * 프로덕션 코드에서는 ArchUnit 이 그 방향을 막는다. 다리의 존재를 재는 것이 테스트의 일이다.
 */
@DisplayName("방언 지원 범위 — DbType 과 파서")
class DialectCoverageTest {

    @Test
    @DisplayName("DbType 이 내보내는 방언 토큰은 전부 이식돼 있다")
    void everyDbTypeTokenIsPorted() {
        List<String> missing = Arrays.stream(DbType.values())
                .map(DbType::toDialect)
                .distinct()
                .filter(token -> !Dialect.supports(token))
                .toList();

        assertThat(missing)
                .as("이 토큰을 내보내는 DbType 은 연결은 되고 질의는 못 읽는다")
                .isEmpty();
    }

    /**
     * 전용 방언 없이 다른 방언으로 붙는 db_type 은 <b>그 방언이 실제로 그 DB 의 문법을 읽어서</b>
     * 그렇게 둔 것이다(Tibero 는 oracle 로 실측 6/6). 이 목록 밖의 공유는 근사이고, 근사는 파싱
     * 실패보다 조용한 오파싱이 문제라 여기서 눈에 띄게 한다 — Db2 가 postgres 를 빌려 쓰던 시절이
     * 그 사례다.
     */
    @Test
    @DisplayName("방언을 빌려 쓰는 db_type 은 정해진 셋뿐이다 — MariaDB·Redshift·Tibero")
    void onlyKnownDbTypesBorrowAnotherDialect() {
        List<DbType> borrowing = Arrays.stream(DbType.values())
                .filter(dbType -> !dbType.toDialect().equalsIgnoreCase(dbType.name()))
                // 이름과 토큰이 다를 뿐 제 방언이다 — postgres·tsql·soql 은 그 db_type 만의 방언이다.
                .filter(dbType -> !dbType.name().equalsIgnoreCase("POSTGRESQL")
                        && !dbType.name().equalsIgnoreCase("MSSQL")
                        && !dbType.name().equalsIgnoreCase("SALESFORCE"))
                .toList();

        assertThat(borrowing)
                .as("새 db_type 이 남의 방언으로 붙었다 — 실측 없는 근사면 전용 방언을 세울 것")
                .containsExactlyInAnyOrderElementsOf(Set.of(DbType.MARIA, DbType.REDSHIFT, DbType.TIBERO));
    }

    @Test
    @DisplayName("Tibero 는 oracle 방언으로 읽힌다 — 계층 질의 · MINUS · ROWNUM 이 그대로 통한다")
    void tiberoReadsAsOracle() {
        Dialect dialect = Dialect.of(DbType.TIBERO.toDialect());

        assertThat(dialect.token()).isEqualTo("oracle");
        for (String sql : List.of(
                "SELECT id FROM emp START WITH mgr IS NULL CONNECT BY PRIOR id = mgr",
                "SELECT id FROM t1 MINUS SELECT id FROM t2",
                "SELECT NVL(a, 0) FROM t WHERE ROWNUM <= 10")) {
            Expression first = SqlAst.parseOne(sql, dialect);
            assertThat(AstDump.of(SqlAst.parseOne(first.sql(dialect), dialect))).as(sql).isEqualTo(AstDump.of(first));
        }
    }

    @Test
    @DisplayName("각 토큰이 제 이름을 그대로 되돌린다 — 레지스트리 키와 방언이 어긋나지 않게")
    void registryKeysMatchDialectTokens() {
        for (DbType dbType : DbType.values()) {
            String token = dbType.toDialect();
            assertThat(Dialect.of(token).token())
                    .as("%s → %s", dbType, token)
                    .isEqualTo(token);
        }
    }
}
