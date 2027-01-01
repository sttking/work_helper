package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolAuditNote;
import com.daquv.quvi.service.tool.BranchWriteTarget;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quvi.exception.agent.UserActionRequiredException;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.audit.ToolAuditTarget;

/**
 * tool 디스패처 — 등록된 핸들러 중 {@code canHandle} 이 true 인 첫 번째에 넘긴다.
 *
 * <p>⚠️ <b>{@link UserActionRequiredException} 하나만 던지고 나머지는 삼킨다.</b> 미지의 tool 이든 핸들러
 * 내부 실패든 {@code ToolResponse.error} 문자열로 돌려준다 — LLM 이 그 응답을 읽고 스스로 교정하는 것이
 * 설계다. 유일한 예외는 agent 밖 사용자 행동 없이는 진행이 불가능한 경우로, 그건 모델이 교정할 수 없으니
 * 위로 던져 턴을 끝낸다. 그 외 실패를 상위로 전파해야 하는 경우가 생기면 여기가 아니라 호출부에서
 * 응답을 판정해야 한다.
 *
 * <p>핸들러 순서가 곧 우선순위다 — 두 핸들러가 같은 이름을 받으면 앞선 것이 이긴다.
 *
 * <p><b>조작하는 도구 호출은 여기서 Audit Log에 남는다.</b> 이 dispatcher 가 대화가 격발하는 모든
 * 도구 호출이 지나는 한 지점이라, 도구마다 심지 않아도 새 도구가 잡힌다 — 심는 방식이면 새 도구마다
 * 빠뜨릴 자리가 생기고 빠뜨린 것은 세어 볼 곳이 없다. 조회 도구는 빠진다(대화가 이미 들고 있다) —
 * 단 대화가 없는 표면(MCP 로 붙은 바깥 agent)은 {@link #recordingReads()} 로 조회까지 남긴다. 그 표면의
 * 호출은 Trace 도 대화 기록도 만들지 않아, 여기 안 남으면 어디에도 없다.
 * 그래서 {@link AuditLogService} 가 생성자 인자다 — 빠뜨리면 컴파일이 안 된다. 핸들러가 부른 다른 표면이 남기는 호출
 * ({@link ToolHandler#recordedElsewhere})은 그 표면에 맡긴다 — 핸들러가 던졌거나 그 표면에 닿지 못한 호출은 여기 남긴다.
 *
 * <p>줄의 대상은 고친 항목의 이름이다 — 인자가 풀린 항목을 핸들러가 말하면 그것({@link ToolHandler#auditTarget}),
 * 아니면 인자 글자({@link ToolAuditTarget}). workflowId 는 요청 요약에 함께 남는다.
 * 대상에 workflowId 를 두면 Semantic Table 화면이 그 Semantic Table 의 줄을 거를 때 agent 가 고친 줄이 빠진다.
 *
 * <p><b>Tool Policy 도 여기서 건다</b>({@link ToolCallGate}) — 같은 이유다. 막힌 호출은 조회 도구여도 남긴다:
 * 하려다 못 한 것은 대화가 들고 있지 않다. <b>Guardrail 도 여기서 건다</b>({@link ToolCallGuard}) — agent 가 부르는 도구라면
 * 파일·웹 검색·Skill·사내 MCP 도구까지 같은 정책을 지난다. tuner 를 받는 dispatcher 는 guard 도 받는다 — 이미
 * Guardrail 을 지난 호출만 받는 MCP 표면이 {@link ToolCallGuard#NONE} 을 준다.
 *
 * <p>원소 타입이 {@code ? super S} 인 이유: domain 을 가로질러 공유되는 핸들러가 있다. 그런 핸들러는
 * 자기 domain state 가 아니라 {@link AgentDomainState} 를 받으므로, 원소를 {@code S} 로 고정하면
 * 어느 domain 의 목록에도 들어가지 못한다.
 */
@Slf4j
public class ToolDispatcher<S extends AgentDomainState> {

    /**
     * 조회만 하는 내장 도구 — 여기 없는 이름은 전부 남긴다. 기본값이 "남긴다" 인 이유: 모르는
     * 도구(외부 MCP·새로 붙는 것)를 조용히 빼면 그것이 무엇을 했는지 물을 곳이 없다.
     *
     * <p>함정: 지금 이름의 소문자여야 한다 — dispatcher 는 옛 이름을 지금 이름으로 접은 뒤 이 목록을 본다. 옛 이름만 두면
     * 맞는 호출이 하나도 없어 그 조회가 조작 줄로 남는다.
     */
    static final Set<String> READ_ONLY_TOOLS = Set.of(
            "gettableschema", "listtables", "listcontexts", "getcontext", "getlog",
            "getworkflowtrace", "listworkflows", "readauditlog", "readinquirypurposes",
            "readeval",
            "askuserquestion", "skill",
            // 질문과 그 SQL 과 결과는 대화의 내용물이라 대화와 같은 자리에 산다.
            "executesql", "retrievecodemapping",
            "listcolumnlabels", "listdocuments", "listsuggestions",
            "readissues", "readversions",
            "readtraining", "listdecodingrules",
            "readuniverses",
            "readresources", "readqufeed", "readpipelines", "readprospector", "readstarterquestions",
            "listcodemappingruns");

    private final List<ToolHandler<? super S>> handlers;

    private final AuditLogService auditLogService;

    private final ToolCallGate gate;

    private final boolean recordReads;

    private final ToolResponseTuner tuner;

    private final ToolCallGuard guard;

    /** Guardrail 도 응답 규칙도 없다 — test 가 쓴다. */
    public ToolDispatcher(List<? extends ToolHandler<? super S>> handlers,
                       AuditLogService auditLogService, ToolCallGate gate) {
        this(handlers, auditLogService, gate, false, ToolResponseTuner.NONE, ToolCallGuard.NONE);
    }

    public ToolDispatcher(List<? extends ToolHandler<? super S>> handlers,
                       AuditLogService auditLogService, ToolCallGate gate, ToolCallGuard guard,
                       ToolResponseTuner tuner) {
        this(handlers, auditLogService, gate, false, tuner, guard);
    }

    private ToolDispatcher(List<? extends ToolHandler<? super S>> handlers,
                        AuditLogService auditLogService, ToolCallGate gate, boolean recordReads,
                        ToolResponseTuner tuner, ToolCallGuard guard) {
        this.handlers = List.copyOf(handlers);
        this.auditLogService = auditLogService;
        this.gate = gate;
        this.recordReads = recordReads;
        this.tuner = tuner;
        this.guard = guard;
    }

    /**
     * 조회 도구 호출도 Audit Log 에 남기는 같은 dispatcher — 대화가 그 호출을 들고 있지 않은 표면이 쓴다.
     * 핸들러·Tool Policy 는 그대로다.
     */
    public ToolDispatcher<S> recordingReads() {
        return new ToolDispatcher<>(handlers, auditLogService, gate, true, tuner, guard);
    }

    public String executeTool(S state, ToolCall toolCall) {
        try (AuditOrigin.Scope ignored = withoutRequestUnlessSurface()) {
            return dispatchAndTune(state, toolCall);
        }
    }

    /**
     * 사람이 누른 요청이 부른 호출 — 확인 카드의 [Apply], Suggestion 의 [Apply]. 대화의 호출과 달리 그 줄은 요청이 서빙되는 동안
     * 남는 줄이라 그 요청의 출처를 단다. 요청이 없는 표시를 심지 않을 뿐 걷지도 않는다 — 바깥이 심어 둔 표시는 그대로 따른다.
     */
    public String executeOnRequest(S state, ToolCall toolCall) {
        return dispatchAndTune(state, toolCall);
    }

    private String dispatchAndTune(S state, ToolCall toolCall) {
        String response = dispatch(state, toolCall);
        // 관문 거절·핸들러 예외로 만든 응답도 같이 거친다 — 모델이 보는 문구는 모두 같은 자리에서 고쳐진다.
        return tune(state, toolCall.getName(), response);
    }

    // 대화의 도구 호출은 agent 가 한 것이라 요청이 없다 — 풀이 그 turn 을 연 요청의 문맥을 옮겨 와도 그 출처를 달지 않는다.
    // 대화가 없는 표면(recordingReads)의 호출은 밖의 agent 가 보낸 그 요청 자체라 출처가 있다.
    private AuditOrigin.Scope withoutRequestUnlessSurface() {
        return recordReads ? () -> { } : AuditOrigin.withoutRequest();
    }

    /**
     * 이 dispatcher 를 지나지 않고 agent loop 가 지은 결과(반복·없는 tool 거절, 읽지 못한 인자, LoadTools 의 답)에 같은
     * 응답 규칙을 건다 — 모델에 붙이기 전에 불러야 한다. 거르면 그 code 에 쓴 규칙이 영영 맞지 않는다.
     */
    public String tune(S state, String tool, String response) {
        return tuner.tune(state.getVersionId(), tool, response);
    }

    private String dispatch(S state, ToolCall toolCall) {
        String tool = toolCall.getName();
        Map<String, Object> arguments = toolCall.getArguments();

        // 값은 찍지 않는다 — ExecuteSql 의 sql 은 조건 값을, 외부 MCP 도구의 인자는 token·password 를 싣는다.
        // Audit Log 는 summarize 로 가리지만 텍스트 로그는 Masking 이 걸리지 않는다. 인자 이름만으로 흐름은 읽힌다.
        Set<String> argumentNames = arguments == null ? Set.of() : arguments.keySet();
        log.debug("Tool Call - Tool: {}, Argument names: {}", tool, argumentNames);

        String name = tool;
        String target = null;
        try {
            ToolHandler<? super S> handler = findHandler(tool);
            if (handler == null) {
                throw new IllegalArgumentException("Unknown tool: " + tool);
            }
            // 핸들러는 표기를 가리지 않는다 — Tool Policy·Audit Log 가 모델이 쓴 표기 그대로 보면 deletejoin 이
            // DeleteJoin 의 정책을 빗나간다. 둘은 tool 하나에 한 이름(내장은 wire 이름, MCP 는 registry 키)으로 본다.
            name = canonicalName(tool);
            // 핸들러가 돌기 전에 읽는다 — 지운 뒤에는 이름을 읽을 행이 없다.
            target = auditTarget(state, handler, name, arguments);
            ToolCallGate.Decision decision = gate.check(state.getActingUserId(), name);
            if (!decision.allowed()) {
                record(state, name, target, arguments, false, decision.reason(), null);
                return ToolResponse.error(ToolResponse.NOT_PERMITTED, decision.message());
            }

            // Guardrail 이 인자를 막으면 Branch fork 도 일어나지 않고, 결과를 거둬도 도구가 한 일은 제 줄로 남는다 — 실행과 그 기록을
            // 통째로 감싼다. Mask 가 고친 인자로 돈다.
            String finalName = name;
            String finalTarget = target;
            String toolResponse = guard.guard(state.getActingUserId(), state.agentContext().getAuditActor(), name,
                    arguments, sent -> run(state, handler, finalName, finalTarget, sent));

            // 본문은 찍지 않는다 — 도구 응답은 SQL 결과 행이고, 텍스트 로그는 Masking 이 걸리지 않는
            // 유일한 기록 표면이다(파일로 나가 순환·수집까지 간다). 길이만으로 흐름은 읽힌다.
            int responseLength = toolResponse.length();
            log.debug("Tool Call Completed - Tool: {}, Response Length: {}", tool, responseLength);
            return toolResponse;

        } catch (UserActionRequiredException e) {
            // 사용자 행동 요구는 tool-result 로 삼키지 않는다 — 삼키면 모델이 무시하고 답을 지어낸다.
            throw e;
        } catch (Exception e) {
            if (e instanceof IllegalArgumentException) {
                // 없는 tool 이름·틀린 인자는 모델이 이 응답을 읽고 고치는 평범한 흐름이다 — ERROR 와 stack 으로 남기면
                // 서버 결함처럼 ERROR 로그 화면을 채우고, 여기서 던진 "Unknown tool" 의 stack 은 아무것도 말해 주지 않는다.
                log.warn("Tool Call Rejected - Tool: {}, Error: {}", tool, e.getMessage());
            } else {
                log.error("Tool Call Failed - Tool: {}, Error: {}", tool, e.getMessage(), e);
            }
            // 막힌 조작도 같은 표에 남는다 — 하려다 못 한 것이 심사가 묻는 쪽이다.
            recordIfOperation(state, name, target, arguments, false, e.getMessage(), null);
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, e.getMessage());
        }
    }

    private String run(S state, ToolHandler<? super S> handler, String name, String targetName,
                       Map<String, Object> arguments) throws Exception {
        // main 위의 대화: agent 가 Branch 를 열기 전에는 쓰지 않거나(main 보호), 처음 쓰는 순간 fork 한다(MCP).
        if (state instanceof BranchWriteTarget target && BranchWriteTools.needsBranchBeforeDispatch(name, arguments)) {
            String required = target.branchRequired();
            if (required != null) {
                record(state, name, targetName, arguments, false, "main is protected", null);
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
            }
            target.beforeBranchWrite();
        }
        String toolResponse;
        try (ToolAuditNote.Scope note = ToolAuditNote.open()) {
            toolResponse = handler.execute(state, name, arguments);
            if (!handler.recordedElsewhere(name, toolResponse)) {
                // 핸들러는 거절·실패를 던지지 않고 실패 봉투로 돌려준다 — 던졌는지만 보면 막힌 조작이 통과로 남는다.
                String refusal = ToolResponse.errorReason(toolResponse);
                recordIfOperation(state, name, targetName, arguments, refusal == null, refusal, note.text());
            }
        }
        if (state instanceof BranchWriteTarget target && BranchWriteTools.writes(name, arguments)
                && !ToolResponse.isError(toolResponse) && !ToolResponse.awaitsConfirm(toolResponse)) {
            target.afterBranchWrite();
        }
        return toolResponse;
    }

    /**
     * 인자를 읽지 못해 node 가 실행하지 않은 호출을 그 tool 의 핸들러에 알린다 — 실행되지 않은 호출도 시도로 기록하는 핸들러가
     * 있다. 기록이 실패해도 던지지 않는다: 모델에게는 이미 같은 거절이 간다.
     */
    public void unreadable(S state, ToolCall toolCall, String errorResponse) {
        String tool = toolCall.getName();
        try (AuditOrigin.Scope ignored = withoutRequestUnlessSurface()) {
            ToolHandler<? super S> handler = findHandler(tool);
            if (handler != null) {
                handler.unreadable(state, canonicalName(tool), toolCall.getArguments(), errorResponse);
            }
        } catch (Exception e) {
            log.warn("읽지 못한 인자의 호출을 기록하지 못했습니다 - Tool: {}, Error: {}", tool, e.toString());
        }
    }

    /** Audit Log 에 남지 않는 조회 도구인가 — 화면이 tool 의 종류(조회·조작)를 같은 기준으로 그린다. */
    public static boolean isReadOnly(String tool) {
        return tool != null && READ_ONLY_TOOLS.contains(tool.toLowerCase(Locale.ROOT));
    }

    // MCP tool 의 이름은 registry 키와 정확히 같아야 핸들러가 받으므로 그대로가 정규 이름이다.
    private static String canonicalName(String tool) {
        return ToolName.of(tool).map(ToolName::wire).orElse(tool);
    }

    public boolean handles(String toolName) {
        return findHandler(toolName) != null;
    }

    /** 이 이름의 호출을 같은 응답의 다른 호출과 함께 실행해도 되는가 — 모르는 이름은 아니다. */
    public boolean concurrentSafe(String toolName) {
        // Branch 에 쓰는 도구는 handler 가 뭐라 하든 아니다 — 그 첫 호출이 대화의 versionId 를 Branch 로 옮기는데, 함께 도는
        // 읽기가 옮기기 전과 뒤 어느 쪽을 읽을지 정해지지 않는다.
        if (BranchWriteTools.writesWithCards(toolName)) {
            return false;
        }
        ToolHandler<? super S> handler = findHandler(toolName);
        return handler != null && handler.concurrentSafe(toolName);
    }

    /** 이 호출의 결과에 모델이 읽을 것이 없는가({@link ToolHandler#leavesNothingToRead}) — 모르는 이름은 아니다. */
    public boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        ToolHandler<? super S> handler = findHandler(toolName);
        return handler != null && handler.leavesNothingToRead(toolName, arguments);
    }

    /** @param target 핸들러가 말한 대상({@link #auditTarget}) — null 이면 인자 글자로 정한다 */
    private void recordIfOperation(S state, String tool, String target, Map<String, Object> arguments,
                                   boolean allowed, String reason, String note) {
        if (tool == null || (!recordReads && READ_ONLY_TOOLS.contains(tool.toLowerCase(Locale.ROOT)))) {
            return;
        }
        record(state, tool, target, arguments, allowed, reason, note);
    }

    private void record(S state, String tool, String resolvedTarget, Map<String, Object> arguments, boolean allowed,
                        String reason, String note) {
        String workflowId = state.getWorkflowId();
        String target = resolvedTarget != null ? resolvedTarget : ToolAuditTarget.of(tool, arguments).orElse(workflowId);
        String actor = state.agentContext().getAuditActor();
        String summary = summarize(workflowId, arguments);
        if (note != null) {
            summary = summary == null ? note : summary + " " + note;
        }
        String recordedActor = actor != null ? actor : state.getActingUserId();
        Long universeId = state.agentContext().getAuditUniverseId();
        if (universeId == null) {
            auditLogService.recordAs(recordedActor, "tool." + tool, target, allowed, reason, summary);
        } else {
            auditLogService.recordAs(recordedActor, "tool." + tool, target, allowed, reason, summary, universeId);
        }
    }

    /**
     * dispatcher 에 닿기 전에 끊긴 호출을 그것이 여기서 막혔을 때와 같은 막힌 줄로 남긴다 — 대화가 없는 표면이 그 호출의
     * versionId·도구 표면을 정하다 실패하면 이 dispatcher 를 지나지 않아 어디에도 줄이 없다. dispatcher 를 조립하기 전에도
     * 부르므로 인스턴스가 아니다.
     */
    public static void recordRefusedBeforeDispatch(AuditLogService auditLogService, String actor, String tool,
                                                   Map<String, Object> arguments, String reason) {
        String name = canonicalName(tool);
        auditLogService.recordAs(actor, "tool." + name, ToolAuditTarget.of(name, arguments).orElse(null),
                false, reason, summarize(null, arguments));
    }

    // 기록 장치의 실패가 본 동작을 막으면 안 된다 — 이름을 못 읽으면 인자 글자로 남긴다.
    private String auditTarget(S state, ToolHandler<? super S> handler, String name, Map<String, Object> arguments) {
        try {
            return handler.auditTarget(state, name, arguments).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Audit Log 대상 이름을 찾지 못해 인자로 남긴다 - Tool: {}, Error: {}", name, e.toString());
            return null;
        }
    }

    /** 인자 이름이 비밀을 가리키면 값 대신 표식(안쪽 이름까지). workflowId 가 있으면 맨 앞에 — 대화로 되짚는 좌표다. */
    private static String summarize(String workflowId, Map<String, Object> arguments) {
        StringJoiner joiner = new StringJoiner(" ");
        if (workflowId != null && !workflowId.isBlank()) {
            joiner.add("workflowId=" + workflowId);
        }
        if (arguments == null || arguments.isEmpty()) {
            return joiner.length() == 0 ? null : joiner.toString();
        }
        for (Map.Entry<String, Object> argument : arguments.entrySet()) {
            joiner.add(argument.getKey() + "=" + AuditLogService.maskArgument(argument.getKey(), argument.getValue()));
        }
        return joiner.toString();
    }

    private ToolHandler<? super S> findHandler(String toolName) {
        for (ToolHandler<? super S> handler : handlers) {
            if (handler.canHandle(toolName)) {
                return handler;
            }
        }
        return null;
    }

}
