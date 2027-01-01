package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 링크 없이 함께 서는 도구는 읽기만 하는 seed 도구다. 링크하지 않은 도구가 서는 길이라, 쓰는 도구가 여기
 * 적히면 배포가 고르지 않은 쓰기가 열린다.
 *
 * Rule: CTX-I12
 */
class SeedToolCompanionsTest {

    @Test
    void everyCompanionIsASeededReadOnlyTool() {
        Set<String> seeded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        seeded.addAll(SeedManifest.readSeededToolNames());
        Map<String, List<String>> companions = SeedManifest.readSeededToolCompanions();

        assertThat(companions).as("standsWith 를 선언한 seed 도구").isNotEmpty();
        companions.forEach((tool, standing) -> {
            for (String companion : standing) {
                assertThat(seeded).as(tool + " 의 standsWith 가 없는 도구를 가리킨다").contains(companion);
                assertThat(ToolDispatcher.READ_ONLY_TOOLS).as(tool + " 의 standsWith 가 읽기 전용이 아니다")
                        .contains(companion.toLowerCase(Locale.ROOT));
            }
        });
    }
}
