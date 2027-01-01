package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelCreateRequest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelUpdateRequest;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 운영자가 agent 에게 지목한 컬럼의 조회·내리기·고정은 캐시가 그 컬럼으로 내줄 수 있는 행을
 * 표기(대소문자)와 무관하게 전부 잡는다. 결과 헤더 표기는 DBMS 가 정해서, 정확히 맞춰 보면 운영자가 {@code order_ym}
 * 이라 부른 컬럼의 {@code ORDER_YM} 행은 "없다" 로 나오고 캐시는 그 이름을 계속 보여준다.
 * 화면에서 운영자가 더하거나 고친 ACTIVE 라벨도 고정이다 — 나중에 쌓인 agent 행보다 앞서고, 게이트 렌즈에서
 * 빠지며, agent 의 고정은 그 행을 고친다.
 *
 * Rule: CL-I8
 */
class ColumnLabelOperatorCaseTest extends BaseIntegrationTest {

    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private ColumnLabelService columnLabelService;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    private Long universeId;
    private User operator;

    @BeforeEach
    void setUp() {
        universeId = universeRepository.save(Universe.builder().name("cl-operator-case").build()).getUniverseId();
        operator = userRepository.save(UserFixtures.createUser("cl-operator-case"));
        UserFixtures.grant(userRoleRepository, operator.getUserId(), UserFixtures.OPERATOR_ROLES);
        operator.assignUniverse(universeId);
        userRepository.save(operator);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theListingShowsRowsStoredUnderAnotherSpelling() {
        save("ORDER_YM", "주문년월");

        List<ColumnLabelDto> listed = managementService.labelsOf(operator.getUserId(), List.of("order_ym"));

        assertThat(listed).extracting(ColumnLabelDto::getLabel).containsExactly("주문년월");
    }

    @Test
    void aTakeDownRejectsEveryActiveRowTheCacheCouldServe() {
        save("ORDER_YM", "주문 년월");
        save("order_ym", "주문월");

        List<ColumnLabelDto> rejected = managementService.rejectActive(operator.getUserId(), "Order_Ym");

        assertThat(rejected).hasSize(2)
                .allSatisfy(r -> assertThat(r.getStatus()).isEqualTo(PromptStatus.REJECTED.name()));
        assertThat(cached("ORDER_YM")).isEmpty();
        assertThat(cached("order_ym")).isEmpty();
    }

    @Test
    void aPinOnAnotherSpellingIsWhatTheCacheServes() {
        save("ORDER_YM", "주문 년월");

        managementService.pinLabel(operator.getUserId(), "order_ym", "주문년월");

        assertThat(cached("order_ym")).containsValue("주문년월");
        assertThat(cached("ORDER_YM")).containsValue("주문년월");
        assertThat(columnLabelRepository.findByLowerColumnNameInAndUniverseIdAndStatus(
                List.of("order_ym"), universeId, PromptStatus.ACTIVE))
                .extracting(ColumnLabel::getColumnName).containsOnly("ORDER_YM");
    }

    @Test
    void aLabelAddedOnTheScreenWinsOverLaterAgentRows() {
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
        ColumnLabelCreateRequest add = new ColumnLabelCreateRequest();
        add.setColumnName("order_ym");
        add.setLabel("주문년월");
        add.setDisplayType("string");

        managementService.createColumnLabel(add);
        save("ORDER_YM", "주문 년월");

        assertThat(cached("order_ym")).containsValue("주문년월");
    }

    @Test
    void aLabelEditedOnTheScreenIsTheOperatorsPin() {
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
        Long frozen = save("order_ym", "주문 년월");
        ColumnLabelUpdateRequest edit = new ColumnLabelUpdateRequest();
        edit.setLabel("주문년월");
        edit.setDisplayType("string");

        managementService.updateColumnLabel(frozen, edit);
        save("ORDER_YM", "주문월");

        assertThat(cached("order_ym")).containsValue("주문년월");
        assertThat(managementService.getColumnLabelPage(ColumnLabelManagementService.AUTO_GATE_LENS, "주문년월", 0, 20)
                .getTotalElements()).isZero();

        managementService.pinLabel(operator.getUserId(), "order_ym", "주문 연월");

        assertThat(columnLabelRepository.findByLowerColumnNameInAndUniverseIdAndStatus(
                List.of("order_ym"), universeId, PromptStatus.ACTIVE))
                .filteredOn(r -> operator.getUserId().equals(r.getReviewedBy()))
                .extracting(ColumnLabel::getId).containsExactly(frozen);
    }

    private Map<String, String> cached(String header) {
        Map<String, String> labels = new LinkedHashMap<>();
        columnLabelService.findCachedLabels(List.of(header), new ColumnLabelService.LabelScope(universeId))
                .forEach((k, v) -> labels.put(k, v.getLabel()));
        return labels;
    }

    private Long save(String column, String label) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName(column)
                .label(label)
                .displayType("string")
                .universeId(universeId)
                .status(PromptStatus.ACTIVE)
                .reviewedBy(ColumnLabel.AUTO_GATE_REVIEWER)
                .build()).getId();
    }
}
