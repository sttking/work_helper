package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — format field 없이 저장한 Saved SQL 은 보고서·가져오기·Data Endpoint 어느 경로로 저장했든
 * {@code []} 로 읽힌다. 경로마다 "없음" 을 달리 쓰면 읽는 쪽이 둘을 다 알아야 하고, 빈 값은 text_store 칸을 남기지 않아
 * 옛 컬럼 값이 대신 읽힌다.
 */
class SavedSqlNoFormatFieldsIsOneEncodingTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_611L;
    private static final String USER = "no-fields-owner";

    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void everySavePathReadsBackNoFormatFieldsAsAnEmptyList() {
        stand();
        Long reportSaved = savedSqlBindingService.save(new SavedSqlBindingSaveRequest(
                "SELECT 1", "SELECT 1", null, "q", null, null, false, null), USER).getBookmarkId();
        Long reportBlank = savedSqlBindingService.save(new SavedSqlBindingSaveRequest(
                "SELECT 2", "SELECT 2", "", "q", null, null, false, null), USER).getBookmarkId();
        Long imported = savedSqlBindingService.createImportedReportSql(USER, UNIVERSE, null,
                new SavedSqlBindingService.ReportSqlContent("SELECT 3", "SELECT 3", "q", null, null));
        Long endpoint = savedSqlBindingService.saveEndpointSql(USER, null, "q", "SELECT 4", null);
        em.flush();
        em.clear();

        for (Long id : new Long[] {reportSaved, reportBlank, imported, endpoint}) {
            assertThat(savedSqlBindingService.formatFieldsOf(bookmarkRepository.findById(id).orElseThrow()))
                    .as("bookmark %d", id).isEqualTo("[]");
        }
        assertThat(savedSqlBindingService.reportSqlContentOf(bookmarkRepository.findById(imported).orElseThrow())
                .formatFieldsJson()).isEqualTo("[]");
    }

    private void stand() {
        User user = quviUserRepository.findLive(USER)
                .orElseGet(() -> quviUserRepository.saveAndFlush(User.builder()
                        .userId(USER).userPwd("pw").userNm(USER).build()));
        user.assignUniverse(UNIVERSE);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
