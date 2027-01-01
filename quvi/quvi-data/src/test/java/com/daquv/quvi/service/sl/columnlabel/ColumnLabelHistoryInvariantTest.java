package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelUpdateRequest;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.ColumnLabelHistory;
import com.daquv.quvi.entity.ColumnLabelHistoryAction;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Column Label 행의 상태나 문구가 바뀌면 그 변경마다 이력이 한 줄 남고, 그 줄은
 * 행위자와 바뀌기 전·후 값을 든다. 행위자는 바꾼 사람이다 — 운영자가 agent 에게 시킨 것도 그 운영자로 남는다.
 *
 * Rule: CL-I9
 */
class ColumnLabelHistoryInvariantTest extends BaseIntegrationTest {

    private static final String ALIAS = "total_dpst_amt";

    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private ColumnLabelHistoryService historyService;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private ColumnLabelHistoryRepository historyRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;
    private User operator;

    @BeforeEach
    void setUp() {
        universeId = universeRepository.save(Universe.builder().name("cl-history").build()).getUniverseId();
        operator = userRepository.save(UserFixtures.createUser("cl-history-operator"));
        UserFixtures.grant(userRoleRepository, operator.getUserId(), UserFixtures.OPERATOR_ROLES);
        operator.assignUniverse(universeId);
        userRepository.save(operator);
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void humanChangesAreRecordedUnderThatPersonWithBeforeAndAfter() {
        Long id = frozenRow("2026년 총예금액").getId();

        managementService.bulkReject(List.of(id));
        ColumnLabelUpdateRequest edit = new ColumnLabelUpdateRequest();
        edit.setLabel("총예금액");
        managementService.updateColumnLabel(id, edit);

        List<ColumnLabelHistory> rows = history();
        assertThat(rows).extracting(ColumnLabelHistory::getAction).containsExactly(
                ColumnLabelHistoryAction.REJECTED, ColumnLabelHistoryAction.EDITED);

        ColumnLabelHistory rejected = rows.get(0);
        assertThat(rejected.getActorId()).isEqualTo(operator.getUserId());
        assertThat(rejected.getStatusBefore()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(rejected.getStatusAfter()).isEqualTo(PromptStatus.REJECTED);

        ColumnLabelHistory edited = rows.get(1);
        assertThat(edited.getActorId()).isEqualTo(operator.getUserId());
        assertThat(edited.getLabelBefore()).isEqualTo("2026년 총예금액");
        assertThat(edited.getLabelAfter()).isEqualTo("총예금액");
    }

    @Test
    void anOperatorPinThroughTheAgentIsRecordedUnderThatOperator() {
        frozenRow("총예금액");

        managementService.pinLabel(operator.getUserId(), ALIAS, "예금 합계");
        managementService.rejectActive(operator.getUserId(), ALIAS);

        List<ColumnLabelHistory> rows = history();
        assertThat(rows).extracting(ColumnLabelHistory::getAction).containsExactly(
                ColumnLabelHistoryAction.PINNED, ColumnLabelHistoryAction.REJECTED,
                ColumnLabelHistoryAction.REJECTED);
        assertThat(rows)
                .allSatisfy(h -> assertThat(h.getActorId()).isEqualTo(operator.getUserId()));
        assertThat(rows.get(0).getLabelAfter()).isEqualTo("예금 합계");
    }

    @Test
    void theReadIsNewestFirstAndOnlyTheCallersUniverse() {
        Long other = universeRepository.save(Universe.builder().name("cl-history-other").build()).getUniverseId();
        ColumnLabel theirs = row(other, ALIAS, "남의 라벨");
        historyService.record(ColumnLabelHistoryAction.CREATED, ColumnLabelHistoryService.Snapshot.NONE, theirs, "user2");
        Long id = frozenRow("총예금액").getId();
        managementService.bulkReject(List.of(id));
        managementService.bulkApprove(List.of(id));

        List<ColumnLabelHistoryDto> read = managementService.getHistory(ALIAS, ColumnLabelHistoryService.DEFAULT_LIMIT);

        assertThat(read).extracting(ColumnLabelHistoryDto::getAction)
                .containsExactly("APPROVED", "REJECTED");
        assertThat(read).extracting(ColumnLabelHistoryDto::getLabelAfter).doesNotContain("남의 라벨");
    }

    @Test
    void oneColumnsLinesComeBackTogetherUnderAnyHeaderSpelling() {
        // 결과 헤더 표기는 DBMS 가 정한다 — 한 column 의 행이 여러 표기로 남아 있을 수 있다.
        String upper = ALIAS.toUpperCase(Locale.ROOT);
        managementService.bulkReject(List.of(row(universeId, upper, "총예금액").getId()));
        managementService.bulkDeactivate(List.of(frozenRow("예금 합계").getId()));
        assertThat(history()).extracting(ColumnLabelHistory::getColumnName).contains(upper, ALIAS);

        for (String asked : List.of(ALIAS, upper)) {
            assertThat(managementService.getHistory(asked, ColumnLabelHistoryService.DEFAULT_LIMIT))
                    .extracting(ColumnLabelHistoryDto::getAction)
                    .containsExactly("DEACTIVATED", "REJECTED");
        }
    }

    private List<ColumnLabelHistory> history() {
        return historyRepository.findByUniverseId(universeId).stream()
                .sorted(Comparator.comparing(ColumnLabelHistory::getColumnLabelHistoryId))
                .toList();
    }

    /** LLM 이 짓던 때 자동으로 언 행 — 사람이 정한 적이 없다. */
    private ColumnLabel frozenRow(String label) {
        return row(universeId, ALIAS, label);
    }

    private ColumnLabel row(Long universe, String column, String label) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName(column).label(label).displayType("integer").universeId(universe)
                .status(PromptStatus.ACTIVE).reviewedBy(ColumnLabel.AUTO_GATE_REVIEWER).build());
    }
}
