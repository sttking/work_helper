package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: invariant — version 축에 오르기 전의 Code Mapping 은 Universe 의 <b>모든</b> version(active main·branch·
 * 지난 main 커밋)에 정의와 수기 값으로 실리고, 수집 값은 (쿼리, 담당자) 의 수집 한 벌로 옮겨지며, 옛 행은 사라진다.
 * 지난 커밋이 사본을 못 받으면 그 커밋으로의 revert 가 Code Mapping 을 통째로 비운다.
 */
@DisplayName("Code Mapping version 축 이동 — 옛 행을 모든 version 에 싣는다")
class CodeMappingVersionAxisMigrationTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String QUERY = "SELECT name, code_value FROM bank";

    @Autowired private CodeMappingVersionAxisMigration migration;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;

    @Test
    @DisplayName("옛 mapping 은 지난 커밋까지 모든 version 에 실리고, 수집 값은 함께 쓰는 자리로 옮겨진다")
    void legacyRowsLandInEveryVersion() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long first = versionService.createVersionForUniverse(universeId, "v1").getVersionId();
        Long advance = versionService.createBranchForUniverse(universeId, "legacy-advance", "advance", "tester")
                .getVersionId();
        Long current = mergeService.merge("tester", advance).getVersionId();
        Long branch = versionService.createBranchForUniverse(universeId, "legacy-cm", "branch", "tester")
                .getVersionId();

        CodeMapping legacy = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .universeId(universeId).columnHint("bank_cd").collectionQuery(QUERY)
                .collectionOperatorUserId("op").build());
        save(legacy.getId(), "카카오뱅크", "004528", "manual");
        save(legacy.getId(), "국민은행", "004", "auto");
        save(legacy.getId(), "카카오뱅크", "OLD", "auto");

        migration.migrateAll();

        for (Long versionId : List.of(first, current, branch)) {
            CodeMapping copy = codeMappingRepository.findByVersionIdAndColumnHint(versionId, "bank_cd").orElseThrow();
            assertThat(copy.getCollectionQuery()).isEqualTo(QUERY);
            assertThat(codeValueRepository.findByCodeMappingIdOrderByName(copy.getId()))
                    .extracting(CodeValue::getName, CodeValue::getSource)
                    .containsExactly(tuple("카카오뱅크", "manual"));
        }
        CodeCollection collection = codeCollectionRepository.findByUniverseIdAndQueryFingerprint(
                universeId, CodeAutoValueStore.fingerprint("op", QUERY)).orElseThrow();
        assertThat(codeAutoValueRepository.findByCollectionIdIn(List.of(collection.getId())))
                .extracting(CodeAutoValue::getName).containsExactlyInAnyOrder("국민은행", "카카오뱅크");
        assertThat(codeMappingRepository.findById(legacy.getId())).isEmpty();
        assertThat(codeMappingRepository.findByVersionIdIsNullOrderByUniverseIdAscIdAsc()).isEmpty();
    }

    @Test
    @DisplayName("옮길 옛 행이 없으면 아무것도 하지 않는다 — 매 기동 돌아도 된다")
    void idempotent() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long main = versionService.createVersionForUniverse(universeId, "v1").getVersionId();
        codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .universeId(universeId).versionId(main).columnHint("bank_cd").build());

        migration.migrateAll();

        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(main)).hasSize(1);
    }

    @Test
    @DisplayName("이동을 마친 뒤 다시 돌면 mapping·값·수집 어느 행도 새로 서거나 사라지지 않는다")
    void aSecondRunAfterACompletedMoveChangesNothing() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "v1");
        versionService.createBranchForUniverse(universeId, "legacy-cm-rerun", "branch", "tester");
        CodeMapping legacy = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                .universeId(universeId).columnHint("bank_cd").collectionQuery(QUERY)
                .collectionOperatorUserId("op").build());
        save(legacy.getId(), "카카오뱅크", "004528", "manual");
        save(legacy.getId(), "국민은행", "004", "auto");
        migration.migrateAll();
        List<String> before = rowsOf(universeId);

        migration.migrateAll();

        assertThat(rowsOf(universeId)).isEqualTo(before);
    }

    /** 그 Universe 의 mapping·값·수집·수집 값 행 전부를 (id, 내용) 으로 — 같은 내용의 새 행도 다른 것으로 잡힌다. */
    private List<String> rowsOf(Long universeId) {
        List<String> rows = new ArrayList<>();
        List<CodeMapping> mappings = codeMappingRepository.findByUniverseId(universeId);
        mappings.forEach(m -> rows.add("mapping " + m.getId() + " v" + m.getVersionId() + " " + m.getColumnHint()));
        codeValueRepository.findByCodeMappingIdIn(mappings.stream().map(CodeMapping::getId).toList())
                .forEach(v -> rows.add("value " + v.getId() + " m" + v.getCodeMappingId() + " " + v.getName()));
        List<CodeCollection> collections = codeCollectionRepository.findByUniverseId(universeId);
        collections.forEach(c -> rows.add("collection " + c.getId() + " " + c.getQueryFingerprint()));
        codeAutoValueRepository.findByCollectionIdIn(collections.stream().map(CodeCollection::getId).toList())
                .forEach(a -> rows.add("auto " + a.getId() + " c" + a.getCollectionId() + " " + a.getName()));
        rows.sort(null);
        return rows;
    }

    private void save(Long mappingId, String name, String code, String source) {
        codeValueRepository.saveAndFlush(CodeValue.builder()
                .codeMappingId(mappingId).name(name).codeValue(code).source(source).build());
    }
}
