package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — "질의 모양인가" 는 단 하나의 판정이다.
 *
 * <p>읽기 전용 게이트({@code SqlCompiler})와 쓰기 분해({@code WriteBreakdown})가 같은 질문을 서로 다른
 * 복제본으로 물으면 한쪽만 넓혀도 조용히 갈린다 — 둘 다 {@link AstNodes#isQuery} 를 쓴다. 이 테스트는
 * 그 공용 판정이 질의 모양(SELECT·집합 연산·괄호 친 질의·VALUES)만 참으로 두는 것을 잠근다.
 *
 * Rule: SX-C3
 */
@DisplayName("AstNodes.isQuery — 질의 모양 단일 판정")
class AstNodesTest {

    private static boolean isQuery(String sql) {
        return AstNodes.isQuery(SqlAst.parseOne(sql, Dialect.of("postgres")));
    }

    @Test
    @DisplayName("SELECT·집합 연산·괄호 친 질의·VALUES 는 질의다")
    void queryShapes() {
        assertThat(isQuery("SELECT 1 FROM t")).isTrue();
        assertThat(isQuery("SELECT 1 UNION SELECT 2")).isTrue();
        assertThat(isQuery("(SELECT 1)")).isTrue();
        assertThat(isQuery("VALUES (1), (2)")).isTrue();
    }

    @Test
    @DisplayName("이름 하나만 적힌 문장은 질의가 아니다")
    void nonQueryIsNotAQuery() {
        assertThat(isQuery("COMMIT")).isFalse();
    }
}
