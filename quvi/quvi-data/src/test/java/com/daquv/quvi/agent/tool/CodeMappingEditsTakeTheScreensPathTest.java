package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — agent 의 Code Mapping 편집 도구는 Code Mappings 화면이 부르는 같은 service 로 이 대화의 Branch 에만
 * 쓴다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>정의를 만들고 고치고 지우는 것과 직접 입력 값을 더하고 빼는 것은 그 대화의 Version 에만 남고 main 은 그대로다.</li>
 *   <li>active main 과 PR 이 열린 Branch 에서는 화면의 쓰기처럼 거절되고 아무것도 쓰이지 않는다.</li>
 *   <li>도구로 쓴 수집 쿼리의 Operator 는 대화하는 사람이다.</li>
 *   <li>수집 쿼리를 그대로 두고도 대화하는 사람이 Operator 를 맡을 수 있다 — 말하지 않은 수정은 Operator 를 남긴다.</li>
 *   <li>수집 값은 지우지 못한다 — 직접 입력 값이 아닌 것이 하나라도 있으면 아무것도 지우지 않는다.</li>
 *   <li>직접 입력 값 하나를 고치는 것은 한 번의 수정이다 — 고친 값만 남고, 직접 입력 값이 아닌 것을 고치려 하면 아무것도 바뀌지 않는다.</li>
 *   <li>일정을 단 정의를 저장하면 그 일정이 다음에 돌 시각이 결과에 온다.</li>
 * </ul>
 *
 * Rule: CM-C16, CM-C7
 */
@DisplayName("agent 의 Code Mapping 편집 — 화면과 같은 길로 대화의 Branch 에")
class CodeMappingEditsTakeTheScreensPathTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String HINT = "bank_cd";
    private static final String PERSON = "cm-bot-user";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private CodeMappingCrudService crudService;
    @Autowired private CodeMappingService codeMappingService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private CodeMappingController controller;
    @Autowired private VersionWriteGuard writeGuard;
    @Autowired private SessionWorkspaceService workspace;

    private Long universeId;
    private Long mainId;
    private CodeMappingCardHandler handler;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long seed = branch();
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(seed).universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("bank").tableName("bank").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(seed).tableId(table.getTableId())
                .name("은행코드").column(HINT).type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        mainId = mergeService.merge("tester", seed).getVersionId();
        handler = new CodeMappingCardHandler(controller, writeGuard, workspace,
                new CodeMappingEdits(crudService, codeMappingService), null);
    }

    @Test
    @DisplayName("정의와 직접 입력 값의 쓰기는 대화의 Branch 에만 남는다")
    void writesLandOnTheConversationsBranchOnly() throws Exception {
        Long branch = branch();

        JsonNode added = data(call(branch, "addMapping", Map.of("columnHint", HINT,
                "description", "은행 코드", "collectionQuery", "SELECT name, code FROM bank",
                "schedule", "0 0 3 * * *")));
        assertThat(added.path("collectionOperator").asText()).isEqualTo(PERSON);
        assertThat(added.path("scheduleNextRuns")).as("저장이 cron 미리보기를 대신한다").hasSize(3);
        assertThat(added.has("warning")).isFalse();
        assertThat(data(call(branch, "addValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528"),
                        Map.of("name", "토스뱅크", "codeValue", "0092"))))).path("added")).hasSize(2);
        data(call(branch, "editMapping", Map.of("columnHint", HINT, "description", "은행")));
        data(call(branch, "deleteValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "토스뱅크")))));

        CodeMappingDto onBranch = only(branch);
        assertThat(onBranch.getDescription()).isEqualTo("은행");
        assertThat(manual(onBranch)).extracting(CodeValueDto::getName).containsExactly("카카오뱅크");
        assertThat(crudService.getMappings(PERSON, mainId)).isEmpty();

        data(call(branch, "deleteMapping", Map.of("columnHint", HINT)));
        assertThat(crudService.getMappings(PERSON, branch)).isEmpty();
    }

    @Test
    @DisplayName("active main 과 PR 이 열린 Branch 에서는 화면의 쓰기처럼 거절되고 아무것도 쓰이지 않는다")
    void mainAndAFrozenBranchRefuseLikeTheScreen() throws Exception {
        assertThat(ToolResponse.isError(call(mainId, "addMapping", Map.of("columnHint", HINT))))
                .isTrue();
        assertThat(crudService.getMappings(PERSON, mainId)).isEmpty();

        Long branch = branch();
        data(call(branch, "addMapping", Map.of("columnHint", HINT)));
        String entryKey = versionService.diffVersions(mainId, branch).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.CODE_MAPPING)
                .findFirst().orElseThrow().getEntryKey();
        versionService.openPullRequest(branch, "PR", "code mapping", List.of(entryKey));

        assertThat(ToolResponse.isError(call(branch, "addValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")))))).isTrue();
        assertThat(ToolResponse.isError(call(branch, "deleteMapping", Map.of("columnHint", HINT))))
                .isTrue();
        assertThat(manual(only(branch))).isEmpty();
    }

    @Test
    @DisplayName("직접 입력 값이 아닌 것이 하나라도 있으면 아무것도 지우지 않는다")
    void removingANameNotEnteredByHandRemovesNothing() throws Exception {
        Long branch = branch();
        data(call(branch, "addMapping", Map.of("columnHint", HINT)));
        data(call(branch, "addValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")))));

        String refused = call(branch, "deleteValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "카카오뱅크"), Map.of("name", "없는은행"))));

        assertThat(ToolResponse.isError(refused)).isTrue();
        assertThat(refused).contains("없는은행");
        assertThat(manual(only(branch))).extracting(CodeValueDto::getName).containsExactly("카카오뱅크");
    }

    @Test
    @DisplayName("직접 입력 값 하나를 그 자리에서 고치고, 직접 입력 값이 아닌 것은 고치지 않는다")
    void aValueEnteredByHandIsEditedInPlace() throws Exception {
        Long branch = branch();
        data(call(branch, "addMapping", Map.of("columnHint", HINT)));
        data(call(branch, "addValues", Map.of("columnHint", HINT,
                "values", List.of(Map.of("name", "카카오뱅크", "codeValue", "004528")))));

        JsonNode edited = data(call(branch, "editValue", Map.of("columnHint", HINT,
                "name", "카카오뱅크", "newCodeValue", "004529")));
        String refused = call(branch, "editValue", Map.of("columnHint", HINT,
                "name", "없는은행", "newCodeValue", "0001"));

        assertThat(edited.path("before").path("codeValue").asText()).isEqualTo("004528");
        assertThat(ToolResponse.isError(refused)).isTrue();
        assertThat(manual(only(branch))).extracting(CodeValueDto::getName, CodeValueDto::getCodeValue)
                .containsExactly(tuple("카카오뱅크", "004529"));
    }

    @Test
    @DisplayName("수집 쿼리를 그대로 두고 대화하는 사람이 Operator 를 맡는다")
    void anUnchangedCollectionQueryIsHandedToThePersonInTheConversation() throws Exception {
        String query = "SELECT name, code FROM bank";
        Long branch = branch();
        crudService.createMapping("cm-left-user", CodeMappingDto.builder().columnHint(HINT)
                .collectionQuery(query).build(), branch);

        data(call(branch, "editMapping", Map.of("columnHint", HINT, "description", "은행")));
        assertThat(only(branch).getCollectionOperatorUserId()).isEqualTo("cm-left-user");

        JsonNode taken = data(call(branch, "editMapping", Map.of("columnHint", HINT, "takeOperator", true)));
        assertThat(taken.path("collectionOperator").asText()).isEqualTo(PERSON);
        assertThat(only(branch).getCollectionOperatorUserId()).isEqualTo(PERSON);
        assertThat(only(branch).getCollectionQuery()).isEqualTo(query);

        assertThat(call(branch, "editMapping", Map.of("columnHint", HINT, "takeOperator", true)))
                .as("이미 맡은 사람이면 바뀌는 것이 없다").contains(ToolResponse.NO_OP_EDIT);
    }

    @Test
    @DisplayName("수집 쿼리가 없는 Code Mapping 에는 맡을 Operator 가 없어 거절한다")
    void takingTheOperatorWithoutACollectionQueryIsRefused() throws Exception {
        Long branch = branch();
        data(call(branch, "addMapping", Map.of("columnHint", HINT)));
        String before = only(branch).getCollectionOperatorUserId();

        String refused = call(branch, "editMapping", Map.of("columnHint", HINT, "takeOperator", true));

        assertThat(ToolResponse.isError(refused)).isTrue();
        assertThat(refused).contains("collection query");
        assertThat(only(branch).getCollectionOperatorUserId()).isEqualTo(before);
    }

    private String call(Long versionId, String op, Map<String, Object> arguments) throws Exception {
        Map<String, Object> withOp = new HashMap<>(arguments);
        withOp.put("op", op);
        return whenSuccess(ToolName.EDIT_CODE_MAPPINGS.wire(), handler.execute(state(versionId), ToolName.EDIT_CODE_MAPPINGS.wire(), withOp));
    }

    private static AgentState state(Long versionId) {
        AgentState state = new AgentState();
        state.setVersionId(versionId);
        state.setUserId(PERSON);
        state.agentContext().setActingUserId(PERSON);
        return state;
    }

    private static JsonNode data(String response) throws Exception {
        assertThat(ToolResponse.isError(response)).as(response).isFalse();
        return JsonMappers.DEFAULT.readTree(response).path("data");
    }

    private CodeMappingDto only(Long versionId) {
        List<CodeMappingDto> mappings = crudService.getMappings(PERSON, versionId);
        assertThat(mappings).hasSize(1);
        return mappings.get(0);
    }

    private List<CodeValueDto> manual(CodeMappingDto mapping) {
        return crudService.getValues(mapping.getId(), null, "manual");
    }

    private Long branch() {
        return versionService.createBranchForUniverse(universeId,
                "cm-bot-" + UUID.randomUUID().toString().substring(0, 8), "code mapping", "tester").getVersionId();
    }
}
