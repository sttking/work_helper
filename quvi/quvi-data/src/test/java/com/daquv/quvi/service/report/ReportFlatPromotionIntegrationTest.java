package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 모든 dataApi 는 datasetsJson 에 표현된다 — 단일도 1-element 이고,
 *          어떤 쓰기 경로도 dataApi 를 flat 자리에만 남기지 않는다. 그 executable 잠금.
 *
 *          <p>화면은 chip 이 하나이고 chip SQL 을 안 고쳤으면 지금도 datasetsJson 없이 flat 필드만
 *          보낸다. 그 요청이 flat 에만 저장되면 (a) 이관 이전 보고서는 몇 번을 다시 저장해도 낫지
 *          않고 (b) 이관을 끝낸 뒤에도 새 flat-only 보고서가 계속 생겨, flat 을 걷을 시점이 오지
 *          않는다. 이 테스트가 깨지면 그 상태로 되돌아간 것이다.
 *
 * Rule: CR-I18
 */
class ReportFlatPromotionIntegrationTest extends BaseIntegrationTest {

    private static final String USER = "promo-user";
    private static final Long UNIVERSE = 920_701L;

    @Autowired
    private ReportCrudService crudService;

    @Autowired
    private TextStoreService textStoreService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    // 저장은 Universe 를 고른 사람만 할 수 있다 — 축 없는 보고서는 만들지 않는다.
    @BeforeEach
    void standUserInUniverse() {
        User user = userRepository.saveAndFlush(User.builder()
                .userId(USER).userPwd("pw").userNm(USER).build());
        user.assignUniverse(UNIVERSE);
        userRepository.saveAndFlush(user);
    }

    @Test
    @DisplayName("flat 필드만 실린 신규 저장도 1-element datasetsJson 으로 저장된다")
    void save_flatOnlyRequest_persistsOneElementDatasets() {
        ReportSaveRequest request = flatRequest("월별 매출", "2025년 월별 매출 보여줘",
                "SELECT month, sum(amt) FROM sales GROUP BY month");

        Report saved = crudService.save(request, USER);

        List<DatasetInfo> datasets = readDatasets(saved.getReportId());
        assertThat(datasets).hasSize(1);
        assertThat(datasets.get(0).getSqlQuery()).isEqualTo("SELECT month, sum(amt) FROM sales GROUP BY month");
        assertThat(datasets.get(0).getUserQuestion()).isEqualTo("2025년 월별 매출 보여줘");
        // chip 이름 = 질문 (ReportService.chipLabel 단일 규칙 — "default" 로 굳던 사고 재발 방지)
        assertThat(datasets.get(0).getLabel()).isEqualTo("2025년 월별 매출 보여줘");
    }

    @Test
    @DisplayName("datasetsJson 없이 저장돼 있던 보고서는 flat 만 실린 수정으로 승격된다")
    void update_legacyFlatOnlyReport_promotesToOneElementDatasets() {
        // dataApi 가 없는 상태로 먼저 저장 — 승격할 게 없으므로 datasetsJson 이 쓰이지 않는다.
        ReportSaveRequest initial = flatRequest("빈 보고서", null, null);
        Report saved = crudService.save(initial, USER);
        assertThat(rawDatasetsJson(saved.getReportId())).isNull();

        ReportSaveRequest update = flatRequest("월별 매출", "월별 매출 보여줘",
                "SELECT month, sum(amt) FROM sales GROUP BY month");
        crudService.update(saved.getReportId(), update, ReportActor.owner(USER), SaveOrigin.OWNER);

        List<DatasetInfo> datasets = readDatasets(saved.getReportId());
        assertThat(datasets).hasSize(1);
        assertThat(datasets.get(0).getSqlQuery()).isEqualTo("SELECT month, sum(amt) FROM sales GROUP BY month");
    }

    @Test
    @DisplayName("질문이 비어도 승격 chip 은 화면에 그대로 보이는 이름을 갖는다")
    void save_blankQuestion_usesDisplayableFallbackLabel() {
        ReportSaveRequest request = flatRequest("질문 없는 보고서", null, "SELECT 1");

        Report saved = crudService.save(request, USER);

        // 화면 flat 합성(datasets.js)과 같은 값. 센티널("default")을 쓰면 healChipLabel 이 그것을
        // "이름 없음"으로 되돌리는데 되돌릴 질문이 없어 라벨이 빈 채로 그려진다.
        assertThat(readDatasets(saved.getReportId()).get(0).getLabel()).isEqualTo("데이터셋 1");
    }

    @Test
    @DisplayName("dataApi 가 없으면 승격하지 않는다 — 빈 chip 을 만들어내지 않는다")
    void save_withoutSqlAndBookmark_doesNotFabricateChip() {
        ReportSaveRequest request = flatRequest("설명만 있는 보고서", "그냥 설명", null);

        Report saved = crudService.save(request, USER);

        assertThat(rawDatasetsJson(saved.getReportId())).isNull();
    }

    @Test
    @DisplayName("요청이 실어 온 datasetsJson 이 정본 — 승격이 덮어쓰지 않는다")
    void save_withDatasetsJson_keepsRequestValue() {
        ReportSaveRequest request = flatRequest("멀티", "첫 질문", "SELECT 1");
        request.setDatasetsJson("[{\"label\":\"A\",\"sqlQuery\":\"SELECT 1\"},"
                + "{\"label\":\"B\",\"sqlQuery\":\"SELECT 2\"}]");

        Report saved = crudService.save(request, USER);

        List<DatasetInfo> datasets = readDatasets(saved.getReportId());
        assertThat(datasets).hasSize(2);
        assertThat(datasets.get(1).getLabel()).isEqualTo("B");
    }

    @Test
    @DisplayName("빈 datasetsJson(\"[]\") 과 flat 필드가 함께 실린 신규 저장도 1-element 로 승격된다")
    void save_emptyDatasetsJsonWithFlat_promotesToOneElementDatasets() {
        ReportSaveRequest request = flatRequest("월별 매출", "월별 매출 보여줘", "SELECT 1");
        request.setDatasetsJson("[]");

        Report saved = crudService.save(request, USER);

        List<DatasetInfo> datasets = readDatasets(saved.getReportId());
        assertThat(datasets).hasSize(1);
        assertThat(datasets.get(0).getSqlQuery()).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("빈 datasetsJson(\"[]\") 과 flat 필드가 함께 실린 수정은 flat 을 dataset list 에 담는다")
    void update_emptyDatasetsJsonWithFlat_keepsFlatInDatasets() {
        ReportSaveRequest initial = flatRequest("멀티", "첫 질문", "SELECT 1");
        initial.setDatasetsJson("[{\"label\":\"A\",\"sqlQuery\":\"SELECT 1\"},"
                + "{\"label\":\"B\",\"sqlQuery\":\"SELECT 2\"}]");
        Report saved = crudService.save(initial, USER);

        ReportSaveRequest update = flatRequest("단일", "새 질문", "SELECT 3");
        update.setDatasetsJson("[]");
        crudService.update(saved.getReportId(), update, ReportActor.owner(USER), SaveOrigin.OWNER);

        List<DatasetInfo> datasets = readDatasets(saved.getReportId());
        assertThat(datasets).hasSize(1);
        assertThat(datasets.get(0).getSqlQuery()).isEqualTo("SELECT 3");
    }

    private ReportSaveRequest flatRequest(String title, String userQuestion, String sqlQuery) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setUserQuestion(userQuestion);
        request.setSqlQuery(sqlQuery);
        request.setTemplateSource("<div>view-spec</div>");
        return request;
    }

    private String rawDatasetsJson(Long reportId) {
        return textStoreService.read(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(reportId), "datasetsJson");
    }

    private List<DatasetInfo> readDatasets(Long reportId) {
        String json = rawDatasetsJson(reportId);
        assertThat(json).isNotBlank();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new AssertionError("datasetsJson 파싱 실패: " + json, e);
        }
    }
}
