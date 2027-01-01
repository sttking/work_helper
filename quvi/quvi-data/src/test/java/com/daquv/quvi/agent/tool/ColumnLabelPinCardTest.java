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
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 의 Column Label 지정 카드는 누르면 바뀌는 행을 그대로 보인다. 운영자가 앞서 세운 ACTIVE 행이
 *          있으면 지정은 그 행의 문구를 고쳐 쓰므로, 카드는 그 행을 새 라벨에 밀려 남는 행이 아니라 지금 문구 → 새 문구로
 *          바뀌는 행으로 보이고, 밀리는 행에는 남는 agent 행만 둔다. 운영자 행이 없으면 고쳐 쓰이는 행은 없다.
 *          저장소 행이 없는 열도 지정할 수 있다 — 첫 행의 Display Type 은 카드가 보인 것이고, 주지 않으면 짐작하지 않고 묻는다.
 *
 * Rule: CL-I8, CL-I13
 */
class ColumnLabelPinCardTest extends BaseIntegrationTest {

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
        universeId = universeRepository.save(Universe.builder().name("cl-pin-card").build()).getUniverseId();
        User user = userRepository.save(UserFixtures.createUser("cl-pin-card-operator"));
        UserFixtures.grant(userRoleRepository, user.getUserId(), UserFixtures.OPERATOR_ROLES);
        user.assignUniverse(universeId);
        userRepository.save(user);
        operator = user.getUserId();
    }

    @Test
    void theOperatorsEarlierRowIsShownAsRewordedAndThatIsWhatApplyingDoes() throws Exception {
        Long earlier = label("cus_cnt", "고객 수", "operator-0");
        Long agent = label("cus_cnt", "2026년 고객수", ColumnLabel.AUTO_GATE_REVIEWER);

        JsonNode data = call("cus_cnt", "고객수", false).get("data");

        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.get("changes")).hasSize(1);
        assertThat(data.at("/changes/0/from").asText()).isEqualTo("고객 수");
        assertThat(data.at("/changes/0/to").asText()).isEqualTo("고객수");
        assertThat(data.at("/impact/columnLabels")).hasSize(1);
        assertThat(data.at("/impact/columnLabels/0/id").asLong()).isEqualTo(agent);
        assertThat(columnLabelRepository.findById(earlier).orElseThrow().getLabel()).isEqualTo("고객 수");

        call("cus_cnt", "고객수", true);

        assertThat(columnLabelRepository.findById(earlier).orElseThrow().getLabel()).isEqualTo("고객수");
        ColumnLabel aside = columnLabelRepository.findById(agent).orElseThrow();
        assertThat(aside.getLabel()).isEqualTo("2026년 고객수");
        assertThat(aside.getStatus()).isEqualTo(PromptStatus.ACTIVE);
    }

    @Test
    void withNoOperatorRowNothingIsShownAsReworded() throws Exception {
        Long agent = label("cus_cnt", "2026년 고객수", ColumnLabel.AUTO_GATE_REVIEWER);

        JsonNode data = call("cus_cnt", "고객수", false).get("data");

        assertThat(data.get("changes")).singleElement().satisfies(row -> {
            assertThat(row.has("from")).isFalse();
            assertThat(row.path("to").asText()).isEqualTo("고객수");
        });
        assertThat(data.at("/impact/columnLabels/0/id").asLong()).isEqualTo(agent);
    }

    @Test
    void aColumnWithNoStoreRowGetsItsFirstRowAsTheCardShowedIt() throws Exception {
        JsonNode untyped = execute(Map.of("column", "tot_amt", "label", "총매출"), false);
        assertThat(untyped.at("/error/code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(untyped.at("/error/message").asText()).contains("displayType");

        JsonNode data = execute(Map.of("column", "tot_amt", "label", "총매출", "displayType", "number"), false)
                .get("data");

        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.at("/changes/1/target").asText()).isEqualTo("displayType");
        assertThat(data.at("/changes/1/shown/rawTo").asText(data.at("/changes/1/to").asText())).isEqualTo("number");
        assertThat(rowsOf("tot_amt")).isEmpty();

        Map<String, Object> pressed = new LinkedHashMap<>(MAPPER.convertValue(data.at("/card/arguments"),
                new TypeReference<Map<String, Object>>() {}));
        pressed.put("confirm", true);
        execute(pressed, true);

        assertThat(rowsOf("tot_amt")).singleElement().satisfies(row -> {
            assertThat(row.getLabel()).isEqualTo("총매출");
            assertThat(row.getDisplayType()).isEqualTo("number");
            assertThat(row.getStatus()).isEqualTo(PromptStatus.ACTIVE);
            assertThat(row.getReviewedBy()).isEqualTo(operator);
        });
    }

    private List<ColumnLabel> rowsOf(String column) {
        return columnLabelRepository.findByLowerColumnNameInAndUniverseId(List.of(column), universeId);
    }

    private JsonNode call(String column, String newLabel, boolean pressed) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("column", column);
        args.put("label", newLabel);
        if (pressed) args.put("confirm", true);
        return execute(args, pressed);
    }

    private JsonNode execute(Map<String, Object> args, boolean pressed) throws Exception {
        AgentState state = new AgentState();
        state.setWorkflowId(TestConstants.WORKFLOW_ID);
        state.setNodeId(TestConstants.NODE_ID);
        state.setUserId(operator);
        state.setVersionId(1L);
        state.setConfirmCardApply(pressed);
        return MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", args)));
    }

    private Long label(String column, String label, String reviewedBy) {
        return columnLabelRepository.save(ColumnLabel.builder()
                .columnName(column).label(label).displayType("integer")
                .universeId(universeId).status(PromptStatus.ACTIVE).reviewedBy(reviewedBy).build()).getId();
    }
}
