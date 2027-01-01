package com.daquv.quvi.fixture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.TestPropertySource;

import com.daquv.quvi.BaseIntegrationTest;

/**
 * Purpose: invariant — 클래스가 거는 락과 그 컨텍스트가 여는 DB 는 같은 이름이다. 어긋나면 같은 DB 를 쓰는 클래스가 나란히 돌아
 * 서로의 행에 부딪힌다.
 */
class SharedDatabaseLanesTest {

    private final SharedDatabaseLanes lanes = new SharedDatabaseLanes();

    @Test
    void theLockNamesTheDatabaseTheContextOpens() {
        for (Class<?> c : List.of(A.class, B.class, C.class, D.class, E.class, F.class)) {
            assertThat(lock(c)).isEqualTo("h2-" + database(c));
        }
    }

    @Test
    void aClassThatDeclaresItsDatabaseStandsInThatRow() {
        assertThat(lanes.createContextCustomizer(Own.class, List.of())).isNull();
        assertThat(lock(Own.class)).isEqualTo("h2-of-its-own");
        assertThat(lock(BelowOwn.class)).isEqualTo("h2-of-its-own");
    }

    private String lock(Class<?> c) {
        return lanes.provideForClass(c).iterator().next().getKey();
    }

    private String database(Class<?> c) {
        ContextCustomizer customizer = lanes.createContextCustomizer(c, List.of());
        if (customizer == null) {
            return "testdb";
        }
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            customizer.customizeContext(context, null);
            String url = context.getEnvironment().getProperty("spring.datasource.url");
            return url.substring("jdbc:h2:mem:".length(), url.indexOf(';'));
        }
    }

    private abstract static class A extends BaseIntegrationTest { }

    private abstract static class B extends BaseIntegrationTest { }

    private abstract static class C extends BaseIntegrationTest { }

    private abstract static class D extends BaseIntegrationTest { }

    private abstract static class E extends BaseIntegrationTest { }

    private abstract static class F extends BaseIntegrationTest { }

    @TestPropertySource(properties = TestDatabases.OWN + "of-its-own" + TestDatabases.OPTIONS)
    private abstract static class Own extends BaseIntegrationTest { }

    private abstract static class BelowOwn extends Own { }
}
