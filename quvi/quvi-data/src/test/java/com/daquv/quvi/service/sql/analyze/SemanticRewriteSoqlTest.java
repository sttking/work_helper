package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SOQL 문장의 SL 치환은 SOQL 이 읽는 글만 낸다. {@code Account.Name} 의 {@code Account} 는 FROM 객체의
 * 관계 이름이라, 같은 Universe 의 다른 DB Source 에 같은 이름의 semantic table 이 있어도 그 테이블로 고쳐 쓰지 않는다. 집계 밖의
 * field 에 별칭을 달 수 없으므로 이름을 바꾼 컬럼에도 별칭을 달지 않는다.
 */
@DisplayName("SL 치환 — SOQL")
class SemanticRewriteSoqlTest {

    // Account 는 다른 DB Source(고객 DB)의 semantic table 이다 — federation 하는 Universe 에서는 흔히 이름이 겹친다.
    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "Contacts",
                            "node_relation", Map.of("alias", "Contact"),
                            "columns", List.of(
                                    Map.of("name", "last_name", "column", "LastName"),
                                    Map.of("name", "AccountId", "column", "AccountId"))),
                    Map.of("name", "Account",
                            "node_relation", Map.of("alias", "crm_accounts"),
                            "columns", List.of(Map.of("name", "Name", "column", "acct_name")))),
            "expressions", List.of());

    private static String rewritten(String soql) {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(soql, "soql", MANIFEST, true);
        return analysis.rewrittenSql() == null ? soql : analysis.rewrittenSql();
    }

    @Test
    @DisplayName("관계 경로는 같은 이름의 semantic table 로 고쳐 쓰지 않는다")
    void relationshipPathIsNotASemanticTable() {
        assertThat(rewritten("SELECT LastName, Account.Name FROM Contacts WHERE Account.Name LIKE 'A%'"))
                .isEqualTo("SELECT LastName, Account.Name FROM Contact WHERE Account.Name LIKE 'A%'");
    }

    @Test
    @DisplayName("이름을 바꾼 컬럼에 별칭을 달지 않는다")
    void renamedColumnGetsNoAlias() {
        assertThat(rewritten("SELECT last_name FROM Contacts WHERE CreatedDate = LAST_N_DAYS:30"))
                .isEqualTo("SELECT LastName FROM Contact WHERE CreatedDate = LAST_N_DAYS:30");
    }
}
