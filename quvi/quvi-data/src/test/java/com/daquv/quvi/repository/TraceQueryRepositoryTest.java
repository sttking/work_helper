package com.daquv.quvi.repository;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.AnalysisEvidenceTag;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 발화 이력 필터의 범위 격리. Universe 를 지정해 거르면 그 Universe 에서
 *          답한 행만 나오고, 지정하지 않으면 Universe 로 거르지 않는다. 사용자 ID 는 부분 일치로
 *          걸린다. 발화·session 은 행에 적힌 Universe 로 걸리고 — 행위자가 옮겨 가도 남는다 —
 *          Universe 가 적히지 않은 옛 행만 session 의 것, 분석 근거 기록의 것, 그다음 행위자의 지금
 *          배정으로 푼다.
 *
 *          Purpose: incident — 2026-06-05 운영자 콘솔 발화 목록의 질문 검색이 Whitelabel 500.
 *          질문이 행의 컬럼이 아니라 분할 텍스트 저장소로 옮겨간 뒤에도 컬럼을 참조해 criteria
 *          빌드에서 터졌다. 질문 검색은 텍스트 저장소를 EXISTS 로 타야 한다.
 *
 *          Purpose: incident — 2026-06-19 운영자가 "사용자 ID" 칸에 부분 문자열을 넣으면 정확
 *          일치 사용자가 없다는 이유로 권한 예외가 던져져 500 으로 샜다. 부분 검색은 예외 없이
 *          결과(없으면 빈 페이지)를 돌려줘야 한다.
 *
 *          검색 칸은 질문 키워드 외에 행의 id(workflowId·sessionId) 앞부분과도 맞는다 — 화면의 오류 ID 를 붙여 넣어 찾는다.
 *          검색어·사용자 ID 의 {@code _}·{@code %} 는 와일드카드가 아니라 글자 그대로다.
 *          모아 보기의 질문 묶음으로 거르면 기록이 하위 실행에 남은 질문도 그 최상위 발화로 나온다 — 모아 보기가 세는 것과 같다.
 *
 * Rule: TR-I9, TR-I20
 */
class TraceQueryRepositoryTest extends BaseIntegrationTest {

    private static final Long UNIVERSE_MINE = 9001L;
    private static final Long UNIVERSE_THEIRS = 9002L;

    @Autowired private TraceQueryRepository traceQueryRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private AnalysisEvidenceTagRepository analysisEvidenceTagRepository;

    private static final TraceFilter NO_FILTER =
            new TraceFilter(null, null, null, null, null, null, false);

    private static User userIn(String userId, Long universeId) {
        User u = User.builder().userId(userId).userNm(userId).build();
        u.assignUniverse(universeId);
        return u;
    }

    @BeforeEach
    void seed() {
        LocalDateTime now = LocalDateTime.now();

        quviUserRepository.save(userIn("qv_rerp", UNIVERSE_MINE));
        quviUserRepository.save(userIn("qv_other", UNIVERSE_THEIRS));

        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-001")
                .userId("qv_rerp")
                .workflowStart(now.minusHours(3))
                .workflowEnd(now.minusHours(2))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-002")
                .userId("qv_other")
                .workflowStart(now.minusHours(1))
                .workflowStatus(WorkflowStatus.active)
                .build());

        sessionRepository.save(Session.builder()
                .sessionId("hist-sess-001")
                .userId("qv_rerp")
                .universeId(UNIVERSE_MINE)
                .sessionStart(now.minusHours(3))
                .sessionStatus(SessionStatus.active)
                .build());

        // 질문은 행의 컬럼이 아니라 분할 텍스트 저장소에 있다 — 검색이 그쪽을 타야 한다.
        textStoreRepository.save(TextStore.builder()
                .entityType(TextStoreEntityType.WORKFLOW.code())
                .entityId("hist-wf-001")
                .fieldName("inputQuestion")
                .seq(0)
                .content("지난달 매출 추이 분석해줘")
                .build());
        textStoreRepository.save(TextStore.builder()
                .entityType(TextStoreEntityType.SESSION.code())
                .entityId("hist-sess-001")
                .fieldName("sessionQuestion")
                .seq(0)
                .content("지난달 매출 추이 분석해줘")
                .build());
    }

    @Test
    @DisplayName("발화 질문 검색은 분할 텍스트 저장소를 타고, 못 맞히면 예외 없이 빈 결과다")
    void workflowQuestionSearchGoesThroughTextStore() {
        TraceFilter hit = new TraceFilter(null, "매출", null, null, null, null, false);
        assertThat(idsOfWorkflows(hit)).containsExactly("hist-wf-001");

        TraceFilter miss = new TraceFilter(null, "존재하지않는키워드", null, null, null, null, false);
        assertThat(traceQueryRepository.findWorkflows(miss, TraceScope.ALL, 0, 10).total()).isZero();
    }

    @Test
    @DisplayName("session 으로 거르면 그 대화의 발화만 — 정확히 그 id 하나이고 앞부분만 맞는 다른 대화는 들지 않는다")
    void aSessionFilterKeepsOnlyThatConversationsTurns() {
        LocalDateTime now = LocalDateTime.now();
        workflowRepository.save(Workflow.builder().workflowId("conv-wf-1").userId("qv_rerp").sessionId("conv-s-1")
                .workflowStart(now.minusMinutes(30)).workflowStatus(WorkflowStatus.completed).build());
        workflowRepository.save(Workflow.builder().workflowId("conv-wf-2").userId("qv_rerp").sessionId("conv-s-1")
                .workflowStart(now.minusMinutes(20)).workflowStatus(WorkflowStatus.completed).build());
        workflowRepository.save(Workflow.builder().workflowId("conv-wf-3").userId("qv_rerp").sessionId("conv-s-10")
                .workflowStart(now.minusMinutes(10)).workflowStatus(WorkflowStatus.completed).build());

        TraceFilter oneConversation = new TraceFilter(null, null, null, null, null, null, false, false, null, null,
                " conv-s-1 ");

        assertThat(idsOfWorkflows(oneConversation)).containsExactlyInAnyOrder("conv-wf-1", "conv-wf-2");
    }

    @Test
    @DisplayName("분석 의도로 거르면 그 판정이 남은 turn 만 — 판정이 없는 turn 은 분석이 아님으로도 잡히지 않는다")
    void anAnalysisIntentFilterKeepsOnlyTurnsWithThatJudgment() {
        LocalDateTime now = LocalDateTime.now();
        String[][] turns = {{"ai-wf-asked", "analysis"}, {"ai-wf-asked-2", "analysis"}, {"ai-wf-plain", "not_analysis"},
                {"ai-wf-unjudged", null}};
        for (String[] turn : turns) {
            workflowRepository.save(Workflow.builder().workflowId(turn[0]).userId("qv_rerp").sessionId("ai-s")
                    .workflowStart(now.minusMinutes(5)).workflowStatus(WorkflowStatus.completed)
                    .analysisIntent(turn[1]).build());
        }

        assertThat(idsOfWorkflows(withIntents("analysis")))
                .containsExactlyInAnyOrder("ai-wf-asked", "ai-wf-asked-2");
        assertThat(idsOfWorkflows(withIntents("not_analysis"))).containsExactly("ai-wf-plain");
        assertThat(idsOfWorkflows(withIntents((String[]) null)))
                .contains("ai-wf-asked", "ai-wf-plain", "ai-wf-unjudged");
    }

    private static TraceFilter withIntents(String... meanings) {
        return new TraceFilter(null, null, null, null, null, null, false, false, null, null, "ai-s",
                meanings == null ? null : List.of(meanings));
    }

    @Test
    @DisplayName("검색어가 workflowId·sessionId 앞부분과 맞아도 잡는다 — 오류 문구·로그의 ID 를 붙여 넣어 찾는다")
    void anIdPrefixInTheSearchBoxFindsTheRow() {
        TraceFilter byWorkflowId = new TraceFilter(null, "hist-wf-002", null, null, null, null, false);
        TraceFilter byPrefix = new TraceFilter(null, "hist-wf-00", null, null, null, null, false);
        TraceFilter bySessionId = new TraceFilter(null, " hist-sess-001 ", null, null, null, null, false);

        assertThat(idsOfWorkflows(byWorkflowId)).containsExactly("hist-wf-002");
        assertThat(idsOfWorkflows(byPrefix)).containsExactlyInAnyOrder("hist-wf-001", "hist-wf-002");
        assertThat(traceQueryRepository.findSessions(bySessionId, TraceScope.ALL, 0, 10).content())
                .extracting(Session::getSessionId).containsExactly("hist-sess-001");
    }

    @Test
    @DisplayName("session 질문 검색도 같은 자리를 탄다")
    void sessionQuestionSearchGoesThroughTextStore() {
        TraceFilter hit = new TraceFilter(null, "매출", null, null, null, null, false);
        assertThat(traceQueryRepository.findSessions(hit, TraceScope.ALL, 0, 10).content())
                .extracting(Session::getSessionId)
                .containsExactly("hist-sess-001");
    }

    @Test
    @DisplayName("부분 사용자 ID 는 예외 없이 걸린다")
    void partialUserIdMatches() {
        TraceFilter partial = new TraceFilter("qv_re", null, null, null, null, null, false);
        assertThat(idsOfWorkflows(partial)).containsExactly("hist-wf-001");
    }

    @Test
    @DisplayName("검색어·사용자 ID 의 밑줄과 퍼센트는 와일드카드가 아니다")
    void wildcardsInSearchTermsAreLiteral() {
        assertThat(idsOfWorkflows(new TraceFilter("qv_r", null, null, null, null, null, false)))
                .containsExactly("hist-wf-001");
        assertThat(idsOfWorkflows(new TraceFilter("qv%r", null, null, null, null, null, false))).isEmpty();
        assertThat(idsOfWorkflows(new TraceFilter(null, "hist_wf", null, null, null, null, false))).isEmpty();
        assertThat(idsOfWorkflows(new TraceFilter(null, "%", null, null, null, null, false))).isEmpty();
        assertThat(traceQueryRepository.findSessions(
                new TraceFilter(null, "hist_sess", null, null, null, null, false), TraceScope.ALL, 0, 10).total())
                .isZero();
    }

    @Test
    @DisplayName("Universe 를 주면 그 Universe 에 매인 사용자의 행만 나온다")
    void universeScopeIsolatesRows() {
        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_MINE)).containsExactly("hist-wf-001");
        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_THEIRS)).containsExactly("hist-wf-002");
    }

    @Test
    @DisplayName("Universe 를 안 주면 Universe 로 거르지 않는다")
    void noUniverseMeansNoUniverseFilter() {
        assertThat(idsOfWorkflows(NO_FILTER))
                .contains("hist-wf-001", "hist-wf-002");
    }

    @Test
    @DisplayName("아는 상태값만 걸고, 모르는 값은 거르지 않는다")
    void unknownStatusIsIgnored() {
        TraceFilter known = new TraceFilter(null, null, null, null, "completed", null, false);
        assertThat(idsOfWorkflows(known)).containsExactly("hist-wf-001");

        TraceFilter nonsense = new TraceFilter(null, null, null, null, "그런상태없음", null, false);
        assertThat(idsOfWorkflows(nonsense)).contains("hist-wf-001", "hist-wf-002");
    }

    @Test
    @DisplayName("배정이 빈 행위자의 발화는 배포 기본 범위를 보는 사람에게 보인다")
    void unassignedActorsStandInTheDeploymentDefaultUniverse() {
        // Signup Code 없이 가입한 사용자와 미등록 행위자(API key 진입)는 배정이 비어 있고, 그동안
        // 배포 기본 범위에 선다. 행위자를 그렇게 풀어 놓고 발화만 배정으로 거르면 그 사용자들의
        // 발화가 "내 범위인데 안 보이는" 상태가 되고, 누락이 빈 목록으로 보여 아무도 못 알아챈다.
        quviUserRepository.save(userIn("qv_unassigned", null));
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-unassigned")
                .userId("qv_unassigned")
                .workflowStart(LocalDateTime.now().minusMinutes(30))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-unregistered")
                .userId("qv_never_registered")
                .workflowStart(LocalDateTime.now().minusMinutes(20))
                .workflowStatus(WorkflowStatus.completed)
                .build());

        assertThat(idsOfWorkflows(NO_FILTER, new TraceScope(UNIVERSE_MINE, true)))
                .contains("hist-wf-001", "hist-wf-unassigned", "hist-wf-unregistered")
                .doesNotContain("hist-wf-002");

        // 기본 범위가 아닌 범위를 보는 사람에게는 그대로 안 보인다.
        assertThat(idsOfWorkflows(NO_FILTER, new TraceScope(UNIVERSE_THEIRS, false)))
                .containsExactly("hist-wf-002");
    }

    @Test
    @DisplayName("발화는 답한 Universe 에 남는다 — 행위자가 옮겨 가도")
    void turnStaysInTheUniverseItAnsweredIn() {
        // qv_rerp 는 지금 MINE 에 있지만, 이 발화는 THEIRS 에 있을 때 답했다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-before-move")
                .userId("qv_rerp")
                .universeId(UNIVERSE_THEIRS)
                .workflowStart(LocalDateTime.now().minusMinutes(40))
                .workflowStatus(WorkflowStatus.completed)
                .build());

        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_THEIRS)).contains("hist-wf-before-move");
        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_MINE)).doesNotContain("hist-wf-before-move");

        LocalDateTime from = LocalDateTime.now().minusHours(6);
        assertThat(traceQueryRepository.countSince(from, new TraceScope(UNIVERSE_THEIRS, false), null, false))
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("Universe 가 적히지 않은 옛 발화는 session 의 Universe 로 푼다")
    void legacyTurnFallsBackToItsSession() {
        // qv_other 는 지금 THEIRS 에 있지만, 이 발화가 속한 session 은 MINE 에서 열렸다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-legacy")
                .userId("qv_other")
                .sessionId("hist-sess-001")
                .workflowStart(LocalDateTime.now().minusMinutes(10))
                .workflowStatus(WorkflowStatus.completed)
                .build());

        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_MINE)).contains("hist-wf-legacy");
        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_THEIRS)).doesNotContain("hist-wf-legacy");
    }

    @Test
    @DisplayName("session 없이 들어온 옛 발화는 분석 근거 기록의 Universe 로 푼다")
    void legacySessionlessTurnFallsBackToItsRecord() {
        // qv_rerp 는 지금 MINE 에 있지만, 이 API 발화는 THEIRS 에서 SQL 로 답했고 기록에 그렇게 적혀 있다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-legacy-api")
                .userId("qv_rerp")
                .workflowStart(LocalDateTime.now().minusMinutes(15))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        saveTags("hist-wf-legacy-api", AnalysisEvidenceRecorder.universeTag(UNIVERSE_THEIRS), "C:NL2SQL");

        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_THEIRS)).contains("hist-wf-legacy-api");
        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_MINE)).doesNotContain("hist-wf-legacy-api");

        LocalDateTime from = LocalDateTime.now().minusHours(6);
        assertThat(traceQueryRepository.countSince(from, new TraceScope(UNIVERSE_THEIRS, false), null, false))
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("session 은 연 Universe 로 걸린다 — 행위자가 옮겨 가도")
    void sessionStaysInTheUniverseItOpenedIn() {
        sessionRepository.save(Session.builder()
                .sessionId("hist-sess-before-move")
                .userId("qv_other")
                .universeId(UNIVERSE_MINE)
                .sessionStart(LocalDateTime.now().minusHours(2))
                .sessionStatus(SessionStatus.active)
                .build());

        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_MINE, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-before-move");
        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_THEIRS, false), 0, 10)
                .content()).extracting(Session::getSessionId).doesNotContain("hist-sess-before-move");
    }

    @Test
    @DisplayName("분석 근거 모아 보기에서 넘어온 조건 — 계정은 정확히, channel 은 발화 행으로 걸린다")
    void carriedConditionsFromAnalysisEvidence() {
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-eval-run")
                .userId("qv_rerp_qa")
                .workflowType("EVAL")
                .workflowStart(LocalDateTime.now().minusMinutes(5))
                .workflowStatus(WorkflowStatus.completed)
                .build());

        TraceFilter partial = new TraceFilter("qv_rerp", null, null, null, null, null, false, false, null, null);
        assertThat(idsOfWorkflows(partial)).contains("hist-wf-001", "hist-wf-eval-run");
        TraceFilter exact = new TraceFilter("qv_rerp", null, null, null, null, null, false, true, null, null);
        assertThat(idsOfWorkflows(exact)).containsExactly("hist-wf-001");

        TraceFilter questions = new TraceFilter(null, null, null, null, null, null, false, false, "QUESTIONS", null);
        assertThat(idsOfWorkflows(questions)).contains("hist-wf-001").doesNotContain("hist-wf-eval-run");
        TraceFilter tests = new TraceFilter(null, null, null, null, null, null, false, false, "EVAL", null);
        assertThat(idsOfWorkflows(tests)).containsExactly("hist-wf-eval-run");
    }

    @Test
    @DisplayName("대화 도중 옮겨 간 Universe 의 session 목록에도 그 session 이 보인다")
    void sessionWithATurnAnsweredHereIsListed() {
        // hist-sess-001 은 MINE 에서 열렸지만, 그 안의 한 발화는 THEIRS 에서 답했다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-after-move")
                .userId("qv_rerp")
                .sessionId("hist-sess-001")
                .universeId(UNIVERSE_THEIRS)
                .workflowStart(LocalDateTime.now().minusMinutes(5))
                .workflowStatus(WorkflowStatus.completed)
                .build());

        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_THEIRS, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-001");
        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_MINE, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-001");
    }

    @Test
    @DisplayName("Universe 가 빈 옛 session 은 그 안의 옛 발화를 여는 Universe 의 session 목록에도 선다")
    void legacySessionStandsWhereItsLegacyTurnIsAnswered() {
        // session 도 발화도 Universe 가 비어 있다. session 은 MINE 의 qv_rerp 가 열었고, 그 안의 발화는 기록상
        // THEIRS 에서 SQL 로 답했다 — 발화 목록은 THEIRS 운영자에게 이 발화를 보인다.
        sessionRepository.save(Session.builder()
                .sessionId("hist-sess-legacy")
                .userId("qv_rerp")
                .sessionStart(LocalDateTime.now().minusHours(1))
                .sessionStatus(SessionStatus.active)
                .build());
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-legacy-in-sess")
                .userId("qv_rerp")
                .sessionId("hist-sess-legacy")
                .workflowStart(LocalDateTime.now().minusMinutes(50))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        saveTags("hist-wf-legacy-in-sess", AnalysisEvidenceRecorder.universeTag(UNIVERSE_THEIRS), "C:NL2SQL");

        assertThat(idsOfWorkflows(NO_FILTER, UNIVERSE_THEIRS)).contains("hist-wf-legacy-in-sess");
        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_THEIRS, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-legacy");
        assertThat(traceQueryRepository.findSessions(NO_FILTER, new TraceScope(UNIVERSE_MINE, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-legacy");
    }

    @Test
    @DisplayName("옮겨 간 Universe 의 session 목록에서는 첫 질문으로 그 session 을 찾지 못한다 — 첫 질문은 연 Universe 의 것")
    void movedSessionIsNotFoundByItsFirstQuestionInTheOtherUniverse() {
        // hist-sess-001 은 MINE 에서 열렸지만, 그 안의 한 발화는 THEIRS 에서 답했다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-after-move-q")
                .userId("qv_rerp")
                .sessionId("hist-sess-001")
                .universeId(UNIVERSE_THEIRS)
                .workflowStart(LocalDateTime.now().minusMinutes(5))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        TraceFilter byQuestion = new TraceFilter(null, "매출", null, null, null, null, false);

        assertThat(traceQueryRepository.findSessions(byQuestion, new TraceScope(UNIVERSE_MINE, false), 0, 10)
                .content()).extracting(Session::getSessionId).contains("hist-sess-001");
        assertThat(traceQueryRepository.findSessions(byQuestion, new TraceScope(UNIVERSE_THEIRS, false), 0, 10)
                .content()).extracting(Session::getSessionId).doesNotContain("hist-sess-001");
    }

    @Test
    @DisplayName("옮겨 간 Universe 의 session 목록에서도 sessionId 로는 그 session 을 찾는다 — 목록에 서는 session 은 ID 로 찾힌다")
    void movedSessionIsFoundByItsIdInTheOtherUniverse() {
        // hist-sess-001 은 MINE 에서 열렸지만, 그 안의 한 발화는 THEIRS 에서 답했다
        workflowRepository.save(Workflow.builder()
                .workflowId("hist-wf-after-move-id")
                .userId("qv_rerp")
                .sessionId("hist-sess-001")
                .universeId(UNIVERSE_THEIRS)
                .workflowStart(LocalDateTime.now().minusMinutes(5))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        TraceFilter bySessionId = new TraceFilter(null, "hist-sess-00", null, null, null, null, false);

        assertThat(traceQueryRepository.findSessions(bySessionId, new TraceScope(UNIVERSE_THEIRS, false), 0, 10)
                .content()).extracting(Session::getSessionId).containsExactly("hist-sess-001");
        assertThat(traceQueryRepository.findSessions(bySessionId, new TraceScope(UNIVERSE_MINE, false), 0, 10)
                .content()).extracting(Session::getSessionId).containsExactly("hist-sess-001");
    }

    @Test
    @DisplayName("질문 묶음은 하위 실행에 남은 기록으로도 최상위 발화를 찾는다")
    void groupFindsTheTopLevelTurnWhoseDelegatedRunCarriesTheRecord() {
        String group = "grp-sales-by-month";
        String[] tags = {"C:CHAT", AnalysisEvidenceRecorder.groupTag(group)};
        LocalDateTime now = LocalDateTime.now();
        // 자기 기록에 묶음이 적힌 발화
        workflowRepository.save(Workflow.builder().workflowId("hist-wf-grp-own").userId("qv_rerp")
                .workflowStart(now.minusMinutes(9)).workflowStatus(WorkflowStatus.completed).build());
        saveTags("hist-wf-grp-own", tags);
        // Orchestrator 가 맡긴 질문 — 기록은 하위 실행에만 있다
        workflowRepository.save(Workflow.builder().workflowId("hist-wf-grp-parent").userId("qv_rerp")
                .workflowStart(now.minusMinutes(8)).workflowStatus(WorkflowStatus.completed).build());
        workflowRepository.save(Workflow.builder().workflowId("hist-wf-grp-child").userId("qv_rerp")
                .parentWorkflowId("hist-wf-grp-parent")
                .workflowStart(now.minusMinutes(7)).workflowStatus(WorkflowStatus.completed).build());
        saveTags("hist-wf-grp-child", tags);
        // 다른 묶음의 하위 실행을 맡긴 발화는 걸리지 않는다
        workflowRepository.save(Workflow.builder().workflowId("hist-wf-grp-other").userId("qv_rerp")
                .workflowStart(now.minusMinutes(6)).workflowStatus(WorkflowStatus.completed).build());
        workflowRepository.save(Workflow.builder().workflowId("hist-wf-grp-other-child").userId("qv_rerp")
                .parentWorkflowId("hist-wf-grp-other")
                .workflowStart(now.minusMinutes(5)).workflowStatus(WorkflowStatus.completed).build());
        saveTags("hist-wf-grp-other-child", AnalysisEvidenceRecorder.groupTag("grp-other"));

        TraceFilter byGroup = new TraceFilter(null, null, null, null, null, null, false, false, null, group);
        assertThat(idsOfWorkflows(byGroup)).containsExactlyInAnyOrder("hist-wf-grp-own", "hist-wf-grp-parent");
    }

    private void saveTags(String workflowId, String... tags) {
        for (String tag : tags) {
            analysisEvidenceTagRepository.save(AnalysisEvidenceTag.builder().workflowId(workflowId).tag(tag).build());
        }
    }

    private List<String> idsOfWorkflows(TraceFilter filter) {
        return idsOfWorkflows(filter, TraceScope.ALL);
    }

    private List<String> idsOfWorkflows(TraceFilter filter, Long universeId) {
        return idsOfWorkflows(filter, new TraceScope(universeId, false));
    }

    private List<String> idsOfWorkflows(TraceFilter filter, TraceScope scope) {
        return traceQueryRepository.findWorkflows(filter, scope, 0, 50).content()
                .stream().map(Workflow::getWorkflowId).toList();
    }
}
