package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — main scope node config 캐시는 설정 변경 후 무효화된다 —
 * branch→main merge 로 prompt/tool/RF 가 main 에 도달하는 경로 포함.
 *
 * <p>동기: 큐비봇으로 프롬프트를 수정해 main 에 반영(merge)해도 "Agent 재설정" 전까지 반영되지
 * 않던 회귀. merge 경로가 {@code SemanticCacheEvents.AgentConfigChanged} 를 발행해야 main scope
 * 캐시가 evict 된다. 발행 여부는 {@code SlMergeService.hasAgentConfigChange} 가 PROMPT/TOOL/
 * RESPONSE_FORMAT 을 <b>동일한 한 분기</b>로 판정하므로, prompt 대신 text_store 를 거치지 않는 Tool
 * 수정으로 동일한 신규 코드 경로를 잠근다(prompt content merge 는 같은 @Transactional session 에서
 * text_store PK 가 충돌해 기존 SL merge 스위트도 scalar 필드만 쓴다).
 *
 * <p>실제 evict 는 {@code @TransactionalEventListener(AFTER_COMMIT)} 이라 @Transactional 테스트에선
 * 발화하지 않으므로, 여기서는 발행 contract + SL-only merge 의 미발행 guard 를 잠근다.
 *
 * Rule: PL-I9
 */
@RecordApplicationEvents
@DisplayName("config(prompt/tool/RF) branch→main merge 시 Agent 캐시 무효화 이벤트 발행")
class PromptMergeMainCacheInvalidationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private ToolMainRepository toolMainRepo;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private ApplicationEvents events;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Branch 에서 config(tool) 수정 → merge → PipelineConfigChanged 발행")
    void configMerge_publishesAgentConfigChanged() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String toolName = "tool_" + suffix;

        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        toolMainRepo.save(ToolMain.builder()
                .versionId(mainVersionId)
                .toolName(toolName)
                .description("orig desc")
                .parameters("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "cfg-" + suffix, "modify tool", "tester");

        // createBranch 가 main tool 을 그 Branch version 으로 복사 — 그 행 수정으로 MODIFIED diff 유발
        ToolMain branchTool = toolMainRepo
                .findByVersionIdAndToolNameAndStatus(branch.getVersionId(), toolName, PromptStatus.ACTIVE)
                .orElseThrow();
        branchTool.setDescription("new desc");
        toolMainRepo.saveAndFlush(branchTool);

        mergeService.merge("tester", branch.getVersionId());

        assertThat(events.stream(SemanticCacheEvents.AgentConfigChanged.class).count())
                .as("prompt/tool/RF 가 main 에 merge 되면 main scope 캐시 무효화 이벤트가 발행되어야 한다")
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("SL-only merge(model 추가) → PipelineConfigChanged 미발행 (guard)")
    void slOnlyMerge_doesNotPublishAgentConfigChanged() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "sl-" + suffix, "add model", "tester");

        // prompt/tool/RF 는 main 과 동일 fork 라 diff 없음 — model 추가만 SL 변경
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("m_" + suffix)
                .tableName("t_" + suffix)
                .build());

        mergeService.merge("tester", branch.getVersionId());

        assertThat(events.stream(SemanticCacheEvents.AgentConfigChanged.class).count())
                .as("prompt/tool/RF 변경이 없는 SL-only merge 는 불필요한 캐시 churn 을 피하려 이벤트를 발행하지 않는다")
                .isZero();
    }
}
