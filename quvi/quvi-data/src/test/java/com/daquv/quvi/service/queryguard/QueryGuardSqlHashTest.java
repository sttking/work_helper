package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbType;

/**
 * Purpose: invariant — pool 의 SQL 정체성은 DB 에 실행된 물리 SQL 이다. 리터럴·인용 식별자 안의 공백이 다른 두 문장은
 * 서로 다른 SQL 이고, 리터럴 밖의 공백만 다른 두 문장은 같은 SQL 이다.
 *
 * 리터럴 안에 겹친 공백이 없는 SQL 의 해시는 예전 정규화(전체 공백 접기)와 같다 — 고객사에 저장된 {@code sql_hash} 가 그대로
 * 맞아야 기존 행이 이어진다.
 *
 * Rule: YJ-Q020
 */
class QueryGuardSqlHashTest {

    private static final String POSTGRES = DbType.POSTGRESQL.toDialect();
    private static final String MYSQL = DbType.MYSQL.toDialect();

    @Test
    @DisplayName("리터럴 안의 공백만 다른 두 문장은 다른 행이 된다")
    void whitespaceInsideLiteralSplitsIdentity() {
        assertThat(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'A  B'", POSTGRES))
                .isNotEqualTo(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'A B'", POSTGRES));
    }

    @Test
    @DisplayName("인용 식별자 안의 공백만 다른 두 문장은 다른 행이 된다")
    void whitespaceInsideQuotedIdentifierSplitsIdentity() {
        assertThat(QueryGuardSqlLifecycleService.sqlHash("SELECT \"a  b\" FROM t", POSTGRES))
                .isNotEqualTo(QueryGuardSqlLifecycleService.sqlHash("SELECT \"a b\" FROM t", POSTGRES));
    }

    @Test
    @DisplayName("리터럴 밖의 공백·줄바꿈만 다른 두 문장은 같은 행이 된다")
    void whitespaceOutsideLiteralsDoesNotSplit() {
        assertThat(QueryGuardSqlLifecycleService.sqlHash("  SELECT *\n  FROM t\tWHERE c = 'A  B'  ", POSTGRES))
                .isEqualTo(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'A  B'", POSTGRES));
    }

    @Test
    @DisplayName("리터럴 경계는 그 DbSource 의 방언으로 읽는다 — 백슬래시 이스케이프 뒤의 공백도 리터럴 안이다")
    void literalBoundaryFollowsDialect() {
        assertThat(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'it\\'s  x'", MYSQL))
                .isNotEqualTo(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'it\\'s x'", MYSQL));
    }

    @Test
    @DisplayName("읽을 수 없는 SQL 은 공백을 접지 않는다 — 리터럴 경계를 모르면 병합하지 않는다")
    void unreadableSqlIsNotMerged() {
        assertThat(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'A  B", POSTGRES))
                .isNotEqualTo(QueryGuardSqlLifecycleService.sqlHash("SELECT * FROM t WHERE c = 'A B", POSTGRES));
    }

    @Test
    @DisplayName("리터럴 안에 겹친 공백이 없으면 저장된 해시와 같은 값이 나온다")
    void storedHashesStillMatch() throws Exception {
        String sql = "SELECT o.id\n  FROM orders o /* note  here */\n WHERE o.region = 'A B'  ";
        byte[] stored = MessageDigest.getInstance("SHA-256")
                .digest(sql.replaceAll("\\s+", " ").trim().getBytes(StandardCharsets.UTF_8));
        assertThat(QueryGuardSqlLifecycleService.sqlHash(sql, POSTGRES)).isEqualTo(HexFormat.of().formatHex(stored));
    }
}
