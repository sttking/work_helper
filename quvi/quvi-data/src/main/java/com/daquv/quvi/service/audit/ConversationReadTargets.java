package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.service.workflow.QuviBotSessionStateStore;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 남의 대화를 여는 GET 을 알아보고, 그 대화의 소유자를 읽는다 — 공통 입구가 열람 줄을 남길지 가르는 재료다.
 *
 * <p>계약: 알아보는 것은 대화를 <b>여는</b> 경로뿐이다. 세션(trace·chat·콘솔 대화 화면)·workflow 상세와 결과, 세션의 발화 기록, 결과 행의
 * 첫 page 와 파일.
 * 같은 화면이 이어서 부르는 하위 호출(보고서·node 상태·generation)은 이미 연 대화 안의 이동이라 여기서 알아보지 않는다
 * — 알아보면 한 번의 열람이 수십 줄이 된다. 연 workflow 화면이 이어 부르는 결과·하위 발화 상세, 연 세션 상세가 이어 부르는
 * 발화 기록도 같은 까닭으로 {@link #followsOpened}·{@link #followsOpenedSession} 이 열기에서 뺀다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConversationReadTargets {

    public enum Kind { SESSION, QUVIBOT_SESSION, WORKFLOW, EVIDENCE }

    /** 열린 대상. {@code id} 는 {@link Kind#EVIDENCE} 면 null — 한 대화가 아니라 근거 목록이다. */
    public record Reading(Kind kind, String id) {}

    /** 앞단이 이미 연 workflow 화면에서 이어 부르는 호출에 싣는 헤더 — 값은 그 화면이 연 workflowId. web_quvi 쪽 이름과 같아야 한다. */
    public static final String HEADER_OPENED_WORKFLOW = "X-Quvi-Opened-Workflow";

    /** {@link #HEADER_OPENED_WORKFLOW} 의 세션 쪽 — 값은 앞단이 연 세션 상세의 sessionId. web_quvi 쪽 이름과 같아야 한다. */
    public static final String HEADER_OPENED_SESSION = "X-Quvi-Opened-Session";

    private static final Pattern SESSION_DETAIL = Pattern.compile("/trace/sessions/([^/]+)");
    // chat 화면이 대화 주소로 들어올 때 먼저 부르는 세션 상세 — 같은 모양의 Trigger 묶음 목록은 열기가 아니다.
    private static final Pattern CHAT_SESSION_DETAIL = Pattern.compile("/sessions/(?!trigger-groups$)([^/]+)");
    private static final Pattern QUVIBOT_SESSION_DETAIL = Pattern.compile("/quvi-bot/sessions/([^/]+)");
    private static final Pattern SESSION_TRANSCRIPT = Pattern.compile("/chat/sessions/([^/]+)/messages");
    private static final String TRANSCRIPT_PAGE = "/chat/messages";
    private static final Pattern WORKFLOW_DETAIL = Pattern.compile("/trace/workflows/([^/]+)(?:/result)?");
    private static final Pattern WORKFLOW_ROWS =
            Pattern.compile("/workflow/([^/]+)/sqls/\\d+/rows(\\.csv|\\.xlsx)?");
    private static final String EVIDENCE_RECORDS = "/analysis-evidence/records";
    private static final Pattern ROWS_LINK = Pattern.compile("/files/rows/([^/]+)");
    private static final Pattern NOTIFICATION_RESPONSE =
            Pattern.compile("/chat/notification-response(?:/rows\\.(?:csv|xlsx))?");

    private final SessionRepository sessionRepository;

    private final WorkflowRepository workflowRepository;

    private final DownloadLinkSigner signer;

    private final NotificationResponseLink notificationLink;

    private final WorkflowSpawnRecorder spawnRecorder;

    private final QuviBotSessionStore quviBotSessions;

    private final QuviBotSessionStateStore quviBotSessionStates;

    /**
     * @param path   앱-상대 경로
     * @param offset 결과 행 page 의 {@code offset} 질의 값 — 없으면 null. 첫 page 가 아닌 page 는 이미 연 결과를 넘기는 것이다.
     */
    public static Optional<Reading> match(String path, String offset) {
        Matcher session = SESSION_DETAIL.matcher(path);
        if (session.matches()) {
            return Optional.of(new Reading(Kind.SESSION, session.group(1)));
        }
        Matcher chatSession = CHAT_SESSION_DETAIL.matcher(path);
        if (chatSession.matches()) {
            return Optional.of(new Reading(Kind.SESSION, chatSession.group(1)));
        }
        Matcher quviBotSession = QUVIBOT_SESSION_DETAIL.matcher(path);
        if (quviBotSession.matches()) {
            return Optional.of(new Reading(Kind.QUVIBOT_SESSION, quviBotSession.group(1)));
        }
        Matcher transcript = SESSION_TRANSCRIPT.matcher(path);
        if (transcript.matches()) {
            return Optional.of(new Reading(Kind.SESSION, transcript.group(1)));
        }
        Matcher workflow = WORKFLOW_DETAIL.matcher(path);
        if (workflow.matches()) {
            return Optional.of(new Reading(Kind.WORKFLOW, workflow.group(1)));
        }
        Matcher rows = WORKFLOW_ROWS.matcher(path);
        if (rows.matches()) {
            boolean file = rows.group(2) != null;
            if (file || firstRowsPage(offset)) {
                return Optional.of(new Reading(Kind.WORKFLOW, rows.group(1)));
            }
            return Optional.empty();
        }
        if (EVIDENCE_RECORDS.equals(path)) {
            return Optional.of(new Reading(Kind.EVIDENCE, null));
        }
        return Optional.empty();
    }

    // 문자열을 "0" 과 견주면 안 된다 — 결과 행 handler 는 offset 을 int 로 읽고 0 아래를 0 으로 당겨, "00"·"+0"·"-1" 도
    // 첫 page 를 돌려준다. 읽지 못하는 값은 열기로 둔다 — 모를 때는 남기는 쪽이다.
    private static boolean firstRowsPage(String offset) {
        if (offset == null || offset.isBlank()) {
            return true;
        }
        try {
            return Integer.parseInt(offset.trim()) <= 0;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    /**
     * 발화 기록을 page 로 읽는 GET — 세션이 경로가 아니라 {@code sessionId} 질의 값에 있다. 결과 행과 달리 뒤쪽 page 도 열기다:
     * 이 page 를 넘기는 화면은 소유자 본인의 대화만 열어(소유자는 줄이 없다) 소유자가 아닌 사람의 호출은 늘 직접 부른 시도다.
     *
     * @param path 앱-상대 경로
     */
    public static Optional<Reading> matchTranscriptPage(String path, String sessionId) {
        if (!TRANSCRIPT_PAGE.equals(path) || sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Reading(Kind.SESSION, sessionId.trim()));
    }

    /**
     * 결과 파일 링크로 결과 행을 받는 GET — 대화가 경로가 아니라 서명된 링크 안에 있어 {@link #match} 가 못 알아본다.
     * 서명이 맞지 않거나 만료된 링크는 아무 대화도 가리키지 않아 열기가 아니다.
     *
     * @param path 앱-상대 경로
     */
    public Optional<Reading> matchRowsLink(String path) {
        Matcher link = ROWS_LINK.matcher(path);
        if (!link.matches()) {
            return Optional.empty();
        }
        return signer.verify(link.group(1))
                .filter(claims -> DownloadLinkSigner.KIND_ROWS.equals(claims.kind()) && claims.workflowId() != null)
                .map(claims -> new Reading(Kind.WORKFLOW, claims.workflowId()));
    }

    /**
     * 알림의 [응답하기] 링크가 여는 근거 표와 그 행 전부의 파일 — 결과 파일 링크와 같은 결과를 받는 다른 문이라 같은 열기다.
     * 대화가 경로가 아니라 {@code t} 질의 값의 서명된 링크 안에 있다. 서명이 맞지 않거나 만료된 링크는 열기가 아니다.
     *
     * @param path 앱-상대 경로
     */
    public Optional<Reading> matchNotificationResponse(String path, String token) {
        if (!isNotificationResponse(path)) {
            return Optional.empty();
        }
        return notificationLink.verify(token)
                .filter(claims -> claims.workflowId() != null)
                .map(claims -> new Reading(Kind.WORKFLOW, claims.workflowId()));
    }

    /** 알림의 [응답하기] 링크를 질의 값으로 받는 GET 경로인가 — 그 질의 값이 곧 링크다. */
    public static boolean isNotificationResponse(String path) {
        return NOTIFICATION_RESPONSE.matcher(path).matches();
    }

    /**
     * 이미 연 workflow 화면의 후속 호출인가 — 그 workflow 의 결과, 또는 그 workflow 가 띄운 하위 발화의 상세. 그 화면의 열람은
     * 상세 호출이 한 줄로 남겼다. 읽지 못하면 false — 모를 때는 남기는 쪽이다.
     *
     * <p>계약: 호출자는 {@code openedWorkflowId} 가 API key 로 선 호출이 실어 온 값인지 먼저 가린다 — 아무나 실을 수 있으면
     * 그 헤더 하나로 열람이 표에서 지워진다.
     */
    public boolean followsOpened(Reading reading, String openedWorkflowId) {
        if (reading.kind() != Kind.WORKFLOW || openedWorkflowId == null || openedWorkflowId.isBlank()) {
            return false;
        }
        String opened = openedWorkflowId.trim();
        if (opened.equals(reading.id())) {
            return true;
        }
        try {
            return spawnRecorder.parentOf(reading.id()).map(opened::equals).orElse(false);
        } catch (Exception e) {
            log.warn("하위 발화의 부모를 읽지 못해 열기로 남긴다: id={} opened={}", reading.id(), opened, e);
            return false;
        }
    }

    /**
     * 이미 연 세션 상세의 후속 호출인가 — 그 세션의 발화 기록. 그 화면의 열람은 세션 상세 호출이 한 줄로 남겼다.
     *
     * <p>계약: {@link #followsOpened} 와 같다 — 호출자는 {@code openedSessionId} 가 API key 로 선 호출이 실어 온 값인지 먼저 가린다.
     */
    public static boolean followsOpenedSession(Reading reading, String openedSessionId) {
        return reading.kind() == Kind.SESSION && openedSessionId != null && !openedSessionId.isBlank()
                && openedSessionId.trim().equals(reading.id());
    }

    /**
     * 소유자. 대상이 없거나 읽지 못하면 비어 있다 — 호출자는 비었으면 남의 것으로 본다. agent session 은 지금 신원(요청자)의
     * 목록을 보므로 요청 스레드에서 부른다.
     */
    public Optional<String> ownerOf(Reading reading) {
        try {
            return switch (reading.kind()) {
                case SESSION -> sessionRepository.findBySessionId(reading.id()).map(Session::getUserId);
                case QUVIBOT_SESSION -> quviBotOwnerOf(reading.id());
                case WORKFLOW -> workflowRepository.findByWorkflowId(reading.id()).map(Workflow::getUserId);
                case EVIDENCE -> Optional.empty();
            };
        } catch (Exception e) {
            log.warn("열람 대상의 소유자를 읽지 못했다: kind={} id={}", reading.kind(), reading.id(), e);
            return Optional.empty();
        }
    }

    // agent session 은 session 표에 행이 없다 — 그 사람의 목록에 서 있으면 그 사람 것이고(화면이 여는 기준과 같다), 아니면 첫
    // turn 을 연 사람이다. 목록은 사람마다 따로라 요청자의 목록만 볼 수 있다. Trigger 가 연 대화와 연 사람을 적기 전의 대화는
    // 연 사람이 비어, 남이 열면 소유자 없이 남는다.
    private Optional<String> quviBotOwnerOf(String sessionId) {
        String requester = AuthContext.getCurrentUserIdOrNull();
        if (requester != null && quviBotSessions.find(requester, sessionId) != null) {
            return Optional.of(requester);
        }
        return quviBotSessionStates.find(sessionId).map(QuviBotSessionState::getStartedBy);
    }

    /** 줄의 Target — 대상과 소유자. 근거 목록은 대상이 없어 경로 그대로 쓰도록 비어 있다. */
    public static Optional<String> targetOf(Reading reading, String owner) {
        String label = switch (reading.kind()) {
            case SESSION, QUVIBOT_SESSION -> "session " + reading.id();
            case WORKFLOW -> "workflow " + reading.id();
            case EVIDENCE -> null;
        };
        if (label == null) {
            return Optional.empty();
        }
        return Optional.of(owner == null ? label : label + " (owner " + owner + ")");
    }
}
