package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 의 열 하나 내리기·지정 카드를 누르면 카드가 보인 행만 바뀐다. 카드를 보인 뒤 ACTIVE 가 된 행은
 *          내리지 않고 그 행을 운영자에게 대며, 지정이 고쳐 쓸 운영자 행이 카드가 보인 것과 달라졌으면 아무것도 쓰지 않는다.
 *          카드가 보인 그대로면 보인 대로 쓴다.
 *
 * Rule: CL-I8
 */
class ColumnLabelCardAppliesShownRowsTest extends BaseIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private ColumnLabelManagementService managementService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ColumnLabelRepository columnLabelRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    private EditColumnLabelHandler handler;
    private Long universeId;
    private String operator;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        handler = new EditColumnLabelHandler(managementService, semanticLayerService, tableRepository,
                columnRepository, textStoreService);
        universeId = universeRepository.save(Universe.builder().name("cl-shown-rows").build()).getUniverseId();
        User user = userRepository.save(UserFixtures.createUser("cl-shown-rows-operator"));
        UserFixtures.grant(userRoleRepository, user.getUserId(), UserFixtures.OPERATOR_ROLES);
        user.assignUniverse(universeId);
        userRepository.save(user);
        operator = user.getUserId();
    }

    @Test
    void aTakeDownLeavesARowThatTurnedActiveAfterTheCardAndNamesIt() throws Exception {
        Long shown = label("bal_amt", "강남지점 잔액", ColumnLabel.AUTO_GATE_REVIEWER);
        JsonNode card = preview("bal_amt", null).at("/data/card");

        Long later = label("bal_amt", "잔액", "operator-0");
        JsonNode applied = apply(card);

        assertThat(applied.get("success").asBoolean()).isTrue();
        assertThat(status(shown)).isEqualTo(PromptStatus.REJECTED);
        assertThat(status(later)).isEqualTo(PromptStatus.ACTIVE);
        assertThat(applied.at("/data/message").asText()).contains(String.valueOf(later))
                .contains("after the card was shown");
    }

    @Test
    void aPinWritesNothingWhenTheRowItRewordsIsNotTheOneTheCardShowed() throws Exception {
        Long agent = label("cus_cnt", "2026년 고객수", ColumnLabel.AUTO_GATE_REVIEWER);
        JsonNode card = preview("cus_cnt", "고객수").at("/data/card");

        Long later = label("cus_cnt", "고객 수", "operator-0");
        long rowsBefore = columnLabelRepository.count();
        JsonNode applied = apply(card);

        assertThat(applied.at("/error/code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(applied.at("/error/message").asText()).contains("row " + later);
        assertThat(columnLabelRepository.findById(later).orElseThrow().getLabel()).isEqualTo("고객 수");
        assertThat(columnLabelRepository.findById(agent).orElseThrow().getLabel()).isEqualTo("2026년 고객수");
        assertThat(columnLabelRepository.count()).isEqualTo(rowsBefore);
    }

    @Test
    void aPinRewordsTheRowTheCardShowedWhenNothingChangedSince() throws Exception {
        Long earlier = label("cus_cnt", "고객 수", "operator-0");
        JsonNode card = preview("cus_cnt", "고객수").at("/data/card");

        JsonNode applied = apply(card);

        assertThat(applied.get("success").asBoolean()).isTrue();
        assertThat(columnLabelRepository.findById(earlier).orElseThrow().getLabel()).isEqualTo("고객수");
    }

    private JsonNode preview(String column, String newLabel) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("column", column);
        if (newLabel == null) {
            args.put("remove", true);
        } else {
            args.put("label", newLabel);
        }
        return MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state(false), "EditColumnLabel", args)));
    }

    // 확인 카드의 [적용] 처럼 카드가 실은 인자 그대로에 confirm 을 붙여 누른 사람으로 부른다.
    private JsonNode apply(JsonNode card) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>(
                MAPPER.convertValue(card.get("arguments"), new TypeReference<Map<String, Object>>() {}));
        args.put("confirm", true);
        return MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state(true), "EditColumnLabel", args)));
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

    private Long label(String column, String label, String reviewedBy) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName(column).label(label).displayType("integer")
                .universeId(universeId).status(PromptStatus.ACTIVE).reviewedBy(reviewedBy).build()).getId();
    }

    private PromptStatus status(Long id) {
        return columnLabelRepository.findById(id).orElseThrow().getStatus();
    }
}
