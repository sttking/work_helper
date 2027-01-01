package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.introspection.IntrospectionStrategy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — <b>직결 드라이버가 번들됐다고 선언한 db_type 은 실제로 직결할 수 있다.</b>
 * 선언(enum 4열) · URL 조립 · 드라이버 클래스 해석 · jar 반입, 넷이 모두 있어야 참인 주장인데
 * 각자 다른 파일에 있어 하나만 빠져도 조용하다.
 *
 * <p>이 다리가 끊기는 방식: 4열을 {@code true} 로 적고 URL switch 를 안 늘리면 등록은 통과하고
 * ({@code DbSource.isReachable()} 이 그 열만 본다) <b>첫 질의</b>에서 터진다 — 비용을 무는
 * 사람이 설정한 운영자가 아니라 질의한 사용자가 된다. pom 의 scope 를 {@code test} 로 두었을 때도
 * 유닛 빌드는 초록이고 배포물에서만 {@code ClassNotFoundException} 이 난다.
 *
 * <p>직결 가능 선언은 번들({@code BUNDLED})만이 아니다 — 배포처 공급({@code RUNTIME}) 방언도 jar 만 넣으면
 * 붙는다는 말이 참이려면 URL · 드라이버 클래스 · jar 이름이 있어야 하고, 직결로 붙는 모든 방언은 스키마
 * 조회 경로(introspection strategy)가 있어야 한다. 이 하나가 빠지면 등록은 통과하고 스키마 가져오기에서
 * 막힌다(Tibero 직결 개통 때 그랬다).
 *
 * Rule: DB-I1, DB-I3
 */
class BundledDirectDriverTest {

    /** BigQuery 는 JDBC 가 아니라 SDK 로 붙는다 — URL·드라이버 조립 자체가 그쪽 경로에 없다. */
    private static List<DbType> bundledJdbcTypes() {
        return Arrays.stream(DbType.values())
                .filter(DbType::hasBundledDirectDriver)
                .filter(type -> type != DbType.BIGQUERY)
                .toList();
    }

    @Test
    @DisplayName("번들 선언한 db_type 은 전부 JDBC URL 이 조립된다")
    void everyBundledTypeBuildsAUrl() {
        List<String> failures = new ArrayList<>();
        for (DbType type : bundledJdbcTypes()) {
            DbSource conn = ConnectionFixtures.createConnection(1L, type);
            try {
                String url = JdbcDialectConfig.jdbcUrl(conn);
                if (url == null || !url.startsWith("jdbc:")) {
                    failures.add(type + " → " + url);
                }
            } catch (RuntimeException e) {
                failures.add(type + " → " + e.getMessage());
            }
        }
        assertThat(failures)
                .as("직결 가능하다고 선언했는데 좌표를 조립할 수 없다 — 등록은 통과하고 첫 질의에서 터진다")
                .isEmpty();
    }

    @Test
    @DisplayName("번들 선언한 db_type 의 드라이버 클래스는 클래스패스에 실재한다")
    void everyBundledTypeHasItsDriverOnTheClasspath() {
        List<String> failures = new ArrayList<>();
        for (DbType type : bundledJdbcTypes()) {
            String driverClass;
            try {
                driverClass = ReflectionTestUtils.invokeMethod(
                        JdbcDialectConfig.class, "driverClassName", type);
            } catch (RuntimeException e) {
                failures.add(type + " → 드라이버 클래스 해석 실패: " + e.getMessage());
                continue;
            }
            try {
                Class.forName(driverClass);
            } catch (ClassNotFoundException e) {
                // 여기 걸리는 전형적 원인은 pom 의 scope 가 test 이거나 아예 빠진 것이다.
                failures.add(type + " → " + driverClass + " 없음");
            }
        }
        assertThat(failures)
                .as("드라이버가 배포물에 없다 — 4열을 false 로 내리거나 jar 을 반입할 것")
                .isEmpty();
    }

    @Test
    @DisplayName("배포처 공급 db_type 은 jar 이름 · URL · 드라이버 클래스가 전부 있다 — jar 만 넣으면 붙는다는 말이 참이도록")
    void everyRuntimeTypeIsWiredForDirect() {
        List<String> failures = new ArrayList<>();
        for (DbType type : DbType.values()) {
            if (type.directDriver() != DbType.DirectDriver.RUNTIME) {
                continue;
            }
            if (JdbcDialectConfig.runtimeDriverJar(type) == null) {
                failures.add(type + " → jar 이름 없음");
            }
            try {
                String url = JdbcDialectConfig.jdbcUrl(ConnectionFixtures.createConnection(1L, type));
                if (url == null || !url.startsWith("jdbc:")) {
                    failures.add(type + " → URL " + url);
                }
                ReflectionTestUtils.invokeMethod(JdbcDialectConfig.class, "driverClassName", type);
            } catch (RuntimeException e) {
                failures.add(type + " → " + e.getMessage());
            }
        }
        assertThat(failures)
                .as("배포처가 jar 를 넣어도 붙지 않는다 — enum 만 RUNTIME 으로 바꾸고 분기를 빠뜨린 것")
                .isEmpty();
    }

    @Test
    @DisplayName("직결로 붙는 db_type 은 SDK 로 붙든 JDBC 로 붙든 전부 스키마 조회 전략이 있다 — 없으면 스키마 가져오기에서 Unsupported DB type 으로 막힌다")
    void everyDirectTypeHasAnIntrospectionStrategy() {
        Set<DbType> covered = EnumSet.noneOf(DbType.class);
        for (IntrospectionStrategy strategy : introspectionStrategies()) {
            covered.addAll(strategy.supportedTypes());
        }
        List<DbType> missing = Arrays.stream(DbType.values())
                .filter(type -> type.directDriver() != DbType.DirectDriver.NONE)
                .filter(type -> !covered.contains(type))
                .toList();
        assertThat(missing)
                .as("직결이 열렸는데 스키마 조회 전략이 없다 — IntrospectionStrategy.supportedTypes 에 더할 것")
                .isEmpty();
    }

    /** 구현체를 손으로 열거하지 않는다 — 새 전략을 추가하고 이 목록을 안 고치는 일이 없게. */
    private static List<IntrospectionStrategy> introspectionStrategies() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IntrospectionStrategy.class));
        List<IntrospectionStrategy> result = new ArrayList<>();
        scanner.findCandidateComponents("com.daquv.quvi.service.introspection").forEach(bd -> {
            try {
                Class<?> type = Class.forName(bd.getBeanClassName());
                var ctor = type.getDeclaredConstructors()[0];
                Object[] args = Arrays.stream(ctor.getParameterTypes()).map(p -> mock(p)).toArray();
                result.add((IntrospectionStrategy) BeanUtils.instantiateClass(ctor, args));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        return result;
    }
}
