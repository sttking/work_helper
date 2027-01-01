package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — branch naming convention `{prefix}-{userId[0:30]}-{YYYYMMDD}-v{NNNN}`
 * (사용자 결정 2026-05-23). same user+date sequence, userId 30자 cap, 9999 한도.
 *
 * Rule: SV-C16
 */
@ExtendWith(MockitoExtension.class)
class BranchNameGeneratorTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-05-23T14:59:00Z"); // KST 23:59

    @Mock
    private LayerVersionRepository repo;

    private BranchNameGenerator generator;

    private final String today = "20260523";

    @BeforeEach
    void setUp() {
        generator = new BranchNameGenerator(repo, Clock.fixed(NOW, ZONE));
    }

    @Test
    @DisplayName("화면의 저장 시점 분기 — edit prefix 로 제안하고, 그 prefix 의 counter 만 센다")
    void consolePrefixCountsOnlyItsOwnBranches() {
        // Given — 같은 사람·같은 날의 mcp fork 는 LIKE 패턴이 걸러 내므로 응답에 오지 않는다
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), eq("edit-qv_demo-" + today + "-v%")))
                .thenReturn(List.of("edit-qv_demo-" + today + "-v0002"));

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_CONSOLE, "qv_demo", 901L);

        // Then
        assertThat(name).isEqualTo("edit-qv_demo-" + today + "-v0003");
    }

    @Test
    @DisplayName("다음 날은 전날 counter 와 상관없이 v0001 부터 다시")
    void counterRestartsNextDay() {
        // Given — 전날 v0005 까지 있다. LIKE 패턴이 날짜를 담으므로 다음 날 조회에는 오지 않는다
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), eq("mcp-qv_demo-20260523-v%")))
                .thenReturn(List.of("mcp-qv_demo-20260523-v0005"));
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), eq("mcp-qv_demo-20260524-v%")))
                .thenReturn(List.of());
        assertThat(generator.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L))
                .isEqualTo("mcp-qv_demo-20260523-v0006");

        // When — 1분 뒤, 자정을 넘긴다
        BranchNameGenerator nextDay = new BranchNameGenerator(repo, Clock.fixed(NOW.plusSeconds(60), ZONE));
        String name = nextDay.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L);

        // Then
        assertThat(name).isEqualTo("mcp-qv_demo-20260524-v0001");
    }

    @Test
    @DisplayName("첫 fork — v0001")
    void firstForkIsV0001() {
        // Given
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of());

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L);

        // Then
        assertThat(name).isEqualTo("mcp-qv_demo-" + today + "-v0001");
    }

    @Test
    @DisplayName("기존 v0003 있으면 다음은 v0004")
    void nextIsMaxPlusOne() {
        // Given
        String existing = "mcp-qv_demo-" + today + "-v0003";
        String existingLower = "mcp-qv_demo-" + today + "-v0001";
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of(existing, existingLower));

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L);

        // Then
        assertThat(name).isEqualTo("mcp-qv_demo-" + today + "-v0004");
    }

    @Test
    @DisplayName("userId 30자 초과 → truncate")
    void userIdTruncatedTo30() {
        // Given
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of());
        String longUserId = "a".repeat(50);

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_MCP, longUserId, 901L);

        // Then — userId 부분이 정확히 30자
        String expectedUserPart = "a".repeat(30);
        assertThat(name).isEqualTo("mcp-" + expectedUserPart + "-" + today + "-v0001");
    }

    @Test
    @DisplayName("userId null/blank → 'anon' 으로 대체")
    void userIdNullFallsBack() {
        // Given
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of());

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_MCP, null, 901L);

        // Then
        assertThat(name).isEqualTo("mcp-anon-" + today + "-v0001");
    }

    @Test
    @DisplayName("v9999 도달 시 IllegalStateException")
    void v9999Throws() {
        // Given
        String existing = "mcp-qv_demo-" + today + "-v9999";
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of(existing));

        // When / Then
        assertThatThrownBy(() ->
                generator.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Auto-fork branch counter exhausted");
    }

    @Test
    @DisplayName("malformed v suffix 무시")
    void malformedVSuffixIgnored() {
        // Given — 같은 prefix 로 시작하지만 v 가 아닌 다른 형식
        String malformed = "mcp-qv_demo-" + today + "-vXYZ";
        String valid = "mcp-qv_demo-" + today + "-v0007";
        when(repo.findBranchNamesByUniverseIdAndBranchNameLike(any(), anyString()))
                .thenReturn(List.of(malformed, valid));

        // When
        String name = generator.nextName(BranchNameGenerator.PREFIX_MCP, "qv_demo", 901L);

        // Then
        assertThat(name).isEqualTo("mcp-qv_demo-" + today + "-v0008");
    }
}
