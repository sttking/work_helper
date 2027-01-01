package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14 같은 Code Mapping JSON 을 다른 admin 이 다시 import 하면 수집 담당자가 그 사람으로 바뀌어
 * 수집 값의 key(Universe, collection query, 담당자)가 달라졌고, 그 mapping 의 auto 값이 화면에서 사라졌다.
 *
 * <p>잠그는 주장: collection query 가 (앞뒤 공백을 접어) 그대로인 덮어쓰기는 담당자를 바꾸지 않아 auto 값이 그대로 보이고
 * (담당자가 비어 있어도, 수집 쿼리 없는 mapping 이어도 채우지 않는다), query 가 바뀐 덮어쓰기만 들여오는 사람을 담당자로 세운다.
 *
 * Rule: CM-J2, CM-J3
 */
class CodeMappingReimportKeepsAutoValuesTest extends BaseSlIntegrationTest {

    private static final String QUERY = "SELECT name, code_value FROM bank";

    @Autowired private CodeMappingPortabilityService portabilityService;
    @Autowired private CodeAutoValueStore autoValueStore;
    @Autowired private SlVersionService versionService;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;

    private Long universeId;
    private Long branchId;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "initial main");
        branchId = versionService.createBranchForUniverse(universeId,
                "cm-reimport-" + UUID.randomUUID().toString().substring(0, 6), "reimport", "tester").getVersionId();
    }

    @Test
    void 같은_JSON_을_다른_admin_이_다시_들여와도_auto_값_개수가_그대로다() {
        CodeMapping mapping = mappingCollectedBy("first-admin", QUERY);
        assertThat(autoValueStore.autoValueCount(mapping)).isEqualTo(2);

        portabilityService.importJson(branchId, payload(QUERY + "  \n"), false, "second-admin");

        CodeMapping reloaded = codeMappingRepository.findById(mapping.getId()).orElseThrow();
        assertThat(reloaded.getCollectionOperatorUserId()).isEqualTo("first-admin");
        assertThat(autoValueStore.autoValueCount(reloaded)).isEqualTo(2);
    }

    @Test
    void query_가_바뀐_덮어쓰기는_들여오는_사람이_담당자가_된다() {
        CodeMapping mapping = mappingCollectedBy("first-admin", QUERY);

        portabilityService.importJson(branchId, payload(QUERY + " WHERE use_yn = 'Y'"), false, "second-admin");

        CodeMapping reloaded = codeMappingRepository.findById(mapping.getId()).orElseThrow();
        assertThat(reloaded.getCollectionOperatorUserId()).isEqualTo("second-admin");
    }

    @Test
    void query_가_그대로면_담당자가_비어_있어도_들여오는_사람을_세우지_않는다() {
        CodeMapping mapping = mappingWithoutOperator(QUERY);

        portabilityService.importJson(branchId, payload(QUERY), false, "second-admin");

        assertThat(codeMappingRepository.findById(mapping.getId()).orElseThrow().getCollectionOperatorUserId())
                .isNull();
    }

    @Test
    void 수집_쿼리_없는_수기_mapping_을_다시_들여와도_담당자를_세우지_않는다() {
        CodeMapping mapping = mappingWithoutOperator(null);

        portabilityService.importJson(branchId, payload(null), false, "second-admin");

        assertThat(codeMappingRepository.findById(mapping.getId()).orElseThrow().getCollectionOperatorUserId())
                .isNull();
    }

    private Map<String, Object> payload(String collectionQuery) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("columnHint", "bank_cd");
        row.put("description", "은행 코드");
        row.put("collectionQuery", collectionQuery);
        return Map.of("codeMappings", List.of(row));
    }

    private CodeMapping mappingWithoutOperator(String query) {
        return codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .columnHint("bank_cd").description("은행 코드").collectionQuery(query)
                .universeId(universeId).versionId(branchId).build());
    }

    private CodeMapping mappingCollectedBy(String operator, String query) {
        CodeMapping mapping = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .columnHint("bank_cd").description("은행 코드").collectionQuery(query)
                .collectionOperatorUserId(operator).universeId(universeId).versionId(branchId).build());
        CodeCollection collection = codeCollectionRepository.saveAndFlush(CodeCollection.builder()
                .universeId(universeId).queryFingerprint(CodeAutoValueStore.fingerprintOf(mapping)).build());
        Map.of("국민은행", "004", "카카오뱅크", "090").forEach((name, code) -> codeAutoValueRepository.saveAndFlush(
                CodeAutoValue.builder().collectionId(collection.getId()).name(name).codeValue(code).build()));
        return mapping;
    }
}
