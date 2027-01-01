package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditIssuesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.util.Strings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * EditIssues — Issue 화면의 쓰기. 바로 쓰는 것은 둘이다: kind QUESTION 의 create(질문 Issue 를 연다)와 새 comment. 나머지는 카드를
 * 세울 뿐이다 — create(초안 카드)·edit(수정 카드)는 Issue 화면의 길로, 답 op 둘과 commentId 를 준 comment 는 확인 카드로 누른다.
 * 그래서 사람 없는 turn 에서도 이 도구가 실리고 바로 쓰는 op 만 돈다.
 *
 * <p>도구는 Auditor 에게도 실린다(댓글·Question 은 말을 남기는 일이다). 상태를 바꾸는 카드 — 다른 kind 의 create·edit·
 * answerReporter — 는 핸들러가 WORK 역할로 잰다. Question 의 답은 Inbox 처럼 Editor 만 한다(ISS-I10).
 */
public class EditIssuesHandler extends AbstractToolHandler<ToolState, EditIssuesArgs> {

    static final String CREATE = "create";
    static final String EDIT = "edit";
    static final String ANSWER_QUESTION = "answerQuestion";
    static final String ANSWER_REPORTER = "answerReporter";
    static final String COMMENT = "comment";
    static final List<String> OPS = List.of(CREATE, EDIT, ANSWER_QUESTION, ANSWER_REPORTER, COMMENT);

    /** 도구가 받는 kind 가운데 Issue 의 kind 가 아니라 질문 Issue 를 여는 것. */
    static final String QUESTION = "QUESTION";
    /** 질문을 연 쪽 — 화면이 agent 로 그린다. */
    public static final String SOURCE = "QUVI_BOT";
    public static final int MAX_CAP = 100;

    private static final Map<String, Set<String>> TAKES = Map.of(
            CREATE, Set.of("title", "kind", "body", "assigneeId", "dueDate", "links", "said"),
            QUESTION, Set.of("title", "kind", "target", "header", "options", "multiSelect", "evidence"),
            EDIT, Set.of("id", "title", "kind", "assigneeId", "unassign", "dueDate", "clearDueDate", "links",
                    "unlinkIds", "state", "closeReason", "said"),
            ANSWER_QUESTION, Set.of("id", "labels", "text", "branchVersionId"),
            ANSWER_REPORTER, Set.of("id", "text", "state", "closeReason"),
            COMMENT, Set.of("id", "body", "commentId", "remove"));

    // 상태를 바꾸는 일 — 도구를 싣는 줄(Auditor 포함)보다 좁다. ToolAccess 의 WORK 와 같은 줄이다.
    private static final Set<QuviRole> WORK = QuviRole.CURATORS;

    private final IssueService issueService;
    private final SettingService settingService;
    private final int cap;

    /** @param cap 답을 기다리는 질문의 Universe 상한. 1 미만·{@link #MAX_CAP} 초과는 그 끝으로 붙인다 */
    public EditIssuesHandler(IssueService issueService, SettingService settingService, int cap) {
        super(EditIssuesArgs.class);
        this.issueService = issueService;
        this.settingService = settingService;
        this.cap = Math.max(1, Math.min(MAX_CAP, cap));
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_ISSUES.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditIssuesArgs args) {
        String given = args == null ? null : Strings.stripToNull(args.op());
        if (given == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "op is required: one of " + OPS);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + given + "` is not one of " + OPS);
        }
        boolean question = CREATE.equals(op) && QUESTION.equalsIgnoreCase(Strings.stripToNull(args.kind()));
        String untaken = untaken(question ? QUESTION : op, args);
        if (untaken != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, untaken);
        }
        boolean confirmCard = ANSWER_QUESTION.equals(op) || ANSWER_REPORTER.equals(op)
                || (COMMENT.equals(op) && args.commentId() != null);
        // 확인 카드로 오는 누름은 답과 댓글 고치기·지우기의 것뿐이다 — 초안·수정 카드는 Issue 화면의 길로 누른다.
        if (state.isConfirmCardApply() && !confirmCard) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "An Issue draft or edit is applied on its own "
                    + "card; only an answer or a comment amendment is a confirmation card.");
        }
        if (!question && (CREATE.equals(op) || EDIT.equals(op) || ANSWER_REPORTER.equals(op)) && !works()) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "op " + op + " changes an Issue, which this "
                    + "person's roles do not allow — no card was raised. They can comment and open Questions.");
        }
        // Question 의 답은 답한 사람의 것으로 남아 Semantic Layer 편집의 근거가 된다 — Inbox 처럼 Editor 만 답한다(ISS-I10).
        if (ANSWER_QUESTION.equals(op) && !holds(Set.of(QuviRole.SL_EDITOR))) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "A Question is answered by a Semantic Layer role, as "
                    + "in the Inbox — no card was raised.");
        }
        // Question 의 답 run 은 답을 정의로 옮길 뿐이다 — 거기서 또 묻지 않고, 정하지 못한 것은 그 Question 에 댓글로 남긴다.
        if (question && WorkflowType.SURVEY_ANSWER.equals(state.getWorkflowType())) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "A Question's answer run opens no Questions; "
                    + "leave what is still unsure as a comment on the Question you are answering.");
        }
        if (!question && !(COMMENT.equals(op) && args.commentId() == null) && !state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, nobodyToPress(op));
        }
        String missing = missing(op, question, args);
        if (missing != null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, missing);
        }
        IssueService.Actor me = UniverseScope.actor(state, settingService);
        if (me == null) {
            return UniverseScope.notConfigured(state);
        }
        if (question) {
            return openQuestion(state, me, args);
        }
        return switch (op) {
            case CREATE -> draft(me, args);
            case EDIT -> editDraft(me, args);
            case ANSWER_QUESTION -> answerQuestion(state, toolName, me, args);
            case ANSWER_REPORTER -> answerReporter(state, toolName, me, args);
            default -> args.commentId() != null ? amendOrRemove(state, toolName, me, args)
                    : ToolResponse.success(comment(me, args));
        };
    }

    private static boolean works() {
        return holds(WORK);
    }

    private static boolean holds(Set<QuviRole> any) {
        return QuviRole.expand(AuthContext.getCurrentRoles()).stream().anyMatch(any::contains);
    }

    private static String nobodyToPress(String op) {
        return switch (op) {
            case ANSWER_QUESTION -> "A Question is answered by a person pressing a card, and no person is present in "
                    + "this turn; it is answered in the Inbox.";
            case ANSWER_REPORTER -> "An answer to a reporter is sent by a person pressing a card, and no person is "
                    + "present in this turn; an operator sends it on the Issue screen.";
            case COMMENT -> "A comment is amended or removed by its author pressing a card, and no person is present "
                    + "in this turn; the author does it on the Issue screen.";
            default -> "op " + op + " raises a card a person presses, and no person is present in this turn — say in "
                    + "your result what should be recorded. Comments and Questions (create with kind QUESTION) are "
                    + "written here directly.";
        };
    }

    // 다른 op 의 칸은 받지 않는다 — 함께 온 값이 조용히 버려지면 모델은 그것도 했다고 안다.
    private static String untaken(String op, EditIssuesArgs a) {
        Map<String, Object> given = new LinkedHashMap<>();
        given.put("id", a.id());
        given.put("title", a.title());
        given.put("body", a.body());
        given.put("kind", a.kind());
        given.put("assigneeId", a.assigneeId());
        given.put("unassign", a.unassign());
        given.put("dueDate", a.dueDate());
        given.put("clearDueDate", a.clearDueDate());
        given.put("links", a.links());
        given.put("unlinkIds", a.unlinkIds());
        given.put("state", a.state());
        given.put("closeReason", a.closeReason());
        given.put("labels", a.labels());
        given.put("text", a.text());
        given.put("branchVersionId", a.branchVersionId());
        given.put("commentId", a.commentId());
        given.put("remove", a.remove());
        given.put("target", a.target());
        given.put("header", a.header());
        given.put("options", a.options());
        given.put("multiSelect", a.multiSelect());
        given.put("evidence", a.evidence());
        given.put("said", a.said());
        Set<String> taken = TAKES.get(op);
        Set<String> extra = new TreeSet<>();
        given.forEach((field, value) -> {
            if (value != null && !taken.contains(field)) {
                extra.add(field);
            }
        });
        if (extra.isEmpty()) {
            return null;
        }
        String which = QUESTION.equals(op) ? "op create with kind QUESTION" : "op " + op;
        return which + " does not take " + extra + "; it takes " + new TreeSet<>(taken);
    }

    private static String missing(String op, boolean question, EditIssuesArgs a) {
        if (question) {
            return isBlank(a.target()) || isBlank(a.title()) ? "target and title (the question) are required" : null;
        }
        return switch (op) {
            case CREATE -> isBlank(a.title()) || a.kind() == null ? "title and kind are required" : null;
            case ANSWER_REPORTER -> a.id() == null || isBlank(a.text()) ? "id and text are required" : null;
            case COMMENT -> a.id() == null ? "id is required"
                    : a.commentId() == null && isBlank(a.body()) ? "body is required" : null;
            default -> a.id() == null ? "id is required" : null;
        };
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static List<IssueLinkRequest> links(EditIssuesArgs args) {
        return args.links() == null ? List.of() : args.links().stream()
                .map(l -> new IssueLinkRequest(l.type(), l.refId(), l.label())).toList();
    }

    // ── create — 초안 카드. 사람이 카드의 칸을 확인·수정하고 [Create issue] 를 눌러야 만들어진다. 카드는 판정 카드(Suggestion)와
    // 같은 자리에 kind=issue 로 선다 — 누른 것과 기록되는 것이 같은 칸이다.

    private String draft(IssueService.Actor me, EditIssuesArgs args) {
        IssueService.Draft draft = issueService.draft(me, IssueCreateRequest.fromAgent(args.title(), args.body(),
                args.kind(), args.assigneeId(), args.dueDate(), links(args)));
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("kind", "issue");
        card.put("draftId", UUID.randomUUID().toString());
        card.put("title", draft.title());
        card.put("issueKind", draft.kind().name());
        card.put("assigneeId", draft.assigneeId());
        card.put("dueDate", draft.dueDate() == null ? null : draft.dueDate().toString());
        card.put("body", draft.body());
        card.put("links", draft.links());
        // 카드의 담당자 칸이 고를 수 있는 사람 — 사람이 누르기 전에 바꿀 수 있어야 한다.
        card.put("assignees", issueService.assignees(me.universeId()));
        if (!isBlank(args.said())) {
            card.put("said", args.said().strip());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("created", false);
        data.put("suggestion", card);
        data.put("message", "Nothing is created yet — the operator checks the fields and presses Create issue on the card "
                + "under this call. Wait for them to say so.");
        return ToolResponse.success(data);
    }

    // ── create kind QUESTION — 카드 없이 바로 열리는 유일한 Issue 라 거절 규칙 둘이 여기 산다: Universe 의 답을 기다리는 질문이
    // 상한에 닿았으면 열지 않고, 같은 target 의 질문이 이미 있으면(상태 무관) 열지 않고 그 질문과 받은 답을 돌려준다.

    private String openQuestion(ToolState state, IssueService.Actor me, EditIssuesArgs args) {
        // MCP 의 호출은 이쪽 Workflow 가 없다 — 묻는 turn 은 부른 agent 의 것이다.
        String turn = state.isViaMcp() ? state.getCallingWorkflowId() : state.getWorkflowId();
        IssueQuestion q = new IssueQuestion(SOURCE, turn, args.target().strip(), args.header(),
                args.title(), args.options(), Boolean.TRUE.equals(args.multiSelect()), args.evidence(), null);
        IssueService.QuestionOpening opening = issueService.openQuestionUnlessAsked(me, q, args.title(), cap);
        if (opening.alreadyAsked() != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "A Question on this target already exists — " + describe(opening.alreadyAsked())
                            + " Do not ask it again; take its answer as a fact.");
        }
        if (opening.capReached()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This Universe already has " + cap + " Questions waiting for an answer — open no more"
                            + " Questions now; say what is left to ask in your reply instead.");
        }
        IssueDto issue = opening.opened();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("issue", issue.id());
        data.put("message", "Question #" + issue.id() + " is open. Nothing in the Semantic Layer changed;"
                + " a person answers it in the Inbox.");
        return ToolResponse.success(data);
    }

    private static String describe(IssueDto i) {
        IssueQuestion q = i.question();
        if (q.answer() != null) {
            String labels = q.answer().labels() == null ? "" : String.join(", ", q.answer().labels());
            String text = q.answer().text() == null ? "" : q.answer().text();
            return "#" + i.id() + " was answered: " + labels + (labels.isEmpty() || text.isEmpty() ? "" : " / ")
                    + text + ".";
        }
        if ("OPEN".equals(i.state())) {
            return "#" + i.id() + " is waiting for an answer.";
        }
        if ("NOT_PLANNED".equals(i.closeReason())) {
            return "#" + i.id() + " was closed without an answer (a person judged the question wrong).";
        }
        return "#" + i.id() + " was closed as done without an answer.";
    }

    // ── edit — 수정 카드. 사람이 [Apply] 를 눌러야 Issue 화면과 같은 경로로 고쳐진다. 카드는 지금 값 → 바꿀 값을 싣고, 누를 때 그
    // 지금 값이 그새 바뀌었으면 쓰지 않는다.

    private String editDraft(IssueService.Actor me, EditIssuesArgs args) {
        if (QUESTION.equalsIgnoreCase(Strings.stripToNull(args.kind()))) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "kind QUESTION only opens a Question with op "
                    + "create; an Issue's kind is not changed to or from a Question");
        }
        IssueService.EditDraft draft = issueService.editDraft(me, args.id(), new IssueUpdateRequest(args.title(),
                args.kind(), args.assigneeId(), args.unassign(), args.dueDate(), args.clearDueDate()), links(args),
                new IssueService.Lifecycle(args.state(), args.closeReason(), args.unlinkIds()));
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("kind", "issue-edit");
        card.put("issueId", draft.id());
        card.put("title", draft.title());
        card.put("changes", draft.changes());
        card.put("links", draft.links());
        if (draft.closeReason() != null) {
            card.put("closeReason", draft.closeReason());
        }
        if (!draft.unlinks().isEmpty()) {
            card.put("unlinks", draft.unlinks());
        }
        if (draft.changes().stream().anyMatch(c -> "assigneeId".equals(c.field()))) {
            // 카드의 담당자 칸이 고를 수 있는 사람 — 사람이 누르기 전에 바꿀 수 있어야 한다.
            card.put("assignees", issueService.assignees(me.universeId()));
        }
        if (!isBlank(args.said())) {
            card.put("said", args.said().strip());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("suggestion", card);
        data.put("message", "Nothing is changed yet — the operator checks the card under this call and presses Apply. "
                + "Wait for them to say so.");
        return ToolResponse.success(data);
    }

    // ── 답 둘 — 첫 호출은 Inbox·Issue 화면의 답과 같은 검사만 하고, 카드를 누른 사람이 답한 사람이다.

    private String answerQuestion(ToolState state, String toolName, IssueService.Actor me,
                                  EditIssuesArgs args) {
        IssueAnswerRequest request = new IssueAnswerRequest(args.labels(), args.text(), args.branchVersionId());
        IssueService.AnswerDraft draft = issueService.answerDraft(me, args.id(), request);
        if (!state.confirms(args.confirm())) {
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            changes.add(ConfirmRequiredData.Change.of("question", null, draft.question().question()));
            if (!draft.labels().isEmpty()) {
                changes.add(ConfirmRequiredData.Change.named("answer", Said.of("item.issue.answer"), null,
                        String.join(" · ", draft.labels())));
            }
            if (draft.text() != null) {
                changes.add(ConfirmRequiredData.Change.of("freeAnswer", null, draft.text()));
            }
            if (draft.branchVersionId() != null) {
                changes.add(ConfirmRequiredData.Change.of("branch", null, String.valueOf(draft.branchVersionId())));
            }
            CardSpeech speech = CardSpeech.of(Said.of("lead.issue.answerQuestion", "id", draft.id(), "title",
                                    draft.title()),
                            Said.all(Said.of("effect.issue.answerQuestion"), draft.branchVersionId() == null ? null
                                    : Said.of("effect.issue.answerBranch"), Said.of("effect.issue.answerEditsNothing")))
                    .warning(Said.of("warn.issue.answerQuestion"));
            return ToolResponse.success(ConfirmRequiredData.forIssue("Issue #" + draft.id() + " " + draft.title(),
                    changes, speech, state, toolName, args));
        }
        IssueDto answered = issueService.answer(me, args.id(), request);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("answered", true);
        data.put("issueId", answered.id());
        data.put("state", answered.state());
        data.put("message", "Answered and closed as Completed. Nothing in the Semantic Layer changed, and no edit "
                + "follows by itself; an edit from the answer is a separate act on a Branch.");
        return ToolResponse.success(data);
    }

    private String answerReporter(ToolState state, String toolName, IssueService.Actor me,
                                  EditIssuesArgs args) {
        String close = closeOf(args);
        if (close == null && (args.state() != null || args.closeReason() != null)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "state with op " + ANSWER_REPORTER + " is CLOSED "
                    + "only, and closeReason goes with it — it closes the VOC with the answer; omit both to leave the "
                    + "VOC as it is");
        }
        IssueService.VocAnswerDraft draft = issueService.vocAnswerDraft(me, args.id(), args.text(), close);
        if (!state.confirms(args.confirm())) {
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            changes.add(ConfirmRequiredData.Change.of("answerToReporter", null, draft.text()));
            Said reason = CardValue.code("closeReason", draft.closeReason()).said();
            if (draft.closeReason() != null) {
                changes.add(ConfirmRequiredData.Change.of("state", CardValue.code("state", "OPEN"),
                        CardValue.coded("CLOSED " + draft.closeReason(),
                                Said.of("value.closedAs", "reason", reason))));
            }
            Said after = draft.closeReason() != null ? Said.of("effect.issue.vocCloses", "reason", reason)
                    : Said.of(draft.open() ? "effect.issue.vocStaysOpen" : "effect.issue.vocStaysClosed");
            CardSpeech speech = CardSpeech.of(Said.of("lead.issue.answerReporter", "id", draft.id(), "title",
                            draft.title()), Said.all(Said.of("effect.issue.answerReporter"), after))
                    .warning(Said.of("warn.issue.answerReporter"));
            return ToolResponse.success(ConfirmRequiredData.forIssue("Issue #" + draft.id() + " " + draft.title(),
                    changes, speech, state, toolName, args));
        }
        IssueDto answered = issueService.answerVoc(me, args.id(), args.text(), close);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("issueId", answered.id());
        data.put("state", answered.state());
        if (answered.vocTurn() != null) {
            data.put("vocTurn", answered.vocTurn());
        }
        return ToolResponse.success(data);
    }

    /** 신고자 답과 함께 닫는 까닭 — state CLOSED 일 때만, closeReason 이 없으면 COMPLETED. 닫지 않으면 null. */
    private static String closeOf(EditIssuesArgs args) {
        if (!"CLOSED".equalsIgnoreCase(Strings.stripToNull(args.state()))) {
            return null;
        }
        String reason = Strings.stripToNull(args.closeReason());
        return reason == null ? "COMPLETED" : reason;
    }

    // ── comment — 새 댓글은 "agent, 대화하는 사람을 위해" 로 바로 남는다. commentId 를 주면 그 사람이 쓴 댓글을 고치거나 지우는
    // 확인 카드를 세우고, 카드를 누른 사람이 그 댓글을 쓴 사람일 때만 쓴다(ISS-C12).

    private IssueEventDto comment(IssueService.Actor me, EditIssuesArgs args) {
        // 화면이 POST /issues/{id}/comment 로 받는 것과 같은 event 를 그대로 싣는다 — id 만 주면 모델이 달린 코멘트를 볼 수 없다.
        return issueService.comment(me, args.id(), args.body());
    }

    private String amendOrRemove(ToolState state, String toolName, IssueService.Actor me,
                                 EditIssuesArgs args) {
        boolean remove = Boolean.TRUE.equals(args.remove());
        boolean hasBody = !isBlank(args.body());
        if (remove == hasBody) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "with commentId, give exactly one of body (the new text) and remove=true");
        }
        IssueEventDto current = issueService.ownComment(me, args.id(), args.commentId());
        if (!state.confirms(args.confirm())) {
            CardSpeech speech = remove
                    ? CardSpeech.of(Said.of("lead.issue.removeComment", "id", args.id()))
                            .warning(Said.of("warn.issue.removeComment"))
                    : CardSpeech.of(Said.of("lead.issue.editComment", "id", args.id()),
                            Said.of("effect.issue.editComment"));
            return ToolResponse.success(ConfirmRequiredData.forIssue(
                    "Issue #" + args.id() + " comment " + args.commentId(),
                    List.of(ConfirmRequiredData.Change.named("comment", Said.of("item.issue.comment"), current.body(),
                            remove ? CardValue.word("value.deleted") : args.body())),
                    speech, state, toolName, args));
        }
        if (remove) {
            issueService.removeComment(me, args.id(), args.commentId());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("removed", true);
            data.put("issueId", args.id());
            data.put("commentId", args.commentId());
            return ToolResponse.success(data);
        }
        return ToolResponse.success(issueService.amendComment(me, args.id(), args.commentId(), args.body()));
    }
}
