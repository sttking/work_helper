package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 실릴 node 값이 적혔는데 읽히는 이름이 없는(은퇴한 node 뿐) universe 소유 항목은 version export 를 거쳐
 * 다른 Branch 로 들여와도, Branch 에서 이름을 바꿔도 채워지지 않고 어디에도 실리지 않는다. 그 값이 빈 값으로 적히면 적힌 적
 * 없는 값과 구분되지 않아 받는 node 전부로 채워진다. 그런 항목은 본문·이름만 고치는 것도 거부된다 — 고친 것이 실린다고 믿게
 * 두지 않는다.
 *
 * Rule: ACC-I21, ACC-I22
 */
class UnreadableNodeValueIsNotFilledTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String RETIRED = "RETIRED_NODE";

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private CustomContextScopes scopes;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private TextStoreService textStoreService;

    private Long universeId;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init " + suffix());
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void exportedAndImportedIntoAnotherBranch_staysUnfilled() {
        String title = "옛 메모_" + suffix();
        Long from = branch();
        item(from, title);
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, from, title, List.of(RETIRED));
        Long to = branch();
        AgentCustomContext target = item(to, title);
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, to, title,
                List.of(NodeType.SQL_AGENT.name()));

        Map<String, Object> exported = exportImportService.exportVersion(from, ExportScope.GLOBAL);
        assertThat((List<Map<String, Object>>) exported.get("customContexts"))
                .filteredOn(r -> title.equals(r.get("title")))
                .singleElement().satisfies(r -> assertThat(r.get("nodes")).isEqualTo(RETIRED));

        exportImportService.mergeImport(to, exported, ExportScope.GLOBAL);

        assertThat(scopes.of(target).nodes()).isEmpty();
        assertThat(storedNames(to, title)).containsExactly(RETIRED);
    }

    @Test
    void renamedOnTheBranch_staysUnfilled() {
        String title = "옛 메모_" + suffix();
        String renamed = "새 이름_" + suffix();
        Long branch = branch();
        AgentCustomContext row = item(branch, title);
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, branch, title, List.of(RETIRED));

        // 어디에도 안 실리는 항목은 고치기가 거부된다(이름 바꾸기 포함) — 값은 채워지지도 옮겨지지도 않고 그대로 남는다.
        assertThatThrownBy(() -> customContextService.updateContentTrusted(row.getId(), renamed, "본문", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("실릴 node 가 없습니다");

        assertThat(storedNames(branch, title)).containsExactly(RETIRED);
        assertThat(scopes.of(repository.findById(row.getId()).orElseThrow()).nodes()).isEmpty();
    }

    @Test
    void editingTheBodyOfAnItemThatLoadsNowhere_isRejected() {
        String title = "옛 메모_" + suffix();
        Long branch = branch();
        AgentCustomContext row = item(branch, title);
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, branch, title, List.of(RETIRED));

        assertThatThrownBy(() -> customContextService.updateContentTrusted(row.getId(), "고친 본문", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("실릴 node 가 없습니다");
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body"))
                .isEqualTo("본문");
    }

    private Set<String> storedNames(Long versionId, String title) {
        return contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId).get(title);
    }

    private AgentCustomContext item(Long versionId, String title) {
        AgentCustomContext row = repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(versionId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title(title)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body", "본문");
        return row;
    }

    private Long branch() {
        return versionService.createBranchForUniverse(universeId, "unread-" + suffix(), "u", "tester").getVersionId();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
