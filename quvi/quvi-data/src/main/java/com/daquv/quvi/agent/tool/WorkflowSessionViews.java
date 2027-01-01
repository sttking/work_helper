package com.daquv.quvi.agent.tool;

import com.daquv.quvi.chat.controller.ChatMessageController;
import com.daquv.quvi.chat.controller.ChatVocController;
import com.daquv.quvi.controller.TraceController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.trace.TraceSessionDetailDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.tool.ToolResponse;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * ListWorkflows 의 view sessions·session·messages·summary — Trace 의 Session 목록·상세·대화 기록과 건수를 화면과 같은 컨트롤러로
 * 읽는다. 범위·역할 판정은 그 아래 service 가 하고, 이 스레드에는 시킨 사람의 신원이 실려 있다.
 *
 * <p>대화 기록과 신고 표시는 브라우저 채널의 기록이라 그 채널을 끈 배포에는 컨트롤러가 없다 — 대화 기록은 거절하고, 신고 표시는
 * 없는 것으로 읽는다(표시가 없다고 신고가 없다는 뜻은 아니므로 {@link #vocMarks} 의 null 이 그 구분이다).
 */
public class WorkflowSessionViews {

    static final String SESSIONS = "sessions";
    static final String SESSION = "session";
    static final String MESSAGES = "messages";
    static final String SUMMARY = "summary";

    static final Set<String> VIEWS = Set.of(SESSIONS, SESSION, MESSAGES, SUMMARY);

    private final TraceController trace;
    private final ChatMessageController messages;
    private final ChatVocController vocs;

    /** @param messages 브라우저 채널을 끈 배포에는 null */
    public WorkflowSessionViews(TraceController trace, ChatMessageController messages, ChatVocController vocs) {
        this.trace = trace;
        this.messages = messages;
        this.vocs = vocs;
    }

    /** 이 view 가 받는 칸 — 나머지는 부르는 쪽이 거절한다. */
    static Set<String> takes(String view) {
        return switch (view) {
            case SESSIONS -> Set.of("view", "userId", "question", "startFrom", "startTo", "status", "sort", "page",
                    "limit", "offset");
            case SESSION, MESSAGES -> Set.of("view", "sessionId", "offset");
            default -> Set.of("view", "since");
        };
    }

    String sessions(String userId, String question, LocalDateTime startFrom, LocalDateTime startTo, String status,
                    String sort, int page, int size, Integer offset) {
        return ReadToolResponse.read(SESSIONS, offset, () -> data(trace.listSessions(userId, question, startFrom,
                startTo, status, sort, page, size)));
    }

    /** Session 한 건과 그 발화들 — 신고가 달린 발화의 id 를 함께 싣는다(없는 배포·못 읽는 사람이면 이 칸이 빠진다). */
    String session(String sessionId, Integer offset) {
        String id = ReadToolResponse.require(SESSION, "sessionId", sessionId);
        return ReadToolResponse.read(SESSION, offset, () -> {
            Map<String, Object> body = new LinkedHashMap<>();
            TraceSessionDetailDto detail = data(trace.sessionDetail(id));
            body.put("session", detail.session());
            body.put("workflows", detail.workflows());
            List<String> marked = vocWorkflowIdsInSession(id);
            if (marked != null) {
                body.put("vocWorkflowIds", marked);
            }
            return body;
        });
    }

    String messages(String sessionId, Integer offset) {
        String id = ReadToolResponse.require(MESSAGES, "sessionId", sessionId);
        if (messages == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                    "This deployment has the browser channel off, so there are no messages to read.");
        }
        return ReadToolResponse.read(MESSAGES, offset, () -> data(messages.all(id)));
    }

    String summary(String since) {
        return ReadToolResponse.read(SUMMARY, null, () -> data(trace.summary(since)));
    }

    /**
     * 그 가운데 신고가 달린 발화 — 목록 행에 표시로 싣는 화면 부속이다. 브라우저 채널을 끈 배포이거나 신고를 읽는 역할이 아니면 null
     * (표시를 못 정한 것이지 신고가 없는 것이 아니다).
     */
    Set<String> vocMarks(Collection<String> workflowIds) {
        if (vocs == null || workflowIds.isEmpty()) {
            return null;
        }
        try {
            List<String> marked = data(vocs.workflowIdsWithVoc(List.copyOf(workflowIds)));
            return marked == null ? null : new TreeSet<>(marked);
        } catch (BusinessException e) {
            return null;
        }
    }

    private List<String> vocWorkflowIdsInSession(String sessionId) {
        if (vocs == null) {
            return null;
        }
        try {
            return data(vocs.workflowIdsWithVocInSession(sessionId));
        } catch (BusinessException e) {
            return null;
        }
    }

    private static <T> T data(ResponseEntity<? extends BaseResponse<T>> response) {
        return response == null || response.getBody() == null ? null : response.getBody().getData();
    }
}
