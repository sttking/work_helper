package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadIssuesArgs;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.QuFeedLookup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** ReadIssues 의 보낸 알림 view 둘 — operator tools 와 Orchestrator 의 ReadIssues 가 같은 인자 판정으로 같은 답을 낸다. */
public final class QuFeedViews {

    public static final String SENT = "sent";
    public static final String SENT_ISSUES = "sentIssues";
    static final Map<String, Set<String>> TAKES = Map.of(
            SENT, Set.of("values", "column", "recipient", "from", "to", "page", "size", "offset"),
            SENT_ISSUES, Set.of("issueIds", "from", "to", "page", "size", "skip", "offset"));
    // 응답 글자 상한에서 머리(view·감싼 칸)몫을 뺀 것 — 이 안에 배달을 통째로 담아 글자 자르기가 걸리지 않게 한다.
    static final int SENT_ISSUES_BUDGET = ReadToolResponse.WINDOW - 200;

    private QuFeedViews() {
    }

    /**
     * @param view          {@link #SENT} 또는 {@link #SENT_ISSUES}
     * @param actor         null 이면 Universe 가 정해지지 않은 사람이다
     * @param requireReader Issue 를 읽는 역할이 아니면 NOT_AUTHORIZED 인 {@link BusinessException} 을 던진다
     * @param commentText   {@link QuFeedLookup#read} 의 그것
     */
    public static String read(String view, ReadIssuesArgs a, IssueService.Actor actor, QuFeedLookup lookup,
                              Runnable requireReader, boolean commentText) {
        try {
            ReadToolResponse.rejectUntaken(view, given(a), TAKES.get(view));
            if (lookup == null) {
                return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "view " + view + " is not available here");
            }
            List<Long> ids = SENT_ISSUES.equals(view) ? ReadToolResponse.require(view, "issueIds",
                    a.issueIds() == null || a.issueIds().isEmpty() ? null : a.issueIds()) : null;
            return ReadToolResponse.read(view, a.offset(), () -> {
                requireReader.run();
                if (actor == null) {
                    throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Issue 에는 Universe 배정이 필요합니다.");
                }
                return ids != null ? lookup.read(actor, ids, a.from(), a.to(), a.page(), a.size(), a.skip(), commentText,
                        SENT_ISSUES_BUDGET)
                        : lookup.search(actor.universeId(), new QuFeedLookup.Search(a.values(), a.column(),
                                a.recipient(), a.from(), a.to(), a.page(), a.size()));
            });
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        } catch (QuFeedLookup.InvalidArgument e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, view + ": " + e.getMessage());
        }
    }

    static Map<String, Object> given(ReadIssuesArgs a) {
        Map<String, Object> m = new HashMap<>();
        m.put("issueId", a.issueId());
        m.put("state", a.state());
        m.put("kind", a.kind());
        m.put("form", a.form());
        m.put("assignee", a.assignee());
        m.put("createdBy", a.createdBy());
        m.put("due", a.due());
        m.put("q", a.q());
        m.put("sort", a.sort());
        m.put("turn", a.turn());
        m.put("page", a.page());
        m.put("size", a.size());
        m.put("offset", a.offset());
        m.put("values", a.values());
        m.put("column", a.column());
        m.put("recipient", a.recipient());
        m.put("from", a.from());
        m.put("to", a.to());
        m.put("issueIds", a.issueIds());
        m.put("skip", a.skip());
        m.put("withOpenVoc", a.withOpenVoc());
        return m;
    }

    /** 인자가 하나도 없는 호출 — 모델이 인자 없이 부르면 handler 가 null 을 받는다. */
    public static ReadIssuesArgs none() {
        return new ReadIssuesArgs(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }
}
