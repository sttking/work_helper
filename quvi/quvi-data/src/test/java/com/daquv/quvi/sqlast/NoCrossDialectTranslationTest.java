package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <i>"각 SQL 문장은 그것을 실행할 엔진의 방언으로 쓰이며, 시스템은 방언
 * 변환을 하지 않는다."</i>
 *
 * Rule: FED-I3
 */
@DisplayName("방언 변환 없음 — 원문은 제 방언에 머문다")
class NoCrossDialectTranslationTest {

    @Test
    @DisplayName("두 방언을 받는 자리가 아예 없다 — 변환 경로는 표현할 수조차 없다")
    void noSignatureAcceptsTwoDialects() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi.sqlast");

        List<String> offenders = classes.stream()
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.getRawParameterTypes().stream()
                        .filter(parameter -> parameter.isAssignableTo(Dialect.class))
                        .count() > 1)
                .map(method -> method.getFullName())
                .toList();

        assertThat(offenders)
                .as("두 방언을 받는 메서드가 생기면 그 순간 cross-dialect 변환이 가능해진다")
                .isEmpty();
    }

    @Test
    @DisplayName("생성 진입점은 읽은 방언 하나만 안다")
    void generationTakesTheDialectItWasReadWith() {
        // 이 호출 형태가 유일한 생성 경로다 — 트리는 자신이 어느 방언으로 읽혔는지 들지 않고,
        // 호출자가 같은 방언을 준다. 다른 방언을 주는 것을 막는 것은 타입이 아니라 이 계약이다.
        Expression tree = SqlAst.parseOne("SELECT NVL(a, 'x') FROM t", Dialect.of("oracle"));
        // `NVL` 이 `COALESCE` 로 접히지 않는다 — 접으면 같은 방언 안에서도 원문이 바뀐다.
        assertThat(tree.sql(Dialect.of("oracle"))).isEqualTo("SELECT NVL(a, 'x') FROM t");
    }

    @Test
    @DisplayName("이 방언들이 실제로 서로 다르게 읽는다 — 잠금이 빈 주장이 아니게")
    void theseDialectsReallyDisagree() {
        // `||` 는 대부분의 방언에서 연결이지만 MySQL 기본값에서는 논리합이다. 방언이 뜻을 가르는
        // 자리가 실재한다는 것을 하나로 확인한다 — 갈리는 자리가 없으면 위 잠금은 아무것도 안 잠근다.
        String sql = "SELECT a || b FROM t";

        assertThat(AstDump.of(SqlAst.parseOne(sql, Dialect.of("oracle"))))
                .isNotEqualTo(AstDump.of(SqlAst.parseOne(sql, Dialect.of("mysql"))));
    }
}
