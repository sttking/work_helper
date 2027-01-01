package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 업그레이드만으로 custom context 가 실리는 자리는 바뀌지 않고, 업그레이드 뒤에는 실릴 node 가 빈
 * 항목이 남지 않는다. 빈 값은 그 agent 에서 custom context 를 받는 node 전부로 채워지고, 고른 값은 그대로다.
 * 두 번 돌아도 첫 결과를 지킨다 — 아니면 그 뒤에 고친 값이 재기동마다 덮인다. 지난 배포가 끝낸 Universe 도 다시 채우지 않는다.
 * 개인 소유도 요청 수신 전의 기동 이관에서 채운다 — 아니면 맞추기가 끝날 때까지 그 항목이 어디에도 안 실린다.
 *
 * Rule: ACC-I22
 */
class CustomContextNodesBackfillTest extends BaseUniverseIntegrationTest {

    @Autowired private CustomContextNodesBackfill backfill;
    @Autowired private CustomContextScopes scopes;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SeedLoader seedLoader;

    @Test
    void emptyNodes_areFilledWithTheAgentsConsumingNodes_pickedNodesStay_andASecondRunKeepsLaterEdits() {
        Long universeId = universeIdFor(1);
        // 기동이 이미 이 Universe 를 훑었을 수 있다 — 업그레이드 직후의 상태로 되돌린다.
        startupCorrections.deleteById(CustomContextNodesBackfill.markerId(universeId));
        Long versionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        AgentCustomContext forBot = universeItem(versionId, "편집 원칙");
        contextScopeService.set(ContextScopeKind.CUSTOM_CONTEXT, versionId, forBot.getTitle(), Set.of(AgentType.BOT));
        AgentCustomContext query = universeItem(versionId, "숫자 표기");
        AgentCustomContext picked = universeItem(versionId, "테이블 고르기");
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, picked.getTitle(),
                List.of(NodeType.SCHEMA_LINKING.name()));
        AgentCustomContext personal = repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey("backfill-user")
                .kind(AgentCustomContextKind.MEMORY).title("내 표기").priority(0).build());

        backfill.fillUniverse(universeId);
        backfill.fillPersonal();

        assertThat(scopes.of(forBot).nodes()).isEqualTo(CustomContextNodes.consuming(AgentType.BOT)).isNotEmpty();
        assertThat(scopes.of(query).nodes()).isEqualTo(CustomContextNodes.consuming(AgentType.NL2SQL)).isNotEmpty();
        assertThat(scopes.of(picked).nodes()).containsExactly(NodeType.SCHEMA_LINKING);
        assertThat(scopes.of(personal).nodes()).isEqualTo(CustomContextNodes.consuming(AgentType.NL2SQL));
        // agentTypes 키가 없던 항목에 기본값을 명시 값으로 적지 않는다
        assertThat(contextScopeService.scopes(ContextScopeKind.CUSTOM_CONTEXT, versionId)).doesNotContainKey(query.getTitle());

        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, query.getTitle(),
                List.of(NodeType.SQL_AGENT.name()));
        backfill.fillUniverse(universeId);

        assertThat(scopes.of(query).nodes()).containsExactly(NodeType.SQL_AGENT);
    }

    @Test
    void aUniverseFinishedByAPreviousDeployment_isNotFilledAgain_andItsMarkMovesToTheStartupCorrectionTable() {
        Long universeId = universeIdFor(1);
        String key = String.valueOf(universeId);
        startupCorrections.deleteById(CustomContextNodesBackfill.markerId(universeId));
        textStoreService.write(TextStoreEntityType.CONTEXT_SCOPE, key,
                CustomContextNodesBackfill.LEGACY_MARKER_FIELD, "true");
        Long versionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        universeItem(versionId, "숫자 표기");

        backfill.fillUniverse(universeId);

        assertThat(contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId)).isEmpty();
        assertThat(startupCorrections.existsById(CustomContextNodesBackfill.markerId(universeId))).isTrue();
        assertThat(textStoreService.exists(TextStoreEntityType.CONTEXT_SCOPE, key,
                CustomContextNodesBackfill.LEGACY_MARKER_FIELD)).isFalse();

        backfill.forgetUniverse(universeId);

        assertThat(startupCorrections.existsById(CustomContextNodesBackfill.markerId(universeId))).isFalse();
    }

    @Test
    void personalEmptyNodes_areFilledByTheStartupStepThatRunsBeforeRequestsAreAccepted() {
        AgentCustomContext personal = repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey("backfill-before-traffic")
                .kind(AgentCustomContextKind.MEMORY).title("내 표기").priority(0).build());

        seedLoader.run(null);

        assertThat(scopes.of(personal).nodes()).isEqualTo(CustomContextNodes.consuming(AgentType.NL2SQL)).isNotEmpty();
    }

    private AgentCustomContext universeItem(Long versionId, String title) {
        return repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(versionId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title(title).priority(0).build());
    }
}
