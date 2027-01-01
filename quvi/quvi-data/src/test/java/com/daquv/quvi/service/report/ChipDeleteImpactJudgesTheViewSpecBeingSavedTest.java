package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — dataset 삭제 확인은 이 저장이 쓸 view spec 으로 판정한다. 마지막 저장의 view spec 이 그 dataset 을
 * 쓰든 말든, 저장될 view spec 이 쓰면 묻고 안 쓰면 묻지 않는다.
 *
 * Rule: CR-C5
 */
class ChipDeleteImpactJudgesTheViewSpecBeingSavedTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_811L;
    private static final String OWNER = "chip-delete-owner";

    @Autowired private ReportCrudService crudService;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void aDatasetOnlyTheStoredViewSpecUsedIsNotInUse() {
        Long reportId = saved("<script>render(dataset_1)</script>");

        assertThat(crudService.previewChipDelete(reportId, 1, "<script>render(dataset_0)</script>", ReportActor.owner(OWNER))
                .isInUse())
                .as("저장될 view spec 은 dataset_1 을 읽지 않는다 — 비지 않을 자리를 두고 묻지 않는다")
                .isFalse();
    }

    @Test
    void aDatasetOnlyTheScreenViewSpecUsesIsInUse() {
        Long reportId = saved("<script>render(dataset_0)</script>");

        assertThat(crudService.previewChipDelete(reportId, 1, "<script>render(dataset_1)</script>", ReportActor.owner(OWNER))
                .isInUse())
                .as("저장될 view spec 이 dataset_1 을 읽는다 — 빈 채로 그려질 것을 묻는다")
                .isTrue();
    }

    private Long saved(String templateSource) {
        User user = quviUserRepository.findLive(OWNER)
                .orElseGet(() -> quviUserRepository.saveAndFlush(User.builder()
                        .userId(OWNER).userPwd("pw").userNm(OWNER).build()));
        user.assignUniverse(UNIVERSE);
        quviUserRepository.saveAndFlush(user);
        em.flush();

        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("chip 삭제");
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource(templateSource);
        Long reportId = crudService.save(request, OWNER).getReportId();
        em.flush();
        return reportId;
    }
}
