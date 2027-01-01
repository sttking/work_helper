package com.daquv.quvi;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 범위 축을 든 표의 새 행은 축 없이 태어나지 않는다. 정량 invariant: 축을 안 건
 * 생성 지점 = 0.
 *
 * <p>컬럼이 있는지는 {@link UniverseAnchorCoverageTest} 가 본다. 그것만으로는 절단 때 안전하지 않다 —
 * 컬럼만 있고 아무도 안 채우면 이전 기간에 태어난 행이 통째로 축을 잃고, 그 사실은 옛 컬럼을 지운
 * 뒤에야 드러난다. 백필은 한 번 도는 것이라 그 창을 못 막는다. 여기서 막는다.
 *
 * <p>{@code ColumnLabel} 계열도 목록에 있다. 그쪽 {@code universe_id} 의 NULL 은 "아직 안 정해짐"이
 * 아니라 <b>전역 기본 라벨</b>이라는 값이지만, 그 값을 <b>고른 결과로</b> 넣는지
 * 빠뜨려서 넣는지는 이 검사가 가른다 — 빠뜨린 쪽은 그 Universe 라벨이 전역으로 새는 형태가 된다.
 *
 * Rule: SQ-I1
 */
class UniverseAxisWriterCoverageTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    /** 사용자 산출물 — 태어나는 순간 어느 Universe 것인지가 정해져 있어야 하는 표. */
    private static final Set<String> ANCHORED_ENTITIES = Set.of(
            "SavedSql", "Report", "DashboardConfig", "Session",
            "ColumnLabel", "ColumnLabelCandidate", "ColumnLabelHistory", "ChatVoc", "StarterQuestion", "Issue");

    private static final Pattern BUILDER_START = Pattern.compile(
            "\\b(" + String.join("|", ANCHORED_ENTITIES) + ")\\s*\\.\\s*builder\\s*\\(\\s*\\)");

    @Test
    void everyAnchoredRowIsBornWithItsUniverse() throws IOException {
        List<String> axisless = new ArrayList<>();

        try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                Matcher m = BUILDER_START.matcher(source);
                while (m.find()) {
                    int end = source.indexOf(".build()", m.end());
                    String chain = end < 0 ? source.substring(m.end()) : source.substring(m.end(), end);
                    if (!chain.contains(".universeId(")) {
                        axisless.add(file.getFileName() + " → " + m.group(1));
                    }
                }
            }
        }

        assertThat(axisless)
                .as("universeId 없이 행을 만드는 자리 — 절단 때 그 행들만 범위 축을 잃는다")
                .isEmpty();
    }
}
