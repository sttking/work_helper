package com.daquv.quvi.service.suggestion;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.SuggestAddEvalCaseHandler;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.SemanticNamespace.Holder;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — <b>누가 남기든 같다: 새 항목을 더하자는 Suggestion 은 그 이름(Eval Case 는 질문)이 main 에 있거나 같은
 * 이름을 더하자는 것이 판정 대기 중이면 내용이 달라도 남지 않고, 고치기·지우기는 대기 중인 것과 도구·대상·인자가 모두 같을 때만
 * 남지 않는다.</b> Expression·Join·Semantic Context Skill 은 종류가 달라도 한 이름을 나눠 갖는다 — 더하는 편집이 그렇게 거절한다.
 * 판정이 끝난 것과는 견주지 않는다.
 *
 * Rule: SG-I20
 */
class NoSourceLeavesADuplicateSuggestionTest {

    private static final String QUESTION = "월별 주문 금액";

    private final List<Suggestion> queue = new ArrayList<>();
    private final NewItemIdentity newItemIdentity = mock(NewItemIdentity.class);
    private SettingService settings;
    private AgentSuggestionService service;

    @BeforeEach
    void setUp() {
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.listPending(eq(7L))).thenAnswer(inv -> queue.stream()
                .filter(s -> s.status() == Suggestion.Status.PENDING).toList());
        when(store.appendUnless(any(Suggestion.class), any())).thenAnswer(inv -> {
            Suggestion s = inv.getArgument(0);
            Consumer<List<Suggestion>> refuse = inv.getArgument(1);
            refuse.accept(store.listPending(s.universeId()));
            queue.add(s);
            return s;
        });
        settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(7L);
        service = new AgentSuggestionService(store, settings, mock(WorkflowRepository.class), newItemIdentity,
                mock(SemanticLayerService.class));
    }

    private Suggestion evalCase(Source source, String question, String goldSql) {
        Map<String, Object> values = Map.of("question", question, "goldSql", goldSql);
        return switch (source) {
            case PROSPECTOR -> service.suggestEvalCase(
                    new AgentSuggestionService.SuggestionTurn(Source.PROSPECTOR, 7L, "wf-p", "asker", List.of()), values,
                    "사용자가 조건을 정했다", null);
            case MCP -> service.suggestEvalCase(Source.MCP, "mcp-s", "op", null, null, values, "r", null);
            default -> service.suggestEvalCase(source, "wf-" + queue.size(), "asker", question, List.of(), values,
                    "사용자가 조건을 정했다", null);
        };
    }

    private Suggestion edit(Source source, String tool, Map<String, Object> args) {
        AgentSuggestionService.SuggestionTurn suggestionTurn = new AgentSuggestionService.SuggestionTurn(source, 7L, "wf-" + queue.size(),
                "asker", List.of());
        return service.suggestEdit(suggestionTurn, tool, args, "늘 그렇다", null);
    }

    @Test
    void anEvalCaseForAWaitingQuestionIsRefusedWhateverItsSourceOrGoldSql() {
        evalCase(Source.SQL_AGENT, QUESTION, "SELECT * FROM ORDERS");

        for (Source source : List.of(Source.SQL_AGENT, Source.PROSPECTOR, Source.MCP)) {
            assertThatThrownBy(() -> evalCase(source, QUESTION, "SELECT ORDER_AMT FROM ORDERS"))
                    .isInstanceOf(AgentSuggestionService.Refused.class)
                    .hasMessageContaining("same question");
        }
        assertThat(queue).hasSize(1);
    }

    @Test
    void anEvalCaseForAnotherQuestionIsLeft() {
        evalCase(Source.PROSPECTOR, QUESTION, "SELECT * FROM ORDERS");

        evalCase(Source.SQL_AGENT, "지역별 주문 금액", "SELECT * FROM ORDERS");

        assertThat(queue).hasSize(2);
    }

    @Test
    void aJudgedSuggestionForTheSameQuestionDoesNotBlock() {
        queue.add(new Suggestion(Source.PROSPECTOR, 0, 7L, "wf-0", "asker", AgentSuggestionService.EVAL_CASE_TOOL,
                Map.of("question", QUESTION, "goldSql", "SELECT 1"), QUESTION, "r", null, List.of(),
                Suggestion.Status.DISMISSED, "맞지 않음", "op", LocalDateTime.now(), null, LocalDateTime.now()));

        evalCase(Source.SQL_AGENT, QUESTION, "SELECT * FROM ORDERS");

        assertThat(queue).hasSize(2);
    }

    @Test
    void aNewItemAlreadyOnMainIsRefused() {
        when(newItemIdentity.takenOnMain(eq(7L), eq(AgentSuggestionService.EVAL_CASE_TOOL), any()))
                .thenReturn("Eval Case #3 already has this question — one question has one answer.");

        assertThatThrownBy(() -> evalCase(Source.SQL_AGENT, QUESTION, "SELECT * FROM ORDERS"))
                .isInstanceOf(AgentSuggestionService.Refused.class)
                .hasMessageContaining("Eval Case #3")
                .hasMessageContaining("Suggest an edit");
        assertThat(queue).isEmpty();
    }

    // main 에 없고 MCP 세션이 선 Branch 에만 있는 질문이다 — 다른 출처처럼 남는다.
    @Test
    void anEvalCaseOverMcpWhoseQuestionIsOnlyOnTheSessionsBranchIsLeft() throws Exception {
        when(newItemIdentity.takenOn(any(), eq(AgentSuggestionService.EVAL_CASE_TOOL), any()))
                .thenReturn("Eval Case #3 already has this question — one question has one answer.");
        AgentState mcp = new AgentState();
        mcp.setUserId("op");
        mcp.setVersionId(200L);
        mcp.setViaMcp(true);
        mcp.setMcpSessionId("s-1");
        SuggestAddEvalCaseHandler handler = new SuggestAddEvalCaseHandler(settings, newItemIdentity,
                mock(EvalCaseVersionService.class), service);

        Map<?, ?> r = JsonMappers.DEFAULT.readValue(whenSuccess(AgentSuggestionService.EVAL_CASE_TOOL, handler.execute(mcp, AgentSuggestionService.EVAL_CASE_TOOL,
                Map.of("question", QUESTION, "goldSql", "SELECT * FROM ORDERS", "reason", "r"))), Map.class);

        assertThat(r.get("success")).as("%s", r).isEqualTo(true);
        assertThat(queue).singleElement().extracting(Suggestion::source).isEqualTo(Source.MCP);
    }

    @Test
    void anExpressionNameAlreadyWaitingIsRefusedWhateverItsBody() {
        edit(Source.SQL_AGENT, "AddExpression", Map.of("name", "해지 계좌", "expr", "ACCT.STAT_CD = '02'"));

        assertThatThrownBy(() -> edit(Source.PROSPECTOR, "AddExpression",
                Map.of("name", "해지 계좌", "expr", "ACCT.STAT_CD IN ('02', '03')")))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        // Expression 이름은 대소문자를 가른다 — 더하는 도구가 둘을 다른 항목으로 받는다.
        edit(Source.PROSPECTOR, "AddExpression", Map.of("name", "Closed", "expr", "1 = 1"));
        edit(Source.PROSPECTOR, "AddExpression", Map.of("name", "closed", "expr", "1 = 1"));

        assertThat(queue).hasSize(3);
    }

    @Test
    void aMemoryNameIsTheSameItemWhateverItsCase() {
        edit(Source.SQL_AGENT, "AddContext", Map.of("type", "memory", "name", "Fiscal Year", "content", "4월 시작",
                "nodes", List.of("sqlAgent")));

        assertThatThrownBy(() -> edit(Source.PROSPECTOR, "AddContext", Map.of("type", "skill",
                "name", "fiscal year", "description", "회계연도를 물을 때", "content", "3월 마감",
                "nodes", List.of("sqlAgent"))))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        assertThat(queue).hasSize(1);
    }

    @Test
    void anExpressionJoinOrSemanticContextSkillNameWaitingUnderAnotherKindIsRefused() {
        edit(Source.SQL_AGENT, "AddExpression", Map.of("name", "해지 계좌", "expr", "ACCT.STAT_CD = '02'"));

        assertThatThrownBy(() -> edit(Source.PROSPECTOR, "AddJoin",
                Map.of("name", "해지 계좌", "expr", "JOIN ACCT ON 1 = 1")))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        assertThatThrownBy(() -> edit(Source.PROSPECTOR, "AddContext", Map.of("type", "skill", "name", "해지 계좌",
                "description", "해지를 물을 때", "content", "02 는 해지", "nodes", List.of("sqlAgent"))))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        // [[이름]] 인용의 대상이 아닌 것은 Semantic Layer 이름과 겹쳐도 더해진다.
        edit(Source.PROSPECTOR, "AddContext", Map.of("type", "memory", "name", "해지 계좌", "content", "02 는 해지",
                "nodes", List.of("sqlAgent")));
        assertThat(queue).hasSize(2);

        edit(Source.SQL_AGENT, "AddContext", Map.of("type", "skill", "name", "Closed", "description", "해지를 물을 때",
                "content", "02 는 해지", "nodes", List.of("sqlAgent")));
        assertThatThrownBy(() -> edit(Source.PROSPECTOR, "AddExpression", Map.of("name", "Closed", "expr", "1 = 1")))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        assertThat(queue).hasSize(3);
    }

    @Test
    void anExpressionOrSemanticContextSkillWhoseNameAnotherKindHoldsOnMainIsRefused() {
        SemanticNamespace namespace = mock(SemanticNamespace.class);
        when(namespace.holders(100L, "해지 계좌")).thenReturn(EnumSet.of(Holder.JOIN));
        when(namespace.holders(100L, "ACCT")).thenReturn(EnumSet.of(Holder.TABLE));
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(100L);
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findByUniverseIdAndBranchNameAndStatus(7L, LayerVersion.MAIN_BRANCH_NAME,
                LayerVersionStatus.ACTIVE)).thenReturn(Optional.of(main));
        NewItemIdentity identity = new NewItemIdentity(namespace, null, null, mock(PromptMainRepository.class),
                mock(AgentCustomContextService.class), versions);
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.appendUnless(any(Suggestion.class), any())).thenAnswer(inv -> {
            Consumer<List<Suggestion>> refuse = inv.getArgument(1);
            refuse.accept(List.of());
            return inv.getArgument(0);
        });
        AgentSuggestionService onMain = new AgentSuggestionService(store, mock(SettingService.class),
                mock(WorkflowRepository.class), identity, mock(SemanticLayerService.class));
        AgentSuggestionService.SuggestionTurn suggestionTurn = new AgentSuggestionService.SuggestionTurn(Source.PROSPECTOR, 7L, "wf-p",
                "asker", List.of());

        assertThatThrownBy(() -> onMain.suggestEdit(suggestionTurn, "AddExpression",
                Map.of("name", "해지 계좌", "expr", "1 = 1"), "r", null))
                .isInstanceOf(AgentSuggestionService.Refused.class)
                .hasMessageContaining("A Join named '해지 계좌'");
        assertThatThrownBy(() -> onMain.suggestEdit(suggestionTurn, "AddContext", Map.of("type", "skill", "name", "ACCT",
                "description", "계좌를 물을 때", "content", "c", "nodes", List.of("sqlAgent")), "r", null))
                .isInstanceOf(AgentSuggestionService.Refused.class)
                .hasMessageContaining("A table named 'ACCT'");
        onMain.suggestEdit(suggestionTurn, "AddContext", Map.of("type", "memory", "name", "ACCT", "content", "c",
                "nodes", List.of("sqlAgent")), "r", null);
    }

    @Test
    void anExactCopyOfAWaitingEditIsRefusedFromTheAnsweringAgentToo() {
        Map<String, Object> args = Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지");
        edit(Source.PROSPECTOR, "EditColumn", args);

        assertThatThrownBy(() -> service.suggestEdit("wf-9", "asker", "질문", List.of(), "EditColumn", args, "다시",
                null)).isInstanceOf(AgentSuggestionService.Refused.class);
        assertThat(queue).hasSize(1);
    }

    @Test
    void aDifferentEditOnTheSameTargetIsLeft() {
        edit(Source.PROSPECTOR, "EditColumn", Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지"));

        service.suggestEdit("wf-9", "asker", "질문", List.of(), "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지. 계좌 수에서는 뺀다."), "다시", null);

        assertThat(queue).hasSize(2);
        assertThat(queue.get(1).targetKey()).isEqualTo(queue.get(0).targetKey());
    }
}
