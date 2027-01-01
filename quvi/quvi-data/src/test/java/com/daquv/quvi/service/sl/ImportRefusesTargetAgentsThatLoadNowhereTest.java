package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — version import 가 이미 있는 항목의 실릴 agent 를 덮을 때도, custom context 를 받는 node 가 없는
 * agent(UTILITY)만 남는 값은 쓰지 않는다. 그 항목은 건드리지 않고 경고와 함께 건너뛴다 — 썼다면 어디에도 안 실리는, 끄기와
 * 구분되지 않는 두 번째 끄기가 된다. 다른 agent 와 함께 적힌 UTILITY 는 읽기처럼 빼고 받는다.
 *
 * Rule: ACC-I7b
 */
class ImportRefusesTargetAgentsThatLoadNowhereTest extends BaseSlIntegrationTest {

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
    @SuppressWarnings("unchecked")
    void utilityOnly_isSkippedAndTheItemKeepsItsPlacement() {
        String title = "환율기준_" + suffix();
        AgentCustomContext row = existing(title);

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId,
                payload(item(title, "UTILITY", "새 본문")), ExportScope.ALL);

        AgentCustomContext after = customContextRepo.findById(row.getId()).orElseThrow();
        assertThat(scopes.of(after).agentTypes()).containsExactly(AgentType.NL2SQL);
        assertThat(customContextService.readBody(row.getId())).isEqualTo("옛 본문");
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains(title) && w.contains("UTILITY"));
        assertThat((Map<String, Object>) summary.get("customContexts"))
                .containsEntry("updated", 0).containsEntry("skipped", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void utilityBesideALoadableAgent_isDroppedLikeTheReadDoes() {
        String title = "합계행_" + suffix();
        AgentCustomContext row = existing(title);

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId,
                payload(item(title, "NL2SQL,BOT,UTILITY", "새 본문")), ExportScope.ALL);

        AgentCustomContext after = customContextRepo.findById(row.getId()).orElseThrow();
        assertThat(scopes.of(after).agentTypes()).containsExactlyInAnyOrder(AgentType.NL2SQL, AgentType.BOT);
        assertThat(customContextService.readBody(row.getId())).isEqualTo("새 본문");
        assertThat((Map<String, Object>) summary.get("customContexts")).containsEntry("updated", 1);
    }

    private AgentCustomContext existing(String title) {
        AgentCustomContext row = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body", "옛 본문");
        return row;
    }

    private static Map<String, Object> payload(Map<String, Object> item) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(item));
        return payload;
    }

    private static Map<String, Object> item(String title, String agentTypes, String body) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ownerKey", OWNER);
        m.put("title", title);
        m.put("kind", "MEMORY");
        m.put("status", "ACTIVE");
        m.put("body", body);
        m.put("pipelineTypes", agentTypes);
        m.put("nodes", "SQL_AGENT");
        return m;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
