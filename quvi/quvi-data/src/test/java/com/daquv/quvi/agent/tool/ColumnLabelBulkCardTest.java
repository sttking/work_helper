package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.ColumnLabelHistory;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 의 일괄 승인·거절·비활성은 운영자가 카드를 누르기 전에는 아무 행도 이력도 쓰지 않고, 누르면 카드에 보인
 *          호출자 Universe 의 행만 바꾸며, 이력은 누른 사람 이름으로 남는다. 요청 스레드의 로그인 사용자가 없는 agent 경로에서도 그렇다.
 *          잠그는 주장:
 *            (1) 첫 호출은 바뀔 행(열·문구·지금 상태 → 누르면 될 상태)만 돌려주고, 남의 Universe·없는 id·그 연산이 받지 않는 상태의
 *                행은 빼고 까닭과 함께 leftOut 과 message 에 적는다. 카드는 바뀔 행의 id 만 싣는다.
 *            (2) agent 가 confirm=true 를 넘겨도 카드를 누른 호출이 아니면 쓰지 않는다.
 *            (3) 카드를 누르면 그 행만 바뀌고 이력의 actor 는 누른 사람이다. 남의 Universe 에는 이력도 없다.
 *                누를 때 바뀌지 않은 행과 id 는 결과가 까닭과 함께 하나씩 댄다.
 *            (4) 사람 없이 연 turn 에서는 confirm 이 있어도 쓰지 않는다.
 *
 * Rule: CL-I8, CL-I9, CL-I10
 */
class ColumnLabelBulkCardTest extends BaseIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private ColumnLabelHistoryRepository historyRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    private EditColumnLabelHandler handler;
    private Long mine;
    private Long theirs;
    private String operator;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        handler = new EditColumnLabelHandler(managementService, semanticLayerService, tableRepository,
                columnRepository, textStoreService);
        mine = universeRepository.save(Universe.builder().name("cl-bulk-card-mine").build()).getUniverseId();
        theirs = universeRepository.save(Universe.builder().name("cl-bulk-card-theirs").build()).getUniverseId();
        User user = userRepository.save(UserFixtures.createUser("cl-bulk-card-operator"));
        UserFixtures.grant(userRoleRepository, user.getUserId(), UserFixtures.OPERATOR_ROLES);
        user.assignUniverse(mine);
        userRepository.save(user);
        operator = user.getUserId();
    }

    @Test
    void thePreviewWritesNothingAndListsOnlyTheRowsThatChange() throws Exception {
        Long pending = label(mine, "cus_cnt", "2026년 고객수", PromptStatus.PENDING);
        Long active = label(mine, "bal_amt", "잔액", PromptStatus.ACTIVE);
        Long foreign = label(theirs, "cus_cnt", "고객수", PromptStatus.PENDING);

        JsonNode data = call(List.of(pending, active, foreign, 987654L), "APPROVE", null, false).get("data");

        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.get("changes")).hasSize(1);
        assertThat(data.at("/changes/0/target").asText()).isEqualTo("cus_cnt · 2026년 고객수");
        assertThat(data.at("/changes/0/from").asText()).isEqualTo("PENDING");
        assertThat(data.at("/changes/0/to").asText()).isEqualTo("ACTIVE");
        assertThat(data.at("/card/arguments/ids").toString()).isEqualTo("[" + pending + "]");
        assertThat(data.get("message").asText()).contains(String.valueOf(foreign)).contains("987654")
                .contains(active + " (ACTIVE)");
        assertThat(data.get("leftOut")).hasSize(3);
        assertThat(data.at("/leftOut/0/id").asLong()).isEqualTo(active);
        assertThat(data.at("/leftOut/0/target").asText()).isEqualTo("bal_amt · 잔액");
        assertThat(data.at("/leftOut/0/status").asText()).isEqualTo("ACTIVE");
        assertThat(data.at("/leftOut/1").toString()).as("another Universe's row says nothing but its id")
                .isEqualTo("{\"id\":" + foreign + "}");
        assertThat(status(pending)).isEqualTo(PromptStatus.PENDING);
        assertThat(historyRepository.findByUniverseId(mine)).isEmpty();
    }

    @Test
    void anAgentPassingConfirmIsStillOnlyAPreview() throws Exception {
        Long active = label(mine, "bal_amt", "강남지점 잔액", PromptStatus.ACTIVE);

        JsonNode res = call(List.of(active), "REJECT", true, false);

        assertThat(res.at("/data/confirmRequired").asBoolean()).isTrue();
        assertThat(status(active)).isEqualTo(PromptStatus.ACTIVE);
        assertThat(historyRepository.findByUniverseId(mine)).isEmpty();
    }

    @Test
    void pressingTheCardChangesOnlyTheCallersRowsUnderThePresser() throws Exception {
        Long active = label(mine, "bal_amt", "강남지점 잔액", PromptStatus.ACTIVE);
        Long foreign = label(theirs, "bal_amt", "잔액", PromptStatus.ACTIVE);

        JsonNode res = call(List.of(active, foreign), "REJECT", true, true);

        assertThat(res.get("success").asBoolean()).isTrue();
        assertThat(status(active)).isEqualTo(PromptStatus.REJECTED);
        assertThat(status(foreign)).isEqualTo(PromptStatus.ACTIVE);
        List<ColumnLabelHistory> lines = historyRepository.findByUniverseId(mine);
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).getActorId()).isEqualTo(operator);
        assertThat(lines.get(0).getStatusBefore()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(lines.get(0).getStatusAfter()).isEqualTo(PromptStatus.REJECTED);
        assertThat(historyRepository.findByUniverseId(theirs)).isEmpty();
    }

    @Test
    void theAppliedResultNamesEachRowItLeftAndWhy() throws Exception {
        Long active = label(mine, "bal_amt", "강남지점 잔액", PromptStatus.ACTIVE);
        Long takenDown = label(mine, "cus_cnt", "고객수", PromptStatus.DEACTIVE);
        Long foreign = label(theirs, "bal_amt", "남의 잔액", PromptStatus.ACTIVE);

        String message = call(List.of(active, takenDown, foreign), "REJECT", true, true).at("/data/message").asText();

        assertThat(message).startsWith("1 label(s) rejected")
                .contains(takenDown + " (DEACTIVE) 'cus_cnt · 고객수'")
                .contains("Ids [" + foreign + "] are not Column Label rows of this Universe")
                .doesNotContain("남의 잔액");
    }

    @Test
    void withNobodyPresentNothingIsWrittenEvenWhenConfirmed() throws Exception {
        Long active = label(mine, "bal_amt", "강남지점 잔액", PromptStatus.ACTIVE);

        AgentState state = state(true);
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        JsonNode res = MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel",
                args(List.of(active), "DEACTIVATE", true))));

        assertThat(res.at("/error/code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(status(active)).isEqualTo(PromptStatus.ACTIVE);
        assertThat(historyRepository.findByUniverseId(mine)).isEmpty();
    }

    private JsonNode call(List<Long> ids, String action, Boolean confirm, boolean pressed) throws Exception {
        return MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state(pressed), "EditColumnLabel", args(ids, action, confirm))));
    }

    private AgentState state(boolean pressed) {
        AgentState state = new AgentState();
        state.setWorkflowId(TestConstants.WORKFLOW_ID);
        state.setNodeId(TestConstants.NODE_ID);
        state.setUserId(operator);
        state.setVersionId(1L);
        state.setConfirmCardApply(pressed);
        return state;
    }

    private static Map<String, Object> args(List<Long> ids, String action, Boolean confirm) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ids", ids);
        args.put("action", action);
        if (confirm != null) args.put("confirm", confirm);
        return args;
    }

    private Long label(Long universeId, String column, String label, PromptStatus status) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName(column).label(label).displayType("integer")
                .universeId(universeId).status(status).reviewedBy(ColumnLabel.AUTO_GATE_REVIEWER).build()).getId();
    }

    private PromptStatus status(Long id) {
        return columnLabelRepository.findById(id).orElseThrow().getStatus();
    }
}
