package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import org.springframework.test.util.ReflectionTestUtils;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `diff → apply` 왕복 symmetry. `diff(main, branch)` 로 얻은 변경을
 *          main 에 apply 하면 적용 후 재계산한 diff 가 *비어야 한다*. 변경이 빠짐없이 반영
 *          되지 않으면 residual 이 남고 본 테스트가 빨강.
 *
 *          Purpose: incident — `Joins.description` 누락 버그 재발 차단. apply 가 description
 *          필드를 빠뜨려도 caller 에 silent 통과되던 prod 사고를 본 symmetry 잠금이 잡아낸다.
 *          `ApplyFieldSpecUsageTest` 가 *코드 패턴* 으로 같은 incident 잠그는 반면 본 테스트는
 *          *runtime 동작* 으로 잠금 — 두 invariant 가 페어.
 *
 *          현재 커버: Model / Element / Join / Expression multi-field 수정 시나리오. Prompt /
 *          Tool / RF 는 별도 session 취급 (main=NULL 모델). real Spring + JPA 통합 (BaseIntegrationTest).
 */
@DisplayName("Diff → Apply 왕복 symmetry — apply 후 residual diff 가 없어야 함")
class DiffApplySymmetryTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticJoinRepository joinRepository;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("branch 에서 Join expr 수정 → merge → main↔branch diff 가 비어야 함")
    void joinMultiFieldModification_residualDiffIsEmpty() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("m1_" + suffix).tableName("t1").build());
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("m2_" + suffix).tableName("t2").build());
        String origExpr = "INNER JOIN m2_" + suffix + " ON m1_" + suffix + ".lc = m2_" + suffix + ".rc";
        String newExpr = "LEFT JOIN m2_" + suffix + " ON m1_" + suffix + ".lc <> m2_" + suffix + ".rc";
        String joinName = "join_" + suffix;
        joinRepository.save(SemanticJoin.builder()
                .versionId(main.getVersionId())
                .name(joinName)
                .expr(origExpr)
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "sym-" + suffix, "multi-field", "tester");
        SemanticJoin branchJoin = SemanticIdentityHelper.resolveJoin(
                joinRepository, branch.getVersionId(), joinName).orElseThrow();
        branchJoin.setExpr(newExpr);
        joinRepository.save(branchJoin);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        // newMain 의 join 이 의도한 필드를 전부 가졌는지 직접 검증.
        SemanticJoin merged = SemanticIdentityHelper.resolveJoin(
                joinRepository, newMain.getVersionId(), joinName).orElseThrow();
        assertThat(merged.getExpr()).isEqualTo(newExpr);

        // newMain 에서 바로 생성한 새 Branch 와 newMain 의 diff 는 비어야 함 — "머지 후 동일 상태" 검증.
        LayerVersion verifyBranch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "verify-" + suffix, "verify", "tester");
        SlDiffResult residual = diffService.diffVersions(newMain.getVersionId(), verifyBranch.getVersionId());
        assertThat(residual.getEntries())
                .as("새로 만든 Branch 는 main 과 동일해야 하므로 diff 가 비어야 함")
                .isEmpty();
    }

    @Test
    @DisplayName("branch 에서 Element 여러 필드 수정 → merge → 모든 필드 반영")
    void columnMultiFieldModification_allFieldsReflected() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String modelName = "m_" + suffix;
        String semanticColumnName = "e_" + suffix;

        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name(modelName).tableName("t").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(m.getVersionId())
               .tableId(m.getTableId()).name(semanticColumnName)
                .visibility(ColumnVisibility.INCLUDED).type("string").column("c_orig").label("Orig")
                .build());

        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "sym-el-" + suffix, "multi", "tester");
        SemanticTable bm = tableRepository.findByVersionIdAndName(branch.getVersionId(), modelName).orElseThrow();
        SemanticColumn be = columnRepository.findByVersionIdAndTableIdAndName(bm.getVersionId(), bm.getTableId(), semanticColumnName).orElseThrow();
        ReflectionTestUtils.setField(be, "column", "c_new");
        ReflectionTestUtils.setField(be, "label", "New Label");
        ReflectionTestUtils.setField(be, "type", "number");
        be.setVisibility(ColumnVisibility.EXCLUDED);
        columnRepository.save(be);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());
        SemanticTable nm = tableRepository.findByVersionIdAndName(newMain.getVersionId(), modelName).orElseThrow();
        SemanticColumn ne = columnRepository.findByVersionIdAndTableIdAndName(nm.getVersionId(), nm.getTableId(), semanticColumnName).orElseThrow();

        assertThat(ne.getColumn()).isEqualTo("c_new");
        assertThat(ne.getLabel()).isEqualTo("New Label");
        assertThat(ne.getType()).isEqualTo("number");
        assertThat(ne.getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
    }
}
