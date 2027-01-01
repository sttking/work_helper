package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Semantic Table 이 하나도 없는 main 에 첫 Import from DB 는 그 사람이 판 branch 를 승인 없이 들인다.
 * 들여오기 말고 branch 에 든 변경도 함께 들어간다 — 무엇이 들어가는지는 사람이 diff 로 보고 누른다. main 에 Semantic Table 이
 * 이미 있으면 같은 길은 거절되고 main 은 그대로다 — 그 뒤는 PR 을 탄다. Semantic Table 을 하나도 들여오지 않은 branch 도
 * 거절된다 — 빈 칸을 채우지 않는 변경이 이 길로 승인 없이 되풀이되지 않는다.
 *
 * Rule: SV-I13
 */
class FirstImportMergesWithoutApprovalTest extends BaseUniverseIntegrationTest {

    private static final String USER = "first-importer";

    @Autowired private SlVersionService versionService;
    @Autowired private SlBranchService branchService;
    @Autowired private SlPullRequestService pullRequestService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private VersionSettingService versionSettingService;

    @Test
    void anEmptyMainTakesTheFirstImportBranchWithoutApproval() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "import-1", "Import", USER, null);
        table(branch, "Imported", "imported");

        LayerVersion newMain = pullRequestService.mergeFirstImport(USER, branch.getVersionId());

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getName).containsExactly("Imported");
        assertThat(versionService.getMainVersionForUniverse(universeId).getVersionId())
                .isEqualTo(newMain.getVersionId());
    }

    @Test
    void whateverElseTheBranchHoldsGoesInWithTheImport() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "import-3", "Import", USER, null);
        table(branch, "Imported", "imported");
        ObjectNode setting = JsonMappers.DEFAULT.createObjectNode().put("expressionTopK", 7);
        versionSettingService.patch(branch.getVersionId(), setting);

        LayerVersion newMain = pullRequestService.mergeFirstImport(USER, branch.getVersionId());

        assertThat(versionSettingService.snapshot(newMain.getVersionId())).containsEntry("expressionTopK", "7");
    }

    @Test
    void aMainWithASemanticTableRefusesIt_andStaysAsItWas() {
        Long universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        table(main, "Existing", "existing");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "import-2", "Import", USER, null);
        table(branch, "Imported", "imported");

        assertThatThrownBy(() -> pullRequestService.mergeFirstImport(USER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class);

        assertThat(versionService.getMainVersionForUniverse(universeId).getVersionId())
                .isEqualTo(main.getVersionId());
    }

    @Test
    void aBranchThatImportedNoSemanticTableIsRefused_andMainStaysAsItWas() {
        Long universeId = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "settings-only", "Import", USER, null);
        ObjectNode setting = JsonMappers.DEFAULT.createObjectNode().put("expressionTopK", 7);
        versionSettingService.patch(branch.getVersionId(), setting);

        assertThatThrownBy(() -> pullRequestService.mergeFirstImport(USER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class);

        assertThat(versionService.getMainVersionForUniverse(universeId).getVersionId())
                .isEqualTo(main.getVersionId());
    }

    private void table(LayerVersion version, String name, String tableName) {
        tableRepository.save(SemanticTable.builder().versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(1)).name(name).tableName(tableName).build());
    }
}
