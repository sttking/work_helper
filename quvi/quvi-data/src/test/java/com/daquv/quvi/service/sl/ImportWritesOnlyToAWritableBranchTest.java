package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 가져오기는 쓸 수 있는 Branch 에만 쓴다. active main 을 겨눈 가져오기는 아무것도 쓰지 않고
 * 거절되므로, 가져오기가 main 의 prompt·tool·response format 을 바꿔 main scope 캐시를 비워야 할 일도 없다 —
 * main 에 닿는 길은 merge 뿐이다.
 *
 * <p>prompt 대신 scalar 필드를 가진 Tool 을 쓴다 — prompt 본문은 @Transactional session 에서 text_store PK 가 충돌한다.
 *
 * Rule: PL-I9, SV-I5
 */
@RecordApplicationEvents
@DisplayName("가져오기는 쓸 수 있는 Branch 에만 쓴다")
class ImportWritesOnlyToAWritableBranchTest extends BaseUniverseIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService importService;
    @Autowired private ToolMainRepository toolMainRepo;
    @Autowired private ApplicationEvents events;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("active main 을 겨눈 가져오기는 거절되고 아무것도 쓰지 않는다")
    void importIntoActiveMain_isRefusedAndWritesNothing() {
        Long mainVersionId = versionService
                .createVersionForUniverse(universeIdFor(DB_CONN_ID), "init").getVersionId();
        ToolMain tool = toolMainRepo.save(toolOn(mainVersionId, "tool_" + suffix()));

        assertThatThrownBy(() -> importService.mergeImport(mainVersionId, toolPayload(tool.getToolName()),
                ExportScope.GLOBAL))
                .isInstanceOf(MainVersionNotWritableException.class);

        assertThat(toolMainRepo.findById(tool.getId()).orElseThrow().getDescription()).isEqualTo("orig desc");
        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class).count()).isZero();
        assertThat(events.stream(SemanticCacheEvents.AgentConfigChanged.class).count()).isZero();
    }

    @Test
    @DisplayName("새 Branch 로 가져오면 그 Branch 만 비우고 main scope 캐시는 건드리지 않는다")
    @SuppressWarnings("unchecked")
    void importAsNewBranch_evictsOnlyThatBranch() {
        String toolName = "tool_" + suffix();
        Long mainVersionId = versionService
                .createVersionForUniverse(universeIdFor(DB_CONN_ID), "init").getVersionId();
        toolMainRepo.save(toolOn(mainVersionId, toolName));

        Map<String, Object> result = importService.importAsNewBranch(
                universeIdFor(DB_CONN_ID), "tester", toolPayload(toolName), ExportScope.GLOBAL);

        Long branchVersionId = (Long) result.get("branchVersionId");
        assertThat((Map<String, Object>) result.get("tools")).containsEntry("updated", 1);
        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class)
                .map(SemanticCacheEvents.VersionChanged::versionId))
                .containsExactly(branchVersionId);
        assertThat(events.stream(SemanticCacheEvents.UniverseChanged.class).count()).isZero();
        assertThat(events.stream(SemanticCacheEvents.AgentConfigChanged.class).count())
                .as("Branch scope 에는 캐시가 없다")
                .isZero();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }

    private static ToolMain toolOn(Long versionId, String toolName) {
        return ToolMain.builder()
                .versionId(versionId)
                .toolName(toolName)
                .description("orig desc")
                .parameters("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build();
    }

    private static Map<String, Object> toolPayload(String toolName) {
        return Map.of("tools", List.of(Map.of(
                "toolName", toolName,
                "description", "new desc",
                "parameters", "{\"type\":\"object\"}")));
    }
}
