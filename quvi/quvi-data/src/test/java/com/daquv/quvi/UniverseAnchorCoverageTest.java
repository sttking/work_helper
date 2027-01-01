package com.daquv.quvi;

import jakarta.persistence.Entity;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 범위를 가르는 축을 든 표는 Universe 축도 든다. 정량 invariant: 예외 목록
 * 밖의 위반 = 0.
 *
 * Rule: YJ-A4
 */
class UniverseAnchorCoverageTest {

    /**
     * 함정: {@code com.daquv.quvi.entity} 로 좁히면 안 된다 — Query Guard 엔티티는 자기 {@code @EntityScan}
     * 으로 따로 등록되어 그 표들이 통째로 검사 밖에 있게 된다.
     */
    private static final String ENTITY_PACKAGE = "com.daquv.quvi";

    /**
     * {@code quvi_semantic_model} 의 {@code db_connection_id} 는 anchor 가 아니라 <b>좌표</b>다 —
     * "이 model 이 어느 소스의 물리 테이블을 가리키는가". anchor 는 {@code version_id} 이고 삭제도
     * version 을 타고 돈다. 절단이 이 컬럼을 걷어서는 안 되는 유일한 자리이므로 면제한다.
     */
    private static final Set<String> EXEMPT =
            Set.of("quvi_semantic_model",
                    // Query Guard 표는 영구 면제. 담는 것이 "이 SQL 을 이 DB 에 돌려봤더니 얼마 걸렸다"는
                    // 실행 사실(pool 세대는 그 pool 이 바뀌었다는 신호)이라 축이 물리 DbSource 인 것이
                    // 옳다 — Universe 로 올리면 방언도 성능도 다른 소스의 문장이 한 pool 에 섞여 유사도
                    // 판정이 무의미해진다.
                    "quvi_yaja_sql",
                    "quvi_yaja_connection_setting",
                    "quvi_query_guard_run",
                    "quvi_yaja_pool_generation",
                    // Guard Rule 은 한 DB Source 의 물리 SQL 이 지켜야 할 선언이다 — 같은 Universe 라도 소스마다 방언과
                    // 표가 달라 규칙이 갈린다.
                    "quvi_query_guard_rule");

    /** 소스 표 — 이들은 Universe 에 <b>담기는</b> 쪽이라 자기가 어느 Universe 에 속하는지 들지 않는다. */
    private static final Set<String> SOURCE_TABLES =
            Set.of("quvi_db_connections");

    @Test
    void everyDbConnectionAnchoredTable_alsoCarriesTheUniverseAnchor() throws Exception {
        List<String> missing = new ArrayList<>();

        try (StandardServiceRegistry registry = registry()) {
            for (Table table : buildMetadata(registry).collectTableMappings()) {
                if (!table.isPhysicalTable()) continue;
                if (EXEMPT.contains(table.getName().toLowerCase())) continue;
                if (has(table, "db_connection_id") && !has(table, "universe_id")) {
                    missing.add(table.getName());
                }
            }
        }

        assertThat(missing)
                .as("db_connection_id 를 들고 universe_id 를 안 든 표 — 절단 때 anchor 를 잃는다")
                .isEmpty();
    }

    /** 범위 축이 둘이면 같은 질문에 두 답이 서고, 그 둘이 어긋나는 것은 화면에서 안 보인다. */
    @Test
    void noEntityCarriesTheRetiredDomainAxis() throws Exception {
        List<String> revived = new ArrayList<>();

        try (StandardServiceRegistry registry = registry()) {
            for (Table table : buildMetadata(registry).collectTableMappings()) {
                if (!table.isPhysicalTable()) continue;
                if (has(table, "domain_name")) {
                    revived.add(table.getName());
                }
            }
        }

        assertThat(revived)
                .as("domain_name 을 다시 매핑한 표 — 범위 축은 universe_id 하나다")
                .isEmpty();
    }

    /** Universe 가 소스를 고른다. 소스 표가 자기 Universe 를 들면 같은 관계가 두 곳에 살고, 그 둘이 어긋나는 것은 화면에서 안 보인다. */
    @Test
    void noSourceTableCarriesItsOwnUniverse() throws Exception {
        List<String> carrying = new ArrayList<>();

        try (StandardServiceRegistry registry = registry()) {
            for (Table table : buildMetadata(registry).collectTableMappings()) {
                if (!table.isPhysicalTable()) continue;
                if (SOURCE_TABLES.contains(table.getName().toLowerCase()) && has(table, "universe_id")) {
                    carrying.add(table.getName());
                }
            }
        }

        assertThat(carrying)
                .as("자기 universe_id 를 든 소스 표 — 링크는 quvi_universe_source 하나가 갖는다")
                .isEmpty();
    }

    private static boolean has(Table table, String column) {
        for (Column c : table.getColumns()) {
            if (c.getName().equalsIgnoreCase(column)) return true;
        }
        return false;
    }

    private static StandardServiceRegistry registry() {
        return new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
                .applySetting("hibernate.physical_naming_strategy",
                        CamelCaseToUnderscoresNamingStrategy.class.getName())
                .build();
    }

    private static Metadata buildMetadata(StandardServiceRegistry registry) throws Exception {
        MetadataSources sources = new MetadataSources(registry);
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        for (BeanDefinition bd : scanner.findCandidateComponents(ENTITY_PACKAGE)) {
            sources.addAnnotatedClass(Class.forName(bd.getBeanClassName()));
        }
        assertThat(sources.getAnnotatedClasses()).as("스캔된 @Entity").isNotEmpty();
        return sources.buildMetadata();
    }
}
