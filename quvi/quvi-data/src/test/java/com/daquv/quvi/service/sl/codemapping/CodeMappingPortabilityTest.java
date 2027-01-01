package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: invariant — Code Mapping 의 JSON 표면(Code Mappings 화면·SL export/import)은 한 version 을 좌표로 쓰고,
 * 가져오기는 branch 에만 쓴다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>active main 으로의 가져오기는 거부된다 — main 은 승인된 PR 로만 바뀐다.</li>
 *   <li>branch 로의 가져오기는 그 branch 만 바꾸고 main 은 그대로다.</li>
 *   <li>SL export 는 그 version 의 Code Mapping 을 싣고, SL import 는 대상 branch 에 Code Mapping 전체 선언으로 읽는다.</li>
 *   <li>추가·수정(덮어쓰기)·삭제({@code deleteMissing} 을 켰을 때만)가 된다.</li>
 *   <li>수기 값 가져오기는 같은 이름의 수집 값을 지우지 않는다 — version 들이 함께 쓰는 값이다.</li>
 *   <li>수기 값 교체는 통째로 지우고 다시 세우지 않는다 — JSON 에 남은 값은 제 행(id)을 지킨다.</li>
 *   <li>들여오는 사람이 없으면 수집 쿼리를 새로 쓰는 항목은 건너뛴다 — 수집 쿼리는 Operator 없이 저장되지 않는다.</li>
 * </ul>
 *
 * Rule: CM-A16, CM-I12, CM-J1, CM-J2, CM-J3, CM-J4, CM-J5, CM-J6, CM-J7, DL-N5, SL-C8, SV-A8
 */
@DisplayName("Code Mapping JSON — 좌표는 version, 쓰기는 branch")
class CodeMappingPortabilityTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private CodeMappingPortabilityService portabilityService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SlVersionService versionService;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;

    private Long universeId;
    private Long mainId;
    private Long branchId;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        mainId = versionService.createVersionForUniverse(universeId, "initial main").getVersionId();
        branchId = versionService.createBranchForUniverse(universeId,
                "cm-" + UUID.randomUUID().toString().substring(0, 6), "code mapping json", "tester").getVersionId();
    }

    // ===== 쓰기 좌표 =====

    @Test
    @DisplayName("invariant — active main 으로의 가져오기는 거부되고 아무것도 쓰지 않는다")
    void importIntoActiveMain_isRefused() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");

        assertThatThrownBy(() -> portabilityService.importJson(mainId,
                Map.of("codeMappings", List.of(row)), false, "importer"))
                .isInstanceOf(BusinessException.class);
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(mainId)).isEmpty();
    }

    @Test
    @DisplayName("invariant — branch 로의 가져오기는 그 branch 만 바꾼다")
    void importIntoBranch_leavesMainAlone() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("manualValues", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")));

        importRows(List.of(row), false);

        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(branchId))
                .extracting(CodeMapping::getColumnHint).containsExactly("bank_cd");
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(mainId)).isEmpty();
    }

    // ===== SL payload =====

    @Test
    @DisplayName("SL export 는 그 version 의 codeMappings 를 화면 JSON 과 같은 모양으로 싣는다")
    void slExport_carriesCodeMappingsOfTheVersion() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", "은행 코드", null);
        saveValue(mapping.getId(), "카카오뱅크", "004528");

        Map<String, Object> exported = exportImportService.exportVersion(branchId, ExportScope.SL);

        assertThat(mappingsOf(exported)).singleElement().satisfies(r -> {
            assertThat(r).containsEntry("columnHint", "bank_cd").containsEntry("description", "은행 코드");
            assertThat((List<?>) r.get("manualValues")).hasSize(1);
        });
    }

    @Test
    @DisplayName("SL import 는 codeMappings 를 대상 branch 의 전체 선언으로 읽는다 — 없는 mapping 은 그 branch 에서 지운다")
    void slImport_declaresTheBranchsCodeMappings() {
        saveMapping(branchId, "bank_cd", "옛 설명", null);
        saveMapping(branchId, "card_cd", null, null);
        CodeMapping onMain = saveMapping(mainId, "card_cd", null, null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("description", "Branch 에서 바꾼 설명");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("codeMappings", List.of(row));

        Map<String, Object> summary = exportImportService.mergeImport(branchId, payload, ExportScope.SL);

        assertThat(summary).containsKey("codeMappings");
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(branchId))
                .extracting(CodeMapping::getColumnHint, CodeMapping::getDescription)
                .containsExactly(tuple("bank_cd", "Branch 에서 바꾼 설명"));
        assertThat(codeMappingRepository.findById(onMain.getId())).as("main 은 그대로다").isPresent();
    }

    @Test
    @DisplayName("SL import 에 codeMappings 가 없으면 branch 의 Code Mapping 을 건드리지 않는다 (옛 export 파일)")
    void slImport_withoutBlock_isNoOp() {
        saveMapping(branchId, "bank_cd", "설명", null);

        exportImportService.mergeImport(branchId, new LinkedHashMap<>(), ExportScope.SL);

        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(branchId)).hasSize(1);
    }

    // ===== 추가 / 수정 / 삭제 =====

    @Test
    @DisplayName("추가 — manualValues 가 없어도 헤더는 만들어지고, schedule 을 빠뜨리면 manual 이다")
    void add_createsHeaderWithDefaults() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("description", "은행 코드");
        row.put("collectionQuery", "SELECT name, code FROM bank");

        Map<String, Object> summary = importRows(List.of(row), false);

        assertThat(summary.get("added")).isEqualTo(1);
        CodeMapping created = findByHint("bank_cd");
        assertThat(created.getDescription()).isEqualTo("은행 코드");
        assertThat(created.getSchedule()).isEqualTo("manual");
        assertThat(created.getVersionId()).isEqualTo(branchId);
        assertThat(created.getCollectionOperatorUserId()).as("담당자는 들여오는 사람이 선다").isEqualTo("importer");
    }

    @Test
    @DisplayName("invariant — 들여오는 사람이 없는 import 는 수집 쿼리를 새로 쓰는 항목을 건너뛴다 — Operator 없는 수집 쿼리는 저장되지 않는다")
    void importWithNoImporter_skipsItemsThatWriteACollectionQuery() {
        CodeMapping existing = saveMapping(branchId, "card_cd", "옛 설명", "SELECT name, code FROM card");
        existing.assignOperator("author");
        codeMappingRepository.saveAndFlush(existing);
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("columnHint", "bank_cd");
        created.put("collectionQuery", "SELECT name, code FROM bank");
        Map<String, Object> rewritten = new LinkedHashMap<>();
        rewritten.put("columnHint", "card_cd");
        rewritten.put("description", "새 설명");
        rewritten.put("collectionQuery", "SELECT name, code FROM secret");
        Map<String, Object> noQuery = new LinkedHashMap<>();
        noQuery.put("columnHint", "branch_cd");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("codeMappings", List.of(created, rewritten, noQuery));
        Map<String, Object> summary = portabilityService.importJson(branchId, payload, true, null);

        assertThat(summary.get("added")).isEqualTo(1);
        assertThat(summary.get("deleted")).as("건너뛴 기존 mapping 은 전체 선언에서도 지우지 않는다").isEqualTo(0);
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(branchId))
                .extracting(CodeMapping::getColumnHint, CodeMapping::getCollectionQuery,
                        CodeMapping::getCollectionOperatorUserId, CodeMapping::getDescription)
                .containsExactlyInAnyOrder(
                        tuple("card_cd", "SELECT name, code FROM card", "author", "옛 설명"),
                        tuple("branch_cd", null, null, null));
        assertThat(warnings(summary))
                .anyMatch(w -> w.contains("bank_cd") && w.contains("Operator"))
                .anyMatch(w -> w.contains("card_cd") && w.contains("Operator"));
    }

    @Test
    @DisplayName("boundary — 4000바이트를 넘는 설명·수집 쿼리를 든 항목은 DB 오류로 전체를 롤백하지 않고 그 항목만 건너뛴다")
    void overlongTexts_skipOnlyThatRow() {
        Map<String, Object> tooLong = new LinkedHashMap<>();
        tooLong.put("columnHint", "long_cd");
        tooLong.put("description", "가".repeat(1334));
        Map<String, Object> fine = new LinkedHashMap<>();
        fine.put("columnHint", "bank_cd");
        fine.put("description", "은행 코드");

        Map<String, Object> summary = importRows(List.of(tooLong, fine), false);

        assertThat(summary.get("added")).isEqualTo(1);
        assertThat(findByHint("bank_cd").getDescription()).isEqualTo("은행 코드");
        assertThat(warnings(summary)).anyMatch(w -> w.contains("long_cd") && w.contains("4000바이트"));
    }

    @Test
    @DisplayName("invariant — 길이로 건너뛴 항목의 기존 mapping 은 전체 선언 import 에서도 지워지지 않고 그대로 남는다")
    void overlongTexts_skippedItemIsNotDeleted() {
        CodeMapping existing = saveMapping(branchId, "long_cd", "옛 설명", null);
        saveValue(existing.getId(), "카카오뱅크", "004528");
        Map<String, Object> tooLong = new LinkedHashMap<>();
        tooLong.put("columnHint", "long_cd");
        tooLong.put("description", "가".repeat(1334));

        Map<String, Object> summary = importRows(List.of(tooLong), true);

        assertThat(summary.get("deleted")).isEqualTo(0);
        assertThat(codeMappingRepository.findById(existing.getId())).isPresent()
                .get().extracting(CodeMapping::getDescription).isEqualTo("옛 설명");
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(existing.getId()))
                .extracting(CodeValue::getName).containsExactly("카카오뱅크");
        assertThat(warnings(summary)).anyMatch(w -> w.contains("long_cd") && w.contains("4000바이트"));
    }

    @Test
    @DisplayName("조합 컬럼은 export 에 실리고 import 로 되돌아오며, 읽을 수 없는 값은 그 칸만 비우고 경고한다")
    void combinedColumns_roundTripAndBadValueOnlyWarns() {
        CodeMapping mapping = saveMapping(branchId, "product_code", null, null);
        mapping.changeCombinedColumns("BR.BR_CD,ACCT.L_CD");
        codeMappingRepository.save(mapping);

        Map<String, Object> exported = portabilityService.export(branchId);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) exported.get("codeMappings");
        assertThat(rows).extracting(r -> r.get("combinedColumns")).containsExactly("BR.BR_CD,ACCT.L_CD");

        Map<String, Object> bad = new LinkedHashMap<>(rows.get(0));
        bad.put("combinedColumns", "BR.BR_CD");
        Map<String, Object> summary = importRows(List.of(bad), false);

        assertThat(summary.get("updated")).isEqualTo(1);
        assertThat(String.valueOf(summary.get("warnings"))).contains("product_code");
        assertThat(findByHint("product_code").getCombinedColumns()).isNull();
    }

    @Test
    @DisplayName("수정 — 덮어쓰기다. JSON 에서 지운 필드는 대상에서도 지워진다")
    void update_overwritesInsteadOfMergingNulls() {
        CodeMapping existing = saveMapping(branchId, "bank_cd", "옛 설명", "SELECT 1");

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("description", "새 설명");
        row.put("collectionQuery", null);

        Map<String, Object> summary = importRows(List.of(row), false);

        assertThat(summary.get("updated")).isEqualTo(1);
        CodeMapping reloaded = codeMappingRepository.findById(existing.getId()).orElseThrow();
        assertThat(reloaded.getDescription()).isEqualTo("새 설명");
        assertThat(reloaded.getCollectionQuery()).isNull();
    }

    @Test
    @DisplayName("수정 — manualValues 가 실리면 수기값을 통째로 교체하고, 키가 없으면 건드리지 않는다")
    void update_replacesManualValuesOnlyWhenDeclared() {
        CodeMapping replaced = saveMapping(branchId, "bank_cd", null, null);
        saveValue(replaced.getId(), "구은행", "000");
        CodeMapping untouched = saveMapping(branchId, "card_cd", null, null);
        saveValue(untouched.getId(), "신한카드", "001");

        Map<String, Object> withValues = new LinkedHashMap<>();
        withValues.put("columnHint", "bank_cd");
        withValues.put("manualValues", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")));
        Map<String, Object> withoutKey = new LinkedHashMap<>();
        withoutKey.put("columnHint", "card_cd");
        withoutKey.put("description", "설명만 고친다");

        importRows(List.of(withValues, withoutKey), false);

        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(replaced.getId()))
                .extracting(CodeValue::getName).containsExactly("카카오뱅크");
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(untouched.getId()))
                .extracting(CodeValue::getName).containsExactly("신한카드");
    }

    @Test
    @DisplayName("수정 — 수기값 교체는 값 단위다: 그대로인 값과 코드값만 바뀐 값은 그 행이 남는다")
    void update_keepsTheRowsOfValuesStillDeclared() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", null, null);
        saveValue(mapping.getId(), "카카오뱅크", "004528");
        saveValue(mapping.getId(), "구은행", "000");
        saveValue(mapping.getId(), "폐업은행", "999");
        Map<String, Long> idsBefore = new LinkedHashMap<>();
        codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId())
                .forEach(v -> idsBefore.put(v.getName(), v.getId()));

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("manualValues", List.of(
                Map.of("name", "카카오뱅크", "codeValue", "004528"),
                Map.of("name", "구은행", "codeValue", "001"),
                Map.of("name", "토스뱅크", "codeValue", "0092")));
        importRows(List.of(row), false);

        List<CodeValue> after = codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId());
        assertThat(after).extracting(CodeValue::getName, CodeValue::getCodeValue)
                .containsExactlyInAnyOrder(tuple("카카오뱅크", "004528"), tuple("구은행", "001"), tuple("토스뱅크", "0092"));
        assertThat(after).filteredOn(v -> !"토스뱅크".equals(v.getName()))
                .extracting(CodeValue::getId)
                .containsExactlyInAnyOrder(idsBefore.get("카카오뱅크"), idsBefore.get("구은행"));
    }

    @Test
    @DisplayName("삭제 — deleteMissing 을 켜야 JSON 에서 뺀 매핑이 코드값까지 지워진다")
    void delete_removesMissingOnlyWhenRequested() {
        CodeMapping kept = saveMapping(branchId, "bank_cd", null, null);
        CodeMapping dropped = saveMapping(branchId, "card_cd", null, null);
        saveValue(dropped.getId(), "신한카드", "001");

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");

        Map<String, Object> summary = importRows(List.of(row), true);

        assertThat(summary.get("deleted")).isEqualTo(1);
        assertThat(codeMappingRepository.findById(kept.getId())).isPresent();
        assertThat(codeMappingRepository.findById(dropped.getId())).isEmpty();
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(dropped.getId())).isEmpty();
    }

    @Test
    @DisplayName("invariant — deleteMissing 을 끄면 JSON 에서 빠져도 지워지지 않는다 (기본값)")
    void delete_offByDefault() {
        saveMapping(branchId, "bank_cd", null, null);
        saveMapping(branchId, "card_cd", null, null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");

        Map<String, Object> summary = importRows(List.of(row), false);

        assertThat(summary.get("deleted")).isEqualTo(0);
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(branchId)).hasSize(2);
    }

    // ===== 수집 값 · 정규화 =====

    @Test
    @DisplayName("invariant — 수기 값 가져오기는 같은 이름의 수집 값을 지우지 않는다")
    void manualImport_neverDeletesCollectedValues() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", null, "SELECT name, code_value FROM bank");
        CodeCollection collection = collect(mapping, Map.of("국민은행", "004", "카카오뱅크", "OLD"));

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("collectionQuery", "SELECT name, code_value FROM bank");
        row.put("manualValues", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")));

        portabilityService.importJson(branchId, Map.of("codeMappings", List.of(row)), false, null);

        assertThat(codeAutoValueRepository.findByCollectionIdIn(List.of(collection.getId())))
                .extracting(CodeAutoValue::getName).containsExactlyInAnyOrder("국민은행", "카카오뱅크");
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId()))
                .extracting(CodeValue::getCodeValue).containsExactly("004528");
    }

    @Test
    @DisplayName("수기값은 CRUD 와 같은 정규화를 거치고, 완전히 같은 행은 한 번만 들어간다")
    void manualValues_normalizedAndDeduplicated() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", null, null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("manualValues", List.of(
                Map.of("name", "​카카오 뱅크 ", "codeValue", " 004528﻿"),
                Map.of("name", "카카오 뱅크", "codeValue", "004528")));

        importRows(List.of(row), false);

        List<CodeValue> values = codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId());
        assertThat(values).hasSize(1);
        assertThat(values.get(0).getName()).isEqualTo("카카오 뱅크");
        assertThat(values.get(0).getCodeValue()).isEqualTo("004528");
    }

    @Test
    @DisplayName("같은 코드명이 여러 코드값을 가지면 싣되 warning 을 남긴다 (옮기다 잃지 않는다)")
    void manualValues_sameNameMultipleCodes_keptWithWarning() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", null, null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("manualValues", List.of(
                Map.of("name", "카카오뱅크", "codeValue", "004528"),
                Map.of("name", "카카오뱅크", "codeValue", "004529")));

        Map<String, Object> summary = importRows(List.of(row), false);

        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId())).hasSize(2);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("여러 코드값"));
    }

    @Test
    @DisplayName("columnHint 가 빈 항목은 warning 을 남기고 건너뛴다 (조용한 skip 금지)")
    void blankColumnHint_warnsInsteadOfSilentSkip() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "  ");

        Map<String, Object> summary = importRows(List.of(row), false);

        assertThat(summary.get("added")).isEqualTo(0);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("columnHint"));
    }

    @Test
    @DisplayName("JSON 안에서 되풀이된 columnHint 는 뒤 항목을 건너뛴다 — 두 항목이 섞이지 않는다")
    void repeatedColumnHint_skipsTheLaterItem() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("columnHint", "bank_cd");
        first.put("description", "앞 항목");
        first.put("manualValues", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")));
        Map<String, Object> repeated = new LinkedHashMap<>();
        repeated.put("columnHint", "bank_cd");
        repeated.put("description", "뒤 항목");

        Map<String, Object> summary = importRows(List.of(first, repeated), false);

        CodeMapping mapping = codeMappingRepository.findByVersionIdOrderByColumnHint(branchId).get(0);
        assertThat(mapping.getDescription()).isEqualTo("앞 항목");
        assertThat(summary.get("added")).isEqualTo(1);
        assertThat(summary.get("updated")).isEqualTo(0);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("bank_cd") && w.contains("건너뜁니다"));
    }

    // ===== export =====

    @Test
    @DisplayName("export 는 수기값만 싣고 수집 값은 autoValueCount 로 알리며, 담당자는 싣지 않는다")
    void export_carriesManualOnlyWithAutoCount() {
        CodeMapping mapping = saveMapping(branchId, "bank_cd", "은행 코드", "SELECT name, code_value FROM bank");
        saveValue(mapping.getId(), "카카오뱅크", "004528");
        collect(mapping, Map.of("국민은행", "004", "신한은행", "088"));

        Map<String, Object> exported = portabilityService.export(branchId);

        assertThat(exported).containsOnlyKeys("codeMappings");
        assertThat(mappingsOf(exported)).singleElement().satisfies(r -> {
            assertThat(r).containsEntry("columnHint", "bank_cd")
                    .containsEntry("description", "은행 코드")
                    .containsEntry("autoValueCount", 2L)   // count 쿼리라 long 이다
                    .doesNotContainKey("collectionOperatorUserId");
            assertThat((List<?>) r.get("manualValues")).hasSize(1);
        });
    }

    // ===== Helpers =====

    private Map<String, Object> importRows(List<Map<String, Object>> rows, boolean deleteMissing) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("codeMappings", rows);
        return portabilityService.importJson(branchId, payload, deleteMissing, "importer");
    }

    private CodeMapping saveMapping(Long versionId, String columnHint, String description, String collectionQuery) {
        return codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .columnHint(columnHint)
                .description(description)
                .collectionQuery(collectionQuery)
                .universeId(universeId)
                .versionId(versionId)
                .build());
    }

    private void saveValue(Long codeMappingId, String name, String codeValue) {
        codeValueRepository.saveAndFlush(CodeValue.builder()
                .codeMappingId(codeMappingId)
                .name(name)
                .codeValue(codeValue)
                .source("manual")
                .build());
    }

    private CodeCollection collect(CodeMapping mapping, Map<String, String> rows) {
        CodeCollection collection = codeCollectionRepository.saveAndFlush(CodeCollection.builder()
                .universeId(universeId)
                .queryFingerprint(CodeAutoValueStore.fingerprintOf(mapping))
                .build());
        rows.forEach((name, code) -> codeAutoValueRepository.saveAndFlush(CodeAutoValue.builder()
                .collectionId(collection.getId()).name(name).codeValue(code).build()));
        return collection;
    }

    private CodeMapping findByHint(String columnHint) {
        return codeMappingRepository.findByVersionIdAndColumnHint(branchId, columnHint).orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> mappingsOf(Map<String, Object> exported) {
        return (List<Map<String, Object>>) exported.get("codeMappings");
    }

    @SuppressWarnings("unchecked")
    private List<String> warnings(Map<String, Object> summary) {
        Object raw = summary.get("warnings");
        return raw instanceof List<?> ? (List<String>) raw : List.of();
    }
}
