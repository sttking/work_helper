package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — version import 가 이미 있는 항목의 실릴 node 를 덮을 때도 등록·편집과 같은 node 규칙을 지킨다. 실릴 agent
 * 의 주입 자리가 아닌 node 를 고른 값, 당길 수 있는 node 가 하나도 없는 skill 의 값은 쓰지 않고, 그 항목은 건드리지 않은 채
 * 경고와 함께 건너뛴다 — 썼다면 그 항목은 어디에도 안 실리거나 목록에 서지 못한다.
 *
 * Rule: ACC-I7
 */
class ImportChecksLoadingNodesTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private CustomContextScopes scopes;
    @Autowired private TextStoreService textStoreService;

    private Long branchVersionId;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        String suffix = suffix();
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init " + suffix);
        branchVersionId = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "import-" + suffix, "import", "tester").getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nodeOutsideTheTargetAgent_isSkippedAndTheItemKeepsItsPlacement() {
        String title = "환율기준_" + suffix();
        AgentCustomContext row = existing(title, AgentCustomContextKind.MEMORY);

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId,
                payload(item(title, "MEMORY", "NL2SQL", "QUVI_BOT")), ExportScope.ALL);

        assertUntouched(row, summary, title, "QUVI_BOT");
    }

    @Test
    void skillWithNoNodeThatCanPull_isSkippedAndTheItemKeepsItsPlacement() {
        String title = "합계행_" + suffix();
        AgentCustomContext row = existing(title, AgentCustomContextKind.SKILL);

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId,
                payload(item(title, "SKILL", "NL2SQL", "SCHEMA_LINKING")), ExportScope.ALL);

        assertUntouched(row, summary, title, "skill 을 당길 수 있는");
    }

    @Test
    @SuppressWarnings("unchecked")
    void nodesThatFit_areApplied() {
        String title = "기간기준_" + suffix();
        AgentCustomContext row = existing(title, AgentCustomContextKind.SKILL);

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId,
                payload(item(title, "SKILL", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT")), ExportScope.ALL);

        assertThat(scopes.of(customContextRepo.findById(row.getId()).orElseThrow()).nodes())
                .containsExactlyInAnyOrder(NodeType.SCHEMA_LINKING, NodeType.SQL_AGENT);
        assertThat(customContextService.readBody(row.getId())).isEqualTo("새 본문");
        assertThat((Map<String, Object>) summary.get("customContexts")).containsEntry("updated", 1);
    }

    @SuppressWarnings("unchecked")
    private void assertUntouched(AgentCustomContext row, Map<String, Object> summary, String title, String reason) {
        AgentCustomContext after = customContextRepo.findById(row.getId()).orElseThrow();
        assertThat(scopes.of(after).nodes()).containsExactly(NodeType.SQL_AGENT);
        assertThat(customContextService.readBody(row.getId())).isEqualTo("옛 본문");
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains(title) && w.contains(reason));
        assertThat((Map<String, Object>) summary.get("customContexts"))
                .containsEntry("updated", 0).containsEntry("skipped", 1);
    }

    private AgentCustomContext existing(String title, AgentCustomContextKind kind) {
        AgentCustomContext row = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(kind).title(title)
                .description(kind == AgentCustomContextKind.SKILL ? "합계를 물을 때" : null)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body", "옛 본문");
        scopes.set(row, new CustomContextScope(EnumSet.of(AgentType.NL2SQL), EnumSet.of(NodeType.SQL_AGENT)));
        return row;
    }

    private static Map<String, Object> payload(Map<String, Object> item) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(item));
        return payload;
    }

    private static Map<String, Object> item(String title, String kind, String agentTypes, String nodes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ownerKey", OWNER);
        m.put("title", title);
        m.put("kind", kind);
        m.put("status", "ACTIVE");
        m.put("body", "새 본문");
        m.put("pipelineTypes", agentTypes);
        m.put("nodes", nodes);
        return m;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
