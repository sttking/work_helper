package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>여러 대화가 같은 때 EditIssues 로 질문(kind QUESTION)을 열어도 한 target 의 질문은 하나만 열리고, 답을 기다리는 질문은 상한을
 * 넘지 않는다.</b> 판정은 저장된 질문을 읽으므로 동시에 부른 대화끼리도 서로가 연 질문을 본다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 두 대화가 둘 다 판정을 지나는 일은 커밋된 저장본과 실제 행 락이 있어야 재현된다.
 *
 * Rule: SUR-I4 · SUR-I3
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class QuestionConcurrentConversationsTest extends BaseIntegrationTest {

    private static final int CONVERSATIONS = 6;
    private static final String OPERATOR = "survey-concurrent-operator";

    @Autowired private IssueService issueService;
    @Autowired private UniverseRepository universeRepository;

    private Long universeId;

    @BeforeEach
    void createUniverse() {
        universeId = universeRepository.save(Universe.builder().name("open-question-concurrent").build())
                .getUniverseId();
    }

    @AfterEach
    void removeUniverse() {
        issueService.deleteUniverse(universeId);
        universeRepository.deleteById(universeId);
    }

    @Test
    void 같은_target_을_동시에_물어도_하나만_열린다() throws Exception {
        EditIssuesHandler handler = handler(EditIssuesHandler.MAX_CAP);

        List<String> replies = together(i -> whenSuccess("EditIssues", handler.execute(state(i), "EditIssues", args("TXN.TXN_AMT"))));

        assertThat(replies.stream().filter(r -> !r.contains(ToolResponse.PRECONDITION_NOT_MET))).hasSize(1);
        assertThat(issueService.questionsOn(universeId, "TXN.TXN_AMT")).hasSize(1);
    }

    @Test
    void 다른_target_을_동시에_물어도_상한을_넘지_않는다() throws Exception {
        EditIssuesHandler handler = handler(2);

        together(i -> whenSuccess("EditIssues", handler.execute(state(i), "EditIssues", args("TXN.AMT_" + i))));

        assertThat(issueService.countOpenQuestions(universeId)).isEqualTo(2);
    }

    private EditIssuesHandler handler(int cap) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OPERATOR)).thenReturn(universeId);
        return new EditIssuesHandler(issueService, settings, cap);
    }

    private static AgentState state(int conversation) {
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setActingUserId(OPERATOR);
        state.setWorkflowId("wf-concurrent-" + conversation);
        return state;
    }

    private static Map<String, Object> args(String target) {
        return Map.of("op", "create", "kind", "QUESTION", "target", target, "header", "단위",
                "title", target + " 의 단위는?", "options", List.of(Map.of("label", "원"), Map.of("label", "천원")));
    }

    private interface Call {
        String run(int conversation) throws Exception;
    }

    private static List<String> together(Call call) throws Exception {
        CyclicBarrier start = new CyclicBarrier(CONVERSATIONS);
        ExecutorService pool = Executors.newFixedThreadPool(CONVERSATIONS);
        try {
            List<Future<String>> runs = new ArrayList<>();
            for (int i = 0; i < CONVERSATIONS; i++) {
                int conversation = i;
                Callable<String> run = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call.run(conversation);
                };
                runs.add(pool.submit(run));
            }
            List<String> replies = new ArrayList<>();
            for (Future<String> run : runs) replies.add(run.get(60, TimeUnit.SECONDS));
            return replies;
        } finally {
            pool.shutdownNow();
        }
    }
}
