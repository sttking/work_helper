package com.daquv.quvi.agent.common;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import com.daquv.quvi.service.agentcustomcontext.CustomContextSelection;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AccessLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Delegate;
import lombok.extern.slf4j.Slf4j;

import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.agent.tool.ExecutedSqlLog;
import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.daquv.quvi.agent.common.tool.workspace.WorkspaceToolState;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.common.tool.BranchOpener;
import com.daquv.quvi.service.tool.BranchWriteTarget;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.prospector.ProspectorReadRecords;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.write.WriteTrail;

/**
 * 운영자 agent (Semantic Layer 자동 튜닝 agent) domain state.
 *
 * <p>{@code AbstractToolCallingNode} 가 요구하는 cross-cutting 인프라는
 * {@link ToolCallingAgentContext} 위임으로 제공하고, 본 클래스는 운영자 agent domain 필드만
 * 보유한다 — 사용자 지시, 루프 메모리(테스트 결과 누적·context reset 메타), 자식 nl2sql
 * Workflow 매핑, 중단 체크 등.
 *
 * <p>NL2SQL domain 은 {@link com.daquv.quvi.agent.nl2sql.Nl2sqlAgentState} 를 별도로 사용한다. agent 가 실행하는
 * 자식 테스트들은 각자 별도의 {@code Nl2sqlAgentState} 인스턴스를 갖는다.
 *
 */
@Slf4j
@Data
@NoArgsConstructor
public class AgentState implements ToolState, BranchWriteTarget, WorkspaceToolState {

    @Delegate
    private final ToolCallingAgentContext context = new ToolCallingAgentContext();

    @Override
    public ToolCallingAgentContext agentContext() {
        return context;
    }

    // ===== 사용자 입력 =====

    /** agent 에 대한 사용자 지시 (튜닝 목표 등). */
    private String inputQuestion;

    /** 이 turn 이 SQL 을 보낼 기본 좌표 — ExecuteSql 을 싣는 진입마다 시작점에서 푼다. null 이면 handler 가 호출마다 푼다. */
    private StartCoordinate startCoordinate;

    // ===== 편집 session 상태 =====

    /** agent 가 편집 중인 SL branch version. 편집 도구·runTest 가 타겟으로 사용. */
    private Long versionId;

    /**
     * main 위에서 시작한 turn 이 처음 쓰는 순간 부를 fork — 새 Branch 의 versionId 를 돌려준다. 이미 Branch 위면 null 이다.
     * MCP 정방향만 쓴다: 그 표면은 Branch 를 agent 에게 맡기지 않는다.
     */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private transient Supplier<Long> branchForWrite;

    /**
     * main 위의 대화가 CreateBranch 로 Branch 를 여는 길 — 있으면 main 은 보호돼 쓰기가 거절된다. 이미 Branch 위거나 연 뒤면
     * null 이다. {@link #branchForWrite} 와 함께 서지 않는다.
     */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private transient BranchOpener branchOpener;

    /** 이 state 에서 Branch 쓰기 도구가 실제로 쓴 적이 있는가 — 거절·실패·확인 요구에서 멈춘 호출은 세지 않는다. */
    private boolean wroteToBranch;

    /** nullable. 처음 쓴 순간 한 번 부른다 — 끊겼다 이어 도는 run 은 새 state 라 "썼다" 를 밖에 남겨야 잇는다. */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private transient Runnable onFirstBranchWrite;

    /** 이 turn 이 속한 agent session — 파일 작업 공간의 키. 첫 turn 전 첨부가 없었으면 null 일 수 있다. */
    private String sessionId;

    /**
     * 이 node 의 모델이 그림을 받는가 — turn 시작에 node 의 LLM 으로 정한다. Bash 의 view 가 그림을 보일지 가른다. 처음 묻는
     * 모델이면 provider 에 한 번 물어 보느라 블로킹하므로, 그림을 보일 때만 {@link #isImageInput()} 을 부른다.
     */
    private BooleanSupplier imageInput = () -> false;

    /** Bash 한 번이 싣는 출력의 양 — turn 시작에 node 의 LLM 으로 정한다. null 이면 handler 의 fallback 예산. */
    private ReadBudget readBudget;

    /** ExecuteSql 이 실행한 문장 — 번호는 session 의 것이라 turn 마다 새 state 로 복원된다. */
    @Getter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final ExecutedSqlLog executedSqlLog = new ExecutedSqlLog();

    /** Bash 의 view 가 연 그림 — 이 iteration 의 tool 결과 뒤에 user 메시지로 붙는다. */
    private final List<ConversationMessage> followUpMessages = new ArrayList<>();

    /**
     * MCP 표면에서 온 호출인가 — 그 channel 에는 사람에게 카드를 내밀 화면이 없다. 콘솔에서 사람의 확인을 받는
     * 도구(제안 카드)는 이 값을 보고 카드 대신 Suggestion 큐나 사람에게 줄 가이드로 답한다.
     */
    private boolean viaMcp;

    /**
     * 사람에게 확인을 받을 길이 있는가 — 콘솔은 카드로, MCP 표면은 부른 client 를 거친 elicitation 으로 묻는다(MSF-C8). 사람 없이
     * 연 turn(Conversation Trigger 의 turn, Question 의 답으로 고치는 run)에는 없다.
     */
    public boolean hasScreenForCards() {
        return !WorkflowType.BOT_TRIGGER.equals(getWorkflowType())
                && !WorkflowType.SURVEY_ANSWER.equals(getWorkflowType());
    }

    /**
     * Suggestion 의 [반영]·카드가 부른 호출인가 — custom memory·skill 은 Branch 위의 Universe 소유 항목만 겨눈다. 누른 사람의
     * 개인 항목은 Branch 밖이라 고치면 Pull Request 없이 바로 돌고, 반영 기록은 그 Branch 에 적혀 거짓이 된다.
     */
    private boolean suggestionApply;

    /** 확인 카드의 [적용] 이 부른 호출인가 — 함께 바뀌는 것을 본 사람이 누른 것이다. */
    private boolean confirmCardApply;

    /**
     * 이 호출의 쓰기 줄이 남길 물은 길({@link WriteTrail#via}) — MCP 운영자 표면의 호출과 그 elicitation 의 답이 세운다. 콘솔 대화 화면의
     * 카드는 null 이다.
     */
    private String writeVia;

    /**
     * 확인 카드의 [적용] 에 사람이 넣어 보낸 비밀 칸 이름 → 값. 카드 인자와 따로 와서 tool 인자·Audit Log·대화에 실리지 않는다. 카드가
     * 아닌 호출에서는 빈 map 이다.
     */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @JsonIgnore
    private transient Map<String, String> cardSecrets = Map.of();

    /**
     * 확인 카드의 [적용] 이 발급한 비밀이 모이는 곳 — 누른 사람의 카드에만 돌아간다. null 이면 원문을 보일 카드가 없는 호출(agent 의
     * 호출, MCP 의 사람 결정)이라 비밀을 발급하는 저장은 거절된다.
     */
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @JsonIgnore
    private transient List<IssuedSecret> issuedSecrets;

    /**
     * 확인을 요구하는 도구가 confirm 을 실행으로 읽는가 — 사람이 누른 반영일 때만이다. agent 가 넘긴 confirm 은 미리보기에서
     * 멈춘다: 함께 지워지거나 다시 쓰이는 것을 agent 혼자 결정하게 두지 않는다.
     */
    public boolean confirms(Boolean confirm) {
        return (suggestionApply || confirmCardApply) && Boolean.TRUE.equals(confirm);
    }

    /** viaMcp 일 때 이 호출의 client 가 사람에게 물을 수 있는가(form elicitation) — 호출마다 세운다. */
    private boolean mcpClientCanAsk;

    /**
     * viaMcp 일 때 Eval Case Suggest 도구가 큐 대신 확인 카드를 세우는가 — 배포가 켰고, client 가 물을 수 있고, 부른 사람이 Eval Case
     * 변경을 반영할 수 있을 때만 참이다. 호출마다 세운다.
     */
    private boolean evalCaseApplyOnConfirm;

    // 콘솔은 카드로, MCP 운영자 표면은 그 호출의 client 가 밝힌 form elicitation 으로 묻는다. elicitation 을 밝히지 않은
    // client 의 쓰기를 물었다고 남기면 아무에게도 묻지 않은 질문이 Audit Log 에 선다 — 묻지 않고 거절한다.
    @Override
    public boolean canAskPerson() {
        return viaMcp ? mcpClientCanAsk : hasScreenForCards();
    }

    @Override
    public boolean approvesWrite() {
        return confirmCardApply;
    }

    @Override
    public WriteTrail writeTrail() {
        return writeVia == null ? WriteTrail.NONE : WriteTrail.via(writeVia);
    }

    /** viaMcp 일 때 그 MCP session — 이 session 이 큐에 남긴 Suggestion 이 한 목록으로 묶인다. */
    private String mcpSessionId;

    /** viaMcp 일 때 부른 agent 가 밝힌 자기 turn 의 Workflow id — quvi-data 의 Workflow 가 아니다. 밝히지 않은 client 면 null. */
    private String callingWorkflowId;

    /**
     * ExecuteSql 이 보관(load)한 결과가 사는 Query Scope — 세션 하나에 하나다. null 이면 호출 사이에 아무것도 들지 않는
     * 자리라 보관도 분석 함수도 없다.
     */
    private String queryScope;

    /** 이 session 에서 완료된 runTest 횟수 — Eval Run label 의 번호다. turn 마다 새 state 라 session 에서 되살려 이어 센다. */
    private int evalRunCount = 0;

    /** nullable. 횟수가 늘 때마다 불러 session 에 영속한다. */
    private IntConsumer onEvalRunCountChanged;

    // ===== 자식 테스트 Workflow =====

    /**
     * runTest run-modifier (session-scoped ambient — TUI /test 로 설정, tool 인자 아님;
     * implicit context). 순차 처리 여부.
     */
    private boolean testSequential = false;

    /**
     * 이 session 이 version 의 켜짐 위에 얹은 custom memory·skill 선택. null 이면 version 값 그대로.
     * session 속성이라 turn 마다 새 state 로 복원된다(로드된 skill 과 같은 계열).
     */
    private CustomContextSelection customContextSelection;

    @Override
    public void seedExecutedSql(Collection<String> sql) {
        executedSqlLog.seed(sql);
    }

    public void setOnExecutedSqlChanged(Consumer<List<String>> listener) {
        executedSqlLog.onChanged(listener);
    }

    /** {@link ExecutedSqlLog#numberFrom} */
    public void numberExecutedSqlFrom(int base) {
        executedSqlLog.numberFrom(base);
    }

    @Override
    public int recordExecutedSql(String sql) {
        return executedSqlLog.record(sql);
    }

    @Override
    public String executedSqlAt(Integer resultIndex) {
        return executedSqlLog.at(resultIndex);
    }

    /** 이 state 에서 {@code ExecuteSql} 이 성공한 문장 전부 — 사본이다. */
    public List<String> executedSql() {
        return executedSqlLog.all();
    }

    // ===== 중단 =====
    // cancellationCheck 는 ToolCallingAgentContext 로 이관 — @Delegate 가 getter/setter 노출.
    // ExecuteToolLoop.setCancellationCheck(this::isCancelled) → context, EditEvalHandler 가 동일 경로로 읽음.

    // ===== domain 메서드 =====

    /** runTest 완료 시 호출 — session 내 실행 횟수 카운터 증가. */
    public void incrementEvalRunCount() {
        evalRunCount++;
        if (onEvalRunCountChanged != null) {
            try {
                onEvalRunCountChanged.accept(evalRunCount);
            } catch (RuntimeException e) {
                log.warn("runTest 횟수 영속 실패 — 다음 turn 의 label 번호가 겹칠 수 있다: {}", e.toString());
            }
        }
    }

    @Override
    public List<ConversationMessage> drainFollowUpMessages() {
        synchronized (followUpMessages) {
            List<ConversationMessage> out = List.copyOf(followUpMessages);
            followUpMessages.clear();
            return out;
        }
    }

    public void addFollowUpMessage(ConversationMessage message) {
        synchronized (followUpMessages) {
            followUpMessages.add(message);
        }
    }

    /**
     * node 단위 관측 state (history 페이지 "node 상태 정보"). node 마다 진화하는 신호를 담아
     * "어느 node 에서 무엇이 바뀌었나"가 보이게 한다 — currentTool(이 node 가 부른 tool),
     * toolCalls(지금까지 누적 tool 호출, node 마다 증가), versionId(편집 대상 branch), evalRunCount.
     * (대화 transcript 는 여기 넣지 않는다 — session 스토어가 담당.)
     */
    @Override
    public Map<String, Object> toPersistedStateMap() {
        Map<String, Object> stateMap = new HashMap<>();
        // Detection 몫만 하는 읽기의 입력은 그 사람의 질문과 SQL 이다 — 모델에 보내되 node 기록에도 남기지 않는다.
        String workflowId = getWorkflowId();
        if (workflowId == null || !ProspectorReadRecords.isDetectionOnly(workflowId)) {
            stateMap.put("inputQuestion", inputQuestion);
        }
        stateMap.put("errorAnswer", getErrorAnswer());
        stateMap.put("currentTool", getCurrentTool());
        stateMap.put("toolCalls", getToolExecutionCounts());
        stateMap.put("versionId", versionId);
        stateMap.put("evalRunCount", evalRunCount);
        return stateMap;
    }

    public boolean isImageInput() {
        return imageInput.getAsBoolean();
    }

    static final String MAIN_PROTECTED = "This conversation is on main, which is protected: nothing is written to it."
            + " Call CreateBranch with a name that says what you are about to change, then repeat this call.";

    @Override
    public boolean outsideAgentCalls() {
        return viaMcp;
    }

    @Override
    public synchronized String branchRequired() {
        return branchOpener != null ? MAIN_PROTECTED : null;
    }

    /**
     * main 위면 Branch 를 열어 이 대화를 그리로 옮기고 그 versionId 를, 이미 Branch 위면 null 을 돌려준다.
     * 여는 데 실패하면 대화는 main 에 남고 다시 열 수 있다.
     */
    public synchronized Long openBranch(String branchName, String description) {
        if (branchOpener == null) {
            return null;
        }
        versionId = branchOpener.open(branchName, description);
        branchOpener = null;
        return versionId;
    }

    @Override
    public synchronized void afterBranchWrite() {
        if (wroteToBranch) return;
        wroteToBranch = true;
        if (onFirstBranchWrite != null) {
            try {
                onFirstBranchWrite.run();
            } catch (RuntimeException e) {
                log.warn("Branch 에 쓴 것을 남기지 못했다 — 끊겼다 이어 돌면 쓰지 않은 run 으로 읽힐 수 있다: {}", e.toString());
            }
        }
    }

    @Override
    public synchronized void beforeBranchWrite() {
        if (branchForWrite == null) return;
        // 성공한 뒤에 비운다 — 먼저 비우면 한 번 실패한 fork 뒤의 쓰기가 모두 main 으로 가 거절된다.
        versionId = branchForWrite.get();
        branchForWrite = null;
    }
}
