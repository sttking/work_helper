package com.daquv.quvi;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 몸통을 실어 POST 로 오지만 아무것도 쓰지 않는 Semantic Layer 읽기(권한 셰이핑·암호화 미리보기,
 * 자기 Branch 포인터 옮기기)는 Auditor 에게도 열리고, Assignment Condition 쓰기는 배정과 같은 사람(Access
 * Admin 포함)에게 열린다.
 *
 * <p>둘 다 첫 매칭이 이기는 매처 순서에 기댄다: 읽기 줄이 {@code "/semantic-layer/**"} 쓰기 줄보다 뒤로 가면, 조건
 * 줄이 {@code "/universes/**"} 줄에 먹히면, 증상은 403 이고 "권한 설정 문제" 로만 보인다. 순서는 빌더 호출의 순서라
 * 런타임 객체로 꺼낼 수 없어 소스를 읽는다.
 *
 * Rule: AR-I1, UNI-I15
 */
class ReadOnlyPostMatcherTest {

    private static final Path SECURITY_CONFIG = Path.of(
            "src/main/java/com/daquv/quvi/config/security/SecurityConfig.java");

    @Test
    void auditorReadsThatArePostsSitBeforeTheSemanticLayerWriteMatcher() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int readAt = source.indexOf("\"/semantic-layer/tables/*/access-rules/preview\"");
        int writeAt = source.indexOf(".requestMatchers(\"/semantic-layer/**\")");

        assertThat(readAt).as("Auditor 가 쓰는 POST 읽기 매처가 사라졌다").isGreaterThanOrEqualTo(0);
        assertThat(writeAt).isGreaterThanOrEqualTo(0);
        assertThat(readAt).as("첫 매칭이 이긴다 — 쓰기 줄 뒤로 가면 Auditor 의 미리보기가 403 이다").isLessThan(writeAt);
        assertThat(source.substring(readAt, writeAt))
                .contains("\"/semantic-layer/tables/*/enc/preview\"")
                .contains("\"/semantic-layer/versions/active-branch\"")
                .contains("\"AUDITOR\"");
    }

    @Test
    void assignmentConditionSharesTheAssignMatcher() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int conditionAt = source.indexOf("\"/universes/*/assignment-condition\"");
        int curationAt = source.indexOf(".requestMatchers(\"/universes/**\")");

        assertThat(conditionAt).as("Assignment Condition 매처가 사라졌다 — Access Admin 이 조건을 못 쓴다")
                .isGreaterThanOrEqualTo(0);
        assertThat(conditionAt).isLessThan(curationAt);
        assertThat(source.substring(conditionAt, Math.min(source.length(), conditionAt + 200)))
                .contains("\"ACCESS_ADMIN\"");
    }
}
