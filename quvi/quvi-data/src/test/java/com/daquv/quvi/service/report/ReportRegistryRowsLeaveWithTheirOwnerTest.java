package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.report.ReportDataSlots.ValueSlot;

/**
 * Purpose: invariant — 보고서의 받는 사람·에이전트 저장 표시·사람 칸·값 칸은 보고서와 함께 사라지고, 한 계정의 사람 칸·값 칸·초안은 그
 * 계정과 함께 사라지며 다른 계정의 것은 남는다. 참조 무결성은 app 이 지키므로 지우는 쪽이 자기 표의 행도 지우지 않으면 지운 보고서·계정의
 * 행이 남아 같은 id 의 새 계정이 물려받는다.
 *
 * Rule: DL-I5, DL-I20
 */
class ReportRegistryRowsLeaveWithTheirOwnerTest extends BaseIntegrationTest {

    @Autowired private ReportCrudService crudService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private ReportShareTargets shareTargets;
    @Autowired private ReportAgentMark agentMark;
    @Autowired private ReportDataStorageService storage;

    @Test
    void deletingAReportDeletesItsRegistryRows() {
        Report report = reportRepository.save(
                Report.builder().userId("user1").universeId(1L).title("r").build());
        Long id = report.getReportId();
        shareTargets.write(id, List.of("user2"));
        agentMark.mark(id, "trigger-registry");
        storage.saveDatasets(id, rows("owner"));
        storage.saveDatasetsForViewer(id, "user2", "stamp", List.of(), rows("viewer"));
        ValueSlot slot = new ValueSlot(String.valueOf(id), "user2", 0);
        storage.saveValueRun(slot, "stamp", rows("value").get(0));

        crudService.delete(id, ReportActor.ownerOf(report));

        assertThat(shareTargets.reportsSharedWith("user2")).doesNotContain(id);
        assertThat(agentMark.isMarked(id)).isFalse();
        assertThat(agentMark.latestOf("trigger-registry")).isNull();
        assertThat(storage.hasFreshViewerSnapshot(id, "user2", "stamp")).isFalse();
        assertThat(storage.hasFreshValueRun(slot, "stamp")).isFalse();
    }

    @Test
    void deletingAnAccountDeletesItsSlotsAndDraftsOnly() {
        ValueSlot mine = new ValueSlot("91", "registry-gone", 0);
        ValueSlot draftOfMine = new ValueSlot(ReportDataStorageService.DRAFT_VALUE_KEY + "draft-registry", "registry-gone", 1);
        ValueSlot someoneElses = new ValueSlot("91", "registry-stays", 0);
        storage.saveDatasetsForViewer(91L, "registry-gone", "stamp", List.of(), rows("gone"));
        storage.saveDatasetsForViewer(91L, "registry-stays", "stamp", List.of(), rows("stays"));
        storage.saveValueRun(mine, "stamp", rows("gone").get(0));
        storage.saveValueRun(draftOfMine, "stamp", rows("gone").get(0));
        storage.saveValueRun(someoneElses, "stamp", rows("stays").get(0));
        storage.saveDatasetsByDraft("draft-registry-gone", "registry-gone", rows("gone"));
        storage.saveDatasetsByDraft("draft-registry-stays", "registry-stays", rows("stays"));

        storage.purgeForUserDeletion("registry-gone");

        assertThat(storage.hasFreshViewerSnapshot(91L, "registry-gone", "stamp")).isFalse();
        assertThat(storage.hasFreshValueRun(mine, "stamp")).isFalse();
        assertThat(storage.hasFreshValueRun(draftOfMine, "stamp")).isFalse();
        assertThat(storage.readDraftOwner("draft-registry-gone")).isNull();
        assertThat(storage.getAllDatasetsByDraft("draft-registry-gone")).isEmpty();
        assertThat(storage.hasFreshViewerSnapshot(91L, "registry-stays", "stamp")).isTrue();
        assertThat(storage.hasFreshValueRun(someoneElses, "stamp")).isTrue();
        assertThat(storage.readDraftOwner("draft-registry-stays")).isEqualTo("registry-stays");
    }

    private static List<DatasetInfo> rows(String label) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(label);
        ds.setRows(new SqlResult(List.of(new ColumnHeader("k", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{label})), null);
        return List.of(ds);
    }
}
