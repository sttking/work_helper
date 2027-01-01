package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Context 는 SL scope 파일로 오가고 그 밖의 Universe 소유 custom context 는 Global scope 파일로만
 * 오간다. 한 항목은 두 블록 중 하나에만 실린다. SL 로 들이면 없는 Semantic Context 가 서고, Semantic Context 가 아닌 행은 같은
 * 이름의 항목이 있어도 덮지 않고 경고와 함께 건너뛴다.
 *
 * Rule: SL-I57, ACC-C11
 */
class SemanticContextTravelsInTheSlScopeTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private ContextScopeService contextScopeService;
    @Autowired private SemanticContexts semanticContexts;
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
    void eachItemGoesOutInOneBlock_andTheSlFileBringsTheSkillAlong() {
        String skill = "합계행_" + suffix();
        String other = "테이블고르기_" + suffix();
        Long from = branch();
        item(from, skill, AgentCustomContextKind.SKILL, "합계를 물을 때", NodeType.SQL_AGENT);
        item(from, other, AgentCustomContextKind.MEMORY, null, NodeType.SCHEMA_LINKING);

        Map<String, Object> sl = exportImportService.exportVersion(from, ExportScope.SL);
        Map<String, Object> global = exportImportService.exportVersion(from, ExportScope.GLOBAL);

        assertThat(titles(sl.get("semanticContexts"))).contains(skill).doesNotContain(other);
        assertThat(titles(global.get("customContexts"))).contains(other).doesNotContain(skill);

        Long to = branch();
        Map<String, Object> summary = exportImportService.mergeImport(to, sl, ExportScope.SL);

        AgentCustomContext created = row(to, skill).orElseThrow();
        assertThat(created.getKind()).isEqualTo(AgentCustomContextKind.SKILL);
        assertThat(customContextService.readBody(created.getId())).isEqualTo("본문 " + skill);
        assertThat(semanticContexts.isItem(created)).isTrue();
        assertThat(row(to, other)).as("Global 블록의 항목은 SL 파일로 오지 않는다").isEmpty();
        assertThat((Map<String, Object>) summary.get("semanticContexts")).containsEntry("added", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anSlImportDoesNotOverwriteAnItemThatIsNotSemanticContext() {
        String other = "테이블고르기_" + suffix();
        Long branch = branch();
        AgentCustomContext existing = item(branch, other, AgentCustomContextKind.MEMORY, null,
                NodeType.SCHEMA_LINKING);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ownerKey", OWNER);
        row.put("title", other);
        row.put("kind", "MEMORY");
        row.put("status", "ACTIVE");
        row.put("body", "덮어쓴 본문");
        row.put("pipelineTypes", "NL2SQL");
        row.put("nodes", NodeType.SCHEMA_LINKING.name());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("semanticContexts", List.of(row));

        Map<String, Object> summary = exportImportService.mergeImport(branch, payload, ExportScope.SL);

        assertThat(customContextService.readBody(existing.getId())).isEqualTo("본문 " + other);
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains(other));
        assertThat((Map<String, Object>) summary.get("semanticContexts")).containsEntry("skipped", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anSlImportDoesNotOverwriteAnItemThatIsNotSemanticContext_evenWhenTheFileRowIs() {
        String other = "테이블고르기_" + suffix();
        Long branch = branch();
        AgentCustomContext existing = item(branch, other, AgentCustomContextKind.MEMORY, null,
                NodeType.SCHEMA_LINKING);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ownerKey", OWNER);
        row.put("title", other);
        row.put("kind", "MEMORY");
        row.put("status", "ACTIVE");
        row.put("body", "덮어쓴 본문");
        row.put("pipelineTypes", "NL2SQL");
        row.put("nodes", NodeType.SQL_AGENT.name());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("semanticContexts", List.of(row));

        Map<String, Object> summary = exportImportService.mergeImport(branch, payload, ExportScope.SL);

        assertThat(customContextService.readBody(existing.getId())).isEqualTo("본문 " + other);
        assertThat(semanticContexts.isItem(repository.findById(existing.getId()).orElseThrow()))
                .as("다른 agent 의 지시가 SQL_AGENT 로 옮겨지지 않는다").isFalse();
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains(other));
        assertThat((Map<String, Object>) summary.get("semanticContexts")).containsEntry("skipped", 1);
    }

    private AgentCustomContext item(Long versionId, String title, AgentCustomContextKind kind, String when,
                                    NodeType node) {
        AgentCustomContext row = repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(versionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(kind).title(title).description(when)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body",
                "본문 " + title);
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, title, List.of(node.name()));
        return row;
    }

    @SuppressWarnings("unchecked")
    private static List<String> titles(Object block) {
        return ((List<Map<String, Object>>) block).stream().map(r -> (String) r.get("title")).toList();
    }

    private Optional<AgentCustomContext> row(Long versionId, String title) {
        return repository.findByVersionIdAndOwnerKeyAndTitle(versionId, OWNER, title);
    }

    private Long branch() {
        return versionService.createBranchForUniverse(universeId, "sc-" + suffix(), "u", "tester").getVersionId();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
