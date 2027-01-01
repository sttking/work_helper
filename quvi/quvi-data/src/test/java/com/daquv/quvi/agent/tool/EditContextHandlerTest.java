package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — the agent's editContext tool handler contract
 * (type-specific description semantics, backward compat, only memory/skill names change).
 *
 * Rule: ACC-C4, ACC-C5, CTX-I9, CTX-C15, MSF-C14, MSF-C12, SG-I2, UX-A7
 */
@ExtendWith(MockitoExtension.class)
class EditContextHandlerTest {

    @Mock private PromptMainRepository promptMainRepository;
    @Mock private PromptManagementService promptManagementService;
    @Mock private PromptContentHelper promptContentHelper;
    @Mock private ToolMainRepository toolMainRepository;
    @Mock private ToolManagementService toolManagementService;
    @Mock private ResponseFormatMainRepository responseFormatMainRepository;
    @Mock private ResponseFormatManagementService responseFormatManagementService;
    @Mock private AgentCustomContextService agentCustomContextService;

    /** 표준 도구는 제품 소유라 고칠 수 없다 — 편집 규약은 운영자가 만든 도구로 본다. */
    private static final String OPERATOR_TOOL = "ZzOperatorMadeTool";

    private EditContextHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditContextHandler(
                promptMainRepository, promptManagementService, promptContentHelper,
                toolMainRepository, toolManagementService,
                responseFormatMainRepository, responseFormatManagementService,
                agentCustomContextService, new SeedOwnership());
        state = new AgentState();
        state.setActingUserId("kim");
    }

    @Test
    void canHandle_editContext_true() {
        assertThat(handler.canHandle("editContext")).isTrue();
    }

    @Test
    void operatorTool_isEdited() throws Exception {
        ToolMain branchRow = ToolMain.builder().id(50L).versionId(100L).toolName(OPERATOR_TOOL).build();
        state.setVersionId(100L);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(100L, OPERATOR_TOOL, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(branchRow));

        // When
        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", OPERATOR_TOOL, "content", "{\"new\":true}")));

        // Then
        assertThat(result).contains("\"success\":true");
        verify(toolManagementService).updateTool(eq(50L), any(), eq(100L));
    }

    /** 세션에 Branch 가 없으면 인자가 틀려 있어도 전제 조건 부족이 먼저 답한다. */
    @Test
    void withoutBranch_preconditionIsReportedBeforeArguments() throws Exception {
        state.setVersionId(null);

        String result = whenSuccess("editContext", handler.execute(state, "editContext", Map.of("type", "bogus")));

        assertThat(result).contains("PRECONDITION_NOT_MET").doesNotContain("INVALID_ARGUMENT");
    }

    /**
     * Purpose: incident — 아무 필드도 안 실린 요청이 예외 없이 지나가 "수정을 완료했습니다" 로 응답됐다.
     * 인자 record 의 unknown-ignore 가 모델이 보낸 값을 조용히 버리면 같은 침묵이 재현된다 — 그래서
     * 빈 수정은 거절이다.
     */
    @Test
    void editTool_withNothingToChange_failsInsteadOfReportingSuccess() throws Exception {
        state.setVersionId(100L);

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", OPERATOR_TOOL)));

        assertThat(result).contains("NO_OP_EDIT");
        verify(toolManagementService, never()).updateTool(any(), any(), any());
    }

    /**
     * 저장본과 같은 제출은 아무것도 쓰지 않고 NO_OP_EDIT 로 거부하며 지금 값을 돌려준다 — 성공이라 답하면 agent 는
     * 진척이 없는 줄 모르고 같은 본문을 되풀이해 낸다.
     */
    @Test
    void sameValuesAsStored_areRejectedAsNoOp_withoutWriting_andEchoTheStoredValues() throws Exception {
        state.setVersionId(100L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(PromptMain.builder().id(7L).versionId(100L).promptName("sql_agent")
                        .description("operator - sql").build()));
        when(promptContentHelper.read(7L)).thenReturn("집계는 월 단위로 한다.");
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(100L, OPERATOR_TOOL, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(ToolMain.builder().id(50L).versionId(100L).toolName(OPERATOR_TOOL)
                        .description("Finds the month.").parameters("{\"type\":\"object\"}").build()));
        when(responseFormatMainRepository.findByVersionIdAndFormatNameAndStatus(
                100L, "ZzOperatorMadeFormat", PromptStatus.ACTIVE))
                .thenReturn(Optional.of(ResponseFormatMain.builder().id(60L).versionId(100L)
                        .formatName("ZzOperatorMadeFormat").schema("{\"type\":\"string\"}").build()));
        when(agentCustomContextService.list(100L))
                .thenReturn(List.of(skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.")));

        String prompt = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "prompt", "name", "sql_agent", "content", "집계는 월 단위로 한다.")));
        String tool = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", OPERATOR_TOOL, "description", "Finds the month.",
                        "content", "{\"type\":\"object\"}")));
        String toolDescriptionOnly = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", OPERATOR_TOOL, "description", "Finds the month.")));
        String format = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "responseFormat", "name", "ZzOperatorMadeFormat",
                        "content", "{\"type\":\"string\"}")));
        String custom = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "skill", "name", "합계행", "content", "합계 행을 붙여줘.",
                        "description", "합계가 필요한 질문일 때", "newName", "합계행")));

        assertThat(List.of(prompt, tool, toolDescriptionOnly, format, custom))
                .allSatisfy(result -> assertThat(result).startsWith("{\"success\":false")
                        .contains("NO_OP_EDIT").contains("current name"));
        assertThat(prompt).contains("집계는 월 단위로 한다.");
        assertThat(tool).contains("Finds the month.");
        assertThat(format).contains("ZzOperatorMadeFormat");
        assertThat(custom).contains("합계 행을 붙여줘.").contains("합계가 필요한 질문일 때");
        verify(promptManagementService, never()).updatePrompt(any(), any(), any());
        verify(toolManagementService, never()).updateTool(any(), any(), any());
        verify(responseFormatManagementService, never()).updateResponseFormat(any(), any(), any());
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any());
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any(), any());
    }

    /** 저장본과 다른 prompt 본문은 쓴다. */
    @Test
    void promptWithChangedContent_isWritten() throws Exception {
        state.setVersionId(100L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(PromptMain.builder().id(7L).versionId(100L).promptName("sql_agent")
                        .description("operator - sql").build()));
        when(promptContentHelper.read(7L)).thenReturn("집계는 월 단위로 한다.");

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "prompt", "name", "sql_agent", "content", "집계는 분기 단위로 한다.")));

        assertThat(result).contains("\"success\":true");
        verify(promptManagementService).updatePrompt(eq(7L), any(), eq(100L));
    }

    /**
     * 도구에는 agentTypes 가 없다 — 어느 node 가 쓰는가는 Agent 화면의 배선 편집이
     * 정한다. 배포된 도구 행의 옛 스키마가 이 인자를 계속 광고하므로, 조용히 버리는 대신 어디서 고치는지
     * 답하며 거절한다. 빈 배열도 값이다 — "값 없음" 으로 접으면 그 호출이 NO_OP 로 엉뚱하게 답한다.
     */
    @Test
    void editTool_pipelineTypes_isRefusedAndPointsAtTheAgentScreen() throws Exception {
        state.setVersionId(100L);

        for (List<String> sent : List.of(List.of("BOT"), List.<String>of())) {
            String result = whenSuccess("editContext", handler.execute(state, "editContext",
                    Map.of("type", "tool", "name", OPERATOR_TOOL, "pipelineTypes", sent)));

            assertThat(result).contains("INVALID_ARGUMENT");
            assertThat(result).contains("agentNodes").contains("Agent screen").contains("Tools card");
            assertThat(result).doesNotContain("NO_OP_EDIT");
        }
        verify(toolManagementService, never()).updateTool(any(), any(), any());
    }

    /**
     * prompt·응답 형식의 pipeline 태그는 Agent 화면의 그 목록에서 고친다 — 거절이 도구처럼 node 의 Tools card 로
     * 보내면 운영자는 태그가 없는 곳을 찾는다.
     */
    @Test
    void editPrompt_pipelineTypes_isRefusedAndPointsAtThePromptList() throws Exception {
        state.setVersionId(100L);

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "prompt", "name", "sql_agent", "content", "x",
                        "pipelineTypes", List.of("NL2SQL"))));

        assertThat(result).contains("INVALID_ARGUMENT");
        assertThat(result).contains("agentTags").contains("Agent screen").contains("All prompts")
                .doesNotContain("Tools card");
        verify(promptManagementService, never()).updatePrompt(any(), any(), any());
    }

    @Test
    void editResponseFormat_pipelineTypes_isRefusedAndPointsAtTheResponseFormatList() throws Exception {
        state.setVersionId(100L);

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "responseFormat", "name", "ZzOperatorMadeFormat", "content", "{}",
                        "pipelineTypes", List.of("NL2SQL"))));

        assertThat(result).contains("INVALID_ARGUMENT");
        assertThat(result).contains("Agent screen").contains("Response formats tab")
                .doesNotContain("Tools card");
        verify(responseFormatManagementService, never()).updateResponseFormat(any(), any(), any());
    }

    /**
     * Purpose: invariant — 제품 소유 행(표준 도구·응답 형식, description 이 seed 로 시작하는 prompt)은 고칠 수
     * 없다. 고쳐도 다음 기동이 되돌리므로 성공이라 답하면 거짓이 된다. 읽기를 시키기 전에 돌려보내고, 배포만의
     * 지시를 둘 자리를 알린다.
     */
    @Test
    void productOwnedContext_isRefusedBeforeTheReadGate() throws Exception {
        state.setVersionId(100L);

        String tool = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", "addExpression", "description", "x")));
        String format = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "responseFormat", "name", "metadata_label", "content", "{}")));
        String prompt = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "prompt", "name", "sql_agent", "description", "seed - system", "content", "x")));

        assertThat(List.of(tool, format, prompt)).allSatisfy(result -> {
            assertThat(result).contains("INVALID_ARGUMENT").contains("product-owned").contains("custom memory");
            assertThat(result).doesNotContain("PRECONDITION_NOT_MET");
        });
        verify(toolManagementService, never()).updateTool(any(), any(), any());
        verify(promptManagementService, never()).updatePrompt(any(), any(), any());
    }

    /** prompt 하나뿐이라 description 을 안 넘긴 호출도 그 행이 제품 소유면 거절한다. */
    @Test
    void productOwnedPrompt_foundWithoutDescription_isRefused() throws Exception {
        state.setVersionId(100L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "respondent", PromptStatus.ACTIVE))
                .thenReturn(List.of(PromptMain.builder().id(7L).versionId(100L).promptName("respondent")
                        .description("seed").build()));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "prompt", "name", "respondent", "content", "x")));

        assertThat(result).contains("product-owned");
        verify(promptManagementService, never()).updatePrompt(any(), any(), any());
    }

    /** 표준값이 모르는 도구는 견줄 정본이 없다 — 운영자가 만든 도구의 스키마까지 막으면 안 된다. */
    @Test
    void editTool_contentOfAToolTheSeedDoesNotKnow_isNotSecondGuessed() throws Exception {
        ToolMain row = ToolMain.builder().id(51L).versionId(100L).toolName("ZzOperatorMadeTool").build();
        state.setVersionId(100L);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(
                100L, "ZzOperatorMadeTool", PromptStatus.ACTIVE)).thenReturn(Optional.of(row));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", "ZzOperatorMadeTool", "content",
                        "{\"type\":\"object\",\"properties\":{\"whatever\":{\"type\":\"string\"}}}")));

        assertThat(result).contains("\"success\":true");
    }

    /** 넘기지 않은 쪽은 지금 값이 유지된다 — 본문만 넘기면 적용 조건은 그대로 다시 쓰인다. */
    @Test
    void custom_editsBodyOnly_andPreservesTriggerCondition() throws Exception {
        AgentCustomContext rule = skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.");
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(rule));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "skill", "name", "합계행", "content", "합계 행을 맨 아래에 붙여줘.")));

        assertThat(result).contains("\"success\":true");
        verify(agentCustomContextService).updateContentTrusted(
                eq(7L), eq("합계 행을 맨 아래에 붙여줘."), eq("합계가 필요한 질문일 때"));
    }

    /** skill 의 적용 조건만 고치면 본문은 지금 값 그대로다. */
    @Test
    void custom_editsTriggerConditionOnly_andPreservesBody() throws Exception {
        AgentCustomContext rule = skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.");
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(rule));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "skill", "name", "합계행", "description", "합계·소계를 묻는 질문일 때")));

        assertThat(result).contains("\"success\":true").contains("trigger condition");
        verify(agentCustomContextService).updateContentTrusted(
                eq(7L), eq("합계 행을 붙여줘."), eq("합계·소계를 묻는 질문일 때"));
    }

    /** memory 에는 적용 조건이 없다 — 조용히 버리면 "고쳤다는데 그대로" 다. */
    @Test
    void custom_memoryWithDescription_isRefused() throws Exception {
        AgentCustomContext memory = AgentCustomContext.builder()
                .id(7L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.MEMORY)
                .title("숫자 표기")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(memory));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "memory", "name", "숫자 표기", "description", "항상")));

        assertThat(result).contains("INVALID_ARGUMENT");
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any());
    }

    /**
     * 실릴 자리(agentTypes·nodes)는 만든 뒤에는 그 항목을 쓰는 화면이 고친다 — 이 도구는 고치지 않고, 조용히 버리지도
     * 않는다(버리면 "고쳤다는데 그대로" 가 된다). 거절은 그 항목을 쓰는 화면을 가리킨다: 다른 화면은 그 항목을 거절하거나
     * 보이지 않는다.
     */
    @Test
    void custom_nodes_isRefusedAndPointsAtTheAgentScreen() throws Exception {
        AgentCustomContext memory = AgentCustomContext.builder()
                .id(8L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title("테이블 고르기")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        memory.setAgentTypes(Set.of(AgentType.NL2SQL));
        memory.setNodes(Set.of(NodeType.SCHEMA_LINKING));
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(memory));

        String result = whenSuccess("editContext", handler.execute(state, "editContext", Map.of(
                "type", "memory", "name", "테이블 고르기", "content", "x", "nodes", List.of("schemaLinking"))));

        assertThat(result).contains("INVALID_ARGUMENT").contains("Agent screen").contains("Branch")
                .doesNotContain("Semantic Context").doesNotContain("main included");
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any());
    }

    @Test
    void custom_nodes_onSemanticContext_pointsAtTheSemanticContextTab() throws Exception {
        AgentCustomContext skill = AgentCustomContext.builder()
                .id(9L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL).title("매출 집계").description("매출을 물을 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        skill.setAgentTypes(Set.of(AgentType.NL2SQL));
        skill.setNodes(Set.of(NodeType.SQL_AGENT));
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(skill));

        String result = whenSuccess("editContext", handler.execute(state, "editContext", Map.of(
                "type", "skill", "name", "매출 집계", "pipelineTypes", List.of("NL2SQL"))));

        assertThat(result).contains("INVALID_ARGUMENT").contains("Semantic Context tab")
                .doesNotContain("Agent screen");
    }

    /** 고칠 값이 없으면 거부한다. */
    @Test
    void custom_withNothingToChange_returnsNoOp() throws Exception {
        AgentCustomContext rule = AgentCustomContext.builder()
                .id(7L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.MEMORY)
                .title("숫자 표기")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(rule));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "memory", "name", "숫자 표기")));

        assertThat(result).contains("NO_OP_EDIT");
    }

    /** 이름만 바꾸는 호출도 고칠 값이다 — 본문·적용 조건은 지금 값 그대로 다시 쓰인다. */
    @Test
    void custom_renameOnly_keepsBodyAndTriggerCondition() throws Exception {
        AgentCustomContext rule = skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.");
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(rule));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "skill", "name", "합계행", "newName", "합계·소계 행")));

        assertThat(result).contains("\"success\":true").contains("합계·소계 행");
        verify(agentCustomContextService).updateContentTrusted(
                eq(7L), eq("합계·소계 행"), eq("합계 행을 붙여줘."), eq("합계가 필요한 질문일 때"));
    }

    /**
     * 지금 이름과 같은 newName 만 실린 호출도 no-op 이고 저장본을 echo 한다 — "newName 을 넘기라" 고만 답하면 agent 는
     * 방금 넘긴 이름을 다시 넘긴다.
     */
    @Test
    void custom_renameToCurrentName_isNoOp_andEchoesTheStoredItem() throws Exception {
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L))
                .thenReturn(List.of(skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.")));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "skill", "name", "합계행", "newName", "합계행")));

        assertThat(result).startsWith("{\"success\":false").contains("NO_OP_EDIT").contains("current name")
                .contains("합계 행을 붙여줘.").contains("합계가 필요한 질문일 때").doesNotContain("Nothing to change");
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any());
        verify(agentCustomContextService, never()).updateContentTrusted(any(), any(), any(), any());
    }

    /** prompt·tool·responseFormat 은 node 배선이 이름으로 가리킨다 — 읽기를 시키기 전에 돌려보낸다. */
    @Test
    void newNameOnNonCustomType_isRefused() throws Exception {
        state.setVersionId(100L);
        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "tool", "name", OPERATOR_TOOL, "newName", "Renamed", "content", "{}")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("newName");
        verify(toolManagementService, never()).updateTool(any(), any(), any());
    }

    /** service 의 업무 거절(쓰기 게이트·상한)은 agent 가 고칠 수 있는 거절이고, 그 밖의 예외만 서버 오류다. */
    @Test
    void serviceRejection_isInvalidArgument_andAnythingElseIsLeftToTheDispatcher() throws Exception {
        ToolMain branchRow = ToolMain.builder().id(50L).versionId(100L).toolName(OPERATOR_TOOL).build();
        state.setVersionId(100L);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(100L, OPERATOR_TOOL, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(branchRow));
        Map<String, Object> edit = Map.of("type", "tool", "name", OPERATOR_TOOL, "content", "{\"new\":true}");

        when(toolManagementService.updateTool(eq(50L), any(), eq(100L)))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "Pull Request 가 열린 Branch"));
        assertThat(whenSuccess("editContext", handler.execute(state, "editContext", edit)))
                .contains("INVALID_ARGUMENT").contains("Pull Request 가 열린 Branch");

        when(toolManagementService.updateTool(eq(50L), any(), eq(100L))).thenThrow(new IllegalStateException("boom"));
        assertThatThrownBy(() -> handler.execute(state, "editContext", edit)).hasMessage("boom");
    }

    @Test
    void custom_serviceRejection_isInvalidArgument_andAnythingElseIsLeftToTheDispatcher() throws Exception {
        AgentCustomContext rule = skill("합계가 필요한 질문일 때", "합계 행을 붙여줘.");
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(rule));
        Map<String, Object> edit = Map.of("type", "skill", "name", "합계행", "content", "합계 행을 맨 아래에 붙여줘.");

        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "내용이 너무 깁니다"))
                .when(agentCustomContextService).updateContentTrusted(eq(7L), any(), any());
        assertThat(whenSuccess("editContext", handler.execute(state, "editContext", edit))).contains("INVALID_ARGUMENT").contains("너무 깁니다");

        doThrow(new IllegalStateException("boom"))
                .when(agentCustomContextService).updateContentTrusted(eq(7L), any(), any());
        assertThatThrownBy(() -> handler.execute(state, "editContext", edit)).hasMessage("boom");
    }

    private static AgentCustomContext skill(String condition, String body) {
        AgentCustomContext rule = AgentCustomContext.builder()
                .id(7L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.SKILL)
                .title("합계행").description(condition)
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        rule.setBody(body);
        return rule;
    }

    @Test
    void responseFormat_descriptionProvided_returnsError() throws Exception {
        // Given — description check comes after read-before-edit, so mark as read first
        state.setVersionId(100L);

        // When
        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "responseFormat", "name", "analyze_failure",
                        "description", "should fail", "content", "{}")));

        // Then — RF description is meaningless (not sent to LLM), so error
        assertThat(result).contains("INVALID_ARGUMENT");
        assertThat(result).contains("description is only editable for type=tool");
    }

    /**
     * {@code skill} 로 읽고 {@code memory} 로 편집하는 교차 조합이 통과한다 — 게이트가 묻는 것은 그 항목을 읽었는가이고
     * kind 는 식별 축이 아니다.
     */
    @Test
    void readUnderOneKind_thenEditUnderAnother_passesTheGate() throws Exception {
        AgentCustomContext item = AgentCustomContext.builder()
                .id(7L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.MEMORY)
                .title("숫자 표기")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        state.setVersionId(100L);
        when(agentCustomContextService.list(100L)).thenReturn(List.of(item));

        String result = whenSuccess("editContext", handler.execute(state, "editContext",
                Map.of("type", "memory", "name", "숫자 표기", "content", "숫자는 천 단위로 끊어줘.")));

        assertThat(result).contains("\"success\":true");
    }
}
