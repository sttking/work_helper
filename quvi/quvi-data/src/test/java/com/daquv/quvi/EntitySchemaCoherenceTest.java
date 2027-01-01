package com.daquv.quvi;

import com.daquv.quvi.fixture.AppliedChangelog;
import jakarta.persistence.Entity;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.mapping.Column;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 매핑된 모든 컬럼은 changelog 가 실제로 만드는 컬럼이어야 한다.
 *
 * <p>운영은 {@code ddl-auto: validate} 라 이 대조가 어긋나면 <b>앱이 기동하지 않는다</b>. 그런데
 * 테스트 프로파일은 {@code liquibase.enabled=false} + {@code ddl-auto=create-drop} 라 스키마를
 * 엔티티에서 거꾸로 만들어 낸다 — 그래서 엔티티↔changeset 어긋남은 <b>다른 어떤 테스트도 볼 수
 * 없다</b>. 이 테스트가 그 구멍의 유일한 게이트다.
 *
 * <p>incident 2026-08-02: {@code v2.6.4/008} 이 {@code quvi_note_commit.note_count} 를 drop 했는데
 * {@code NoteCommit} 의 매핑이 남아, 마이그레이션된 DB 에서 기동이 실패하는 상태로 2464개 테스트가
 * 전부 통과했다.
 *
 * <p>컬럼 <i>존재</i>만 본다 — 타입은 보지 않는다. H2(PostgreSQL 모드)의 타입 매핑 차이가 실패로
 * 새면 테스트가 꺼지고, 그러면 존재 검사까지 함께 잃는다.
 *
 * Rule: DL-I17
 */
class EntitySchemaCoherenceTest {

    @Test
    void everyMappedColumn_existsInTheChangelogSchema() throws Exception {
        Set<String> actual = actualColumns();

        List<String> missing = new ArrayList<>();
        try (StandardServiceRegistry registry = registry()) {
            for (org.hibernate.mapping.Table table : buildMetadata(registry).collectTableMappings()) {
                if (!table.isPhysicalTable()) continue;
                for (Column column : table.getColumns()) {
                    String key = key(table.getName(), column.getName());
                    if (!actual.contains(key)) {
                        missing.add(key);
                    }
                }
            }
        }

        assertThat(missing)
                .as("엔티티가 매핑한 컬럼이 changelog 에 없다 — 운영(ddl-auto=validate)에서 기동 실패한다")
                .isEmpty();
    }

    private static StandardServiceRegistry registry() {
        // 운영과 같은 이름 규칙이어야 @Column 을 생략한 필드의 물리명이 일치한다 (Spring Boot 기본값).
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
        // 운영이 validate 하는 범위 그대로 — 기능 entity 패키지도 flag 와 무관하게 거기 들어 있다.
        for (String pkg : QuviApplication.class.getAnnotation(EntityScan.class).basePackages()) {
            for (BeanDefinition bd : scanner.findCandidateComponents(pkg)) {
                sources.addAnnotatedClass(Class.forName(bd.getBeanClassName()));
            }
        }
        assertThat(sources.getAnnotatedClasses()).as("스캔된 @Entity").isNotEmpty();
        return sources.buildMetadata();
    }

    private static Set<String> actualColumns() throws Exception {
        Set<String> columns = new HashSet<>();
        try (Connection conn = AppliedChangelog.open();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS")) {
            while (rs.next()) {
                columns.add(key(rs.getString(1), rs.getString(2)));
            }
        }
        return columns;
    }

    private static String key(String table, String column) {
        return table.toUpperCase() + "." + column.toUpperCase();
    }
}
