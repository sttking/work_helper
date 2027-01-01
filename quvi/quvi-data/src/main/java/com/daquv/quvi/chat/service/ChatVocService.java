package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.ChatVocPageDto;
import com.daquv.quvi.chat.dto.ChatVocThreadEntry;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.entity.ChatVocStatus;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.VocReason;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.PageBounds;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 사용자가 답변에 남긴 신고의 신고자 쪽 — 등록, 내 신고 보기·답글·철회, 그리고 Trace 의 신고 표시.
 *
 * <p>운영자가 신고를 다루는 자리는 Issue 다 — 등록이 kind VOC 인 Issue 를 열고, 운영자의 답은 그 Issue 에서 온다
 * ({@link IssueService#answerVoc}). 이 클래스는 신고자에게 보이는 상태(차례·새 답변)를 그 Issue 와 맞춰 둔다.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Transactional
public class ChatVocService {

    private static final ChatTextStoreEntityType VOC = ChatTextStoreEntityType.VOC;
    private static final String UTTERANCE = "utteranceContents";
    private static final String CONTENT = "content";
    // Issue 로 옮기기 전의 대화 자리 — 옮길 때만 읽는다.
    private static final String THREAD = "thread";
    private static final String ANSWER = "answer";
    private static final TypeReference<List<ChatVocThreadEntry>> THREAD_TYPE = new TypeReference<>() {};
    private static final int TITLE_MAX = 120;
    // Notification 신고 본문에서 고른 행 표를 여는 머리 줄 — 제목은 이 표를 건너뛰고 신고자가 적은 글에서 잡으므로, 본문을 짓는
    // 쪽과 같은 글자여야 한다.
    static final String PICKED_ROWS = "[고른 행]";

    private final ChatVocRepository chatVocRepository;
    private final WorkflowRepository workflowRepository;
    private final TurnAccess turnAccess;
    private final ChatTextStoreService chatTextStoreService;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final IssueService issueService;
    private final ApplicationEventPublisher eventPublisher;

    /** 일반 등록 — 신고하는 turn 은 신고자가 볼 수 있는 turn 이어야 한다. */
    public ChatVocDto create(ChatVocCreateRequest request) {
        requireCallersUniverse(request);
        return register(requireVisibleTurn(request));
    }

    /**
     * Notification 응답 링크의 신고 — 신고자와 신고된 답의 주인이 다른 유일한 길이다. 링크가 서명됐고 여는 사람이 그
     * Notification 의 Universe 에 있다는 판정은 부르는 쪽이 이미 했다.
     */
    public ChatVocDto createForNotification(ChatVocCreateRequest request) {
        return register(request);
    }

    // 요청에 실린 Universe 를 그대로 믿으면 아무 Universe 의 운영자 Issue 목록에 신고를 세우고 그 알림을 낼 수 있다. 신고 시점
    // 스냅샷은 등록하는 사람이 지금 선 Universe 다. 비었으면 register 가 거절한다.
    private void requireCallersUniverse(ChatVocCreateRequest request) {
        if (request.universeId() != null
                && !request.universeId().equals(settingService.universeIdOf(AuthContext.getCurrentUserId()))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "지금 서 있는 Universe 가 아닌 곳에는 신고를 올릴 수 없습니다.");
        }
    }

    // 요청에 실린 workflowId 가 신고자가 못 보는 turn 이면 그 VOC Issue 가 남의 Trace turn 을 가리키고 그 turn 의 표시가
    // 이쪽으로 돌아온다. 모르는 id 도 같은 이유로 거절한다 — 신고가 가리킬 turn 이 없는데 Trace 의 표시만 그 id 로 남는다.
    // 대화(sessionId)도 요청을 믿지 않고 그 turn 의 것이어야 한다 — 남의 대화에 신고 표시를 붙일 수 없다.
    // 신고하는 답이 없으면 대화를 가를 turn 이 없다 — 화면은 그래도 열려 있는 대화를 싣는다. 거절하면 신고가 막히므로 대화만 버린다.
    private ChatVocCreateRequest requireVisibleTurn(ChatVocCreateRequest request) {
        String workflowId = request.workflowId();
        String sessionId = request.sessionId();
        boolean noSession = sessionId == null || sessionId.isBlank();
        if (workflowId == null || workflowId.isBlank()) {
            return noSession ? request : new ChatVocCreateRequest(request.userId(), request.universeId(),
                    request.workflowId(), null, request.utteranceContents(), request.content());
        }
        Workflow turn = workflowRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "신고할 답을 찾을 수 없습니다."));
        if (!turnAccess.canSee(turn, AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "볼 수 없는 답은 신고할 수 없습니다.");
        }
        if (!noSession && !sessionId.equals(turn.getSessionId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "신고하는 답의 대화가 아닌 대화는 실을 수 없습니다.");
        }
        return request;
    }

    private ChatVocDto register(ChatVocCreateRequest request) {
        if (request.universeId() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "신고에는 신고 시점의 Universe 가 실려야 합니다.");
        }
        // 신고자는 등록하는 사람이다 — 본문에 실린 userId 는 믿지 않는다. 남의 이름으로 올린 신고는 그 사람의 목록에 떠서
        // 읽고·답하고·거둘 수 있게 되고, 정작 올린 사람은 닿지 못한다.
        String reporter = AuthContext.getCurrentUserId();
        if (request.userId() != null && !request.userId().equals(reporter)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "다른 사람의 이름으로 신고를 올릴 수 없습니다.");
        }
        ChatVoc voc = chatVocRepository.save(ChatVoc.builder()
                .userId(reporter)
                .universeId(request.universeId())
                .workflowId(request.workflowId())
                .sessionId(request.sessionId())
                .registeredAt(LocalDateTime.now())
                .build());
        String vocId = String.valueOf(voc.getVocId());
        chatTextStoreService.insert(VOC, vocId, UTTERANCE, request.utteranceContents());
        chatTextStoreService.insert(VOC, vocId, CONTENT, request.content());
        Long issueId = issueService.openVoc(voc.getUniverseId(), voc.getUserId(),
                new IssueVoc(voc.getVocId(), voc.getUserId(), voc.getWorkflowId(), voc.getSessionId(),
                        request.utteranceContents()),
                titleOf(request.content(), request.utteranceContents()), request.content(), voc.getRegisteredAt(), List.of(), null);
        voc.linkIssue(issueId);
        String universeName = universeService.nameOf(voc.getUniverseId());
        // 옛 신고 옮기기도 openVoc 를 부르므로 알림은 등록하는 여기서만 낸다.
        eventPublisher.publishEvent(new IssueService.IssueOpened(issueId));
        return toDto(voc, Reading.of(voc, List.of()), universeName, request.utteranceContents(), request.content(),
                null, null, false);
    }

    /** 운영자가 Issue 에서 답했다 — 신고자 차례 표시와 새 답변 표시를 세운다. 답과 같은 트랜잭션이다. */
    @EventListener
    public void onVocAnswered(IssueService.VocAnswered event) {
        chatVocRepository.findByIssueId(event.issueId())
                .flatMap(v -> chatVocRepository.lockById(v.getVocId()))
                .ifPresent(v -> v.markAnswered(LocalDateTime.now()));
    }

    // ─── Trace 의 신고 표시 ──────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ChatVocDto> byWorkflowId(String workflowId) {
        Scope scope = handlerScope();
        return scope.isEmpty() ? List.of()
                : toDtos(chatVocRepository.findByWorkflowId(workflowId, scope.constraint()));
    }

    @Transactional(readOnly = true)
    public List<String> filterWorkflowIdsWithVoc(Collection<String> workflowIds) {
        if (workflowIds == null || workflowIds.isEmpty()) {
            return List.of();
        }
        Scope scope = handlerScope();
        return scope.isEmpty() ? List.of()
                : chatVocRepository.findWorkflowIdsWithVoc(workflowIds, scope.constraint());
    }

    /** 한 대화에서 신고가 달린 발화 — 대화의 발화 수에는 상한이 없어 id 를 받아 거르지 않고 대화로 찾는다. */
    @Transactional(readOnly = true)
    public List<String> workflowIdsWithVocInSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return List.of();
        }
        Scope scope = handlerScope();
        return scope.isEmpty() ? List.of()
                : chatVocRepository.findWorkflowIdsWithVocInSession(sessionId, scope.constraint());
    }

    // ─── 신고자 본인 ─────────────────────────────────────────────────────────

    /**
     * 신고자가 자기가 낸 신고를 본다. {@code page} 는 0-based.
     *
     * <p>신고자 본인 경로라 <b>범위가 아니라 신고자로</b> 찾는다 — 신고자는 자기 것만 다루므로
     * 범위 격리가 걸릴 자리가 없다. 운영자의 Issue 를 역할로 열어 주는 것이 아니라 다른 자리다.
     */
    @Transactional(readOnly = true)
    public ChatVocPageDto myVocs(int page, int size) {
        String requester = AuthContext.getCurrentUserId();
        Pageable pageable = PageBounds.of(Math.max(0, page), Math.max(1, size));
        Page<ChatVoc> rows =
                chatVocRepository.findByUserIdOrderByRegisteredAtDesc(requester, pageable);
        return new ChatVocPageDto(toDtos(rows.getContent()), rows.getTotalElements(), null);
    }

    /**
     * 신고자가 자기 신고를 내린다 — 그 신고 Issue 도 함께 지운다.
     *
     * <p>계약: 이미 답변된 신고는 철회되지 않는다 — 운영자가 쓴 답변을 신고자가 지우는 일이 된다.
     */
    public void withdraw(Long id) {
        // 신고 Issue 를 신고 행보다 먼저 잠근다 — 답이 그 순서로 잡는다(IssueService#lockVoc).
        chatVocRepository.findIssueIdByVocId(id).ifPresent(issueService::lockVoc);
        ChatVoc voc = chatVocRepository.lockById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireWithdrawable(voc);
        if (voc.getIssueId() != null) {
            issueService.deleteVoc(voc.getIssueId());
        }
        chatVocRepository.delete(voc);
        chatTextStoreService.deleteByEntity(VOC, String.valueOf(id));
    }

    /**
     * 철회가 거절할 것을 아무것도 쓰지 않고 같은 거절로 먼저 던진다 — 답해도 철회되지 않을 물음을 사람에게 내지 않게.
     *
     * @return 물음이 그 신고를 부를 제목
     */
    @Transactional(readOnly = true)
    public String checkWithdraw(Long id) {
        ChatVoc voc = chatVocRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireWithdrawable(voc);
        return titleOf(voc);
    }

    /**
     * 답글이 거절할 것을 아무것도 쓰지 않고 같은 거절로 먼저 던진다.
     *
     * @return 물음이 그 신고를 부를 제목
     */
    @Transactional(readOnly = true)
    public String checkReply(Long id, String reply) {
        requireReplyText(reply);
        ChatVoc voc = chatVocRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireReporter(voc);
        return titleOf(voc);
    }

    /** 신고자가 자기 신고 하나를 대화까지 본다. 남의 것이면 실재해도 권한 없음이다. */
    @Transactional(readOnly = true)
    public ChatVocDto myVoc(Long id) {
        ChatVoc voc = chatVocRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireReporter(voc);
        String key = String.valueOf(voc.getVocId());
        List<IssueEventDto> conversation = voc.getIssueId() == null ? List.of()
                : issueService.vocConversations(List.of(voc.getIssueId())).getOrDefault(voc.getIssueId(), List.of());
        List<ChatVocThreadEntry> thread = threadOf(voc, conversation);
        return toDto(voc, Reading.of(voc, conversation), universeService.nameOf(voc.getUniverseId()),
                chatTextStoreService.read(VOC, key, UTTERANCE), chatTextStoreService.read(VOC, key, CONTENT),
                lastAnswer(thread), thread,
                voc.getIssueId() != null && issueService.closedIds(List.of(voc.getIssueId())).contains(voc.getIssueId()));
    }

    /**
     * 신고자가 자기 신고를 열었다 — 보여 준 답변({@code shownAnsweredAt})까지 새 답변 표시를 내린다. 조회에 붙이지
     * 않고 따로 부르는 이유: 조회는 GET 이고, GET 은 상태를 바꾸지 않는다.
     */
    public void markSeen(Long id, LocalDateTime shownAnsweredAt) {
        // 답과 같은 행 잠금 — 잠그지 않으면 행 전체를 다시 쓰는 이 갱신이 막 들어온 답변 시각을 덮어쓴다.
        ChatVoc voc = chatVocRepository.lockById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireReporter(voc);
        // 표시가 놓친 답은 열기 전부터 있던 답이다 — 켜진 뒤에 온 답이면 듣는 쪽이 표시를 세워 놓친 것이 아니다.
        // 표시는 그 답 줄의 시각까지 따라잡는다 — 연 시각으로 세우면 신고자에게 보이는 답변 시각이 연 시각으로 바뀐다.
        if (voc.getIssueId() != null) {
            List<IssueEventDto> conversation = issueService.vocConversations(List.of(voc.getIssueId()))
                    .getOrDefault(voc.getIssueId(), List.of());
            IssueEventDto last = conversation.isEmpty() ? null : conversation.get(conversation.size() - 1);
            if (last != null && isAnswer(last) && missed(voc, last.createdAt())) {
                voc.markMissedAnswerSeen(last.createdAt());
                return;
            }
        }
        voc.markAnswerSeen(shownAnsweredAt);
    }

    /**
     * 신고자가 자기 신고에 이어 말한다 — 답변 전이든 뒤든 언제든이고, 신고 Issue 가 닫혀 있으면 다시 열린다.
     * 답변이 부족했을 때 이어갈 길이 없으면 신고자에게 남는 것은 같은 건으로 새 신고를 내는 것뿐이고,
     * 그 신고는 앞 건과 이어지지 않는다.
     */
    public void reply(Long id, String reply) {
        requireReplyText(reply);
        // 신고 Issue 를 신고 행보다 먼저 잠근다 — 답이 그 순서로 잡는다(IssueService#lockVoc).
        chatVocRepository.findIssueIdByVocId(id).ifPresent(issueService::lockVoc);
        ChatVoc voc = chatVocRepository.lockById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireReporter(voc);
        if (voc.getIssueId() == null) {
            migrate(voc);
        }
        issueService.replyVoc(voc.getIssueId(), voc.getUserId(), reply);
        voc.markReplied(LocalDateTime.now());
    }

    /** 요청자가 아직 안 본 답변이 달린 신고 수 — 신고자 화면의 점. */
    @Transactional(readOnly = true)
    public long countMyAwaiting() {
        String requester = AuthContext.getCurrentUserId();
        // 표시가 놓친 답도 센다 — 표시가 서지 않은 신고 중 대화의 마지막 줄이 이 행이 모르는 답인 것(목록의 읽기와 같은 판정).
        List<ChatVoc> unmarked = chatVocRepository.findWithIssueByAnswerUnread(requester, Boolean.FALSE);
        Map<Long, LocalDateTime> answeredLast =
                issueService.vocAnsweredLast(unmarked.stream().map(ChatVoc::getIssueId).toList());
        return chatVocRepository.countAnswerUnread(requester, Boolean.TRUE)
                + unmarked.stream().filter(v -> missed(v, answeredLast.get(v.getIssueId()))).count();
    }

    // ─── 옛 신고 옮기기 ──────────────────────────────────────────────────────

    /**
     * 아직 Issue 가 없는 옛 신고 하나를 Issue 로 옮긴다 — 대화와 그 시각째. 답변된 신고는 닫힌 Issue 가 된다.
     * 계약: 두 기동이 같은 신고를 두 번 옮기지 않는다(신고 행을 잠그고 다시 본다).
     *
     * @return 옮겼으면 true
     */
    public boolean migrate(Long vocId) {
        ChatVoc voc = chatVocRepository.lockById(vocId).orElse(null);
        if (voc == null || voc.getIssueId() != null) {
            return false;
        }
        migrate(voc);
        return true;
    }

    private void migrate(ChatVoc voc) {
        String key = String.valueOf(voc.getVocId());
        String utterance = chatTextStoreService.read(VOC, key, UTTERANCE);
        String content = chatTextStoreService.read(VOC, key, CONTENT);
        List<IssueService.VocLine> lines = readLegacyThread(voc).stream()
                .map(e -> new IssueService.VocLine(ChatVocThreadEntry.OPERATOR.equals(e.role()), e.userId(),
                        e.body(), e.at()))
                .toList();
        boolean answered = voc.status() == ChatVocStatus.ANSWERED;
        voc.linkIssue(issueService.openVoc(voc.getUniverseId(), voc.getUserId(),
                new IssueVoc(voc.getVocId(), voc.getUserId(), voc.getWorkflowId(), voc.getSessionId(), utterance),
                titleOf(content), content, voc.getRegisteredAt(), lines, answered ? voc.getAnsweredAt() : null));
    }

    /**
     * 대화가 아직 없는데 답변이 있으면 그 답변이 대화의 첫 운영자 발언이다 — 대화가 생기기 전에 답변된 신고다.
     *
     * <p>함정: 깨진 JSON 을 빈 목록으로 삼키지 않는다 — 옮긴 Issue 에서 지난 대화가 조용히 사라진다.
     */
    private List<ChatVocThreadEntry> readLegacyThread(ChatVoc voc) {
        String id = String.valueOf(voc.getVocId());
        String json = chatTextStoreService.read(VOC, id, THREAD);
        if (json == null || json.isBlank()) {
            String answer = chatTextStoreService.read(VOC, id, ANSWER);
            return (answer == null || answer.isBlank()) ? List.of()
                    : List.of(new ChatVocThreadEntry(
                            ChatVocThreadEntry.OPERATOR, null, answer, voc.getAnsweredAt()));
        }
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, THREAD_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("신고 스레드를 읽지 못했습니다: voc " + id, e);
        }
    }

    // ─── 내부 ────────────────────────────────────────────────────────────────

    /** 철회와 같은 판정 — 역할이 아니라 신고 행의 신고자다. */
    private static void requireReporter(ChatVoc voc) {
        if (!AuthContext.getCurrentUserId().equals(voc.getUserId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    private void requireWithdrawable(ChatVoc voc) {
        requireReporter(voc);
        // 답했는지는 신고자 쪽 표시만 보지 않고 신고 Issue 의 대화로도 가른다 — 표시를 세우는 듣는 쪽은 quvi.chat.enabled 를
        // 끄면 없는데, 그동안에도 운영자는 Issue 에서 답한다.
        if (voc.getAnsweredAt() != null || issueService.vocAnswered(voc.getIssueId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이미 답변된 신고는 철회할 수 없습니다.");
        }
    }

    private static void requireReplyText(String reply) {
        if (reply == null || reply.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "빈 답글은 남길 수 없습니다.");
        }
    }

    /**
     * 요청자가 Trace 에서 볼 수 있는 신고의 범위 — Issue 와 같다: Issue 를 읽는 역할만, System Admin 은 모든 범위,
     * 그 밖은 배정된 범위 하나. 배정이 없으면 공집합이다 — 전체가 아니다(그렇게 읽으면 배정 누락이 곧 전면 열람이 된다).
     */
    private Scope handlerScope() {
        if (!AuthContext.hasAnyRole(IssueService.READERS.toArray(QuviRole[]::new))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        if (AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            return Scope.ALL;
        }
        return Scope.of(settingService.universeIdOf(AuthContext.getCurrentUserId()));
    }

    /** "전 범위"와 "공집합"이 둘 다 범위값 없음으로 보이므로 저장소에 넘기는 값과 별개로 들고 다닌다. */
    private record Scope(boolean all, Long universeId) {

        static final Scope ALL = new Scope(true, null);
        static final Scope NONE = new Scope(false, null);

        static Scope of(Long universeId) {
            return universeId == null ? NONE : new Scope(false, universeId);
        }

        boolean isEmpty() {
            return !all && universeId == null;
        }

        /** 저장소에 넘길 범위 제약. 전 범위면 {@code null}(= 제약 없음)이다. */
        Long constraint() {
            return all ? null : universeId;
        }
    }

    /**
     * 신고자에게 보이는 대화. 운영자 계정명은 내보내지 않는다 — 화면이 "운영자"로만 쓰더라도 응답에 남으면 신고자가
     * 운영자 계정명을 모을 수 있다.
     */
    private List<ChatVocThreadEntry> threadOf(ChatVoc voc, List<IssueEventDto> conversation) {
        if (voc.getIssueId() == null) {
            return readLegacyThread(voc).stream().map(ChatVocService::masked).toList();
        }
        return conversation.stream().map(ChatVocService::entryOf).toList();
    }

    private static boolean isAnswer(IssueEventDto e) {
        return IssueEventType.VOC_ANSWERED.name().equals(e.type());
    }

    /**
     * 대화의 마지막 줄인 답({@code lastLineAnswerAt}, 마지막 줄이 답이 아니면 {@code null})을 이 행이 모른다 — 차례를 운영자
     * 쪽으로 알거나, 아는 마지막 답보다 뒤의 답이다. 뒤의 것은 신고자가 앞 답을 본 뒤 {@code quvi.chat.enabled} 가 꺼진
     * 사이에 온 답이다.
     */
    private static boolean missed(ChatVoc voc, LocalDateTime lastLineAnswerAt) {
        return lastLineAnswerAt != null && (voc.status() != ChatVocStatus.ANSWERED
                || lastLineAnswerAt.isAfter(voc.getAnsweredAt()));
    }

    /**
     * 신고자에게 읽히는 차례와 새 답변. 옮긴 신고는 신고 Issue 의 대화로 가른다 — 신고자 쪽 표시를 세우는 듣는 쪽은
     * {@code quvi.chat.enabled} 를 끄면 없는데, 그동안에도 운영자는 Issue 에서 답한다. 표시가 놓친 답은 신고자가 아직 열어
     * 보지 않은 답이다. 대화가 비었으면(옮기기 전, 또는 대화 없이 답변 시각만 남은 옛 신고) 표시를 따른다.
     */
    private record Reading(ChatVocStatus status, boolean replyArrived, boolean answerUnread, LocalDateTime answeredAt) {

        static Reading of(ChatVoc voc, List<IssueEventDto> conversation) {
            if (voc.getIssueId() == null || conversation.isEmpty()) {
                return new Reading(voc.status(), voc.replyArrived(), voc.isAnswerUnread(), voc.getAnsweredAt());
            }
            IssueEventDto lastAnswer = null;
            for (IssueEventDto e : conversation) {
                if (isAnswer(e)) {
                    lastAnswer = e;
                }
            }
            boolean operatorLast = isAnswer(conversation.get(conversation.size() - 1));
            boolean missed = missed(voc, operatorLast ? lastAnswer.createdAt() : null);
            // 놓친 답이면 그 답의 시각을 싣는다 — 열람 표시(markSeen)가 그 뒤에 온 답까지 본 것으로 내리지 않게.
            LocalDateTime answeredAt = (missed || voc.getAnsweredAt() == null) && lastAnswer != null
                    ? lastAnswer.createdAt() : voc.getAnsweredAt();
            return new Reading(operatorLast ? ChatVocStatus.ANSWERED : ChatVocStatus.WAITING_OPERATOR,
                    !operatorLast && lastAnswer != null, voc.isAnswerUnread() || missed, answeredAt);
        }
    }

    private static ChatVocThreadEntry entryOf(IssueEventDto e) {
        boolean operator = isAnswer(e);
        return new ChatVocThreadEntry(operator ? ChatVocThreadEntry.OPERATOR : ChatVocThreadEntry.REPORTER,
                operator ? null : e.actorId(), e.body(), e.createdAt());
    }

    private static ChatVocThreadEntry masked(ChatVocThreadEntry e) {
        return ChatVocThreadEntry.OPERATOR.equals(e.role())
                ? new ChatVocThreadEntry(e.role(), null, e.body(), e.at()) : e;
    }

    private static String lastAnswer(List<ChatVocThreadEntry> thread) {
        String last = null;
        for (ChatVocThreadEntry e : thread) {
            if (ChatVocThreadEntry.OPERATOR.equals(e.role())) {
                last = e.body();
            }
        }
        return last;
    }

    /** 본문을 행마다 읽지 않는다 — 조회 횟수가 페이지 크기에 곱해지던 자리다(필드당 1회로 고정). */
    private List<ChatVocDto> toDtos(List<ChatVoc> rows) {
        List<String> ids = rows.stream().map(v -> String.valueOf(v.getVocId())).toList();
        Map<String, String> utterances = chatTextStoreService.readBatch(VOC, ids, UTTERANCE);
        Map<String, String> contents = chatTextStoreService.readBatch(VOC, ids, CONTENT);
        Map<String, String> legacyAnswers = chatTextStoreService.readBatch(VOC, ids, ANSWER);
        List<Long> issueIds = rows.stream().map(ChatVoc::getIssueId).filter(Objects::nonNull).toList();
        Map<Long, List<IssueEventDto>> conversations = issueService.vocConversations(issueIds);
        Set<Long> closed = issueService.closedIds(issueIds);
        Map<Long, String> names = universeService.namesOf(
                rows.stream().map(ChatVoc::getUniverseId).toList());
        return rows.stream().map(v -> {
            String id = String.valueOf(v.getVocId());
            List<IssueEventDto> conversation = v.getIssueId() == null ? List.of()
                    : conversations.getOrDefault(v.getIssueId(), List.of());
            String answer = v.getIssueId() == null ? legacyAnswers.get(id)
                    : lastAnswer(conversation.stream().map(ChatVocService::entryOf).toList());
            return toDto(v, Reading.of(v, conversation), names.get(v.getUniverseId()), utterances.get(id),
                    contents.get(id), answer, null, v.getIssueId() != null && closed.contains(v.getIssueId()));
        }).toList();
    }

    private static ChatVocDto toDto(ChatVoc voc, Reading reading, String universeName,
                                    String utteranceContents, String content, String answer,
                                    List<ChatVocThreadEntry> thread, boolean closed) {
        return new ChatVocDto(
                voc.getVocId(),
                voc.getUserId(),
                voc.getUniverseId(),
                universeName,
                utteranceContents,
                voc.getWorkflowId(),
                voc.getSessionId(),
                content,
                answer,
                voc.getRegisteredAt(),
                reading.answeredAt(),
                reading.status(),
                reading.replyArrived(),
                reading.answerUnread(),
                thread,
                voc.getIssueId(),
                closed);
    }

    private String titleOf(ChatVoc voc) {
        String key = String.valueOf(voc.getVocId());
        return titleOf(chatTextStoreService.read(VOC, key, CONTENT), chatTextStoreService.read(VOC, key, UTTERANCE));
    }

    /** Issue 제목 — 고정 목록의 사유가 있으면 사유, 그 뒤에 내용의 첫 줄. 없으면 내용의 첫 줄. */
    static String titleOf(String content) {
        return titleOf(content, null);
    }

    /**
     * 내용을 적지 않은 신고는 제목을 질문에서 잡는다 — 목록이 "VOC" 나 사유만으로 차지 않게. 질문 줄은 {@code [라벨] 질문} 꼴이라 라벨을 뗀다.
     */
    static String titleOf(String content, String utterance) {
        // 대괄호로 시작하는 자유 글(태그·티켓 번호)을 사유로 읽지 않게, 고정 목록의 사유일 때만 사유로 본다.
        String reason = VocReason.listedOf(content);
        String written = firstLine(reason == null ? content : afterPickedRows(afterFirstLine(content)));
        String about = written != null ? written : question(utterance);
        String title = reason != null ? (about == null ? reason : reason + " — " + about)
                : written != null ? written
                : about == null ? "VOC" : "VOC — " + about;
        return title.length() <= TITLE_MAX ? title : title.substring(0, TITLE_MAX - 1) + "…";
    }

    private static String afterFirstLine(String content) {
        int lineEnd = content.indexOf('\n');
        return lineEnd < 0 ? "" : content.substring(lineEnd + 1);
    }

    // Notification 신고는 사유 줄 뒤에 고른 행 표를 싣고, 신고자가 적은 글은 그 뒤 빈 줄 다음에 둔다 — 표의 열 이름 줄이 제목이
    // 되면 행을 고른 신고가 모두 같은 제목이 된다.
    private static String afterPickedRows(String rest) {
        String body = rest.strip();
        if (!body.startsWith(PICKED_ROWS)) {
            return body;
        }
        int end = body.indexOf("\n\n");
        return end < 0 ? "" : body.substring(end + 2);
    }

    private static String firstLine(String text) {
        return text == null ? null
                : text.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse(null);
    }

    private static String question(String utterance) {
        return utterance == null ? null : utterance.lines().map(String::strip)
                .filter(l -> !l.isEmpty()).findFirst().map(l -> l.replaceFirst("^\\[[^\\]]*\\]\\s*", ""))
                .filter(l -> !l.isBlank()).orElse(null);
    }
}
