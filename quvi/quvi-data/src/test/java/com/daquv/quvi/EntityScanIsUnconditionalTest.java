package com.daquv.quvi;

import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기능 flag 는 table 을 schema 검증에서 빼지 않는다. 모든 entity 는 flag 가 닿지 않는
 * {@code QuviApplication} 의 {@code @EntityScan} 하나로 등록된다.
 *
 * <p>flag 를 끈 context 를 띄우는 대신 classpath 를 본다 — 꺼진 조합마다 context 를 하나씩 늘리지 않고, 새 기능
 * 패키지가 생겨도 같은 자리에서 잡힌다.
 *
 * Rule: DL-I17
 */
class EntityScanIsUnconditionalTest {

    private static final String BASE_PACKAGE = "com.daquv.quvi";

    @Test
    void everyEntity_isCoveredByTheApplicationEntityScan() {
        List<String> scanned = Arrays.asList(QuviApplication.class.getAnnotation(EntityScan.class).basePackages());

        List<String> uncovered = candidates(Entity.class).stream()
                .filter(name -> scanned.stream().noneMatch(pkg -> name.startsWith(pkg + ".")))
                .toList();

        assertThat(uncovered)
                .as("QuviApplication 의 @EntityScan 밖에 있는 entity — flag 와 무관하게 거기 패키지를 더한다")
                .isEmpty();
    }

    @Test
    void entityScan_isDeclaredOnlyOnTheApplication() {
        assertThat(candidates(EntityScan.class))
                .as("조건부 config 의 @EntityScan 은 flag 를 끈 배포에서 그 table 을 schema 검증에서 뺀다")
                .containsExactly(QuviApplication.class.getName());
    }

    private static List<String> candidates(Class<? extends Annotation> annotation) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(annotation));
        return scanner.findCandidateComponents(BASE_PACKAGE).stream()
                .map(BeanDefinition::getBeanClassName)
                .toList();
    }
}
