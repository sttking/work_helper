package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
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
 * Purpose: invariant — JSON import 는 가져오는 version 에 없는 Semantic Context 항목을 파일의 본문·적용 조건·실릴 자리·켜짐
 * 그대로 Universe 소유로 세우고, 없는 그 밖의 custom context 는 경고와 함께 건너뛰며, 이미 있는 항목은 파일의 값으로 덮는다.
 * 이미 있는지는 등록이 같은 이름으로 보는 기준(앞뒤 공백·대소문자 무시)으로 가린다 — DB collation 이 답을 바꾸지 않는다.
 * 덮을 때도 본문·적용 조건의 상한과 필수값은 다른 등록과 같다 — 걸리면 그 항목을 건드리지 않고 경고에 남긴다.
 *
 * Rule: ACC-C11
 */
class ImportCreatesMissingSemanticContextTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticContexts semanticContexts;
    @Autowired private TextStoreService textStoreService;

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
    void missingSemanticContextIsCreatedOthersSkippedExistingOverwritten() {
        String onSkill = "합계행_" + suffix();
        String offMemory = "환율기준_" + suffix();
        String outside = "테이블고르기_" + suffix();
        String existing = "분석 절차_" + suffix();
        AgentCustomContext existingRow = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(AgentCustomContextKind.MEMORY).title(existing)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(existingRow.getId()),
                "body", "옛 본문");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(
                item(onSkill, "SKILL", "ACTIVE", "합계 행을 맨 아래에 붙여줘.", "합계를 묻는 질문일 때", "SQL_AGENT"),
                item(offMemory, "MEMORY", "DEACTIVE", "환율은 고시 기준.", null, "SQL_AGENT,SCHEMA_LINKING"),
                item(outside, "MEMORY", "ACTIVE", "테이블은 좁게.", null, "SCHEMA_LINKING"),
                item(existing, "MEMORY", "DEACTIVE", "새 본문", null, "SQL_AGENT")));

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId, payload, ExportScope.ALL);

        AgentCustomContext skill = row(onSkill).orElseThrow();
        assertThat(skill.getOwnerType()).isEqualTo(AgentCustomContextOwnerType.UNIVERSE);
        assertThat(skill.getKind()).isEqualTo(AgentCustomContextKind.SKILL);
        assertThat(skill.getDescription()).isEqualTo("합계를 묻는 질문일 때");
        assertThat(skill.isActive()).as("켜진 채 나간 것은 켜진 채 들어온다").isTrue();
        assertThat(customContextService.readBody(skill.getId())).isEqualTo("합계 행을 맨 아래에 붙여줘.");
        assertThat(semanticContexts.isItem(skill)).isTrue();

        AgentCustomContext memory = row(offMemory).orElseThrow();
        assertThat(memory.isActive()).isFalse();
        assertThat(semanticContexts.isItem(memory)).isTrue();

        assertThat(row(outside)).as("Semantic Context 가 아닌 것은 세우지 않는다").isEmpty();
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains(outside));

        AgentCustomContext overwritten = customContextRepo.findById(existingRow.getId()).orElseThrow();
        assertThat(overwritten.isActive()).isFalse();
        assertThat(customContextService.readBody(overwritten.getId())).isEqualTo("새 본문");

        assertThat((Map<String, Object>) summary.get("customContexts"))
                .containsEntry("added", 2).containsEntry("updated", 1).containsEntry("skipped", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anItemOverTheBodyCapIsSkippedAndTheImportGoesOn() {
        String tooLong = "긴본문_" + suffix();
        String fits = "짧은본문_" + suffix();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(
                item(tooLong, "MEMORY", "ACTIVE", "가".repeat(AgentCustomContextService.MAX_UNIVERSE_BODY_LENGTH + 1),
                        null, "SQL_AGENT"),
                item(fits, "MEMORY", "DEACTIVE", "짧다.", null, "SQL_AGENT")));

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId, payload, ExportScope.ALL);

        assertThat(row(tooLong)).isEmpty();
        assertThat(row(fits)).isPresent();
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains(tooLong) && w.contains("상한"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExistingItemIsNotOverwrittenPastItsCaps() {
        String memoryTitle = "기존메모_" + suffix();
        String skillTitle = "기존절차_" + suffix();
        AgentCustomContext memory = existing(memoryTitle, AgentCustomContextKind.MEMORY, null);
        AgentCustomContext skill = existing(skillTitle, AgentCustomContextKind.SKILL, "합계를 물을 때");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(
                item(memoryTitle, "MEMORY", "ACTIVE",
                        "가".repeat(AgentCustomContextService.MAX_UNIVERSE_BODY_LENGTH + 1), null, "SQL_AGENT"),
                item(skillTitle, "SKILL", "ACTIVE", "새 절차", "  ", "SQL_AGENT")));

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId, payload, ExportScope.ALL);

        assertThat(customContextService.readBody(memory.getId())).isEqualTo("옛 본문");
        assertThat(customContextService.readBody(skill.getId())).isEqualTo("옛 본문");
        assertThat(customContextRepo.findById(skill.getId()).orElseThrow().getDescription()).isEqualTo("합계를 물을 때");
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains(memoryTitle) && w.contains("상한"))
                .anyMatch(w -> w.contains(skillTitle) && w.contains("언제 적용할까요"));
        assertThat((Map<String, Object>) summary.get("customContexts"))
                .containsEntry("updated", 0).containsEntry("skipped", 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anItemNamedOnlyInADifferentCaseOverwritesTheExistingRow() {
        String stored = "Revenue Rule_" + suffix();
        String semanticContext = "Fiscal Year_" + suffix();
        AgentCustomContext memory = existing(stored, AgentCustomContextKind.MEMORY, null);
        AgentCustomContext citable = existing(semanticContext, AgentCustomContextKind.MEMORY, null);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customContexts", List.of(
                item("  " + stored.toUpperCase() + " ", "MEMORY", "DEACTIVE", "새 본문", null, "SCHEMA_LINKING"),
                item(semanticContext.toLowerCase(), "MEMORY", "DEACTIVE", "새 정의", null, "SQL_AGENT")));

        Map<String, Object> summary = exportImportService.mergeImport(branchVersionId, payload, ExportScope.ALL);

        assertThat(customContextService.readBody(memory.getId())).isEqualTo("새 본문");
        assertThat(customContextService.readBody(citable.getId())).isEqualTo("새 정의");
        assertThat(customContextRepo.findById(citable.getId()).orElseThrow().isActive()).isFalse();
        assertThat(customContextRepo.findById(memory.getId()).orElseThrow().getTitle())
                .as("행의 이름은 그대로다").isEqualTo(stored);
        assertThat((Map<String, Object>) summary.get("customContexts"))
                .containsEntry("updated", 2).containsEntry("added", 0).containsEntry("skipped", 0);
    }

    private AgentCustomContext existing(String title, AgentCustomContextKind kind, String description) {
        AgentCustomContext row = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchVersionId).ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(OWNER)
                .kind(kind).title(title).description(description)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(row.getId()), "body", "옛 본문");
        return row;
    }

    private static Map<String, Object> item(String title, String kind, String status, String body, String when,
                                            String nodes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ownerKey", OWNER);
        m.put("title", title);
        m.put("kind", kind);
        m.put("status", status);
        m.put("body", body);
        m.put("when", when);
        m.put("pipelineTypes", "NL2SQL");
        m.put("nodes", nodes);
        return m;
    }

    private Optional<AgentCustomContext> row(String title) {
        return customContextRepo.findByVersionIdAndOwnerKeyAndTitle(branchVersionId, OWNER, title);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
