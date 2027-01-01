package com.daquv.quviagent.store;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.runtime.loop.EventSink;

/**
 * Session·참가자·Workflow·Node·Generation 과 스트림 사건의 저장소. 모든 인스턴스가 한 DB 를 본다. 메시지 표는 없다 — 한 턴의
 * 사람의 말과 에이전트의 답은 그 Workflow 의 글이다.
 *
 * <p>불변식: 대화를 읽고 고치는 자격은 참가자인 사람이다 — 소유자({@link SessionInfo#ownerId()})는 대화를 만든 사람일 뿐
 * 참가자 규칙의 예외가 아니다.
 */
public interface SessionStore {

    /** 턴 줄의 시작 질문 평가 칸의 폭 — byte 로 잰다(Oracle 이 byte 로 센다). */
    int STARTER_RATING_MAX_BYTES = 4000;

    /**
     * 대화를 열거나 이어 연다. 대화 줄이 이미 있으면 그 줄의 세션 이름을 쓰고(받은 이름이 달라도) 사건 기록에서 모델이 받는 메시지를
     * 되살려 준다. 그 대화에서 도는 중인데 소유 프로세스가 죽은 턴은 먼저 끊긴 턴으로 기록하고, 그 턴이 남긴 결과 없는 도구
     * 호출은 "결과 미상"으로 채운다(다시 부르지 않는다) — 이어받기는 사람의 다음 메시지가 여는 이 호출이다.
     *
     * <p>새 대화면 소유자를 사람 참가자로, 기본 에이전트를 에이전트 참가자로 둔다.
     *
     * @param orchestratorSessionId 이어 열 세션 이름. 없으면 null — 새로 짓는다
     * @throws IllegalArgumentException 그 대화를 다른 어댑터가 열었을 때
     */
    Opened open(String sessionId, String orchestratorSessionId, String adapter, String owner);

    /**
     * 턴 하나의 기록을 시작한다 — DB 에는 첫 이벤트에서 쓴다. 돌려준 {@link WorkflowLog} 가 {@code downstream} 앞에 서서, 이벤트가
     * 말·Node 가면 DB 에 쓴 다음에야 내보낸다.
     */
    WorkflowLog beginWorkflow(String sessionId, String workflowId, String initiatorId, EventSink downstream);

    /**
     * 그 대화의 오케스트레이터 세션에 번호로 읽으며 붙을 때 한 번 부른다 — 부를 때마다 epoch 가 오른다. 그런 대화가 없거나 번호로 읽지 못하면
     * null.
     */
    default NumberedReading nextReading(String sessionId) {
        return null;
    }

    /** 턴을 일으킨 사람을 모르는 호출 — 사람 말 없이 도는 시험·도구용이다. */
    default WorkflowLog beginWorkflow(String sessionId, String workflowId, EventSink downstream) {
        return beginWorkflow(sessionId, workflowId, null, downstream);
    }

    /**
     * 턴이 사람을 부른 순간을 {@code watch} 에게도 알린다 — 건 것 모두에게 건 차례대로. 하나가 던져도 나머지와 턴은 잇는다. 걸지 않으면
     * 아무에게도 알리지 않는다.
     */
    default void watchTurns(TurnWatch watch) {
    }

    /** 사람의 말로 서지만 그 사람의 에이전트나 앱이 지은 말을 글로 알아보는 길 — 그런 말은 그 사람의 읽음 표시를 올리지 않는다. */
    default void wordsOfAgent(Predicate<String> ofAgent) {
    }

    /** 사람의 말로 선 글이 그 답한 질문의 답인지 알아보는 길 — 묻는 사람만 보는 질문이면 그 답도 그 사람만 본다. */
    default void wordsOfAnswer(BiPredicate<Entry.Question, String> ofAnswer) {
    }

    /** 할 말이 없다고만 답했는데 말없이 끝낼 수 없는 턴을 넘겨받는 쪽. 턴의 기록 락 안에서 부른다 — 오래 걸리는 일은 자기 스레드로 넘긴다. */
    @FunctionalInterface
    interface Unanswered {

        /**
         * @param words 그 턴에 온 말들, 차례대로
         * @return 답의 자리에 설 글. 에이전트에게 다시 물어 아무것도 세우지 않으면 null
         */
        String instead(String sessionId, String workflowId, String person, List<String> words);
    }

    /** 걸지 않으면 답을 받지 못했다는 문장이 선다. */
    default void whenUnanswered(Unanswered unanswered) {
    }

    /** 그 사람의 화면 언어({@code ko}·{@code en})를 읽는 길 — 앱이 대화에 세우는 문장을 그 언어로 쓴다. 없거나 모르면(null) 한국어다. */
    default void languageOf(UnaryOperator<String> languageOf) {
    }

    /**
     * 끝난 턴에 그 질문의 analysis intent 를 남긴다 — 이미 있으면 덮는다. 그런 턴이 없으면 아무것도 하지 않는다.
     *
     * @param intent {@code not_analysis | analysis}
     */
    void recordAnalysisIntent(String workflowId, String intent);

    /**
     * 끝난 턴에 그 질문의 시작 질문 평가(JSON)를 남긴다 — 이미 있으면 덮는다. 그런 턴이 없으면 아무것도 하지 않는다.
     *
     * @throws IllegalArgumentException {@code rating} 이 칸({@value #STARTER_RATING_MAX_BYTES} byte)에 들지 않을 때 — 남기지 않는다
     */
    void recordStarterRating(String workflowId, String rating);

    /**
     * 이 대화에서 다음에 서는 턴을 그 Conversation Trigger 가 연 턴으로 적는다 — 트리거가 대화를 연 뒤 첫 말 전에 부른다. 그 턴은 끝난
     * 사람의 턴을 읽는 일({@link FinishedTurns})에 들지 않는다. 이 프로세스에서 서는 턴에만 닿는다.
     *
     * @param triggerId null 이면 걸어 둔 것을 거둔다 — 말이 턴을 세우지 못했을 때
     */
    default void stampNextTurn(String sessionId, Long triggerId) {
    }

    /**
     * 이 대화에서 다음에 서는 턴을 사람의 말이 아닌 것이 연 턴으로 적는다 — {@link #stampNextTurn} 과 같은 자리에서 부르고, 그 턴도 끝난
     * 사람의 턴을 읽는 일에 들지 않는다.
     *
     * @param starter null 이면 걸어 둔 것을 거둔다
     */
    default void stampNextStarter(String sessionId, TurnStarter starter) {
    }

    /**
     * 이 대화에서 {@code person} 이 다음에 세우는 턴의 말을 답장으로 적는다 — {@link #stampNextTurn} 과 같은 자리에서 부른다.
     *
     * @param original 원본의 메시지 id. null 이면 걸어 둔 것을 거둔다
     */
    default void stampNextReply(String sessionId, String person, String original) {
    }

    /**
     * 보이스로 한 부탁을 에이전트에게 보내기 전에 적어 둔다 — 그 글이 되돌아오면 {@code text} 만 사람에게 보이게 기록한다. 보내는 인스턴스에서 부른다.
     *
     * @return 에이전트에게 보낼 글
     */
    default String keepSpoken(String sessionId, String text, String spoken) {
        return new Entry.UserMessage(null, text, false).withSpoken(text, spoken).whole();
    }

    /**
     * 바깥 에이전트가 {@code person} 의 이름으로 하는 말을 보내기 전에 적어 둔다 — 그 글이 되돌아오면 그 사람의 읽음 표시를 올리지 않는다. 한 번
     * 적은 것은 한 번 쓰인다. 말을 턴에 넘기는 인스턴스에서 부른다.
     */
    default void putInFor(String sessionId, String person, String text) {
    }

    /** {@link #putInFor} 로 적은 말이 가지 않았다. */
    default void notPutIn(String sessionId, String person, String text) {
    }

    /** {@link #keepSpoken} 이 돌려준 글이면 그 부탁, 아니면 null. */
    default Entry.UserMessage spokenWords(String sessionId, String whole) {
        return null;
    }

    /** 이 사람이 보이스로 한 그 말이 에이전트에게만 함께 보낸 것. 친 말이거나 이 사람의 말이 아니면 null. */
    default String spokenWith(String sessionId, String person, String entryId) {
        return null;
    }

    /**
     * 이 대화에서 다음에 서는 턴을 {@code workflowId} 를 잇는 턴으로 적는다 — 그 턴을 연 트리거와 {@link TurnStarter} 를 이어받는다.
     *
     * @param workflowId null 이면 걸어 둔 것을 거둔다
     */
    default void stampNextAsContinuing(String sessionId, String workflowId) {
    }

    /**
     * @param startedBy {@link SubSessionStore#STARTED_BY_DEFAULT_CHAT}·{@link SubSessionStore#STARTED_BY_REPORT}·
     *                  {@link SubSessionStore#STARTED_BY_RESTART}
     * @param reportTo  이 턴이 끝나면 결과를 전할 기본 채팅. 전하지 않으면 null
     * @param quietFor  이 말로 열린 턴이면 {@link #NO_REPLY} 만 답하고 조용히 끝낼 수 있다. 그럴 수 없으면 null — 그 사이 사람의 말이
     *                  먼저 턴을 열면 첫 말이 달라 조용히 끝나지 않는다
     */
    record TurnStarter(String startedBy, String reportTo, String quietFor) {

        public TurnStarter(String startedBy, String reportTo) {
            this(startedBy, reportTo, null);
        }
    }

    /** 전할 것이 없다는 에이전트의 답 — 어느 턴에서도 사람에게 보이지 않는다. {@link TurnStarter#quietFor} 가 있는 턴은 말없이 끝난다. */
    String NO_REPLY = "NO_REPLY";

    /**
     * 서버가 다시 떠 끊긴 턴.
     *
     * @param person    그 턴을 일으킨 사람
     * @param triggerId 그 턴을 연 Conversation Trigger. 없으면 null
     * @param reportTo  그 턴의 결과를 전할 기본 채팅. 없으면 null
     */
    record CutOffTurn(String sessionId, String workflowId, String person, Long triggerId, String reportTo) {
    }

    /**
     * 이어 갈 수 있는 끊긴 턴, 먼저 끊긴 것부터 — 대화에 닿을 수 있고, 그 뒤에 턴도 그 사람의 말도 없는 것. 사람이 멈춘 턴은 들지 않는다.
     *
     * @param since 이때부터 끊긴 것으로 적힌 것만
     * @param inARow 이어 연 턴이 이만큼 연달아 다시 끊긴 대화는 뺀다
     */
    default List<CutOffTurn> cutOffTurns(Instant since, int inARow) {
        return List.of();
    }

    /** 그 대화의 턴을 지금 돌리는 살아 있는 프로세스 — 이 프로세스일 수도 있다. 도는 턴이 없거나 돌리던 프로세스가 죽었으면 빈 값. */
    default Optional<AgentInstance> runningOn(String sessionId) {
        return Optional.empty();
    }

    /** 그 대화의 마지막 턴을 돌린 프로세스 — 이 프로세스일 수도, 이미 죽었을 수도 있다. 턴이 없으면 빈 값. */
    default Optional<AgentInstance> lastRunOn(String sessionId) {
        return Optional.empty();
    }

    /** 그 턴이 끊긴 것으로 적혔는가 — 돌리던 프로세스가 늦어 다른 쪽이 죽었다고 보았다. */
    default boolean cutOff(String workflowId) {
        return false;
    }

    /** 이 프로세스가 돌리는 중으로 적힌 턴의 수. */
    default int runningHere() {
        return 0;
    }

    /** 이 프로세스가 돌리는 턴에 걸린 사람들 — 턴을 일으킨 사람과, 자기 PC 를 빌려주는 그 대화를 만든 사람. */
    default Set<String> peopleRunningHere() {
        return Set.of();
    }

    /** {@link #cutOffTurns} 를 한 대화로 좁힌 것. */
    default Optional<CutOffTurn> cutOffTurn(String sessionId, Instant since, int inARow) {
        return Optional.empty();
    }

    /** 사람이 그 대화의 도는 턴을 멈추라 했다 — 멈추기 전에 서버가 죽어도 그 턴은 사람이 멈춘 것으로 끝난다. */
    default void noteStopRequested(String sessionId) {
    }

    /**
     * {@code workflowId} 가 다루지 못한 보탠 말로 {@code next} 가 이어 선다 — 앞 턴의 결과를 기본 채팅에 전하기로 했으면 이어 선 턴의
     * 결과도 전한다. {@code next} 가 서기 전에 부른다.
     */
    default void continuesInto(String workflowId, String next) {
    }

    /**
     * 대화의 가장 나중 에이전트 턴이 누구의 이름으로 돌았는가.
     *
     * @param person     턴을 일으킨 사람. 사람 없이 돈 턴이면 대화를 만든 사람이고, 그도 모르면 null
     * @param running    아직 돈다 — 돌리던 프로세스가 죽은 턴은 아니다
     */
    record LastTurn(String workflowId, String person, boolean running) {
    }

    /** 턴이 없거나 모르면 빈 값. */
    default Optional<LastTurn> lastTurn(String sessionId) {
        return Optional.empty();
    }

    /** 대화의 가장 나중 에이전트 턴 — 어느 인스턴스가 돌렸든. 없거나 모르면 빈 값. */
    default Optional<String> latestTurn(String sessionId) {
        return Optional.empty();
    }

    /** {@code workflowId} 뒤에 선 에이전트 턴, 선 차례대로 — 어느 인스턴스가 돌렸든. 모르는 {@code workflowId} 면 모든 턴이다. */
    default List<String> turnsAfter(String sessionId, String workflowId) {
        return List.of();
    }

    /**
     * 대화가 저절로 지워지기 앞에 주인이 봐야 할 것이 가장 나중에 생긴 때(epoch ms) — 사람이 친 말로 연 턴의 끝, 시스템의 말, 답 없이
     * 끝난 마지막 턴. 트리거가 연 턴의 끝난 답은 들지 않는다. 읽음 표시와 견주는 것은 부르는 쪽이다. 없으면 빈 값.
     */
    default Optional<Long> ownerMustSee(String sessionId) {
        return Optional.empty();
    }

    /**
     * 실패로 끝난 턴에 그 이유(crash·llm·loop·no-model)를 남긴다 — 모델 없음 안내로 끝난 턴은 상태가 completed 여도 남는다. 운영 도구가
     * 턴 목록에서 실패한 턴을 가르는 값이고, 원인 예외의 글은 아니다. 그런 턴이 없으면 아무것도 하지 않는다.
     */
    default void noteFailure(String workflowId, String kind) {
    }

    /**
     * 끝난 턴에 analysis intent 를 남긴다 — 이미 남은 값은 덮지 않는다.
     *
     * @return 이번에 남겼으면 true. 이미 있거나 그런 턴이 없으면 false
     */
    default boolean recordAnalysisIntentOnce(String workflowId, String intent) {
        return false;
    }

    /**
     * 끝난 턴에 시작 질문 평가(JSON)를 남긴다 — 이미 남은 값은 덮지 않는다.
     *
     * @return 이번에 남겼으면 true. 이미 있거나 그런 턴이 없으면 false
     * @throws IllegalArgumentException {@code rating} 이 칸({@value #STARTER_RATING_MAX_BYTES} byte)에 들지 않을 때
     */
    default boolean recordStarterRatingOnce(String workflowId, String rating) {
        return false;
    }

    /**
     * 사람 없이 도는 일이 그 사람의 이름으로 연 대화로 적는다 — 그 사람의 목록에 서지 않고, 목록 신호·턴의 신호({@link TurnWatch})를
     * 내지 않으며, 끝난 턴을 읽는 일({@link FinishedTurns})이 그 턴을 읽지 않는다. 대화를 연 뒤 첫 턴 전에 부른다 — 그 전에 시작한
     * 턴의 신호는 이미 나갔다. 없는 대화면 아무것도 하지 않는다.
     *
     * @param purpose 그 일의 이름 — 32자 안
     */
    void unlist(String sessionId, String purpose);

    /** 대화가 열린 Universe. 모르는 대화이거나 Universe 없이 열렸거나 이 값이 생기기 전의 대화면 비어 있다. */
    Optional<Long> universe(String sessionId);

    /** 에이전트에게 닫힌 방인가. 방이 아니거나 모르는 대화면 false. */
    boolean closedToAgents(String sessionId);

    /** 대화가 열린 Universe 를 적는다 — 이미 적혀 있으면 바꾸지 않고, {@code universeId} 가 null 이면 아무것도 하지 않는다. */
    void stampUniverse(String sessionId, Long universeId);

    /** 계정 풀이 대화에 준 계정의 이름. 모르는 대화이거나 풀이 준 적이 없거나 돌려줬으면 비어 있다. */
    Optional<String> credentialAccount(String sessionId);

    /** 대화가 쓰는 풀의 계정을 적는다 — {@code account} 가 null 이면 지운다. 모르는 대화면 아무것도 하지 않는다. */
    void credentialAccount(String sessionId, String account);

    /** 풀의 계정마다 그 계정에 고정된 대화의 수 — 지워진 대화는 세지 않는다. 고정된 대화가 없는 계정은 키가 없다. */
    Map<String, Long> credentialAccountCounts();

    /** 풀의 한 계정에 고정된 지워지지 않은 대화들. */
    List<PinnedSession> sessionsOnCredentialAccount(String account);

    /**
     * 대화의 고정을 {@code from} 에서 {@code to} 로 옮긴다 — 지금 고정이 {@code from} 이고 턴이 돌고 있지 않을 때만.
     *
     * @return 옮겼으면 true
     */
    boolean moveCredentialAccount(String sessionId, String from, String to);

    /** 계정을 풀에서 뺄 때 그 계정에 고정된 모든 대화의 고정을 푼다. 푼 대화 수. */
    int clearCredentialAccount(String account);

    /** 오케스트레이터의 턴이 {@code account} 의 한도로 {@code at} 에 끝났다고 대화 줄에 적는다. 모르는 대화면 아무것도 하지 않는다. */
    void limitStopped(String sessionId, String account, Instant at);

    /** 대화의 한도 멈춤을 비운다 — 사람이 말했거나 이어 가기를 보냈다. 비운 쪽이 이긴다. @return 이 호출이 비웠으면 true */
    boolean clearLimitStop(String sessionId);

    /** 한도로 멈춘 채 남은 지워지지 않은 대화들. */
    List<LimitStop> limitStops();

    /** 한도 멈춤 하나 — 대화, 그것을 만든 사람, 멈춘 때, 그때 쓰던 계정(모르면 null). */
    record LimitStop(String sessionId, String owner, Instant at, String account) {
    }

    /** 계정에 고정된 대화 하나 — {@code orchestratorSessionId} 는 오케스트레이터의 기록 이름(없으면 null), {@code running} 은 턴이 도는 중인지. */
    record PinnedSession(String sessionId, String orchestratorSessionId, boolean running) {
    }

    /** 오케스트레이터가 아직 자기 세션 id 를 알려 주지 않은 세션 기록의 자리표 접두 — 이 접두의 이름은 이어 열 id 가 아니다. */
    String PENDING_PREFIX = "pending-";

    /** 다른 오케스트레이터에서 옮겨 온 뒤의 {@link #PENDING_PREFIX} 자리표 — 옮겨 온 쪽이 전에 쥐던 세션을 잇지 않고 새 기록으로 연다. */
    String MOVED_PREFIX = PENDING_PREFIX + "moved-";

    /** 오케스트레이터가 알려 준 자기 세션 id 로 세션 기록의 이름을 바꾼다. 모르는 세션이면 아무것도 하지 않는다. */
    default void orchestratorSessionId(String sessionId, String orchestratorSessionId) {
    }

    /**
     * 대화를 다른 오케스트레이터로 옮긴다 — 앞 오케스트레이터의 기록 이름과 계정, 한도로 멈춘 표시를 비운다. 턴이 도는 동안은 옮기지 않는다.
     *
     * @param adapter 옮겨 갈 어댑터의 id
     * @return 옮겼으면 true. 대화가 없거나 턴이 돌고 있으면 false
     */
    default boolean moveOrchestrator(String sessionId, String adapter) {
        return false;
    }

    /** 세션 기록이 쥔 어댑터의 id. 모르는 세션이면 비어 있다. */
    default Optional<String> orchestratorOf(String sessionId) {
        return Optional.empty();
    }

    /** 대화가 고른 모델·생각 수준. 모르는 대화이거나 고른 것이 없으면 {@link Chosen#NONE}. */
    Chosen chosen(String sessionId);

    /**
     * 대화가 고른 모델·생각 수준을 통째로 바꾼다. 턴이 도는 동안은 바꾸지 않는다(턴 사이에만 바뀐다).
     *
     * @return 바꿨으면 true. 대화가 없거나 턴이 돌고 있으면 false
     */
    boolean choose(String sessionId, Chosen chosen);

    /** {@link #choose} 를 턴이 도는 중에도 — 다음 턴부터 쓰인다. */
    boolean chooseForNextTurn(String sessionId, Chosen chosen);

    /**
     * 사람의 말 하나부터 아래를 물린다(질문 고치기의 앞 절반) — 지우지 않고 표시만 한다. 그 말이 턴을 연 말이거나 에이전트를 부르지 않은
     * 말이면 그 Workflow 부터 뒤의 Workflow 가 통째로, 턴에 보탠 말이면 그 턴은 질문만 남기고 뒤의 Workflow 가 통째로 물러난다.
     * 이미 물러난 것은 다시 표시하지 않는다(처음 물러난 때가 남는다).
     *
     * @param entryId 그 말의 스트림 id
     */
    Retraction retract(String sessionId, String person, String entryId);

    /**
     * {@code person} 이 이 대화에서 본 것으로 지은 모델 메시지, 오래된 것부터 — 물러난 것은 빠지고 도는 턴은 지금까지 쓴 데까지다.
     * 도구 호출·결과의 짝은 맞추지 않는다(도구를 싣지 않는 읽기용이다).
     */
    List<LlmMessage> conversationOf(String sessionId, String person);

    /**
     * @param outcome     {@code NOT_FOUND}: 그런 말이 없거나 {@code person} 에게 보이지 않는다 · {@code NOT_PERSON_MESSAGE}: 사람의
     *                    말이 아니다 · {@code OTHERS_WORDS}: 물리면 다른 사람의 말이나 턴이 함께 물러난다
     * @param messages    물린 자리 아래의 말 수(이미 물러난 것 포함)
     * @param workflows   이번에 새로 물러난 Workflow 수
     * @param workflowIds 물린 자리에 든 Workflow — 질문만 남긴 것 포함. 도는 턴이 그 안이면 호출자가 멈춘다
     */
    record Retraction(Outcome outcome, int messages, int workflows, List<String> workflowIds) {

        public enum Outcome { RETRACTED, NOT_FOUND, NOT_PERSON_MESSAGE, OTHERS_WORDS }

        static Retraction refused(Outcome outcome) {
            return new Retraction(outcome, 0, 0, List.of());
        }
    }

    /** 그 사람이 참가자인 대화. 참가자가 아니거나 없거나 숨긴 것은 빈 값 — 셋을 가르지 않는다. */
    Optional<SessionInfo> find(String sessionId, String person);

    /** 여럿을 한 번에 읽는 {@link #find} — 거기서 빈 값일 것은 키가 없다. */
    Map<String, SessionInfo> findAll(Collection<String> sessionIds, String person);

    /**
     * 도구 호출 Node 하나의 결과 표 좌표들 — 그 Node 가 지금 {@code person} 에게 보일 때만(CNM-I19 의 참가자이고, 그 사람이 일으킨
     * Workflow 의 것이거나 Session 전체의 것이거나 공유된 것). 없거나 보이지 않으면 빈 값 — 둘을 가르지 않는다.
     *
     * @param entryId 스트림의 id(도구 호출 id)
     */
    Optional<List<Entry.ResultTable>> tablesOf(String sessionId, String workflowId, String entryId, String person);

    /**
     * 그 Session 의 에이전트 Workflow 의 답이 지금 {@code person} 에게 보이는가 — 참가자이고, 그 사람이 일으킨 것이거나 Session 전체의
     * 것이거나 공유된 것. 없거나 보이지 않으면 false — 둘을 가르지 않는다.
     */
    boolean workflowVisible(String sessionId, String workflowId, String person);

    /**
     * {@code person} 이 일으킨 에이전트 턴 하나와 같은 대화의 앞선 에이전트 턴들 — 발화 재작성의 재료다. 앞선 턴은 {@code person} 이
     * 그 턴의 질문을 칠 때 화면에 있던 만큼이다: 통째로 물러난 턴은 빠지고, 질문만 남기고 물러난 턴과 답이 그 사람에게 보이지 않는
     * 턴은 질문만 남는다. 도구 호출은 그 사람이 일으킨 턴의 것만 싣는다.
     *
     * @return 참가자가 아니거나 없거나 숨은 대화, 이 대화의 에이전트 턴이 아니거나 {@code person} 이 일으키지 않은 턴이면 빈 값
     */
    default Optional<TurnsUpTo> turnsUpTo(String sessionId, String workflowId, String person) {
        return Optional.empty();
    }

    /** @param prior 앞선 턴, 오래된 것부터 */
    record TurnsUpTo(List<RecordedTurn> prior, RecordedTurn subject) {
    }

    /**
     * @param question      턴을 연 사람의 말. 없으면 null
     * @param answer        그 턴의 마지막 에이전트 말. 없거나 그 사람에게 보이지 않으면 null
     * @param toolCalls     끝난 모양의 도구 호출, 일어난 순서대로 — 남이 일으킨 턴과 질문만 남는 턴은 비었다
     * @param modelMessages 모델이 주고받은 메시지, 순서대로 — 재작성의 대상 턴에만 있다
     */
    record RecordedTurn(String workflowId, String question, String answer, List<Entry.ToolCall> toolCalls,
                        List<LlmMessage> modelMessages) {
    }

    /**
     * 그 사람이 참가자인 대화를 최근 것부터 {@code limit} 개 + 다음 쪽이 있는지 알 수 있게 하나 더.
     *
     * @param search 제목에 이 글이 든 대화만(대소문자 무관 부분 일치). null 이면 거르지 않는다 — 다음 쪽도 같은 값으로 읽는다
     * @param cursor 이전 쪽의 {@link SessionInfo#cursor()}. 처음이면 null. 모르는 모양이면 {@link IllegalArgumentException}
     */
    List<SessionInfo> list(String person, String search, String cursor, int limit);

    /** {@link #list} 를 거르지 않고 읽되 기본 채팅이 끝낸 대화도 준다. */
    List<SessionInfo> listWithFinished(String person, String cursor, int limit);

    /**
     * 대화를 끝낸 것으로 적는다 — 사람의 목록에서 빠지고 나머지는 그대로다. 다음 말이나 턴, 고정이 되돌린다.
     *
     * @return 이 호출이 끝냈으면 true. 턴이 돌거나 지워졌거나 이미 끝낸 대화면 false
     */
    boolean finish(String sessionId);

    /**
     * 그 사람이 참가자인 대화 가운데 그 사람이 고정했거나, 턴이 돌거나, 띄워 둔 명령을 기다리거나, {@code working} 에 든 것 — 최근 것부터, 쪽 없이
     * 모두. 턴 없이 명령만 도는 것의 상태는 여기서 idle 이다.
     *
     * @param working 저장소는 모르고 부르는 쪽만 아는, 백그라운드 작업이 도는 대화
     */
    List<SessionInfo> standing(String person, Collection<String> working);

    /**
     * 그 사람의 확인할 메시지 — 그 사람의 답이나 승인을 기다리는 대화와, 읽음 표시 뒤에 다른 사람이나 트리거의 말이 온 대화. AI 대화와
     * 사람의 방이 함께 든다. 대화마다 한 줄, 나중에 온 것부터 모두다. 끝난 에이전트의 답은 까닭이 아니다.
     */
    List<ToCheck> toCheck(String person);

    /**
     * {@link #toCheck(String)} 와 같되, {@link #handedCards} 의 카드를 기다리는 것은 그 대화가 아니라 {@code defaultChat} 의 까닭이다 —
     * 카드가 거기에 서기 때문이다. 트리거의 말({@link ToCheck.Why#TRIGGER})은 들지 않는다. 그 대화에 사람의 말이 있으면 그 줄은 남는다.
     *
     * @param defaultChat 켜 둔 기본 채팅. null 이면 {@link #toCheck(String)} 와 같다
     */
    List<ToCheck> toCheck(String person, String defaultChat);

    /** 그 사람이 그 대화를 어디까지 읽었는가를 가르는 글 — 읽음이 앞으로 가면 달라진다. 대화와 방의 읽음을 함께 본다. */
    String readMark(String sessionId, String person);

    /** 그 id 의 질문이 이미 답을 받았는가 — 같은 id 로 아직 열린 질문이 있으면 아니다. */
    boolean questionAnswered(String sessionId, String questionId);

    /** 그 사람이 직접 시작하지 않은 턴이 그 사람을 기다리는 카드와 기다리지 않고 물어 둔 질문({@link #openQuestions}) 모두, 먼저 선 것부터. 기본 채팅 자신의 것과 방의 것은 아니다. */
    List<HandedCard> handedCards(String person, String defaultChat);

    /**
     * 그 대화의 입력창 위에 설 카드 — 그 대화의 턴이 그 사람을 기다리는 것과, {@code withHanded} 면 {@link #handedCards} 까지 한 줄로.
     * 기다리기 시작한 때(기록한 서버의 시각) 순이고, 때가 같으면 대화 안에서는 물은 차례, 대화 사이에서는 대화 id 순이다 — 어느 서버와
     * DBMS 가 답해도 같다.
     */
    List<HandedCard> waitingCards(String person, String sessionId, boolean withHanded);

    /** {@link #handedCards} 에 섰다가 사람이 답한 카드 가운데 나중 {@code limit} 개, 먼저 답한 것부터. */
    List<HandedCard> handedCardsAnswered(String person, String defaultChat, int limit);

    /**
     * {@link #handedCards} 에 섰던 카드 가운데 {@code defaultChat} 의 {@code turn} 바로 앞 턴이 시작한 뒤에 끝난 것, 먼저 끝난 것부터 —
     * {@code turn} 이 아직 모르는 것이다. 앞 턴이 없으면 없다.
     *
     * @param turn 도는 턴. 아직 서지 않았으면 null
     */
    List<HandedCard> handedCardsEnded(String person, String defaultChat, String turn, int limit);

    /**
     * @param entry   {@link Entry.Question} 이나 {@link Entry.Confirmation}
     * @param trigger 트리거가 연 턴의 것인가
     * @param at      섰을 때, 끝난 카드면 끝난 때(epoch ms)
     */
    record HandedCard(String sessionId, String title, String workflowId, Entry.Node entry, String visibility,
                      boolean trigger, long at) {
    }

    /** 트리거가 실패했거나 꺼졌다는 시스템의 말을 그 대화에 남긴다 — 기본 채팅에는 {@link #recordSaid} 로 남긴다. 그 주인의 읽음 표시는 움직이지 않는다. */
    void recordTriggerMessage(String sessionId, String owner, long triggerId, Entry.SystemMessage message);

    /**
     * 에이전트가 {@code person} 에게 한 말을 그 대화에 남긴다 — 턴이 아니고, 그 대화의 에이전트가 받는 대화에는 들지 않는다. 사람이 둘
     * 이상인 대화에서는 {@code person} 만 본다.
     */
    void recordSaid(String sessionId, String person, Entry.SystemMessage message);

    /** {@code since} 뒤에 {@link #recordSaid} 로 그 대화에 선 {@code person} 의 말, 오래된 것부터 마지막 {@code max} 개. */
    List<Said> saidSince(String sessionId, String person, Instant since, int max);

    /**
     * {@code person} 이 일으킨, {@code turn} 바로 앞 턴이 시작한 뒤에 {@link #recordSaid} 로 그 사람에게 선 말 — 그 대화의 에이전트가
     * 그 사람의 턴에서 아직 받지 못한 것이다. 앞 턴이 없으면 모두다.
     *
     * @param turn 도는 턴. 아직 서지 않았으면 null
     */
    List<Said> saidUntold(String sessionId, String person, String turn, int max);

    /** 트리거가 연 대화인가 — 그 첫 턴이 아직 서지 않은 동안에도 참이다. */
    boolean openedByTrigger(String sessionId);

    record Said(Instant at, Entry.SystemMessage message) {
    }

    /** 그 트리거가 마지막으로 턴을 돌렸거나 말을 남긴, 주인이 지금도 볼 수 있는 대화. */
    Optional<String> sessionOfTrigger(String owner, long triggerId);

    /**
     * 그 사람의 읽음 표시를 {@code at} 까지 올린다 — 뒤로 가지 않는다. 앞으로 갔을 때만 그 사람의 열린 목록 스트림(모든 인스턴스)에
     * 알린다.
     *
     * @param at epoch ms. null 이거나 서버의 지금보다 앞이면 서버의 지금 — 그 대화의 마지막 때가 지금보다 뒤로 저장됐으면 그때
     * @return 올린 뒤 저장된 값(요청보다 늦을 수 있다). 참가자가 아니거나 없거나 숨긴 대화면 빈 값 — 셋을 가르지 않는다
     */
    Optional<Long> markRead(String sessionId, String person, Long at);

    /**
     * 그 사람의 목록에 대화를 고정하거나 푼다. 바뀌었을 때만 그 사람의 열린 목록 스트림에 알린다.
     *
     * @return 지금 고정됐는가. 참가자가 아니거나 없거나 숨긴 대화면 빈 값
     */
    Optional<Boolean> pin(String sessionId, String person, boolean pinned);

    /**
     * 그 사람의 대화 목록 신호를 받는다 — 이 인스턴스와 다른 인스턴스에서 그 사람의 목록 줄이 바뀌었을 수 있을 때. {@code sink} 는
     * 막으면 안 된다.
     *
     * @return 구독을 끊는다. 두 번 불러도 된다
     */
    Runnable watchList(String person, Consumer<ListSignal> sink);

    /**
     * 대화 밖에 사는 그 대화의 설정(원격 서버)이 바뀌었다 — 참가자마다 목록 줄에 바뀜을 적어, 어느 인스턴스의 목록 스트림에도
     * {@code session.changed} 가 간다. 쓰기가 커밋된 뒤에 부른다. 알리지 못해도 바뀐 것은 남았다.
     */
    void markListChanged(String sessionId);

    /** 지금 참가자인 사람·에이전트를 들어온 순서대로. 참가자 줄이 하나도 없는 옛 대화는 소유자 한 사람과 기본 에이전트 하나다. */
    List<Member> members(String sessionId);

    /** 나간 참가자까지 포함한 {@code member id → 보일 이름} — 사람은 계정의 지금 이름이다. 이름을 모르는 참가자는 빠진다. */
    Map<String, String> memberNames(String sessionId);

    /**
     * 사람을 참가자로 더하고 대화 스트림에 {@code session.updated} 를 낸다. 이미 참가자면 이름만 갱신하고, 나갔던 사람이면
     * 다시 든다.
     *
     * @param displayName 보일 이름의 사본 — 계정이 없어진 뒤에만 보인다. null 이면 있던 이름을 둔다
     */
    Member addPerson(String sessionId, String personId, String displayName);

    /**
     * 에이전트를 참가자로 더한다. 1단계에서 대화의 에이전트는 최대 하나다.
     *
     * @throws AgentLimitException 이미 에이전트 참가자가 있을 때
     */
    Member addAgent(String sessionId, String name);

    /**
     * 사람 참가자를 내보낸다(나간 때를 적는다). 참가자인 사람이 하나도 남지 않으면 대화를 사람에게 숨긴다.
     *
     * @param actor 내보낸 사람 — 스스로 나갔으면 그 사람이다
     * @return 내보냈으면 true. 그런 사람 참가자가 없으면 false
     */
    boolean removePerson(String sessionId, String personId, String actor);

    /** 스스로 나간다. */
    default boolean removePerson(String sessionId, String personId) {
        return removePerson(sessionId, personId, personId);
    }

    /**
     * 사람의 말을 턴 없이 대화에 쌓는다 — 에이전트를 부르지 않은 말이다. 대화 스트림에 말·Node 완료 이벤트(턴 id 없음)를 낸다.
     *
     * @return 쌓은 말·Node
     */
    Entry.UserMessage recordPersonMessage(String sessionId, String personId, String text);

    /**
     * 보이스와 나눈 말의 한 토막을 턴 없이 대화에 남긴다 — 같은 id 로 다시 부르면 그 줄이 새 글이 된다. 이미 남은 것보다 말이 적으면 늦게
     * 닿은 옛 글이라 버린다.
     *
     * @param talkId UUID
     * @return 남은 뒤면 true. 그 id 가 다른 대화나 다른 사람의 것이면 아무것도 하지 않고 false
     */
    boolean keepVoiceTalk(String sessionId, String person, String talkId, List<Entry.VoiceTalk.Line> lines);

    /** {@link #keepVoiceTalk} 로 남은 토막. 이 대화에 이 사람이 남긴 것이 아니면 비어 있다. */
    Optional<Entry.VoiceTalk> voiceTalk(String sessionId, String person, String talkId);

    /**
     * 제목이 없는 대화면 사람의 말 앞부분으로 짓고 대화 스트림에 {@code session.updated} 를 낸다. 이미 제목이 있으면(사람이 바꾼 것
     * 포함) 두고 아무것도 내지 않는다.
     */
    void titleIfUntitled(String sessionId, String text);

    /**
     * 임시 제목(또는 빈 제목)이 그대로일 때만 자동 생성된 제목으로 갈아 끼운다 — 사람이 먼저 바꿨으면 덮지 않는다.
     */
    default boolean replaceTitleIf(String sessionId, String expected, String title) {
        return false;
    }

    /**
     * 사람이 정한 제목으로 바꾸고 대화 스트림에 {@code session.updated} 를 낸다 — 이후 첫 말이 덮지 않는다.
     *
     * @return 바꿨으면 true. 제목이 비었으면 false
     */
    boolean rename(String sessionId, String title);

    /**
     * 턴이 기다리지 않은 질문({@link Entry.Question#async}) 가운데 {@code person} 이 일으킨 턴이 물었고 아직 답하지 않은 것, 물은
     * 순서대로. 턴이 끝났어도 든다. 물러난 것은 들지 않는다.
     */
    List<OpenQuestion> openQuestions(String sessionId, String person);

    /** {@link #openQuestions} 에 들었다가 답한 것, 물은 순서대로. */
    List<Entry.Question> answeredQuestions(String sessionId, String person);

    /** @param workflowId 그것을 물은 턴 */
    record OpenQuestion(String workflowId, Entry.Question question) {
    }

    /**
     * {@link #openQuestions} 의 질문 하나에 답을 적고 스트림에 낸다. 여럿이 함께 불러도 하나만 true 를 받는다.
     *
     * @return 그런 질문이 없거나 이미 답했으면 false
     */
    boolean closeQuestion(String sessionId, String person, String questionId, String answer);

    /** {@link #closeQuestion} 을 되돌린다 — 답이 에이전트에게 가지 못했을 때. */
    void reopenQuestion(String sessionId, String person, String questionId);

    /** 대화 하나에 에이전트 참가자를 더 두려 했다. */
    final class AgentLimitException extends RuntimeException {
        public AgentLimitException(String message) {
            super(message);
        }
    }

    /**
     * {@code person} 에게 보이는 완료된 모양의 말·Node 를 오래된 것부터, {@code beforeEntryId} 앞의 {@code limit} 개(없으면 가장 최근
     * {@code limit} 개). 보이지 않는 말·Node 는 건너뜀 표시도 없이 없는 것과 같다.
     *
     * @throws IllegalArgumentException {@code beforeEntryId} 가 이 대화에 없거나 {@code person} 에게 보이지 않을 때
     */
    List<StoredEntry> entries(String sessionId, String person, String beforeEntryId, int limit);

    /**
     * 턴 하나의 말·Node 가운데 {@code person} 에게 보이는 것, 오래된 것부터 — 보이는 판정은 {@link #entries} 와 같고 물러난 것은 빠진다.
     * 그 사람이 참가자가 아니거나 없거나 숨긴 대화면 빈 목록이다.
     */
    default List<StoredEntry> turnEntries(String sessionId, String workflowId, String person) {
        if (find(sessionId, person).isEmpty()) {
            return List.of();
        }
        return entries(sessionId, person, null, Integer.MAX_VALUE).stream()
                .filter(e -> workflowId.equals(e.workflowId()) && !e.retracted()).toList();
    }

    /**
     * {@link #turnEntries} 가운데 도는 턴이 지금 하는 일을 말하는 것 — 계획과 아직 도는 도구 호출만. 화면이 몇 초마다 읽으므로 턴이 길어도
     * 끝난 호출의 결과는 읽지 않는다.
     */
    default List<StoredEntry> turnNow(String sessionId, String workflowId, String person) {
        return turnEntries(sessionId, workflowId, person).stream().filter(e -> e.entry() instanceof Entry.Plan
                || e.entry() instanceof Entry.ToolCall call && "running".equals(call.state())).toList();
    }

    /**
     * {@code person} 의 스트림을 붙인다 — {@code afterSeq} 뒤의 말·Node·Workflow 이벤트를 사건 기록에서 다시 만들어 돌려주고, 같은 순간부터
     * 이 인스턴스가 쓴 이벤트와 다른 인스턴스가 쓴 이벤트(사건 기록에서 읽어)를 {@code sink} 로 보낸다. {@code sink} 는 막으면 안 된다(락 안에서 불린다).
     *
     * <p>번호는 그 사람이 본 이벤트의 순번이다 — 보이지 않는 이벤트가 번호의 빈틈으로 드러나지 않는다.
     *
     * @param afterSeq 이 사람이 마지막으로 본 SSE id. 처음이면 0
     */
    Attachment attach(String sessionId, String person, long afterSeq, Consumer<FeedEvent> sink);

    /**
     * 처음 여는 스트림을 최근 {@code turns} 턴부터 붙인다 — 나머지는 {@link Attachment#earlier} 를 들고 {@link #earlierEvents} 로 읽는다.
     * 도는 턴은 그보다 앞에서 시작했어도 처음부터 든다.
     */
    Attachment attachRecent(String sessionId, String person, int turns, Consumer<FeedEvent> sink);

    /**
     * {@code upToSeq} 번까지에서 마지막 {@code turns} 턴의 이벤트 — 번호와 모양은 {@link #attach} 의 재생과 같고, 말·Node 는 처음 선 쪽에만
     * 든다.
     */
    EventPage earlierEvents(String sessionId, String person, long upToSeq, int turns);

    /** @param earlier 이 쪽 바로 앞 이벤트의 번호 — 다음 {@link #earlierEvents} 에 준다. 앞이 없으면 0 */
    record EventPage(List<FeedEvent> events, long earlier) {
    }

    /**
     * 에이전트가 {@code person} 의 턴에서 받을 대화 기록. 대화에 요청자만 보는 말·Node 가 하나도 없으면 비어 있다 — 호출자가 가진
     * 기록이 이미 모두에게 같다. 있으면 {@code person} 에게 보이는 말·Node 로만 만든 메시지다.
     */
    Optional<List<LlmMessage>> historyFor(String sessionId, String person);

    /**
     * 턴의 에이전트 메시지와, 결과 표를 가진 도구 호출(좌표와 머리만 화면에 나간다)을 대화에 공유한다 — 다른 도구 호출·결과는 요청자만
     * 보는 채로 남는다. 한 방향이고 멱등이다.
     *
     * @param person 공유를 요청한 사람 — 그 턴을 일으킨 사람만 공유한다
     */
    Shared share(String sessionId, String workflowId, String person);

    /**
     * @param outcome {@code SHARED}: 새로 공유했다 · {@code NOTHING}: 공유할 것이 없다(이미 공유했거나 처음부터 모두에게 보인다) ·
     *                {@code NOT_FOUND}: 그런 턴이 없거나 {@code person} 이 일으킨 턴이 아니다 — 둘을 가르지 않는다 ·
     *                {@code RUNNING}: 턴이 아직 돈다
     * @param entries   새로 공유한 말·Node 의 수
     */
    record Shared(Outcome outcome, int entries) {

        public enum Outcome { SHARED, NOTHING, NOT_FOUND, RUNNING }
    }

    /**
     * 대화가 고른 것.
     *
     * @param model  등록한 모델의 id. null 이면 고른 것이 없다 — 대화를 만든 사람의 기본이 답한다
     * @param effort none·low·medium·high. null 이면 고른 것이 없다 — 모델의 것이다
     */
    record Chosen(String model, String effort) {
        public static final Chosen NONE = new Chosen(null, null);
    }

    /**
     * @param messages    모델이 받는 대화. 처음 여는 대화면 빈 목록
     * @param cutOffWorkflowId 대화의 마지막 턴이 소유 프로세스를 잃어 끊긴 턴이면 그 턴 id, 아니면 null — 사람에게 끊김을 보이는 데
     *                     쓴다. 끊긴 턴의 결과 없는 도구 호출은 이미 "결과 미상"으로 채워져 {@code messages} 에 있다
     */
    record Opened(String orchestratorSessionId, List<LlmMessage> messages, String cutOffWorkflowId) {

        public Opened(String orchestratorSessionId, List<LlmMessage> messages) {
            this(orchestratorSessionId, messages, null);
        }
    }

    /**
     * @param state      {@code idle | running | asking} — 읽는 사람에게 보이는 대로(남의 질문 대기는 running)
     * @param updatedAt  epoch ms
     * @param cursor     이 대화 다음 쪽을 여는 값
     * @param ownerId    대화를 만든 사람의 키
     * @param title      아직 짓지 않았으면 null
     * @param startedAt  epoch ms
     * @param answeredAt 읽는 사람에게 보이는 마지막 에이전트 답이 끝난 때(epoch ms). 없으면 null
     * @param readAt     읽는 사람의 읽음 표시(epoch ms). 읽은 적 없으면 null
     * @param pinned     읽는 사람이 고정했다
     * @param room       사람의 방이다 — 말하기·읽음·참가자는 방의 길({@link RoomStore})로만 바꾼다
     * @param saidAt     에이전트가 {@code CallHuman} 으로 한 마지막 말이 선 때(epoch ms) — {@code answeredAt} 에도 든다. 없으면 null
     * @param triggerAnsweredAt 읽는 사람의 트리거가 연 턴의 마지막 답이 끝난 때(epoch ms) — {@code answeredAt} 에도 든다. 없으면 null
     */
    record SessionInfo(String id, String state, long updatedAt, String cursor, String ownerId,
                       String title, long startedAt, Long answeredAt, Long readAt, boolean pinned, String groupId,
                       boolean room, Long saidAt, Long triggerAnsweredAt) {

        public SessionInfo(String id, String state, long updatedAt, String cursor, String ownerId,
                           String title, long startedAt, Long answeredAt, Long readAt, boolean pinned, String groupId) {
            this(id, state, updatedAt, cursor, ownerId, title, startedAt, answeredAt, readAt, pinned, groupId, false, null, null);
        }

        public SessionInfo(String id, String state, long updatedAt, String cursor, String ownerId,
                           String title, long startedAt, Long answeredAt, Long readAt, boolean pinned) {
            this(id, state, updatedAt, cursor, ownerId, title, startedAt, answeredAt, readAt, pinned, null);
        }

        public SessionInfo withState(String state) {
            return new SessionInfo(id, state, updatedAt, cursor, ownerId, title, startedAt, answeredAt,
                    readAt, pinned, groupId, room, saidAt, triggerAnsweredAt);
        }

        /** 사람의 말은 세지 않는다 — 읽지 않은 에이전트 답이 있을 때만이다. */
        public boolean unread() {
            return answeredAt != null && (readAt == null || answeredAt > readAt);
        }
    }

    /**
     * 확인할 메시지의 한 줄.
     *
     * @param at   그 까닭이 생긴 때(epoch ms) — 기다리기 시작했거나 마지막 말이 온 때
     * @param from 기본 채팅의 줄이면 가장 나중에 기다리기 시작한 카드의 대화. 그 카드가 기본 채팅 자신의 것이거나 다른 줄이면 null
     * @param tagged 방에서 이 사람이 읽지 않은 남의 말이 이 사람을 태그했다
     */
    record ToCheck(SessionInfo session, Why why, long at, String from, boolean tagged) {

        public enum Why {
            /** 답하거나 승인할 때까지 남는다 — 읽기만 해서는 빠지지 않는다. */
            WAITING,
            /** 다른 사람이 말했거나 답을 공유했다. */
            WORDS,
            /** 시켜 둔 일이 답했거나, 실패했거나, 꺼졌다. */
            TRIGGER
        }
    }

    /**
     * 대화 목록 신호 하나.
     *
     * @param readAt 읽음 표시가 앞으로 갔으면 그 값(epoch ms). null 이면 그 대화의 목록 줄이 바뀌었을 수 있다는 신호다
     */
    record ListSignal(String sessionId, Long readAt) {
    }

    /**
     * 참가자 한 명.
     *
     * @param id       사람이면 사람 키, 에이전트면 에이전트 참가자 id — 말·Node 의 작성자 id 와 같은 값이다
     * @param kind     {@code person | agent}
     * @param name     계정의 지금 이름(사람) 또는 에이전트 이름. 모르면 null
     * @param joinedAt epoch ms
     * @param stopped  회수·만료·삭제되어 쓸 수 없는 계정의 사람이다
     */
    record Member(String id, String kind, String name, long joinedAt, boolean stopped) {

        public static final String PERSON = "person";
        public static final String AGENT = "agent";

        public Member(String id, String kind, String name, long joinedAt) {
            this(id, kind, name, joinedAt, false);
        }

        public boolean isPerson() {
            return PERSON.equals(kind);
        }
    }

    /**
     * @param workflowId     속한 턴. 턴 없이 쌓인 말·Node 가면 null
     * @param completed  말·Node 가 끝났다(완료 이벤트가 났다)
     * @param workflowStatus 이 말·Node 가 속한 턴의 상태 — {@code running | completed | interrupted | failed | error}
     * @param authorKind {@code person | agent}
     * @param authorId   사람 키 또는 에이전트 참가자 id
     * @param visibility {@code requester | session} — 호출자가 읽은 때의 보이는 범위
     * @param retracted  질문 고치기로 물러난 말이다 — 물러난 Node 는 읽기에 오지 않는다
     * @param at         끝난 때(끝나지 않았으면 시작한 때), epoch millis. 모르면 null
     */
    record StoredEntry(String workflowId, Entry entry, boolean completed, String workflowStatus, String authorKind,
                       String authorId, String visibility, boolean retracted, Long at) {

        public StoredEntry(String workflowId, Entry entry, boolean completed, String workflowStatus, String authorKind,
                           String authorId, String visibility) {
            this(workflowId, entry, completed, workflowStatus, authorKind, authorId, visibility, false, null);
        }
    }

    /**
     * @param replay   {@code afterSeq} 뒤에 놓친 이벤트, 낸 순서대로
     * @param state    지금 대화 상태
     * @param stateSeq {@code state} 를 알릴 때 쓸 번호 — {@code afterSeq} 와 replay 의 어떤 번호보다 크다
     * @param detach   구독을 끊는다. 두 번 불러도 된다
     * @param earlier  replay 바로 앞 이벤트의 번호 — 최근 것만 붙인 스트림에서 남은 앞이 있을 때. 없으면 0
     */
    record Attachment(List<FeedEvent> replay, String state, long stateSeq, Runnable detach, long earlier) {
    }
}
