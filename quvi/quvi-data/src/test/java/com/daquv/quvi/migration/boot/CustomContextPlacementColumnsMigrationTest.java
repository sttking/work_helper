package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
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
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 개인 custom context 의 실릴 agent·node 가 text_store 칸에서 그 행의 컬럼으로 옮겨질 때, 기동 한 번으로 같은 자리에
 * 실리고(읽히는 이름이 없는 값도 글자 그대로라 어디에도 안 실리는 채로), 새 코드가 먼저 적은 값은 덮이지 않으며, 옛 칸은 남지 않고,
 * 끝 표시가 선 뒤에는 다시 읽지 않는다. 칸보다 긴 값은 옛 칸에 남고 그 항목은 다시 저장할 때까지 어디에도 실리지 않는다.
 *
 * Rule: DL-A2
 */
class CustomContextPlacementColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private CustomContextPlacementColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private CustomContextScopes scopes;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(CustomContextPlacementColumnsMigration.MARKER_ID);
    }

    @Test
    void storedPlacementsLandOnTheirOwnRow_andANewerValueIsKept() {
        AgentCustomContext picked = personal("표기");
        AgentCustomContext retired = personal("옛 메모");
        AgentCustomContext written = personal("새 메모");
        scopes.set(written, new CustomContextScope(Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT)));
        old(picked, "NL2SQL,BOT", "SCHEMA_LINKING,SQL_AGENT");
        old(retired, null, "RETIRED_NODE");
        old(written, "BOT", "SCHEMA_LINKING");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(scopes.of(reload(picked)).agentTypes()).containsExactlyInAnyOrder(AgentType.NL2SQL, AgentType.BOT);
        assertThat(scopes.of(reload(picked)).nodes())
                .containsExactlyInAnyOrder(NodeType.SCHEMA_LINKING, NodeType.SQL_AGENT);
        assertThat(scopes.storedNodes(List.of(reload(retired)))).containsEntry(retired.getId(), "RETIRED_NODE");
        assertThat(scopes.of(reload(retired)).nodes()).isEmpty();
        assertThat(scopes.of(reload(written)).nodes()).containsExactly(NodeType.SQL_AGENT);
        assertThat(scopes.of(reload(written)).agentTypes()).containsExactly(AgentType.NL2SQL);
        for (AgentCustomContext item : List.of(picked, retired, written)) {
            String id = String.valueOf(item.getId());
            assertThat(textStoreService.exists(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, CustomContextNodes.FIELD)).isFalse();
            assertThat(textStoreService.exists(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id,
                    CustomContextAgentTypes.FIELD)).isFalse();
        }
        assertThat(startupCorrections.existsById(CustomContextPlacementColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        AgentCustomContext late = personal("늦은 메모");

        migration.run(null);
        old(late, "BOT", "SCHEMA_LINKING");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(reload(late).getStoredNodes()).isNull();
        assertThat(textStoreService.exists(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(late.getId()),
                CustomContextNodes.FIELD)).isTrue();
    }

    @Test
    void aPlacementLongerThanItsColumnStaysInItsOldCellAndLoadsNowhere() {
        AgentCustomContext overlong = personal("긴 메모");
        String nodes = "SCHEMA_LINKING," + "RETIRED_NODE,".repeat(CustomContextScopes.NODES_MAX_BYTES / 13);
        old(overlong, "NL2SQL", nodes);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(scopes.of(reload(overlong)).nodes()).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(overlong.getId()),
                CustomContextNodes.FIELD)).isEqualTo(nodes);
    }

    private AgentCustomContext personal(String title) {
        return repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey("placement-user")
                .kind(AgentCustomContextKind.MEMORY).title(title).priority(0).build());
    }

    private AgentCustomContext reload(AgentCustomContext item) {
        return repository.findById(item.getId()).orElseThrow();
    }

    private void old(AgentCustomContext item, String types, String nodes) {
        String id = String.valueOf(item.getId());
        if (types != null) {
            textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, CustomContextAgentTypes.FIELD, types);
        }
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, CustomContextNodes.FIELD, nodes);
    }
}
