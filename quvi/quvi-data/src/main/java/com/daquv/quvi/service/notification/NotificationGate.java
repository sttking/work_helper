package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import com.daquv.quvi.service.notification.NotificationOutcome.Status;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Notification 이 나가는 하나의 문 — 받는 곳 하나에 대해 보내기 전 조건을 판정하고, 지나면 그 받는 곳의 통로로 보낸다.
 * SendNotification 과 운영자가 MCP Event 를 받는 곳으로 건 구독이 모두 여기를 지난다.
 *
 * <p>판정 순서: 부른 사람이 그 Universe 에 있나 → 이름 붙은 받는 곳인가 → 근거가 있나 → 통로가 서나(여기까지 거절) → 받는 곳의
 * 조건이 전부 맞나 → 중복·하루 상한(여기까지 보류). 조건 SQL 과 발송은 잠금 밖이고, 장부의 자리 잡기만 잠금 안이다.
 *
 * <p>내용은 부른 쪽이 쓴 대로 나간다 — 여기서 고치거나 가리지 않는다. 문이 정하는 것은 나가도 되는가와 근거 표의 행 수뿐이다.
 */
@Slf4j
@Service
public class NotificationGate {

    static final String DEFAULT_SUBJECT = "[QUVI] Notification";
    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n|[\\r\\n]");

    private final SettingService settingService;
    private final NotificationSettingsStore settingsStore;
    private final NotificationLedger ledger;
    private final NotificationConditionRunner conditionRunner;
    private final NotificationSender sender;
    private final NotificationMailStyleStore mailStyleStore;
    private final Clock clock;
    private final String language;

    @Autowired
    public NotificationGate(SettingService settingService, NotificationSettingsStore settingsStore, NotificationLedger ledger,
                            NotificationConditionRunner conditionRunner, NotificationSender sender,
                            NotificationMailStyleStore mailStyleStore, SeedPromptLanguage promptLanguage) {
        this(settingService, settingsStore, ledger, conditionRunner, sender, mailStyleStore, Clock.systemUTC(),
                promptLanguage.code());
    }

    public NotificationGate(SettingService settingService, NotificationSettingsStore settingsStore, NotificationLedger ledger,
                            NotificationConditionRunner conditionRunner, NotificationSender sender,
                            NotificationMailStyleStore mailStyleStore) {
        this(settingService, settingsStore, ledger, conditionRunner, sender, mailStyleStore, Clock.systemUTC(), null);
    }

    NotificationGate(SettingService settingService, NotificationSettingsStore settingsStore, NotificationLedger ledger,
                     NotificationConditionRunner conditionRunner, NotificationSender sender,
                     NotificationMailStyleStore mailStyleStore, Clock clock) {
        this(settingService, settingsStore, ledger, conditionRunner, sender, mailStyleStore, clock, null);
    }

    private NotificationGate(SettingService settingService, NotificationSettingsStore settingsStore, NotificationLedger ledger,
                             NotificationConditionRunner conditionRunner, NotificationSender sender,
                             NotificationMailStyleStore mailStyleStore, Clock clock, String language) {
        this.settingService = settingService;
        this.settingsStore = settingsStore;
        this.ledger = ledger;
        this.conditionRunner = conditionRunner;
        this.sender = sender;
        this.mailStyleStore = mailStyleStore;
        this.clock = clock;
        this.language = language;
    }

    /** 이 Universe 에서 고를 수 있는 받는 곳 — 이름과 설명. 부르는 쪽이 이름 목록을 보일 때 쓴다. */
    public List<NotificationSettings.Recipient> recipients(Long universeId) {
        return universeId == null ? List.of() : settingsStore.load(universeId).settings().getRecipients();
    }

    /** 근거 표에 싣는 행의 상한 — 부르는 쪽은 이보다 한 행 더 넘기면 끊겼는지가 알림에 적힌다. */
    public int maxEvidenceRows(Long universeId) {
        return settingsStore.load(universeId).guardrails().maxEvidenceRows();
    }

    /**
     * 받는 곳 하나에 보낸다. 예외를 던지지 않는다 — 보내지 않았으면 그 까닭을 돌려준다.
     *
     * <p>계약: 조건 SQL 은 {@code callerUserId} 의 신원으로 이 스레드에서 돈다 — 요청 속성(Request Attribute)을 읽는 Access Rule
     * 이 있으면 부른 사람의 요청 스레드에서 불러야 그 값이 걸린다. 발송까지 기다린다(메일·Webhook 응답 시간 상한까지).
     *
     * @param callerUserId 알림을 부른 사람 — Trigger 가 연 turn 이면 그 Trigger 의 Operator, MCP Event 구독이면
     *                     그 구독을 건 운영자다
     * @param recipientName 받는 곳의 이름. 주소가 아니다 — 이름 붙은 받는 곳 말고는 보내지 않는다
     */
    public NotificationOutcome send(Long universeId, String callerUserId, String recipientName, NotificationContent content) {
        NotificationContent.Evidence evidence = content == null ? null : content.evidence();
        NotificationLedger.Attempt attempt = new NotificationLedger.Attempt(content == null ? null : content.source(),
                callerUserId, recipientName, evidence == null ? null : evidence.reference(), clock.instant());
        try {
            return judgeAndSend(universeId, callerUserId, recipientName, content, attempt);
        } catch (RuntimeException e) {
            // 장부를 쓰지 못한 것처럼 판정 자체가 실패하면 보내지 않는다 — 판정 없이 나간 알림은 되돌릴 수 없다.
            log.error("[notification] 판정 실패 — 보내지 않음 (universeId={}, recipient={})", universeId, recipientName, e);
            return NotificationOutcome.refused(recipientName, Reason.DELIVERY_FAILED, "the notification could not be judged");
        }
    }

    private NotificationOutcome judgeAndSend(Long universeId, String callerUserId, String recipientName,
                                             NotificationContent content, NotificationLedger.Attempt attempt) {
        if (universeId == null || callerUserId == null || !universeId.equals(settingService.universeIdOf(callerUserId))) {
            // 다른 Universe 사람의 신원으로는 이 Universe 의 binding 에서 조건을 돌릴 수 없고, 받는 곳도 이 Universe 의 것이다.
            return refuse(universeId, null, recipientName, Reason.CALLER_OUTSIDE_UNIVERSE, null, attempt);
        }
        NotificationSettingsStore.Loaded loaded = settingsStore.load(universeId);
        if (loaded.unreadable()) {
            // 읽지 못한 설정은 받는 곳이 없는 설정이 아니다 — 받는 곳 이름이 틀렸다고 답하면 원인이 가려진다.
            return refuse(universeId, null, recipientName, Reason.DELIVERY_FAILED, "the notification settings could not be read", attempt);
        }
        NotificationSettings.Recipient recipient = recipientName == null ? null
                : loaded.settings().recipientByName(recipientName);
        if (recipient == null) {
            return refuse(universeId, null, recipientName, Reason.UNKNOWN_RECIPIENT, null, attempt);
        }
        NotificationContent.Evidence evidence = content == null ? null : content.evidence();
        if (evidence == null || evidence.rows() == null || evidence.rows().isEmpty()) {
            return refuse(universeId, recipient.getId(), recipientName, Reason.NO_EVIDENCE, null, attempt);
        }
        String channel = recipient.getChannel();
        String notReady = recipient.targets().isEmpty() ? "the recipient has no address" : sender.notReady(channel);
        if (notReady != null) {
            return refuse(universeId, recipient.getId(), recipientName, Reason.CHANNEL_NOT_READY, notReady, attempt);
        }
        // 잠그기 전에 저장한 받는 곳도 여기서 걸린다 — 저장할 때만 막으면 옛 주소로 계속 나간다.
        String notAllowed = sender.notAllowed(channel, recipient.allTargets());
        if (notAllowed != null) {
            return refuse(universeId, recipient.getId(), recipientName, Reason.ADDRESS_NOT_ALLOWED, notAllowed, attempt);
        }

        NotificationOutcome conditionHold = checkConditions(universeId, callerUserId, recipient, attempt);
        if (conditionHold != null) {
            return conditionHold;
        }

        NotificationSettingsStore.Guardrails guardrails = loaded.guardrails();
        // 자리를 잡기 전에 읽는다 — 읽다 던지면 자리를 무를 길이 없어, 보내지 않았는데 지문·하루 수·실려 갈 보류 수만 잃는다.
        NotificationMailStyle mailStyle = mailStyleStore.load(universeId);
        String fingerprint = fingerprint(evidence);
        NotificationLedger.Admission admission = ledger.admit(universeId, recipient.getId(), fingerprint,
                guardrails.duplicateWindow(), guardrails.dailyCapPerRecipient(), attempt);
        if (!admission.admitted()) {
            return NotificationOutcome.held(recipientName, admission.held(), null, admission.lastSentAt(),
                    admission.heldCounts());
        }

        int max = Math.min(guardrails.maxEvidenceRows(), sender.maxRows(channel));
        boolean truncated = evidence.rows().size() > max || evidence.rowCount() > evidence.rows().size();
        List<Object[]> carried = evidence.rows().size() > max ? evidence.rows().subList(0, max) : evidence.rows();
        NotificationMessage message = new NotificationMessage(recipient.targets(), subjectOf(content.subject()),
                content.text(), new NotificationMessage.Table(null, evidence.columns(), evidence.numeric(), carried, truncated),
                heldTable(admission.heldCounts(), NotificationFrameText.of(language)), content.event(), content.response(),
                content.downloads(), recipient.ccTargets(), recipient.bccTargets(), content.actor(), mailStyle, language);
        try {
            sender.sendNotification(channel, message);
        } catch (Exception e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("[notification] 발송 실패 (universeId={}, recipient={}): {}", universeId, recipientName, detail);
            ledger.undo(universeId, recipient.getId(), fingerprint, admission, detail, attempt);
            // 통로의 오류 문구는 로그와 최근 알림(운영자가 본다)에만 둔다 — 메일 relay 의 host·port, Webhook 받는 쪽의 host 가
            // 실려, 부른 쪽(Agent·MCP client)에 돌려주면 운영자가 아닌 사람에게 내부 주소가 보인다.
            return NotificationOutcome.refused(recipientName, Reason.DELIVERY_FAILED, deliveryFailure(channel));
        }
        try {
            ledger.sent(universeId, recipient.getId(), attempt, carried.size());
        } catch (RuntimeException e) {
            // 이미 나간 알림이다 — send() 의 판정 실패로 흘려 "보내지 않음"이라 답하면 부른 쪽이 다시 보내 두 번 받는다.
            // 자리(지문·오늘 보낸 수)는 admit 이 이미 잡았으니 잃는 것은 최근 알림의 이 한 줄뿐이다.
            log.warn("[notification] 보냈으나 최근 알림에 남기지 못함 (universeId={}, recipient={})", universeId, recipientName, e);
        }
        return new NotificationOutcome(Status.SENT, null, null, recipientName, carried.size(), truncated, null,
                admission.heldCounts());
    }

    // 조건은 모두 맞아야 한다. 처음 요청이 아직 승인되지 않은 조건이 있으면 돌리지 않고 보류한다 — 승인 전에는 그 SQL 이
    // 누구의 신원으로도 돌지 않고, 그렇다고 건너뛰면 조건을 걸려던 받는 곳이 조건 없이 받는다.
    private NotificationOutcome checkConditions(Long universeId, String callerUserId, NotificationSettings.Recipient recipient,
                                                NotificationLedger.Attempt attempt) {
        List<NotificationSettings.Condition> conditions = recipient.getConditions() == null ? List.of()
                : recipient.getConditions();
        for (NotificationSettings.Condition c : conditions) {
            if (c.getActive() == null) {
                return hold(universeId, recipient, Reason.CONDITION_AWAITING_APPROVAL, conditionName(c), attempt);
            }
        }
        for (NotificationSettings.Condition c : conditions) {
            NotificationSettings.Definition def = c.getActive();
            NotificationConditionRunner.Check check = conditionRunner.check(callerUserId, def.getSql(),
                    def.getUniverseSourceId(), false);
            if (check.failure() != null) {
                // 까닭의 원문은 최근 알림에도 로그에도 옮기지 않는다 — DB 오류 문구에는 부른 사람의 신원으로 본 행의 값이 실릴 수
                // 있다. 원인 type·SQLState 는 NotificationConditionRunner 의 줄에 있다.
                log.warn("[notification] 조건 확인 실패 — 보류 (universeId={}, recipient={}, condition={})",
                        universeId, recipient.getName(), def.getName());
                return hold(universeId, recipient, Reason.CONDITION_CHECK_FAILED, def.getName(), attempt);
            }
            if (!check.met()) {
                return hold(universeId, recipient, Reason.CONDITION_NOT_MET, def.getName(), attempt);
            }
        }
        return null;
    }

    private static String conditionName(NotificationSettings.Condition c) {
        return c.getPending() != null ? c.getPending().getName() : null;
    }

    static String deliveryFailure(String channel) {
        return switch (channel) {
            case MailNotificationChannel.ID -> "the mail could not be sent";
            case WebhookChannel.ID -> "the Webhook could not deliver the notification";
            default -> "the channel could not deliver the notification";
        };
    }

    private NotificationOutcome hold(Long universeId, NotificationSettings.Recipient recipient, Reason reason, String detail,
                                     NotificationLedger.Attempt attempt) {
        Map<Reason, Integer> counts = ledger.hold(universeId, recipient.getId(), reason, detail, attempt);
        return NotificationOutcome.held(recipient.getName(), reason, detail, null, counts);
    }

    private NotificationOutcome refuse(Long universeId, String recipientId, String recipientName, Reason reason,
                                       String detail, NotificationLedger.Attempt attempt) {
        if (universeId != null) {
            ledger.refuse(universeId, recipientId, reason, detail, attempt);
        }
        return NotificationOutcome.refused(recipientName, reason, detail);
    }

    /** 제목은 쓴 대로이되 줄바꿈 하나(CRLF 도 하나)를 공백 하나로만 바꾼다 — 메일 머리글로 새지 않게. 제목을 안 준 부르기만 기본 제목이다. */
    static String subjectOf(String raw) {
        if (raw == null) return DEFAULT_SUBJECT;
        return LINE_BREAK.matcher(raw).replaceAll(" ");
    }

    private static NotificationMessage.Table heldTable(Map<Reason, Integer> counts, NotificationFrameText frame) {
        if (counts == null || counts.isEmpty()) return null;
        List<Object[]> rows = new ArrayList<>();
        counts.forEach((reason, n) -> rows.add(new Object[]{frame.reasonLabel(reason), n}));
        return new NotificationMessage.Table(frame.heldTitle(), List.of(frame.heldReasonColumn(), frame.heldCountColumn()),
                List.of(false, true), rows, false);
    }

    // 같은 SQL 이라도 행이 달라지면 새 근거다 — 넘겨받은 행과 전체 행 수를 함께 지문에 넣는다.
    static String fingerprint(NotificationContent.Evidence evidence) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((evidence.sql() == null ? "" : evidence.sql()).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(Long.toString(evidence.rowCount()).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(JsonMappers.DATE_AS_STRING.writeValueAsBytes(evidence.rows()));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
