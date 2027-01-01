package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — JSON import 가 memory 를 켜면(있던 행이 꺼짐에서 켜짐으로, 또는 켜진 채 새로 세워짐) 다른 켜기와
 * 같이 같은 범위에서 node 가 겹치는 켜진 memory 가 꺼지고, 무엇이 꺼졌는지 import 경고에 남는다. 이미 켜져 있던 것을
 * 파일이 켜진 채 실어 오면 켜기가 아니라 아무것도 끄지 않는다.
 *
 * Rule: ACC-I7c
 */
class ImportTurningAMemoryOnDeselectsItsRivalTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private CustomContextScopes scopes;

    private Long branchVersionId;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        String suffix = suffix();
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init " + suffix);
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "import-" + suffix, "import", "tester");
        branchVersionId = branch.getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExistingMemoryTurnedOnByTheFileTurnsOffTheOneOnAtTheSameNode() {
        AgentCustomContext rival = memory("기준_" + suffix(), true);
        AgentCustomContext incoming = memory("들어온 기준_" + suffix(), false);

        Map<String, Object> summary = importMemory(incoming.getTitle());

        assertThat(isOn(incoming)).isTrue();
        assertThat(isOn(rival)).isFalse();
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains(incoming.getTitle()) && w.contains(rival.getTitle()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aMemoryBornOnByTheImportTurnsOffTheOneOnAtTheSameNode() {
        AgentCustomContext rival = memory("기준_" + suffix(), true);
        String created = "새 기준_" + suffix();

        Map<String, Object> summary = importMemory(created);

        assertThat(customContextRepo.findByVersionIdAndOwnerKeyAndTitle(branchVersionId, OWNER, created)
                .orElseThrow().isActive()).isTrue();
        assertThat(isOn(rival)).isFalse();
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains(created) && w.contains(rival.getTitle()));
    }

    @Test
    void aMemoryAlreadyOnIsNotATurningOn() {
        AgentCustomContext rival = memory("기준_" + suffix(), true);
        AgentCustomContext incoming = memory("들어온 기준_" + suffix(), true);

        importMemory(incoming.getTitle());

        assertThat(isOn(incoming)).isTrue();
        assertThat(isOn(rival)).as("여럿이 켜진 채 있던 version 을 import 가 정리하지 않는다").isTrue();
    }

    private Map<String, Object> importMemory(String title) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("ownerKey", OWNER);
        item.put("title", title);
        item.put("kind", "MEMORY");
        item.put("status", "ACTIVE");
        item.put("body", "들어온 본문");
        item.put("pipelineTypes", "NL2SQL");
        item.put("nodes", "SQL_AGENT");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(item));
        return exportImportService.mergeImport(branchVersionId, payload, ExportScope.ALL);
    }

    private AgentCustomContext memory(String title, boolean on) {
        AgentCustomContext saved = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.MEMORY).title(title).priority(0)
                .status(on ? AgentCustomContextStatus.ACTIVE : AgentCustomContextStatus.DEACTIVE)
                .build());
        scopes.set(saved, new CustomContextScope(Set.of(AgentType.NL2SQL), Set.of(NodeType.SQL_AGENT)));
        return saved;
    }

    private boolean isOn(AgentCustomContext item) {
        return customContextRepo.findById(item.getId()).orElseThrow().isActive();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
