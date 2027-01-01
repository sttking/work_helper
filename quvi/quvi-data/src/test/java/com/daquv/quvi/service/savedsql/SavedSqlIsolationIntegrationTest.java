package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 보고서가 만든 SQL 저장물과 사용자가
 *          직접 저장한 것이 한 집합에 살면서 서로에게 닿지 않아야 한다. 두 방향을 함께 잠근다 —
 *          한쪽만 막으면 반대 방향으로 같은 사고가 난다.
 *
 * <p>bookmark 는 report 전용이다(결정 2026-06-30): report 가 chip 마다 만든 SavedSql 는 report
 * 삭제 시 함께 사라져야 한다(과거엔 leak — audit). cross-report 공유는 없다 — 생성·import 모두 새
 * bookmark 를 만들고 복제 경로가 없다.
 *
 * <p>보고서 삭제가 정리하는 SQL 저장물은 그 보고서 소유자가 만든 보고서 생성물뿐이다 — 보고서 행이 남의
 * 행이나 사용자 저장물, 같은 소유자의 다른 보고서가 만든 id 를 물고 있어도 그것은 지워지지 않고, 쓰기 입구는 그런 id 를
 * 처음부터 받지 않는다. 어느 보고서가 만들었는지 기록이 없는 옛 행은 소유자 단위로 받고 지운다.
 *
 * <p>H2 에는 FK 가 없으므로 GC 여부는 전적으로 app 코드의 결과다.
 *
 * Rule: CR-I19
 */
class SavedSqlIsolationIntegrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_701L;

    @Autowired private SavedSqlService savedSqlService;
    @Autowired private ReportCrudService crudService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private ObjectMapper objectMapper;
    @PersistenceContext private EntityManager em;

    /** 저장 경로는 범위 없는 사용자를 입구에서 거절한다 — 산출물을 만들려면 사람이 범위에 서 있어야 한다. */
    private void standInUniverse(String userId) {
        User user = User.builder()
                .userId(userId).userPwd("pw").userNm(userId).build();
        user.assignUniverse(UNIVERSE);
        quviUserRepository.save(user);
    }

    @Test
    void reportDelete_leavesUserSavedSqlAlone() throws Exception {
        String userId = "u-saved-iso";
        standInUniverse(userId);
        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("내 질의", "SELECT 1", null, null, false, null), userId);

        // 같은 사용자의 보고서 — 자기 chip bookmark 를 물고 있다.
        SavedSql chip = bookmarkRepository.save(
                SavedSql.builder().userId(userId).universeId(UNIVERSE).build());
        Report report = reportRepository.save(Report.builder()
                .userId(userId).universeId(UNIVERSE).title("r").bookmarkId(chip.getBookmarkId()).build());
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(report.getReportId()),
                "datasetsJson",
                objectMapper.writeValueAsString(List.of(Map.of("bookmarkId", chip.getBookmarkId()))));
        em.flush();

        crudService.delete(report.getReportId(), ReportActor.owner(userId));
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(report.getReportId())).isEmpty();
        assertThat(bookmarkRepository.findById(chip.getBookmarkId()))
                .as("보고서가 참조하던 것은 함께 정리된다").isEmpty();
        assertThat(savedSqlService.list(userId))
                .as("보고서가 참조하지 않는 사용자 저장물은 남는다")
                .extracting(SavedSqlResponse::id)
                .containsExactly(mine.id());
    }

    @Test
    void reportDelete_leavesOtherPersonsBookmarkAlone() throws Exception {
        String owner = "u-saved-iso-a";
        String other = "u-saved-iso-b";
        standInUniverse(owner);
        standInUniverse(other);
        SavedSql othersChip = bookmarkRepository.save(
                SavedSql.builder().userId(other).universeId(UNIVERSE).build());
        // 쓰기 입구를 우회해 남의 id 를 물린 보고서 — 입구가 생기기 전에 저장된 행과 같은 모양.
        Report report = reportRepository.save(Report.builder()
                .userId(owner).universeId(UNIVERSE).title("r").bookmarkId(othersChip.getBookmarkId()).build());
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(report.getReportId()),
                "datasetsJson",
                objectMapper.writeValueAsString(List.of(Map.of("bookmarkId", othersChip.getBookmarkId()))));
        em.flush();

        crudService.delete(report.getReportId(), ReportActor.owner(owner));
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(report.getReportId())).isEmpty();
        assertThat(bookmarkRepository.findById(othersChip.getBookmarkId()))
                .as("남의 보고서 생성물은 내 보고서 수명과 무관하다").isPresent();
    }

    @Test
    void reportDelete_leavesReferencedUserSavedSqlAlone() throws Exception {
        String userId = "u-saved-iso-ref";
        standInUniverse(userId);
        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("내 질의", "SELECT 1", null, null, false, null), userId);
        Report report = reportRepository.save(Report.builder()
                .userId(userId).universeId(UNIVERSE).title("r").bookmarkId(mine.id()).build());
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(report.getReportId()),
                "datasetsJson",
                objectMapper.writeValueAsString(List.of(Map.of("bookmarkId", mine.id()))));
        em.flush();

        crudService.delete(report.getReportId(), ReportActor.owner(userId));
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(report.getReportId())).isEmpty();
        assertThat(savedSqlService.list(userId))
                .as("사용자가 이름 붙여 저장한 것은 그것을 물고 있던 보고서가 사라져도 남는다")
                .extracting(SavedSqlResponse::id)
                .containsExactly(mine.id());
    }

    /**
     * 2026-10-19 code review #2066: plain save 가 호출자가 실어 온 bookmarkId 를 그대로 보고서 행에
     * 앉혀, 그 보고서를 지우면 남의 행·사용자 저장물이 함께 지워졌다.
     */
    @Test
    void save_rejectsBookmarkReferenceTheReportOwnerDidNotMake() throws Exception {
        String owner = "u-saved-iso-save";
        String other = "u-saved-iso-save-b";
        standInUniverse(owner);
        standInUniverse(other);
        SavedSql othersChip = bookmarkRepository.save(
                SavedSql.builder().userId(other).universeId(UNIVERSE).build());
        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("내 질의", "SELECT 1", null, null, false, null), owner);
        SavedSql myChip = bookmarkRepository.save(
                SavedSql.builder().userId(owner).universeId(UNIVERSE).build());
        em.flush();

        ReportSaveRequest foreignFlat = request("남의 것");
        foreignFlat.setBookmarkId(othersChip.getBookmarkId());
        assertThatThrownBy(() -> crudService.save(foreignFlat, owner))
                .as("남의 저장물 id 는 flat 자리에 앉지 않는다")
                .isInstanceOf(BusinessException.class);

        ReportSaveRequest userSavedInDataset = request("내 저장물");
        userSavedInDataset.setDatasetsJson(
                objectMapper.writeValueAsString(List.of(Map.of("label", "d", "bookmarkId", mine.id()))));
        assertThatThrownBy(() -> crudService.save(userSavedInDataset, owner))
                .as("사용자 저장물 id 는 dataset 자리에도 앉지 않는다")
                .isInstanceOf(BusinessException.class);

        ReportSaveRequest own = request("내 chip");
        own.setBookmarkId(myChip.getBookmarkId());
        Long reportId = crudService.save(own, owner).getReportId();
        assertThat(reportId).as("자기 보고서 생성물은 받는다").isNotNull();

        ReportSaveRequest foreignOnUpdate = request("내 chip");
        foreignOnUpdate.setBookmarkId(othersChip.getBookmarkId());
        assertThatThrownBy(() -> crudService.update(reportId, foreignOnUpdate, ReportActor.owner(owner), SaveOrigin.OWNER))
                .as("수정도 같은 입구다")
                .isInstanceOf(BusinessException.class);
        em.clear();
        assertThat(bookmarkRepository.findById(othersChip.getBookmarkId())).isPresent();
    }

    /**
     * 2026-11-17 code review #4589: datasetsJson 의 bookmarkId 가 문자열이면 입구가 참조로 세지 않았는데,
     * 저장이 DatasetInfo 로 다시 읽으며 Long 참조로 바꿔 써 그대로 앉았다.
     */
    @Test
    void save_rejectsStringTypedBookmarkIdInDatasetsJson() throws Exception {
        String owner = "u-saved-iso-string";
        standInUniverse(owner);
        SavedSqlResponse mine = savedSqlService.save(
                new SavedSqlSaveRequest("내 질의", "SELECT 1", null, null, false, null), owner);
        em.flush();

        ReportSaveRequest stringId = request("문자열 id");
        stringId.setDatasetsJson(
                objectMapper.writeValueAsString(List.of(Map.of("label", "d", "bookmarkId", String.valueOf(mine.id())))));
        assertThatThrownBy(() -> crudService.save(stringId, owner))
                .as("문자열로 실어 온 사용자 저장물 id 도 입구에서 거절한다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void save_rejectsBookmarkAnotherReportOfTheSameOwnerMade() {
        String owner = "u-saved-iso-same";
        standInUniverse(owner);
        SavedSql chipOfA = bookmarkRepository.save(
                SavedSql.builder().userId(owner).universeId(UNIVERSE).build());
        ReportSaveRequest saveA = request("A");
        saveA.setBookmarkId(chipOfA.getBookmarkId());
        crudService.save(saveA, owner);
        SavedSql chipOfB = bookmarkRepository.save(
                SavedSql.builder().userId(owner).universeId(UNIVERSE).build());
        ReportSaveRequest saveB = request("B");
        saveB.setBookmarkId(chipOfB.getBookmarkId());
        Long reportB = crudService.save(saveB, owner).getReportId();
        em.flush();

        ReportSaveRequest newReportTakingA = request("C");
        newReportTakingA.setBookmarkId(chipOfA.getBookmarkId());
        assertThatThrownBy(() -> crudService.save(newReportTakingA, owner))
                .as("다른 보고서가 만든 저장된 SQL 은 같은 소유자의 새 보고서에도 앉지 않는다")
                .isInstanceOf(BusinessException.class);

        ReportSaveRequest bTakingA = request("B");
        bTakingA.setBookmarkId(chipOfA.getBookmarkId());
        assertThatThrownBy(() -> crudService.update(reportB, bTakingA, ReportActor.owner(owner), SaveOrigin.OWNER))
                .as("수정도 같은 입구다")
                .isInstanceOf(BusinessException.class);

        ReportSaveRequest bKeepingOwn = request("B 새 제목");
        bKeepingOwn.setBookmarkId(chipOfB.getBookmarkId());
        assertThat(crudService.update(reportB, bKeepingOwn, ReportActor.owner(owner), SaveOrigin.OWNER).getTitle())
                .as("자기가 만든 참조를 다시 싣는 수정은 받는다").isEqualTo("B 새 제목");
    }

    @Test
    void reportDelete_removesWhatItMade_butNotWhatAnotherReportOfTheSameOwnerMade() throws Exception {
        String owner = "u-saved-iso-two";
        standInUniverse(owner);
        SavedSql chipOfA = bookmarkRepository.save(
                SavedSql.builder().userId(owner).universeId(UNIVERSE).build());
        ReportSaveRequest saveA = request("A");
        saveA.setBookmarkId(chipOfA.getBookmarkId());
        Long reportA = crudService.save(saveA, owner).getReportId();
        SavedSql chipOfB = bookmarkRepository.save(
                SavedSql.builder().userId(owner).universeId(UNIVERSE).build());
        ReportSaveRequest saveB = request("B");
        saveB.setBookmarkId(chipOfB.getBookmarkId());
        crudService.save(saveB, owner);
        // 쓰기 입구를 우회해 A 가 B 의 id 도 물게 한다 — 입구가 생기기 전의 행과 같은 모양.
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportA), "datasetsJson",
                objectMapper.writeValueAsString(List.of(
                        Map.of("bookmarkId", chipOfA.getBookmarkId()),
                        Map.of("bookmarkId", chipOfB.getBookmarkId()))));
        em.flush();

        crudService.delete(reportA, ReportActor.owner(owner));
        em.flush();
        em.clear();

        assertThat(bookmarkRepository.findById(chipOfA.getBookmarkId()))
                .as("보고서가 만든 것은 그 보고서와 함께 정리된다").isEmpty();
        assertThat(bookmarkRepository.findById(chipOfB.getBookmarkId()))
                .as("같은 소유자의 다른 보고서가 만든 것은 내 보고서 수명과 무관하다").isPresent();
    }

    private static ReportSaveRequest request(String title) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setTemplateSource("<div>view-spec</div>");
        return request;
    }

    @Test
    void userSurface_cannotSeeOrTouchReportOwnedBookmarks() {
        String userId = "u-saved-iso2";
        standInUniverse(userId);
        SavedSql chip = bookmarkRepository.save(
                SavedSql.builder().userId(userId).universeId(UNIVERSE).build());
        em.flush();

        assertThat(savedSqlService.list(userId))
                .as("보고서가 만든 것은 사용자 목록에 뜨지 않는다").isEmpty();

        assertThatThrownBy(() -> savedSqlService.delete(chip.getBookmarkId(), userId))
                .as("사용자 표면으로 보고서 저장물을 지울 수 없다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> savedSqlService.update(chip.getBookmarkId(),
                new SavedSqlSaveRequest("바꿔치기", "SELECT 2", null, null, false, null), userId))
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(bookmarkRepository.findById(chip.getBookmarkId())).isPresent();
    }

    @Test
    void savedRowsCarryUserSource() {
        String userId = "u-saved-src";
        standInUniverse(userId);
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("이름", "SELECT 1", null, null, false, null), userId);
        em.flush();
        em.clear();

        assertThat(bookmarkRepository.findById(saved.id()))
                .get()
                .extracting(SavedSql::resolveSource)
                .isEqualTo(SavedSqlSource.USER);
    }
}
