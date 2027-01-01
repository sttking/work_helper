package com.daquv.quvi.agent.tool;

import com.daquv.quvi.chat.controller.ChatVocController;
import com.daquv.quvi.controller.TraceController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.tool.ToolResponse;
import org.springframework.http.ResponseEntity;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * GetWorkflowTrace 의 view timeline·result·state·record·llmCall·vocs — Trace 의 발화 상세가 읽는 것을 화면과 같은 컨트롤러로 읽는다.
 * 범위·역할·가림 판정은 그 아래 service 가 하고, 이 스레드에는 시킨 사람의 신원이 실려 있다.
 *
 * <p>가림: 본문(state·record·llmCall·result)은 영속 기록이 되는 묶음(agent turn·MCP 호출) 안에서 모델 쪽으로 나가므로 원본 예외를
 * 내리고, LLM 호출 본문은 운영자에게도 Hide from users 값을 마저 가린다 — 기본 보기의 LLM 호출 본문과 같은 줄이다.
 */
public class WorkflowTraceViews {

    static final String TIMELINE = "timeline";
    static final String RESULT = "result";
    static final String STATE = "state";
    static final String RECORD = "record";
    static final String LLM_CALL = "llmCall";
    static final String VOCS = "vocs";

    static final Set<String> VIEWS = Set.of(TIMELINE, RESULT, STATE, RECORD, LLM_CALL, VOCS);

    private final TraceController trace;
    private final ChatVocController vocs;

    /** @param vocs 브라우저 채널을 끈 배포에는 null */
    public WorkflowTraceViews(TraceController trace, ChatVocController vocs) {
        this.trace = trace;
        this.vocs = vocs;
    }

    /** 이 view 가 받는 칸 — 나머지는 부르는 쪽이 거절한다. */
    static Set<String> takes(String view) {
        return switch (view) {
            case STATE -> Set.of("view", "workflowId", "nodeId", "offset");
            case RECORD -> Set.of("view", "workflowId", "field", "offset");
            case LLM_CALL -> Set.of("view", "workflowId", "llmCalls", "byField", "offset");
            case VOCS -> Set.of("view", "workflowId");
            default -> Set.of("view", "workflowId", "offset");
        };
    }

    String timeline(String workflowId, Integer offset, int window) {
        return ReadToolResponse.read(TIMELINE, offset, window, () -> data(trace.workflowTrace(workflowId)));
    }

    /** 그 발화가 내놓은 것과 그 발화가 만들었거나 다룬 보고서 — 둘 다 없으면 각 칸이 null 이다. */
    String result(String workflowId, Integer offset, int window) {
        return ReadToolResponse.read(RESULT, offset, window, () -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("result", data(trace.workflowResult(workflowId)));
            body.put("report", data(trace.workflowReport(workflowId)));
            return body;
        });
    }

    String state(String workflowId, String nodeId, Integer offset, int window) {
        String id = ReadToolResponse.require(STATE, "nodeId", nodeId);
        return ReadToolResponse.read(STATE, offset, window, () -> text("state", data(trace.nodeState(workflowId, id))));
    }

    String record(String workflowId, String field, Integer offset, int window) {
        String name = ReadToolResponse.require(RECORD, "field", field);
        return ReadToolResponse.read(RECORD, offset, window, () -> text("record", data(trace.record(workflowId, name))));
    }

    String llmCall(String workflowId, String llmCallId, boolean byField, Integer offset, int window) {
        String id = ReadToolResponse.require(LLM_CALL, "llmCalls", llmCallId);
        return ReadToolResponse.read(LLM_CALL, offset, window,
                () -> data(trace.generationTexts(workflowId, id, byField ? "fields" : "")));
    }

    String vocs(String workflowId) {
        if (vocs == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                    "This deployment has the browser channel off, so there are no VOCs to read.");
        }
        return ReadToolResponse.read(VOCS, null, () -> data(vocs.byWorkflow(workflowId)));
    }

    private static Map<String, Object> text(String field, String value) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(field, value);
        return body;
    }

    private static <T> T data(ResponseEntity<? extends BaseResponse<T>> response) {
        return response == null || response.getBody() == null ? null : response.getBody().getData();
    }
}
