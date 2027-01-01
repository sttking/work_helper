package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.DateStrToDate;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Literal;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>파서가 낼 수 있는 함수 node 는 전부 다시 SQL 이 된다.</b>
 *
 * <p>기반 생성기는 이름을 모르는 함수 node 를 만나면 조용히 넘기지 않고 던진다
 * ({@code FunctionCatalog.nameOf}). 그 편이 맞다 — 지어낸 철자로 내보내면 소스 DB 에서 나는 에러를
 * 호출자가 자기 문장에서 못 찾는다. 대신 <b>던지는 node 가 늘어나는 것</b>은 알아야 한다: 함수를
 * 클래스로 승격하면서 정규 철자를 안 정하면, 그 함수를 쓴 질의가 <b>파싱은 되고 재생성에서만</b>
 * 터진다. 그 지점은 권한 셰이핑이라 호출자가 쓰지도 않은 자리다.
 *
 * <p>코퍼스 대조({@code SqlAstConformanceTest})는 코퍼스에 <b>나타난</b> node 만 본다. 여기는
 * node 집합 자체를 전수로 훑어 그 사각을 덮는다 — {@code LabelAlphabetTest} 가 라벨 표에 하는 것과
 * 같은 형태다.
 */
@DisplayName("함수 node — 전부 재생성된다")
class FunctionRenderabilityTest {

    private static final String NODES = "com.daquv.quvi.sqlast.exp";
    private static final Dialect POSTGRES = Dialect.of("postgres");

    /**
     * 기반 생성기가 <b>일부러</b> 모르는 node — 방언 생성기가 가로챈다. 늘어난다면 그것은 방언
     * 확장이므로 이 목록도 함께 늘어야 하고, 그 방언에서 실제로 렌더된다는 확인이 짝으로 붙어야
     * 한다({@link #dialectOwnedNodesRenderInTheirOwnDialect}).
     */
    private static final List<String> DIALECT_OWNED = List.of("DateStrToDate");

    @Test
    @DisplayName("기반 생성기가 못 내는 함수 node 는 방언이 가로채는 것뿐이다")
    void everyFunctionNodeRendersUnlessADialectOwnsIt() {
        Map<String, String> failures = new LinkedHashMap<>();
        List<String> blank = new ArrayList<>();
        int rendered = 0;

        for (Func node : concreteFunctionNodes()) {
            String kind = node.kind();
            String sql;
            try {
                sql = node.sql(POSTGRES);
            } catch (RuntimeException e) {
                failures.put(kind, e.getClass().getSimpleName() + ": " + e.getMessage());
                continue;
            }
            rendered++;
            if (sql == null || sql.isBlank()) {
                // 철자 표에 구멍이 나면 예외가 아니라 null 이 나온다 — 그쪽이 더 조용하다.
                blank.add(kind);
            }
        }

        assertThat(rendered).as("함수 node 를 하나도 못 읽었다 — 패키지 이름이 바뀌었나").isGreaterThan(10);
        assertThat(blank).as("이름 자리가 비어 나온 node — 철자 표에 구멍이 있다").isEmpty();
        assertThat(new TreeSet<>(failures.keySet()))
                .as("기반 생성기가 못 내는 node 가 늘었다: %s", failures)
                .containsExactlyElementsOf(new TreeSet<>(DIALECT_OWNED));
    }

    /**
     * 위 목록이 고무도장이 되지 않게 — 가로챈다고 적은 방언에서 <b>실제로</b> 나오는지 본다.
     * 여기가 없으면 "기반이 못 낸다" 만 잠기고 "그래서 누가 내는가" 는 아무도 안 본다.
     */
    @Test
    @DisplayName("방언이 소유한 node 는 그 방언에서 실제로 나온다")
    void dialectOwnedNodesRenderInTheirOwnDialect() {
        DateStrToDate node = new DateStrToDate();
        node.set("this", Literal.text("2026-01-01"));

        assertThat(node.sql(Dialect.of("oracle"))).isEqualTo("DATE '2026-01-01'");
    }

    /** 파서가 만드는 방식 그대로 — 인자 없이 세우고 뒤에 채운다. */
    private static List<Func> concreteFunctionNodes() {
        JavaClasses classes = new ClassFileImporter().importPackages(NODES);
        List<Func> nodes = new ArrayList<>();
        for (JavaClass type : classes) {
            if (type.isInterface() || !type.isAssignableTo(Func.class)) {
                continue;
            }
            Class<?> raw = load(type.getName());
            if (Modifier.isAbstract(raw.getModifiers())) {
                continue;
            }
            Func node = instantiate(raw);
            if (node instanceof Anonymous) {
                // 이름을 파서가 실어 주는 유일한 함수 node — 비워 두면 "이름이 비었다" 로 잘못 걸린다.
                node.set("this", "SOME_FN");
            }
            nodes.add(node);
        }
        return nodes;
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("함수 node 를 못 읽었다: " + className, e);
        }
    }

    private static Func instantiate(Class<?> type) {
        try {
            return (Func) type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "함수 node 를 인자 없이 만들 수 없다 — 파서도 같은 방식으로 만든다: " + type.getName(), e);
        }
    }
}
