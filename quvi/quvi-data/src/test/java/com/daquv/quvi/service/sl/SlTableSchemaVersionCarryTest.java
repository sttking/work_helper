package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — Branch 에서 생기거나 바뀐 모델의 schemaName/dbName 이 merge 로 새 main 에 오면
 *          null 로 떨어졌다. merge 는 "옛 main 을 복사한 뒤 Branch diff 를 적용"인데 두 필드가
 *          version 축(VERSIONED_FIELDS) 밖이라 복사 경로로만 살아남고 diff 경로로는 못 들어왔다.
 *          실패는 merge 시점이 아니라 나중 질의에서 난다 — 런타임이 그 model 이 가리키는 소스의
 *          기본 스키마로 조용히 해석하므로(SlVersionSerializer) 그 스키마에 동명 테이블이 있으면
 *          에러도 없이 다른 테이블을 답한다.
 *
 *          <p>고치는 경로도 같은 축에 있다 — main 은 읽기 전용이라 값을 되살리려면 Branch 에서
 *          model 을 편집해 merge 해야 한다. 두 번째 케이스가 그 왕복을 잠근다. (JSON import 는
 *          이 두 필드를 쓰지 않는다 — 물리 축이라 I-IMP1 소관, {@code SlImportSourceOfTruthTest}.)
 *
 *          <p>세 번째 케이스는 소스 축이다: 물리 주소는 (소스, schema, table) 셋이 한 벌이라, 소스가
 *          여럿인 Universe 에서 같은 tableName 이 소스마다 있으면 schema 도 소스마다 다르다. 하나로
 *          뭉쳐 나르면 한쪽 model 이 다른 소스의 스키마를 물고 main 에 앉는다.
 *
 * Rule: SV-I15
 */
@DisplayName("모델의 schema/db 가 version 축(merge)을 따라간다")
class SlTableSchemaVersionCarryTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("Branch 에서 새로 만든 모델의 schema/db 가 merge 로 새 main 에 실린다")
    void schemaOfBranchAddedTableSurvivesMerge() {
        String suffix = suffix();
        String table = "sch_add_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);

        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "sch-add-" + suffix, "add model", "tester");
        saveTable(branch.getVersionId(), universeSourceIdFor(DB_CONN_ID),
                "m_" + suffix, table, "B_SCHEMA", "B_DB");

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        SemanticTable merged = modelOf(newMain.getVersionId(), universeSourceIdFor(DB_CONN_ID), table);
        assertThat(merged.getSchemaName())
                .as("Branch 에서 생긴 모델의 schema override 가 main 까지 와야 함").isEqualTo("B_SCHEMA");
        assertThat(merged.getDbName()).isEqualTo("B_DB");
    }

    @Test
    @DisplayName("Branch 에서 바꾼 schema 가 merge 로 새 main 에 반영된다")
    void schemaEditInBranchReachesMainOnMerge() {
        String suffix = suffix();
        String table = "sch_edit_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long source = universeSourceIdFor(DB_CONN_ID);

        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        saveTable(main.getVersionId(), source, "m_" + suffix, table, "A_SCHEMA", null);

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "sch-edit-" + suffix, "edit schema", "tester");
        SemanticTable branchTable = modelOf(branch.getVersionId(), source, table);
        assertThat(branchTable.getSchemaName())
                .as("Branch 생성은 복사 경로라 기존 값이 따라와야 함").isEqualTo("A_SCHEMA");
        branchTable.update(null, null, null, "B_SCHEMA", null);
        tableRepository.saveAndFlush(branchTable);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(modelOf(newMain.getVersionId(), source, table).getSchemaName()).isEqualTo("B_SCHEMA");
    }

    @Test
    @DisplayName("Branch 에서 schema/db override 를 지우면 merge 로 새 main 에서도 지워진다")
    void clearedSchemaInBranchReachesMainOnMerge() {
        String suffix = suffix();
        String table = "sch_clear_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long source = universeSourceIdFor(DB_CONN_ID);

        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        saveTable(main.getVersionId(), source, "m_" + suffix, table, "B_SCHEMA", "B_DB");

        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "sch-clear-" + suffix, "clear schema", "tester");
        SemanticTable branchTable = modelOf(branch.getVersionId(), source, table);
        // Oracle 에서 편집 화면의 빈 값("")이 저장되면 NULL 이 된다 — 그 저장 결과를 직접 만든다
        SemanticTable.SCHEMA_NAME_FIELD.setter().accept(branchTable, null);
        SemanticTable.DB_NAME_FIELD.setter().accept(branchTable, null);
        tableRepository.saveAndFlush(branchTable);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        SemanticTable merged = modelOf(newMain.getVersionId(), source, table);
        assertThat(merged.getSchemaName())
                .as("override 해제가 main 에 반영돼야 소스 기본 스키마로 돌아간다").isNull();
        assertThat(merged.getDbName()).isNull();
    }

    @Test
    @DisplayName("소스가 둘인 Universe 에서 같은 테이블명의 schema 가 소스마다 따로 실린다")
    void schemaTravelsWithItsOwnSource() {
        String suffix = suffix();
        String table = "sch_multi_" + suffix;
        Long universeId = universeIdFor(DB_CONN_ID);
        Long sourceA = universeSourceIdFor(DB_CONN_ID);
        Long sourceB = secondSourceInSameUniverse(universeId);

        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeId, "sch-multi-" + suffix, "add models", "tester");
        saveTable(branch.getVersionId(), sourceA, "a_" + suffix, table, "A_SCHEMA", null);
        saveTable(branch.getVersionId(), sourceB, "b_" + suffix, table, "B_SCHEMA", null);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        assertThat(modelOf(newMain.getVersionId(), sourceA, table).getSchemaName())
                .as("소스 A 의 model 은 A 의 스키마를 물어야 함 — 뭉쳐 나르면 한쪽이 남의 주소를 갖는다")
                .isEqualTo("A_SCHEMA");
        assertThat(modelOf(newMain.getVersionId(), sourceB, table).getSchemaName())
                .isEqualTo("B_SCHEMA");
    }

    /** 같은 Universe 에 소스를 하나 더 매단다 — bindSource 는 연결마다 별개 Universe 를 만든다. */
    private Long secondSourceInSameUniverse(Long universeId) {
        return universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeId)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(880301L)
                .build()).getUniverseSourceId();
    }

    private void saveTable(Long versionId, Long sourceId, String name, String table,
                           String schemaName, String dbName) {
        tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(sourceId)
                .name(name)
                .tableName(table)
                .schemaName(schemaName)
                .dbName(dbName)
                .build());
    }

    /** 물리 identity 는 (소스, tableName) 이라 소스를 빼고 짚으면 다중 소스에서 빈 값이 된다. */
    private SemanticTable modelOf(Long versionId, Long sourceId, String table) {
        return tableRepository
                .findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(versionId, sourceId, table)
                .stream().findFirst().orElseThrow();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
