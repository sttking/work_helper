package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.AnswerBranch;
import com.daquv.quvi.dto.issue.IssueAssigneeDto;
import com.daquv.quvi.dto.issue.IssueCardPressRequest;
import com.daquv.quvi.dto.issue.IssueCloseRequest;
import com.daquv.quvi.dto.issue.IssueCommentRequest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssuePageDto;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.dto.issue.IssueValueSets;
import com.daquv.quvi.dto.issue.IssueVocAnswerRequest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Issue 화면과 초안 카드가 부르는 자리. Universe 는 호출자 신원에서만 유도한다 — 요청이 Universe 를 싣지 않는다.
 * System Admin 은 모든 Universe 의 Issue 를 읽고 다룬다 — 시스템 전체의 문제가 보여야 한다.
 * 여기서 쓴 줄은 사람이 쓴 것으로 남는다(카드에서 누른 생성은 요청의 viaAgent 로 "agent 를 거쳐" 가 붙는다).
 */
@RestController
@RequestMapping("/issues")
@RequiredArgsConstructor
public class IssueController {

    private final IssueService issueService;
    private final SettingService settingService;
    private final AnswerBranchService answerBranchService;
    private final UniverseScopeGuard scopeGuard;
    private final GuardrailService guardrailService;

    /** {@code assignee=me} 는 호출자다. {@code turn} 은 operator·reporter — 그 차례인 열린 신고 Issue 만. */
    @GetMapping
    public ResponseEntity<SuccessResponse<IssuePageDto>> list(
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false) String createdBy,
            @RequestParam(required = false) String due,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String form,
            @RequestParam(defaultValue = "false") boolean withOpenVoc,
            @RequestParam(required = false) String turn,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        IssueService.Actor me = requireReader();
        String who = "me".equalsIgnoreCase(assignee) ? me.userId() : assignee;
        String author = "me".equalsIgnoreCase(createdBy) ? me.userId() : createdBy;
        return ResponseEntity.ok(SuccessResponse.success(issueService.search(me,
                new IssueService.Search(state, kind, who, author, due, q, sort, form, withOpenVoc, turn), page, size)));
    }

    @GetMapping("/assigned-count")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> assignedCount() {
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("count", issueService.countOpenAssigned(requireReader()))));
    }

    /** 답을 기다리는 신고 수 — 메뉴의 점. 목록과 같은 범위다. */
    @GetMapping("/open-voc-count")
    public ResponseEntity<SuccessResponse<Map<String, Long>>> openVocCount() {
        IssueService.Actor me = requireReader();
        // Auditor 는 신고에 답하지도 맡지도 않는다 — 기다리는 신고는 그 사람의 차례가 아니니 점을 켜지 않는다(거절하면 매 화면 403 이 남는다).
        long count = AuthContext.hasAnyRole(IssueService.HANDLERS.toArray(QuviRole[]::new))
                ? issueService.countOpenVoc(me) : 0;
        return ResponseEntity.ok(SuccessResponse.success(Map.of("count", count)));
    }

    /** {@code issueId} 가 있으면 그 Issue 의 Universe 의 후보, 없으면 호출자 Universe 의 후보(새 Work Issue 를 여는 자리). */
    @GetMapping("/assignees")
    public ResponseEntity<SuccessResponse<List<IssueAssigneeDto>>> assignees(
            @RequestParam(required = false) Long issueId) {
        IssueService.Actor me = requireReader();
        return ResponseEntity.ok(SuccessResponse.success(issueId == null
                ? issueService.assignees(me.universeId()) : issueService.assignees(me, issueId)));
    }

    @GetMapping("/openers")
    public ResponseEntity<SuccessResponse<List<IssueAssigneeDto>>> openers() {
        return ResponseEntity.ok(SuccessResponse.success(issueService.openers(requireReader())));
    }

    /** 질문에 답할 때 agent 가 고칠 Branch 의 선택지. */
    @GetMapping("/answer-branches")
    public ResponseEntity<SuccessResponse<List<AnswerBranch>>> answerBranches() {
        IssueService.Actor me = requireReader();
        return ResponseEntity.ok(SuccessResponse.success(
                answerBranchService.choices(me.universeId(), me.userId())));
    }

    /** 목록의 종류 필터, 상세의 종류 고르기·연결 종류 고르기가 세우는 값. */
    @GetMapping("/value-sets")
    public ResponseEntity<SuccessResponse<IssueValueSets>> valueSets() {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(IssueValueSets.current()));
    }

    /** 한 Branch(또는 그 Pull Request)를 가리키는 Issue — Pull Request 화면이 연결된 Issue 를 보인다. */
    @GetMapping("/linked")
    public ResponseEntity<SuccessResponse<List<IssueDto>>> linked(@RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(issueService.linkedTo(requireReader(), versionId)));
    }

    /** Pull Request 를 열 때·연 뒤에 이 Branch 에 연결할 Issue 의 선택지 — 그 Universe 의 열린 Issue 모두. */
    @GetMapping("/link-choices")
    public ResponseEntity<SuccessResponse<List<IssueDto>>> linkChoices(@RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(issueService.linkChoices(requireReader(), versionId)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<IssueDto>> get(@PathVariable Long id) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.get(requireReader(), id)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<IssueDto>> create(@RequestBody IssueCreateRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.create(requireHandler(), body)));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<IssueDto>> update(@PathVariable Long id,
                                                            @RequestBody IssueUpdateRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.update(requireHandler(), id, body)));
    }

    @PostMapping("/{id}/comment")
    public ResponseEntity<SuccessResponse<IssueEventDto>> comment(@PathVariable Long id,
                                                                  @RequestBody IssueCommentRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(
                issueService.comment(requireReader(), id, body == null ? null : body.body())));
    }

    @PostMapping("/{id}/comments/{eventId}")
    public ResponseEntity<SuccessResponse<IssueEventDto>> amendComment(@PathVariable Long id, @PathVariable Long eventId,
                                                                       @RequestBody IssueCommentRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(
                issueService.amendComment(requireReader(), id, eventId, body == null ? null : body.body())));
    }

    @PostMapping("/{id}/comments/{eventId}/delete")
    public ResponseEntity<SuccessResponse<Void>> removeComment(@PathVariable Long id, @PathVariable Long eventId) {
        issueService.removeComment(requireReader(), id, eventId);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{id}/links")
    public ResponseEntity<SuccessResponse<IssueDto>> link(@PathVariable Long id,
                                                          @RequestBody IssueLinkRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.link(requireHandler(), id, body)));
    }

    @PostMapping("/{id}/links/{linkId}/delete")
    public ResponseEntity<SuccessResponse<IssueDto>> unlink(@PathVariable Long id, @PathVariable Long linkId,
                                                            @RequestBody(required = false) IssueCardPressRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.unlink(
                requireHandler().viaCard(body == null ? null : body.viaAgent()), id, linkId)));
    }

    @PostMapping("/{id}/close")
    public ResponseEntity<SuccessResponse<IssueDto>> close(@PathVariable Long id,
                                                           @RequestBody(required = false) IssueCloseRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.close(
                requireHandler().viaCard(body == null ? null : body.viaAgent()), id,
                body == null ? null : body.reason(), body == null ? null : body.comment())));
    }

    /** 질문 Issue 에 답한다 — 고른 선택지·자유 답·고칠 Branch. 답한 사람이 곧 agent 가 고칠 때의 신원이다. */
    @PostMapping("/{id}/answer")
    public ResponseEntity<SuccessResponse<IssueDto>> answer(@PathVariable Long id,
                                                            @RequestBody IssueAnswerRequest body) {
        IssueService.Actor me = requireAnswerer();
        return ResponseEntity.ok(SuccessResponse.success(issueService.answer(me, id, inspected(me, body))));
    }

    /**
     * 질문에 답하는 사람 — 답은 받는 즉시 질문을 닫고 agent 가 답한 사람으로 고친다. Semantic Layer 를 못 고치는 사람의 답은
     * 아무것도 쓰지 못한 채 질문만 닫는다.
     */
    public IssueService.Actor requireAnswerer() {
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "질문에는 Semantic Layer 를 고칠 수 있는 사람이 답합니다.");
        }
        return requireHandler();
    }

    /** 답이 받을 검사 — 답하는 사람·질문·고른 것·Branch 와 자유 답의 Guardrail 까지 {@link #answer} 와 같고, 아무것도 쓰지 않는다. */
    public IssueService.AnswerDraft answerDraft(Long id, IssueAnswerRequest body) {
        IssueService.Actor me = requireAnswerer();
        return issueService.answerDraft(me, id, inspected(me, body));
    }

    // 자유 답은 agent 가 사람 없이 읽는다 — 답을 기록하고 질문을 닫기 전에 검사하고, Mask 된 글을 기록해 run 이 그것을 읽는다.
    // IssueService 안에서 하지 않는다: 거절이 그 트랜잭션을 되돌리면 막힌 이벤트도 함께 사라진다. agent 의 EditIssues 로
    // 온 답은 이미 도구 호출로 검사됐다.
    private IssueAnswerRequest inspected(IssueService.Actor me, IssueAnswerRequest body) {
        return body == null || body.text() == null ? body
                : new IssueAnswerRequest(body.labels(), guardrailService.inspectInput(
                        NodeType.QUVI_BOT.getNodeName(), me.userId(), body.text()), body.branchVersionId());
    }

    /** 신고자에게 답한다 — 닫지 않는다. {@code reason}(Completed·Not planned)을 주면 열린 신고를 그 사유로 함께 닫는다. */
    @PostMapping("/{id}/voc-answer")
    public ResponseEntity<SuccessResponse<IssueDto>> answerVoc(@PathVariable Long id,
                                                               @RequestBody IssueVocAnswerRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.answerVoc(requireHandler(), id,
                body == null ? null : body.body(), body == null ? null : body.reason())));
    }

    @PostMapping("/{id}/reopen")
    public ResponseEntity<SuccessResponse<IssueDto>> reopen(@PathVariable Long id,
                                                            @RequestBody(required = false) IssueCardPressRequest body) {
        return ResponseEntity.ok(SuccessResponse.success(issueService.reopen(
                requireHandler().viaCard(body == null ? null : body.viaAgent()), id)));
    }

    // 읽기와 댓글은 Auditor 도 한다 — 말을 남기는 것은 Issue 의 상태를 바꾸지 않는다. 만들고·맡기고·닫는 것은 처리하는 사람이다.
    public IssueService.Actor requireReader() {
        return requireAny(IssueService.READERS);
    }

    public IssueService.Actor requireHandler() {
        return requireAny(IssueService.HANDLERS);
    }

    private IssueService.Actor requireAny(Set<QuviRole> roles) {
        QuviUserDetails details = AuthContext.getCurrentUserDetails();
        if (details == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (!AuthContext.hasAnyRole(roles.toArray(QuviRole[]::new))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        return new IssueService.Actor(details.getUserId(), settingService.universeIdOf(details.getUserId()), false,
                AuthContext.hasRole(QuviRole.SYSTEM_ADMIN));
    }
}
