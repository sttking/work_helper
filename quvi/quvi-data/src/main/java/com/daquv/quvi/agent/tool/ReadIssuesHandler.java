package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadIssuesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueState;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.QuFeedLookup;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ReadIssues — 대화의 Universe 의 Issue 를 화면과 같은 서비스로 읽는다. 범위는 대화의 Universe 하나다 — 화면은 System Admin 을
 * 모든 Universe 로 넓히지만, 대화의 도구가 따라갈 수 있는 link 는 그 Universe 의 것뿐이다. 보낸 알림 view 둘은 Orchestrator 의
 * ReadIssues 와 같은 것이다({@link QuFeedViews}).
 */
public class ReadIssuesHandler extends AbstractToolHandler<ToolState, ReadIssuesArgs> {

    private static final String LIST = "list";
    private static final String ISSUE = "issue";
    private static final String ASSIGNEES = "assignees";
    private static final List<String> VIEWS = List.of(LIST, ISSUE, ASSIGNEES, QuFeedViews.SENT,
            QuFeedViews.SENT_ISSUES);
    private static final Map<String, Set<String>> TAKES = Map.of(
            LIST, Set.of("state", "kind", "form", "assignee", "createdBy", "due", "q", "sort", "turn", "withOpenVoc",
                    "page", "size", "offset"),
            ISSUE, Set.of("issueId", "offset"),
            ASSIGNEES, Set.of("offset"));

    // 서비스는 모르는 값을 조용히 "거르지 않음"·기본 정렬로 읽는다 — 틀린 값이 맞는 것 같은 결과로 돌아가지 않게 여기서 거절한다.
    private static final List<String> STATES = Arrays.stream(IssueState.values()).map(Enum::name).toList();
    private static final List<String> KINDS = Arrays.stream(IssueKind.values()).map(Enum::name).toList();
    private static final List<String> FORMS = List.of("question", "work");
    private static final List<String> DUES = List.of("overdue", "week", "none");
    private static final List<String> SORTS = List.of("updated,desc", "due,asc", "created,desc", "id,desc");
    private static final List<String> TURNS = List.of("operator", "reporter");
    private static final int PAGE_SIZE = 20;
    private static final int PAGE_MAX = 200;

    private final IssueService issues;
    private final SettingService settingService;
    private final QuFeedLookup quFeed;

    public ReadIssuesHandler(IssueService issues, SettingService settingService) {
        this(issues, settingService, null);
    }

    /** @param quFeed null 이면 보낸 알림 view 둘을 거절한다 */
    public ReadIssuesHandler(IssueService issues, SettingService settingService, QuFeedLookup quFeed) {
        super(ReadIssuesArgs.class);
        this.issues = issues;
        this.settingService = settingService;
        this.quFeed = quFeed;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_ISSUES.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadIssuesArgs args) {
        ReadIssuesArgs a = args == null ? QuFeedViews.none() : args;
        try {
            String view = a.view() == null || a.view().isBlank() ? LIST : ReadToolResponse.oneOf("view", a.view(), VIEWS);
            IssueService.Actor actor = UniverseScope.actor(state, settingService);
            if (!TAKES.containsKey(view)) {
                return QuFeedViews.read(view, a, actor, quFeed, ReadIssuesHandler::requireIssueReader, true);
            }
            ReadToolResponse.rejectUntaken(view, QuFeedViews.given(a), TAKES.get(view));
            return switch (view) {
                case ISSUE -> {
                    Long id = ReadToolResponse.require(view, "issueId", a.issueId());
                    yield ReadToolResponse.read(view, a.offset(), () -> {
                        requireIssueReader();
                        return issues.get(actor, id);
                    });
                }
                case ASSIGNEES -> ReadToolResponse.read(view, a.offset(), () -> {
                    requireIssueReader();
                    return issues.assignees(actor == null ? null : actor.universeId());
                });
                default -> list(a, actor);
            };
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private String list(ReadIssuesArgs a, IssueService.Actor actor) {
        int page = a.page() == null ? 0 : a.page();
        int size = a.size() == null ? PAGE_SIZE : a.size();
        if (page < 0) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "page starts at 0; got " + page);
        }
        if (size < 1 || size > PAGE_MAX) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "size is 1 to " + PAGE_MAX + "; got " + size);
        }
        String me = actor == null ? null : actor.userId();
        // 서비스는 assignee 가 없으면 이 값을 보지 않는다 — 걸러지지 않은 목록이 "내 할 일" 로 읽히지 않게 거절한다.
        if (Boolean.TRUE.equals(a.withOpenVoc()) && (a.assignee() == null || a.assignee().isBlank())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "withOpenVoc goes with assignee (me for this "
                    + "person's to-dos); nothing was read");
        }
        IssueService.Search search = new IssueService.Search(
                ReadToolResponse.oneOf("state", a.state(), STATES),
                ReadToolResponse.oneOf("kind", a.kind(), KINDS),
                "me".equalsIgnoreCase(a.assignee()) ? me : a.assignee(),
                "me".equalsIgnoreCase(a.createdBy()) ? me : a.createdBy(),
                ReadToolResponse.oneOf("due", a.due(), DUES),
                a.q(),
                ReadToolResponse.oneOf("sort", a.sort(), SORTS),
                ReadToolResponse.oneOf("form", a.form(), FORMS),
                Boolean.TRUE.equals(a.withOpenVoc()),
                ReadToolResponse.oneOf("turn", a.turn(), TURNS));
        return ReadToolResponse.read(LIST, a.offset(), () -> {
            requireIssueReader();
            return issues.search(actor, search, page, size);
        });
    }

    private static void requireIssueReader() {
        if (!AuthContext.hasAnyRole(IssueService.READERS.toArray(QuviRole[]::new))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }
}
