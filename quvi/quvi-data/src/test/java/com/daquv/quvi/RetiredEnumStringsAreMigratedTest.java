package com.daquv.quvi;

import com.daquv.quvi.entity.PromotionBasis;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — enum 상수를 지우거나 이름을 바꾸면서 배포 DB 에 남은 문자열을 안 옮긴 사고.
 * 판정 LLM 폐기에서 {@code promotion_basis} 의 개명이 그 자리였다.
 *
 * <p>{@code @Enumerated(STRING)} 이라 enum 에 없는 문자열을 스치면 {@code IllegalArgumentException} 이 난다.
 * <b>신규 설치는 멀쩡하고 기존 배포만 깨지는</b> 종류라 개발 환경에서 안 잡힌다. {@code node_type} 은 이 길을 타지
 * 않는다 — 모르는 이름을 읽을 때 건너뛴다({@code UnknownStoredNodeNameIsSkippedTest}).
 *
 * <p>⚠️ <b>승급 근거를 지우거나 개명하면 아래 목록에 옛 이름을 더한다.</b> 더하는 순간 이 테스트가
 * changeset 을 요구한다 — 잊는 자리가 바로 그 changeset 이므로.
 *
 * Rule: DL-V2
 */
@DisplayName("은퇴한 enum 문자열은 배포 행에서도 사라진다")
class RetiredEnumStringsAreMigratedTest {

    /** 개명한 승급 근거 — 그 행은 새 이름으로 옮겨진다. 가리키는 사실이 그대로라 지울 수 없다. */
    private static final List<String> RENAMED_PROMOTION_BASES =
            List.of("GOLD_DIG", "NOVELTY_APPROVED", "NOVELTY_SQL_EDITED", "NOVELTY_REWRITTEN");

    private static final Path CHANGELOG_ROOT = Paths.get("src/main/resources/db/changelog");

    @Test
    @DisplayName("개명한 승급 근거는 enum 에 없고, 그 행을 옮기는 changeset 이 있다")
    void renamedPromotionBasesAreGoneFromCodeAndMigratedInDeployedRows() throws Exception {
        String changelog = allChangelogText();
        for (String old : RENAMED_PROMOTION_BASES) {
            assertThat(names(PromotionBasis.values()))
                    .as("%s 는 개명 목록에 있는데 enum 에 아직 산다", old)
                    .doesNotContain(old);
            assertThat(changelog)
                    .as("%s 를 새 이름으로 옮기는 changeset 이 없다 — 기존 배포가 깨진다", old)
                    .contains("WHERE promotion_basis = '" + old + "'");
        }
    }

    private static List<String> names(Enum<?>[] values) {
        return Stream.of(values).map(Enum::name).toList();
    }

    private static String allChangelogText() throws Exception {
        try (Stream<Path> files = Files.walk(CHANGELOG_ROOT)) {
            StringBuilder joined = new StringBuilder();
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                joined.append(Files.readString(file)).append('\n');
            }
            return joined.toString();
        }
    }
}
