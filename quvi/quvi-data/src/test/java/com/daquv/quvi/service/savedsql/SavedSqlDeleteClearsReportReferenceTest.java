package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SQL 저장물을 지우면 그것을 기준 출처로 물던 보고서의 참조를 app 이 비운다. DB FK 가 꺼진
 * 배포에서도 같다 — 참조가 끊긴 채 남으면 보고서 자동 새로고침이 아무 출처도 찾지 못하고 조용히 멈춘다.
 *
 * <p>H2 에는 FK 가 없으므로 참조가 비는 것은 전적으로 app 코드의 결과다.
 *
 * Rule: DL-I5
 */
class SavedSqlDeleteClearsReportReferenceTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_811L;

    @Autowired private SavedSqlService savedSqlService;
    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void deletingASavedSql_clearsTheReportsReferenceToIt() {
        String userId = "u-saved-del-ref";
        SavedSqlResponse saved = saveAs(userId);
        Report report = reportReferencing(userId, saved.id());

        savedSqlService.delete(saved.id(), userId);
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(report.getReportId()))
                .get().extracting(Report::getBookmarkId).isNull();
    }

    // 계정 삭제는 그 사람의 공유된 보고서를 남기므로, 남는 보고서가 지워진 개인 SQL 을 물고 있을 수 있다.
    @Test
    void accountDeletionPurge_clearsTheReportsReferenceToIt() {
        String userId = "u-saved-del-ref-acct";
        SavedSqlResponse saved = saveAs(userId);
        Report report = reportReferencing(userId, saved.id());

        savedSqlBindingService.purgeForUserDeletion(userId);
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(report.getReportId()))
                .get().extracting(Report::getBookmarkId).isNull();
    }

    private SavedSqlResponse saveAs(String userId) {
        User user = User.builder().userId(userId).userPwd("pw").userNm(userId).build();
        user.assignUniverse(UNIVERSE);
        quviUserRepository.save(user);
        return savedSqlService.save(
                new SavedSqlSaveRequest("기준 출처", "SELECT 1", null, null, false, null), userId);
    }

    private Report reportReferencing(String userId, Long bookmarkId) {
        Report report = reportRepository.save(Report.builder()
                .userId(userId).universeId(UNIVERSE).title("r").bookmarkId(bookmarkId).build());
        em.flush();
        return report;
    }
}
