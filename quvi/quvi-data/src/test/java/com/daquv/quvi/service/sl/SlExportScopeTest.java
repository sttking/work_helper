package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static com.daquv.quvi.fixture.JsonMaps.mapAt;

/**
 * Purpose: invariant — Export/Import scope 는 SL 과 Global 을 분리한다.
 *          prompt/tool/responseFormat 과 규칙의 main 은 인스턴스 전역 단일 레코드라, SL export
 *          에 섞여 들어가면 다른 서비스 import→merge 시 cross-service 누수가 발생한다. 이를 막는
 *          scope 분리 contract 를 잠근다:
 *            (1) SL-scoped export 는 prompts/tools/responseFormats/rules 키를 포함하지 않는다.
 *            (2) Global-scoped export 는 SL 블록(models/expressions/joins)
 *                키를 포함하지 않는다.
 *            (3) import 은 scope 에 해당하지 않는 payload 키를 *group 단위로 무시* 한다 —
 *                키 부재 no-op 가드가 아니라 scope 자체로 차단. SL import 는 payload 에 prompts
 *                키가 있어도 prompt 를 변경하지 않고, Global import 는 models 키가 있어도 SL 을
 *                변경하지 않는다.
 *
 * Rule: SL-I57, SL-I58
 */
@DisplayName("SL Export/Import scope 분리 — 섞임 방지")
class SlExportScopeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private PromptContentHelper promptContentHelper;

    private static final Integer DB_CONN_ID = 1;

    private static final List<String> SL_KEYS =
            List.of("tables", "expressions", "joins", "codeMappings", "documentQueries", "evalCases", "semanticContexts");
    private static final List<String> GLOBAL_KEYS =
            List.of("prompts", "tools", "responseFormats", "customContexts", "pipelineNodes", "settings");

    // ===== Export scope =====

    @Test
    @DisplayName("SL scope export 는 prompt/tool/responseFormat 키를 포함하지 않는다")
    void export_slScope_omitsGlobalKeys() {
        LayerVersion main = createMainWithTable("orders", "t_orders");

        Map<String, Object> result = exportImportService.exportVersion(main.getVersionId(), ExportScope.SL);

        assertThat(result).containsKeys(SL_KEYS.toArray(new String[0]));
        assertThat(result).doesNotContainKeys(GLOBAL_KEYS.toArray(new String[0]));
    }

    @Test
    @DisplayName("Global scope export 는 SL 블록 키를 포함하지 않는다")
    void export_globalScope_omitsSlKeys() {
        LayerVersion main = createMainWithTable("orders", "t_orders");

        Map<String, Object> result = exportImportService.exportVersion(main.getVersionId(), ExportScope.GLOBAL);

        assertThat(result).containsKeys(GLOBAL_KEYS.toArray(new String[0]));
        assertThat(result).doesNotContainKeys(SL_KEYS.toArray(new String[0]));
    }

    @Test
    @DisplayName("ALL scope export 는 SL + Global 키를 모두 포함한다 (하위호환)")
    void export_allScope_containsEverything() {
        LayerVersion main = createMainWithTable("orders", "t_orders");

        Map<String, Object> result = exportImportService.exportVersion(main.getVersionId(), ExportScope.ALL);

        assertThat(result).containsKeys(SL_KEYS.toArray(new String[0]));
        assertThat(result).containsKeys(GLOBAL_KEYS.toArray(new String[0]));
    }

    // ===== Import scope =====

    @Test
    @DisplayName("SL scope import 는 payload 에 prompts 가 있어도 prompt 를 건드리지 않는다")
    void import_slScope_ignoresPromptKeys() {
        LayerVersion branch = createBranchWithTable("orders", "t_orders");
        PromptMain prompt = createActivePrompt(branch.getVersionId(), "P_sl", "v1", "orig-content");
        Map<String, Object> payload = modelAndPromptPayload("orders", "t_orders", "P_sl", "v1", "changed-content");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        // SL 블록은 반영, prompt group 은 호출조차 안 됨
        assertThat(updatedCount(summary, "tables")).isEqualTo(1);
        assertThat(updatedCount(summary, "prompts")).isZero();
        // 이 version 의 prompt 본문 불변
        assertThat(promptContentHelper.read(prompt.getId())).isEqualTo("orig-content");
    }

    @Test
    @DisplayName("Global scope import 는 payload 에 models 가 있어도 SL 을 건드리지 않는다")
    void import_globalScope_ignoresSlKeys() {
        LayerVersion branch = createBranchWithTable("orders", "t_orders");
        createActivePrompt(branch.getVersionId(), "P_gl", "v1", "orig-content");
        Map<String, Object> payload = modelAndPromptPayload("orders", "t_orders", "P_gl", "v1", "changed-content");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.GLOBAL);

        // prompt group 은 반영, SL group 은 호출조차 안 됨
        assertThat(updatedCount(summary, "prompts")).isEqualTo(1);
        assertThat(updatedCount(summary, "tables")).isZero();
    }

    @Test
    @DisplayName("Global scope import 는 payload 의 SL 소스 목록이 이 Universe 와 짝이 안 맞아도 거부되지 않는다 — 그 목록도 SL 의 키다")
    void import_globalScope_ignoresUnpairedSlSources() {
        LayerVersion branch = createBranchWithTable("orders", "t_orders");
        createActivePrompt(branch.getVersionId(), "P_src", "v1", "orig-content");
        Map<String, Object> payload = new LinkedHashMap<>(
                modelAndPromptPayload("orders", "t_orders", "P_src", "v1", "changed-content"));
        payload.put(SlPayloadSourceResolver.SOURCES_KEY,
                List.of(Map.of("ref", "s1", "dbType", "POSTGRESQL", "host", "elsewhere-host")));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.GLOBAL);

        assertThat(updatedCount(summary, "prompts")).isEqualTo(1);
        assertThatThrownBy(() -> exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL))
                .as("SL 을 들이면 짝 없는 소스는 여전히 멈춘다").isInstanceOf(BusinessException.class);
    }

    // ===== Helpers =====

    private LayerVersion createMainWithTable(String modelName, String tableName) {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        addTable(main, modelName, tableName);
        return main;
    }

    private LayerVersion createBranchWithTable(String modelName, String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "scope-test", "scope import", "tester");
        addTable(branch, modelName, tableName);
        return branch;
    }

    private void addTable(LayerVersion version, String modelName, String tableName) {
        tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(modelName)
                .tableName(tableName)
                .build());
    }

    /** prompt 는 version 마다 자기 행을 가지므로 대상 version 을 지정해 심는다. */
    private PromptMain createActivePrompt(Long versionId, String name, String description, String content) {
        PromptMain main = promptMainRepository.save(PromptMain.builder()
                .versionId(versionId)
                .promptName(name)
                .description(description)
                .status(PromptStatus.ACTIVE)
                .build());
        promptContentHelper.write(main.getId(), content);
        return main;
    }

    private Map<String, Object> modelAndPromptPayload(String modelName, String tableName,
                                                      String promptName, String promptDesc, String promptContent) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", modelName);
        model.put("tableName", tableName);
        model.put("description", "updated-desc");

        Map<String, Object> prompt = new LinkedHashMap<>();
        prompt.put("promptName", promptName);
        prompt.put("description", promptDesc);
        prompt.put("status", "ACTIVE");
        prompt.put("content", promptContent);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(model));
        payload.put("prompts", List.of(prompt));
        return payload;
    }

    @SuppressWarnings("unchecked")
    private int updatedCount(Map<String, Object> summary, String section) {
        Map<String, Object> s = mapAt(summary, section);
        return ((Number) s.get("updated")).intValue();
    }
}
