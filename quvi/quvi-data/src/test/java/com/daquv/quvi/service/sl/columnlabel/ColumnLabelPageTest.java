package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelGroupDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.daquv.quvi.dto.common.PageResponseDto;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Column label 화면의 한 페이지는 서버가 자르므로, total 은 호출자 Universe·상태·검색어로
 * 좁힌 전체 건수이고 검색어의 {@code %}·{@code _} 는 와일드카드가 아니라 글자 그대로다. AUTO_GATE 렌즈는
 * ACTIVE 중 게이트가 얼린 것만 센다. 상태는 여럿을 함께 고를 수 있고, 현황 숫자는 그 상태로 거른 목록의 건수와 같다.
 * 라벨 묶음은 고른 상태의 행이 있는 문구만 세우되 그 문구의 행은 전부 싣는다. ACTIVE 중 사람이 정한 것(수동)은 답에 쓸 행을
 * 고르는 순서와 같이 판정해, 확정자가 빈 옛 행은 자동에도 수동에도 들지 않는다.
 */
class ColumnLabelPageTest extends BaseIntegrationTest {

    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long mine;
    private Long theirs;

    @BeforeEach
    void setUp() {
        mine = universeRepository.save(Universe.builder().name("cl-page-mine").build()).getUniverseId();
        theirs = universeRepository.save(Universe.builder().name("cl-page-theirs").build()).getUniverseId();
        User operator = userRepository.save(UserFixtures.createUser("cl-page-operator"));
        UserFixtures.grant(userRoleRepository, operator.getUserId(), UserFixtures.OPERATOR_ROLES);
        operator.assignUniverse(mine);
        userRepository.save(operator);
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void totalCountsEveryMatchingRowOfTheCallersUniverseNotJustThePage() {
        for (int i = 0; i < 5; i++) label(mine, "amt_" + i, "Amount", PromptStatus.ACTIVE, null);
        label(mine, "amt_pending", "Amount", PromptStatus.PENDING, null);
        label(theirs, "amt_foreign", "Amount", PromptStatus.ACTIVE, null);

        PageResponseDto<ColumnLabelDto> first = managementService.getColumnLabelPage("ACTIVE", null, 0, 2);
        PageResponseDto<ColumnLabelDto> last = managementService.getColumnLabelPage("ACTIVE", null, 2, 2);

        assertThat(first.getTotalElements()).isEqualTo(5);
        assertThat(first.getTotalPages()).isEqualTo(3);
        assertThat(first.getContent()).extracting(ColumnLabelDto::getColumnName).containsExactly("amt_0", "amt_1");
        assertThat(last.getContent()).extracting(ColumnLabelDto::getColumnName).containsExactly("amt_4");
    }

    @Test
    void searchMatchesColumnOrLabelIgnoringCaseAndTakesWildcardsLiterally() {
        label(mine, "cust_nm", "Customer Name", PromptStatus.ACTIVE, null);
        label(mine, "rate_pct", "Rate 100%", PromptStatus.ACTIVE, null);
        label(mine, "ratexpct", "Rate", PromptStatus.ACTIVE, null);

        assertThat(names(managementService.getColumnLabelPage("ACTIVE", "CUSTOMER", 0, 50))).containsExactly("cust_nm");
        assertThat(names(managementService.getColumnLabelPage("ACTIVE", "e_p", 0, 50))).containsExactly("rate_pct");
        assertThat(names(managementService.getColumnLabelPage("ACTIVE", "100%", 0, 50))).containsExactly("rate_pct");
    }

    @Test
    void autoGateLensCountsOnlyGateFrozenActiveRows() {
        label(mine, "frozen", "Frozen", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "approved", "Approved", PromptStatus.ACTIVE, "cl-page-operator");
        label(mine, "rejected", "Rejected", PromptStatus.REJECTED, ColumnLabel.AUTO_GATE_REVIEWER);

        PageResponseDto<ColumnLabelDto> page = managementService.getColumnLabelPage("AUTO_GATE", null, 0, 50);

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(names(page)).containsExactly("frozen");
    }

    @Test
    void severalStatusesTogetherAndAnEmptyFilterMeansEveryStatus() {
        label(mine, "frozen", "Frozen", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "pinned", "Pinned", PromptStatus.ACTIVE, "cl-page-operator");
        label(mine, "held", "Held", PromptStatus.PENDING, null);
        label(mine, "down", "Down", PromptStatus.DEACTIVE, null);

        assertThat(names(managementService.getColumnLabelPage("MANUAL,PENDING", null, null, 0, 50)))
                .containsExactly("held", "pinned");
        assertThat(managementService.getColumnLabelPage("", null, null, 0, 50).getTotalElements()).isEqualTo(4);
        assertThat(managementService.getColumnLabelPage("DEACTIVE", null, null, 0, 50).getTotalElements()).isEqualTo(1);
    }

    @Test
    void eachSummaryNumberIsTheTotalOfTheListItFilters() {
        label(mine, "amt_a", "Amount", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "amt_b", "Amount", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "amt_c", "Amount", PromptStatus.ACTIVE, "cl-page-operator");
        label(mine, "amt_d", "Amount", PromptStatus.REJECTED, "cl-page-operator");
        label(mine, "cnt", "Count", PromptStatus.PENDING, null);
        label(theirs, "amt_e", "Amount", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);

        ColumnLabelSummaryDto all = managementService.getSummary(null);
        ColumnLabelSummaryDto amounts = managementService.getSummary("amt");

        assertThat(all).isEqualTo(new ColumnLabelSummaryDto(3, 2, 1, 1, 1, 0, 5));
        assertThat(amounts.pending()).isZero();
        assertThat(amounts.autoGate()).isEqualTo(
                managementService.getColumnLabelPage("AUTO_GATE", "amt", null, 0, 50).getTotalElements());
        assertThat(amounts.total()).isEqualTo(
                managementService.getColumnLabelPage(null, "amt", null, 0, 50).getTotalElements());
    }

    @Test
    void anActiveRowWithoutAReviewerIsNeitherAutoNorManualButStillActive() {
        label(mine, "frozen", "Frozen", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "pinned", "Pinned", PromptStatus.ACTIVE, "cl-page-operator");
        label(mine, "legacy", "Legacy", PromptStatus.ACTIVE, null);

        ColumnLabelSummaryDto summary = managementService.getSummary(null);

        assertThat(summary.active()).isEqualTo(3);
        assertThat(summary.autoGate()).isEqualTo(1);
        assertThat(summary.manual()).isEqualTo(1);
        assertThat(names(managementService.getColumnLabelPage("MANUAL", null, null, 0, 50))).containsExactly("pinned");
        assertThat(names(managementService.getColumnLabelPage("ACTIVE", null, null, 0, 50)))
                .containsExactly("frozen", "legacy", "pinned");
    }

    @Test
    void aLabelGroupGathersEveryColumnTheLabelIsOn() {
        label(mine, "amt_a", "금액", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "amt_b", "금액", PromptStatus.PENDING, null);
        label(mine, "cnt", "건수", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);

        PageResponseDto<ColumnLabelGroupDto> page = managementService.getLabelGroupPage("AUTO_GATE", "금액", null, 0, 50);

        assertThat(page.getContent()).extracting(ColumnLabelGroupDto::key).containsExactly("금액");
        assertThat(page.getContent().get(0).rows()).extracting(ColumnLabelDto::getColumnName)
                .containsExactlyInAnyOrder("amt_a", "amt_b");
    }

    @Test
    void labelGroupsSortByColumnCountKeepEveryRowWithItsGroup() {
        label(mine, "yr", "연도", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "YR", "연도", PromptStatus.PENDING, null);
        label(mine, "yyyy", "연도", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "race_yr", "연도", PromptStatus.PENDING, null);
        label(mine, "amt_a", "금액", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "amt_b", "금액", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "cnt", "건수", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(theirs, "x1", "건수", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(theirs, "x2", "건수", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);

        PageResponseDto<ColumnLabelGroupDto> most = managementService.getLabelGroupPage("ALL", null, "columns,desc", 0, 50);
        PageResponseDto<ColumnLabelGroupDto> fewest = managementService.getLabelGroupPage("ALL", null, "columns,asc", 0, 50);

        // 연도는 yr·YR(한 Column)·yyyy·race_yr 로 Column 3개, 금액 2개, 건수 1개 — 다른 Universe 의 행은 세지 않는다
        assertThat(most.getContent()).extracting(ColumnLabelGroupDto::key).containsExactly("연도", "금액", "건수");
        assertThat(fewest.getContent()).extracting(ColumnLabelGroupDto::key).containsExactly("건수", "금액", "연도");
        assertThat(most.getSort()).isEqualTo("columns,desc");
        assertThat(most.getContent().get(0).rows()).hasSize(4);
    }

    @Test
    void labelGroupsCountColumnsOverAllRowsEvenWhenAStatusFiltersTheGroups() {
        label(mine, "a", "연도", PromptStatus.PENDING, null);
        label(mine, "b", "연도", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "c", "연도", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "d", "금액", PromptStatus.PENDING, null);
        label(mine, "e", "금액", PromptStatus.PENDING, null);

        // 대기만 거르면 금액이 대기 행 2개로 앞서 보이지만, 머리 줄의 Column 수는 연도 3개가 더 많다
        PageResponseDto<ColumnLabelGroupDto> page = managementService.getLabelGroupPage("PENDING", null, "columns,desc", 0, 50);

        assertThat(page.getContent()).extracting(ColumnLabelGroupDto::key).containsExactly("연도", "금액");
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void labelGroupsPageFollowTheSortOrder() {
        for (String label : List.of("다", "가", "나", "라")) {
            label(mine, "c_" + label, label, PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        }

        PageResponseDto<ColumnLabelGroupDto> second = managementService.getLabelGroupPage("ALL", null, "label,desc", 1, 2);

        assertThat(second.getContent()).extracting(ColumnLabelGroupDto::key).containsExactly("나", "가");
        assertThat(second.getTotalElements()).isEqualTo(4);
        assertThat(second.getTotalPages()).isEqualTo(2);
    }

    @Test
    void labelGroupsDefaultToLabelOrderAndAnUnknownSortFallsBackToIt() {
        label(mine, "a", "나", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "b", "가", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);
        label(mine, "c", "가", PromptStatus.ACTIVE, ColumnLabel.AUTO_GATE_REVIEWER);

        assertThat(managementService.getLabelGroupPage("ALL", null, null, 0, 50).getContent())
                .extracting(ColumnLabelGroupDto::key).containsExactly("가", "나");
        assertThat(managementService.getLabelGroupPage("ALL", null, "status,desc", 0, 50).getContent())
                .extracting(ColumnLabelGroupDto::key).containsExactly("가", "나");
        assertThat(managementService.getLabelGroupPage("ALL", null, "label,desc", 0, 50).getContent())
                .extracting(ColumnLabelGroupDto::key).containsExactly("나", "가");
    }

    private static List<String> names(PageResponseDto<ColumnLabelDto> page) {
        return page.getContent().stream().map(ColumnLabelDto::getColumnName).toList();
    }

    private void label(Long universeId, String column, String label, PromptStatus status, String reviewedBy) {
        ColumnLabel row = ColumnLabel.builder()
                .columnName(column).label(label).displayType("text")
                .universeId(universeId).status(status).build();
        if (reviewedBy != null) row.approve(reviewedBy);
        if (status != PromptStatus.ACTIVE) row.update(null, null, status);
        columnLabelRepository.save(row);
    }
}
