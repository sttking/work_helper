package com.daquv.quvi.agent.common;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.CancelScope;

import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * Tool-calling 에이전트의 루프 인프라 상태 — domain 무관한 공통 필드만 둔다. domain 별 state 는
 * 이 객체를 상속이 아니라 composition 으로 보유하고 {@code @Delegate} 로 접근자를 노출한다.
 */
@Slf4j
@Data
@NoArgsConstructor
public class ToolCallingAgentContext {

    /** 한 사용자 요청에 1개. */
    private String workflowId;

    private String nodeId;

    /**
     * {@code "NL2SQL"} / {@code "NL2SQL_RESUME"} / {@code "TEST"} / {@code "QUVI_BOT"} …
     * 진입 boundary(controller·service)가 <b>1회만</b> 세운다 — node 안에서 바꾸면 진입별 게이트가
     * 중간에 갈린다. 미설정이면 기본 분류로 떨어진다.
     */
    private String workflowType;

    /**
     * 설정·semantic-layer·DB 조회의 기준이 되는 신원. 여기서 범위를 유도한다.
     *
     * <p>MCP per-user 인증에는 쓰지 않는다 — 그 용도는 {@link #actingUserId} 다. 두 값은 같을 때가
     * 많지만 같다고 가정하면 안 된다 — 가정하면 다른 사용자의 신원으로 조회가 나간다.
     */
    private String userId;

    /**
     * 인증된 실제 행위자(resource owner, quvi_user PK). MCP per-user OAuth grant 선택 전용.
     *
     * <p>{@link #userId} 와 구분: actingUserId 는 진입 boundary 의 인증된 호출자 그대로다. 각 진입(chat/direct
     * nl2sql/quvibot/report)이 1회 set 한다. MCP OAUTH 도구는 이 값으로 grant 를 고르며, 비면(null/blank)
     * 하위 credential provider 가 fail-closed 한다 — tenant 키 폴백 없음.
     */
    private String actingUserId;

    /**
     * 이 turn 이 사람에게 쓰는 문장(실패·중단)의 언어 — {@link #actingUserId} 의 사람이 고른 언어, 없으면 배포 언어. 진입이
     * actingUserId 와 함께 세운다. null 이면 한국어다(언어를 세우지 않는 진입).
     */
    private UiLanguage uiLanguage;

    /**
     * Audit Log 의 Actor 가 {@link #actingUserId} 가 아닐 때 그 이름 — 사람 없이 도는 agent 가 남의 신원으로 읽으면서 자기
     * 이름으로 기록될 때만 세운다. null = actingUserId. Tool Policy 판정에는 쓰지 않는다.
     */
    private String auditActor;

    /** 이 호출의 Audit Log 줄에 적을, 행위자가 지금 선 Universe. null 이면 줄에 적지 않는다. */
    private Long auditUniverseId;

    /**
     * 이번 요청이 신원과 함께 실어 온 권한 속성 — Access Rule 의 {@code {{변수}}} 를 채우고
     * {@code deny} 조건을 판정하는 재료다.
     *
     * <p><b>신원 옆자리인 것이 계약이다.</b> 값의 수명이 이 상태의 수명이고, 어디에도 영속되지
     * 않는다. 진입 boundary 가 요청 스레드에서 1회 <b>복사</b>해 세운다 — 스레드를 따라가게 두면
     * 풀린 스레드에 남아 다음 요청이 남의 권한값을 본다. 되물음 재개도 <b>그때의 요청</b>이 실어
     * 온 것으로 덮어쓴다.
     *
     * <p>빈 값이 정상값이다 — 속성을 안 싣는 호출자에서는 placeholder 가 종전대로 남는다.
     */
    private RequestAttributes requestAttributes = RequestAttributes.empty();

    /**
     * 이 실행에 실릴 custom memory — {@code custom_context} 를 format field 로 선언한 프롬프트의 그 자리로
     * 가는 재료다. 블록으로 굳히는 것은 프롬프트 빌더가 node 마다 한다: 항목이 자기가 실릴 node 를 고르므로
     * 한 실행 안에서도 node 마다 값이 다르다.
     *
     * <p>거처가 여기인 것이 계약이다 — custom context는 어느 agent 의 것도 아니라, domain state
     * 가 아니라 다섯 agent 가 공유하는 이 자리에 산다. 빈 목록이 정상값이다.
     */
    private List<CustomMemory> customMemories = new ArrayList<>();

    /**
     * 이 실행에서 당길 수 있는 skill 후보(Product skill 과 custom skill) — 이름과 적용 조건이 카탈로그로 상주하고, 본문은
     * {@code Skill} 도구로 로드하기 전까지 실리지 않는다.
     *
     * <p>⛔ 이 목록이 곧 로드 가능한 범위다. 소유·활성 상태·개인 컨텍스트 토글 판정은 진입에서
     * 이미 끝나 있고, 핸들러가 그것을 다시 하면 판정이 두 곳에 산다.
     */
    private List<SkillCatalogs.Skill> skills = new ArrayList<>();

    /**
     * 이 실행에서 로드된 skill 이름. 로드 순서 보존: 프롬프트에 실리는 순서이고 응답·로그의 재현성이다.
     */
    private final Set<String> loadedSkills = new LinkedHashSet<>();

    /**
     * {@link #customMemories} 중 어느 node 의 주입 자리에 실제로 실린 것. 해소된 것과 다르다 — 그 memory 를 고른 node 가 이번
     * 실행에 돌지 않았거나 그 node prompt 에 자리가 없으면 해소되고도 실리지 않는다. 관측 기록이 "실렸다" 고 말하는 근거다.
     * 뒤 단계 node 들이 병렬로 prompt 를 만들어 동시 쓰기에 안전한 집합이다.
     */
    private final Set<CustomMemory> injectedMemories = ConcurrentHashMap.newKeySet();

    /**
     * 아직 안 실린 skill 이면 로드하고 {@code true}. 이미 실렸으면 {@code false} — 재로드가 본문을
     * 다시 실으면 같은 지시가 프롬프트에 두 번 들어간다.
     */
    public boolean loadSkillIfAbsent(String name) {
        if (name == null || name.isBlank() || !loadedSkills.add(name)) {
            return false;
        }
        if (onSkillsChanged != null) {
            try {
                onSkillsChanged.accept(Set.copyOf(loadedSkills));
            } catch (RuntimeException e) {
                log.warn("로드된 skill 영속 실패 — 재연결 시 다시 로드해야 한다: {}", e.toString());
            }
        }
        return true;
    }

    /**
     * nullable. skill 이 새로 로드될 때마다 호출되어 session 에 영속시킨다 — 취소된 turn 에서도 로드가
     * 살아남아야 재연결 후 도구가 사라지지 않는다(활성 branch 포인터와 같은 이유).
     */
    private Consumer<Set<String>> onSkillsChanged;

    /** 루프 종료 조건 판정에 쓰인다. */
    private String currentTool;

    /** LLM-side ID — 한 iteration 에 tool call 이 여럿일 때 progress 이벤트의 귀속처. */
    private String currentToolCallId;

    // 함께 실행되는 호출들은 위 필드 하나를 나눠 쓸 수 없다 — 그동안 각 호출의 id 는 그 호출을 돌리는 스레드에 묶인다.
    // context 를 함께 묶는 이유: 그 스레드에서 도는 다른 agent 의 state 가 남의 호출 id 를 읽지 않게.
    private static final ThreadLocal<CallOnThread> CALL_ON_THREAD = new ThreadLocal<>();

    private record CallOnThread(ToolCallingAgentContext context, String toolCallId) {}

    @FunctionalInterface
    public interface CallIdBinding extends AutoCloseable {
        @Override
        void close();
    }

    public String getCurrentToolCallId() {
        CallOnThread bound = CALL_ON_THREAD.get();
        return bound != null && bound.context() == this ? bound.toolCallId() : currentToolCallId;
    }

    private String finalAnswer;

    private String errorAnswer;

    /**
     * 예외를 {@link #errorAnswer} 로 접은 node 가 판정한 그 실패의 분류 — 답 문장(일반 문구)만으로는 창 초과·그 밖의 LLM 실패를
     * 가르지 못한다. {@link #setErrorAnswer} 가 지운다: 다른 문장에 옛 분류가 붙어 남지 않게.
     */
    @Setter(AccessLevel.NONE)
    private String failureCategory;

    public void setErrorAnswer(String errorAnswer) {
        this.errorAnswer = errorAnswer;
        this.failureCategory = null;
    }

    /** {@code AskUserQuestion} 이 세운 질문 — 서 있으면 이 turn 은 그 질문으로 끝난다. 재개나 새 turn 이 지운다. */
    private List<UserQuestion> pendingQuestions;

    /**
     * ⚠️ <b>동시성 장치가 없는 것은 의도다</b> — 한 turn 의 node 루프가 같은 스레드에서 순차 실행되고
     * 이 리스트를 만지는 경로도 그 스레드뿐이다. cross-thread 로 읽으려면 먼저 그 전제를 깨야 한다.
     */
    private List<ConversationMessage> conversationMessages = new ArrayList<>();

    /**
     * 직전 LLM 응답의 입력 토큰 실측치 ({@code usage.inputTokens}). 모델 context window
     * 대비 압축 임계 판정용 — char 추정과 달리 provider 가 실제로 센 값이다.
     * null = 이번 turn 에 아직 실측 없음. usage 를 주지 않은 응답은 이 값을 건드리지 않는다 — 그때의 측정은
     * {@link #lastInputChars}. 측정(LLM node)과 판정(executor) 스레드가 다를 수 있어 volatile.
     */
    private volatile Integer lastInputTokens;

    /**
     * 직전 LLM 응답이 usage 를 주지 않았을 때 그 호출이 보낸 대화의 char 수 — 압축 임계 판정이 1 char 를 1 토큰으로
     * 본다. usage 를 준 응답이 오면 null 로 돌아간다. null 이 아니면 {@link #lastInputTokens} 보다 새 측정이다.
     */
    private volatile Integer lastInputChars;

    private List<ToolHistoryEntry> toolHistory = new ArrayList<>();

    /**
     * 정책이 막은 호출 시도들. toolHistory 와 분리돼 있어 프롬프트·감사 경로는 이것을 보지 않는다
     * ({@link RefusedToolCall} 참고).
     */
    private List<RefusedToolCall> refusedToolCalls = new ArrayList<>();

    /**
     * node 경계 대화 체크포인트 (optional, nullable). 각 node(LLM 라운드) 완료 직후 현재
     * {@code conversationMessages} 로 호출되어, 취소 시 마지막 완료 node 까지 보존되도록 session
     * history 를 갱신한다.
     */
    private Consumer<List<ConversationMessage>> conversationCheckpoint;

    /**
     * node 경계 대화 저장 — 이어 가기의 원본이라 <b>던진 예외가 turn 을 실패시킨다</b>. {@link #conversationCheckpoint}
     * 와 달리 실패를 삼키지 않는다: 저장하지 못한 채 더 나아가면 죽은 뒤 이어 갈 자리가 그 앞 node 에 머문다.
     */
    private Consumer<List<ConversationMessage>> durableCheckpoint;

    /**
     * 협조적 취소 체크 (optional, nullable). 실행 컴포넌트가 매 iteration 경계에서 호출해
     * {@code true} 면 즉시 중단한다. 보통 {@code () -> AgentCancellationRegistry.isCancelled(workflowId)}
     * 가 주입된다 (단일 소유권 레지스트리). 모든 domain state 가
     * {@code @Delegate} 로 이 필드의 getter/setter 를 노출한다.
     */
    private Supplier<Boolean> cancellationCheck;

    /**
     * 이 turn 의 취소 (optional, nullable). 이 turn 이 띄운 하위 실행(Eval Run 등)은 {@link #cancellationCheck} 를 물어
     * 기다리지 않고 여기 hook 을 걸어 취소를 그 순간 받는다. 미설정이면 하위 실행은 폴링으로만 취소를 본다.
     */
    private CancelScope cancelScope;

    /** Native API 대화 메시지 추가. */
    public void addConversationMessage(ConversationMessage message) {
        if (this.conversationMessages == null) {
            this.conversationMessages = new ArrayList<>();
        }
        this.conversationMessages.add(message);
    }

    public void addToolHistory(String reasoning, String toolCall, String toolResponse) {
        if (this.toolHistory == null) {
            this.toolHistory = new ArrayList<>();
        }
        this.toolHistory.add(new ToolHistoryEntry(reasoning, toolCall, toolResponse));
    }

    public void addRefusedToolCall(String toolCall, String reasonCode) {
        if (this.refusedToolCalls == null) {
            this.refusedToolCalls = new ArrayList<>();
        }
        int position = this.toolHistory != null ? this.toolHistory.size() : 0;
        this.refusedToolCalls.add(new RefusedToolCall(position, toolCall, reasonCode));
    }

    /**
     * 앱 내부 구간별 누적 소요시간 (진단 전용). 후처리 node 가 <b>병렬</b>로 돌기 때문에 여러
     * 스레드가 동시에 더한다 — 그래서 동시성 컨테이너이고 배열 갱신을 잠근다.
     */
    @Getter(AccessLevel.NONE)
    private final Map<String, long[]> stageTimings = new ConcurrentHashMap<>();

    /** 이름이 같으면 합산된다. 어떤 예외도 던지지 않는다 — 계측이 본 작업을 깨선 안 된다. */
    public void recordStage(String stage, long elapsedMs) {
        if (stage == null || elapsedMs < 0) {
            return;
        }
        long[] acc = stageTimings.computeIfAbsent(stage, k -> new long[2]);
        synchronized (acc) {
            acc[0]++;
            acc[1] += elapsedMs;
        }
    }

    /** 느린 구간이 앞에 오는 스냅샷. 호출 시점의 복사본이라 이후 갱신에 영향받지 않는다. */
    public List<StageTiming> stageTimings() {
        List<StageTiming> out = new ArrayList<>();
        for (Map.Entry<String, long[]> e : stageTimings.entrySet()) {
            long[] acc = e.getValue();
            synchronized (acc) {
                out.add(new StageTiming(e.getKey(), acc[0], acc[1]));
            }
        }
        out.sort(Comparator.comparingLong(StageTiming::totalMs).reversed());
        return out;
    }
}
