package com.daquv.quvi.service.issue;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Issue 가 열리면 그 종류를 고른 Notification 받는 곳마다 {@link NotificationGate} 로 넘긴다 — 나가도 되는가(받는 곳의 SQL 조건·중복
 * 억제·하루 상한)와 통로는 문이 정한다. 문은 그 받는 곳의 Issue 알림을 저장한 운영자의 신원으로 부른다.
 *
 * <p>본문·댓글은 싣지 않는다. VOC 는 제목이 신고 내용의 앞부분이라 제목 대신 사유를 싣는다. 질문은 제목이 질문 그 자체라
 * 제목 자리를 비운다.
 */
@Slf4j
@Component
public class IssueOpenedNotifier {

    static final String SOURCE_PREFIX = "Issue ";
    static final String ACTOR = "issue-alert";
    static final List<String> COLUMNS = List.of("Issue", "종류", "Universe", "열린 시각", "제목", "링크");
    static final List<String> VOC_COLUMNS = List.of("Issue", "종류", "Universe", "열린 시각", "사유", "링크");
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String BODY = "body";
    private static final String QUESTION = "question";

    private final IssueRepository issueRepository;
    private final TextStoreService textStore;
    private final UniverseService universeService;
    private final NotificationSettingsStore settingsStore;
    private final NotificationGate gate;
    private final McpEventEvaluator evaluator;
    private final String baseUrl;

    public IssueOpenedNotifier(IssueRepository issueRepository, TextStoreService textStore, UniverseService universeService,
                               NotificationSettingsStore settingsStore, NotificationGate gate, McpEventEvaluator evaluator,
                               PublicBaseUrl publicBaseUrl) {
        this.issueRepository = issueRepository;
        this.textStore = textStore;
        this.universeService = universeService;
        this.settingsStore = settingsStore;
        this.gate = gate;
        this.evaluator = evaluator;
        this.baseUrl = publicBaseUrl.value();
    }

    // 커밋 뒤, 연 사람의 요청 밖에서 — 문은 통로의 응답을 기다리고, 그동안 Issue 열기·신고 등록을 붙잡지 않는다.
    // 함정: fallbackExecution 을 빼면 트랜잭션 밖에서 낸 사건은 조용히 안 돈다.
    @Async("dbExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onIssueOpened(IssueService.IssueOpened event) {
        try {
            notifyOpened(event.issueId(), event.openedAt());
        } catch (RuntimeException e) {
            log.warn("[issue-alert] 알림을 넘기지 못함 (issueId={})", event.issueId(), e);
        }
    }

    void notifyOpened(Long issueId, LocalDateTime openedAt) {
        Issue issue = issueRepository.findById(issueId).orElse(null);
        if (issue == null) {
            return;
        }
        List<NotificationSettings.Recipient> targets =
                subscribed(settingsStore.load(issue.getUniverseId()).settings(), issue.getKind());
        if (targets.isEmpty()) {
            return;
        }
        String reason = issue.getKind() == IssueKind.VOC
                ? VocReason.listedOf(textStore.read(TextStoreEntityType.ISSUE, String.valueOf(issueId), BODY)) : null;
        boolean question = issue.getKind() != IssueKind.VOC
                && textStore.read(TextStoreEntityType.ISSUE, String.valueOf(issueId), QUESTION) != null;
        NotificationContent content = contentOf(issue, openedAt == null ? issue.getCreatedAt() : openedAt,
                universeService.nameOf(issue.getUniverseId()), reason, question, baseUrl);
        for (NotificationSettings.Recipient r : targets) {
            String caller = r.getIssueAlert().getSavedBy();
            try {
                // 빈 Request Attribute 로 — 연 사람(신고자)의 값으로 운영자의 조건이 돌면 안 된다.
                NotificationOutcome outcome = evaluator.asPerson(caller, Map.of(),
                        () -> gate.send(issue.getUniverseId(), caller, r.getName(), content));
                log.info("[issue-alert] issueId={} recipient={} → {}{}", issueId, r.getName(), outcome.status(),
                        outcome.reason() == null ? "" : " (" + outcome.reason().code() + ")");
            } catch (McpEventEvaluator.AccountGone e) {
                // 저장한 운영자의 계정이 사라졌다 — 문을 부를 신원이 없다.
                log.info("[issue-alert] 받는 곳으로 넘기지 못함 (issueId={}, recipient={}): {}", issueId, r.getName(),
                        e.getMessage());
            } catch (RuntimeException e) {
                // 뜻밖의 실패는 이 받는 곳만 놓친다 — 남은 받는 곳은 그대로 받는다.
                log.warn("[issue-alert] 받는 곳으로 넘기지 못함 (issueId={}, recipient={})", issueId, r.getName(), e);
            }
        }
    }

    /** 이 종류를 고른 받는 곳. */
    static List<NotificationSettings.Recipient> subscribed(NotificationSettings settings, IssueKind kind) {
        List<NotificationSettings.Recipient> out = new ArrayList<>();
        for (NotificationSettings.Recipient r : settings.getRecipients()) {
            NotificationSettings.IssueAlert alert = r.getIssueAlert();
            if (alert != null && alert.getSavedBy() != null && alert.getKinds() != null
                    && alert.getKinds().contains(kind.name())) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * Issue 한 건이 한 행인 근거 표. 같은 Issue 의 같은 열림이면 같은 근거다(중복 억제).
     *
     * @param vocReason VOC 의 사유 — 제목 자리에 들어간다. VOC 가 아니면 쓰지 않는다
     * @param question  질문 Issue 인가 — 참이면 제목 자리를 비운다
     */
    static NotificationContent contentOf(Issue issue, LocalDateTime openedAt, String universeName, String vocReason,
                                         boolean question, String baseUrl) {
        boolean voc = issue.getKind() == IssueKind.VOC;
        String kind = issue.getKind().name();
        String number = "#" + issue.getIssueId();
        String link = baseUrl + "/admin/inbox/" + issue.getIssueId();
        String headline = voc ? vocReason : question ? null : issue.getTitle();
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{number, kind, universeName,
                openedAt == null ? null : openedAt.format(AT), headline, link});
        List<Boolean> numeric = List.of(false, false, false, false, false, false);

        String subject = "[QUVI] " + SOURCE_PREFIX + number + " 열림 — " + kind;
        String text = kind + " Issue " + number + " 가 열렸습니다."
                + (headline == null ? "" : "\n" + (voc ? "사유: " : "") + headline)
                + "\n" + link;
        String source = SOURCE_PREFIX + kind;
        return new NotificationContent(source, subject, text,
                new NotificationContent.Evidence("issue " + issue.getIssueId(), voc ? VOC_COLUMNS : COLUMNS, numeric,
                        rows, 1, SOURCE_PREFIX + number),
                new NotificationContent.Event(source, null, openedAt == null ? null
                        : openedAt.atZone(ZoneId.systemDefault()).toInstant())).withActor(ACTOR);
    }
}
