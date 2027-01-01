package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ToolMainRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — 손으로 고친 version import 파일의 잘못된 타입·모르는 status 는 ClassCastException 이나
 * "No enum constant" 가 아니라, 어느 항목의 어느 키인지 밝힌 입력 오류(INVALID_INPUT)로 멈춘다.
 */
class ImportNamesTheMalformedEntryTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private ToolMainRepository toolMainRepo;

    private Long versionId;
    private String toolName;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init " + suffix);
        versionId = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "malformed-" + suffix, "import", "tester").getVersionId();
        toolName = "tool_" + suffix;
        toolMainRepo.save(ToolMain.builder()
                .versionId(versionId)
                .toolName(toolName)
                .description("orig desc")
                .parameters("{\"type\":\"object\"}")
                .status(PromptStatus.ACTIVE)
                .build());
    }

    @Test
    void unknownStatus_namesTheToolAndTheValue() {
        Map<String, Object> payload = Map.of("tools", List.of(Map.of("toolName", toolName, "status", "ENABLED")));

        assertInvalidInput(payload, "Tool '" + toolName + "'", "status", "ENABLED");
    }

    @Test
    void numberWhereAStringBelongs_namesTheEntryAndTheKey() {
        Map<String, Object> payload = Map.of("tools", List.of(Map.of("toolName", toolName, "description", 42)));

        assertInvalidInput(payload, "Tool '" + toolName + "'", "description", "42");
    }

    @Test
    void numberAsTheMatchingName_namesTheSectionAndTheKey() {
        Map<String, Object> payload = Map.of("prompts", List.of(Map.of("promptName", 7)));

        assertInvalidInput(payload, "prompts", "promptName", "7");
    }

    @Test
    void sectionThatIsNotAListOfObjects_namesTheSection() {
        Map<String, Object> payload = Map.of("customContexts", List.of("memo"));

        assertInvalidInput(payload, "customContexts");
    }

    private void assertInvalidInput(Map<String, Object> payload, String... named) {
        assertThatThrownBy(() -> exportImportService.mergeImport(versionId, payload, ExportScope.GLOBAL))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage())
                            .isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains(named);
                });
    }
}
