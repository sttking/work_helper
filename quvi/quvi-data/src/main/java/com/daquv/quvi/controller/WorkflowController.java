package com.daquv.quvi.controller;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.session.SessionPageResponse;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.workflow.SessionService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;


@Slf4j
@RestController
@RequiredArgsConstructor
public class WorkflowController {

    /**
     * 로그인한 사람이 자기 화면에서 읽는다는 표시 — web_quvi 와 quring-web 이 싣고, 이 표시가 있을 때만 질문한 사람의 Permit 를 본다.
     * 이름은 두 서버의 것과 같아야 한다.
     */
    public static final String CHAT_SCREEN_HEADER = "X-Quvi-Chat-Screen";

    private static final DateTimeFormatter CURSOR_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SessionService sessionService;
    private final Nl2sqlResultRowsService nl2sqlResultRowsService;
    private final Nl2sqlRowsFileService rowsFileService;
    private final SettingService settingService;

    // ── Session ──

    @GetMapping("/sessions")
    public ResponseEntity<SuccessResponse<SessionPageResponse>> getSessions(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "20") int limit) {

        String userId = AuthContext.getCurrentUserId();
        int safeLimit = Math.max(1, Math.min(limit, 100));
        Pageable pageable = PageRequest.of(0, safeLimit + 1);

        String searchTerm = StringUtils.hasText(search) ? search : null;

        List<Session> sessions = sessionService.findForSidebar(
                userId, parseCursor(cursor), searchTerm, pageable);

        boolean hasNextPage = sessions.size() > safeLimit;
        if (hasNextPage) {
            sessions = sessions.subList(0, safeLimit);
        }

        List<Map<String, Object>> result = sidebarItems(userId, sessions);

        String nextCursor = null;
        if (hasNextPage && !sessions.isEmpty()) {
            nextCursor = SessionService.SessionCursor.of(sessions.get(sessions.size() - 1)).format();
        }

        return ResponseEntity.ok(SuccessResponse.success(new SessionPageResponse(result, hasNextPage, nextCursor)));
    }

    /**
     * 사람이 연 대화 목록({@code GET /sessions})에서 빠진 Trigger 의 대화를 Trigger 별로 — 대화 수·가장 최근 대화 시각,
     * 최근에 열린 Trigger 부터.
     */
    @GetMapping("/sessions/trigger-groups")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> getTriggerGroups() {
        String userId = AuthContext.getCurrentUserId();
        List<SessionService.TriggerGroup> groups = sessionService.triggerGroups(userId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (SessionService.TriggerGroup g : groups) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("trigger_id", g.triggerId());
            item.put("count", g.count());
            item.put("last_at", g.lastStartedAt() == null ? null : g.lastStartedAt().format(CURSOR_FORMAT));
            result.add(item);
        }
        return ResponseEntity.ok(SuccessResponse.success(result));
    }

    /** 한 Trigger 가 연 대화 — {@code GET /sessions} 와 같은 항목·같은 커서, 최근 것부터. */
    @GetMapping("/sessions/trigger-groups/{triggerId}")
    public ResponseEntity<SuccessResponse<SessionPageResponse>> getTriggerSessions(
            @PathVariable String triggerId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        String userId = AuthContext.getCurrentUserId();
        int safeLimit = Math.max(1, Math.min(limit, 100));
        List<Session> sessions = sessionService.triggerSessions(
                userId, triggerId, parseCursor(cursor), PageRequest.of(0, safeLimit + 1));
        boolean hasNextPage = sessions.size() > safeLimit;
        if (hasNextPage) {
            sessions = sessions.subList(0, safeLimit);
        }
        String nextCursor = null;
        if (hasNextPage) {
            nextCursor = SessionService.SessionCursor.of(sessions.get(sessions.size() - 1)).format();
        }
        return ResponseEntity.ok(SuccessResponse.success(
                new SessionPageResponse(sidebarItems(userId, sessions), hasNextPage, nextCursor)));
    }

    private List<Map<String, Object>> sidebarItems(String userId, List<Session> sessions) {
        // session_question 은 text_store(SESSION) 에 있으므로 페이지 단위로 batch read.
        List<String> sessionIds = sessions.stream().map(Session::getSessionId).collect(Collectors.toList());
        Map<String, String> sessionQuestions = sessionService.getSessionQuestions(sessionIds);
        Map<String, String> triggerIds = sessionService.findTriggerIds(sessionIds);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Session s : sessions) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("session_id", s.getSessionId());
            item.put("session_question", sessionQuestions.get(s.getSessionId()));
            item.put("created_at", s.getSessionStart() != null
                    ? s.getSessionStart().format(CURSOR_FORMAT) : null);
            String triggerId = triggerIds.get(s.getSessionId());
            item.put("started_by_trigger", triggerId != null);
            if (triggerId != null) {
                item.put("trigger_id", triggerId);
            }
            result.add(item);
        }
        return result;
    }

    private static SessionService.SessionCursor parseCursor(String cursor) {
        if (!StringUtils.hasText(cursor)) {
            return null;
        }
        try {
            return SessionService.SessionCursor.parse(cursor);
        } catch (Exception e) {
            log.warn("커서 파싱 실패, 첫 페이지로 처리: {}", cursor);
            return null;
        }
    }

    /**
     * 단일 session 메타 — 본인 소유일 때만 반환. 다른 사용자 소유면 403, 미존재면 404.
     * chat/{sessionId} 진입 시 web_quvi 가 소유권 검증 가드로 호출 (role 무관, 본인 session 만).
     */
    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getSession(@PathVariable String sessionId) {
        String userId = AuthContext.getCurrentUserId();
        Session s = sessionService.getOwnedSession(sessionId, userId);

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("session_id", s.getSessionId());
        item.put("created_at", s.getSessionStart() != null
                ? s.getSessionStart().format(CURSOR_FORMAT) : null);
        // 다시 연 대화의 칩이 그 대화에서 고른 Effort Preset 으로 선다.
        item.put("effort_preset", s.getEffortPreset());

        return ResponseEntity.ok(SuccessResponse.success(item));
    }

    /** 본인 소유 session 을 목록에서 지운다(숨김). 다른 사용자 소유면 403, 미존재면 404. */
    @PostMapping("/sessions/{sessionId}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteSession(@PathVariable String sessionId) {
        sessionService.deleteForUser(sessionId, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }


    // ── Workflow Result ──

    /** 응답 항목 하나의 행 한 page — 응답 {@code sqls[].result.ref.href} 가 가리키는 자리. 소유자 또는 운영자. */
    @GetMapping("/workflow/{workflowId}/sqls/{index}/rows")
    public ResponseEntity<SuccessResponse<Nl2sqlResultPageDto>> getRows(
            @PathVariable String workflowId,
            @PathVariable int index,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "${app.nl2sql.result-page-size:${app.nl2sql.result-inline-threshold-rows:1000}}") int limit,
            @RequestHeader(value = CHAT_SCREEN_HEADER, required = false) boolean chatScreen) {
        Nl2sqlResultPageDto dto = chatScreen
                ? nl2sqlResultRowsService.pageForAsker(workflowId, index, offset, limit)
                : nl2sqlResultRowsService.page(workflowId, index, offset, limit);
        return ResponseEntity.ok(SuccessResponse.success(dto));
    }

    /** 그 항목의 행 전부를 CSV 로 — 열람자 판정으로 가린다. */
    @GetMapping("/workflow/{workflowId}/sqls/{index}/rows.csv")
    public ResponseEntity<StreamingResponseBody> getRowsCsv(
            @PathVariable String workflowId, @PathVariable int index,
            @RequestHeader(value = CHAT_SCREEN_HEADER, required = false) boolean chatScreen) {
        return rowsFile(workflowId, index, Nl2sqlRowsFileService.CSV, chatScreen).response();
    }

    @GetMapping("/workflow/{workflowId}/sqls/{index}/rows.xlsx")
    public ResponseEntity<StreamingResponseBody> getRowsXlsx(
            @PathVariable String workflowId, @PathVariable int index,
            @RequestHeader(value = CHAT_SCREEN_HEADER, required = false) boolean chatScreen) {
        return rowsFile(workflowId, index, Nl2sqlRowsFileService.XLSX, chatScreen).response();
    }

    // 질문한 사람의 신원으로 오는 위임 호출은 그 사람의 열람이 아니다 — 표시가 없으면 Permit 를 보지 않는다.
    private Nl2sqlRowsFileService.RowsFile rowsFile(String workflowId, int index, String format, boolean chatScreen) {
        return chatScreen
                ? rowsFileService.fileForAsker(workflowId, index, format)
                : rowsFileService.file(workflowId, index, format);
    }
}
