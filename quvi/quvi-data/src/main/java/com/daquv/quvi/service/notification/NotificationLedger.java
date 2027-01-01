package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.NotificationHeldCount;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.NotificationDailySentRepository;
import com.daquv.quvi.repository.NotificationHeldCountRepository;
import com.daquv.quvi.repository.NotificationSentMarkRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import com.daquv.quvi.service.notification.NotificationOutcome.Status;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Universe 마다의 Notification 장부와 최근 알림. 장부는 받는 곳마다 중복 판정 기간 안에 보낸 근거의 지문, 오늘(KST) 보낸 수,
 * 마지막 발송 뒤 보류한 수를 든다 — 각각 제 표의 행이다. 최근 알림은 text_store 한 칸이고, 보냄·보류·거절과 그 사유뿐이다 —
 * 제목·글·행은 남기지 않는다.
 *
 * <p>invariant: 모든 읽고-다시-쓰기는 {@code notification} {@link NamedLock} 안에서 한다 — instance 가 여럿이어도 같은 받는 곳의 하루 상한과
 * 중복 판정이 한 장부를 본다. 그래서 보내기 전에 자리를 잡고({@link #admit}), 발송이 실패하면 그 자리를 무른다({@link #undo}).
 * 발송은 잠금 밖이다.
 */
@Slf4j
@Service
public class NotificationLedger {

    static final String RECENT = "recent";
    static final int MAX_RECENT = 200;
    private static final ZoneId KST = ProductZone.ZONE;
    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;
    private static final TypeReference<List<RecentEntry>> RECENT_LIST = new TypeReference<>() {
    };

    private final TextStoreService textStoreService;
    private final NamedLock lock;
    private final NotificationDailySentRepository dailySent;
    private final NotificationSentMarkRepository sentMarks;
    private final NotificationHeldCountRepository heldCounts;

    public NotificationLedger(TextStoreService textStoreService, NamedLock lock, NotificationDailySentRepository dailySent,
                              NotificationSentMarkRepository sentMarks, NotificationHeldCountRepository heldCounts) {
        this.textStoreService = textStoreService;
        this.lock = lock;
        this.dailySent = dailySent;
        this.sentMarks = sentMarks;
        this.heldCounts = heldCounts;
    }

    /**
     * 시도 하나 — 최근 알림 한 줄의 재료다.
     *
     * @param recipient 받는 곳의 이름. 이름으로 찾지 못한 거절이면 부른 쪽이 넘긴 그대로다
     * @param reference 근거를 다시 찾아갈 좌표. null 허용
     */
    public record Attempt(String source, String caller, String recipient, String reference, Instant at) {
    }

    /**
     * 최근 알림 한 줄.
     *
     * @param recipientId 받는 곳의 고정 id — 이름을 바꿔도 같은 받는 곳의 줄을 찾는다. 받는 곳을 찾기 전의 거절과 이 칸이
     *                    생기기 전의 줄은 null
     * @param outcome {@link Status#name()}
     * @param reason  {@link Reason#code()}. 보냈으면 null
     * @param rows    실은 근거 행 수. 보내지 않았으면 null
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecentEntry(Instant at, String source, String caller, String recipient, String recipientId,
                              String outcome, String reason, String detail, String reference, Integer rows) {
    }

    /**
     * @param held       보류한 까닭. 자리를 잡았으면 null
     * @param heldCounts 보류했으면 이번 것까지 센 수, 자리를 잡았으면 이번 알림이 보고할 수(장부에서는 비웠다)
     */
    public record Admission(Reason held, Instant lastSentAt, Map<Reason, Integer> heldCounts) {
        public boolean admitted() {
            return held == null;
        }
    }

    /**
     * 보내도 되면 자리를 잡는다 — 지문을 남기고, 오늘 보낸 수를 올리고, 보고할 보류 건수를 가져가며 비운다. 안 되면 보류로
     * 세고 최근 알림에 남긴다. {@code window} 0 은 중복을 보지 않고, {@code dailyCap} 0 은 상한이 없다.
     */
    public Admission admit(Long universeId, String recipientKey, String fingerprint, Duration window, int dailyCap,
                           Attempt attempt) {
        return lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            LocalDate today = dayOf(attempt.at());
            // 지난 날의 수와 중복 판정 기간이 지난 지문은 Universe 째 걷는다 — 지운 받는 곳의 행도 함께 간다.
            dailySent.deleteBefore(universeId, today);
            sentMarks.deleteSentUpTo(universeId, timeOf(attempt.at().minus(window)));
            Optional<LocalDateTime> last = window.isZero() ? Optional.empty()
                    : sentMarks.findSentAt(universeId, recipientKey, fingerprint);
            Reason held = null;
            if (last.isPresent()) {
                held = Reason.DUPLICATE;
            } else if (!claimDay(universeId, recipientKey, today, dailyCap)) {
                held = Reason.DAILY_CAP;
            }
            if (held != null) {
                Map<Reason, Integer> counts = addHeld(universeId, recipientKey, Map.of(held, 1));
                appendRecent(universeId, recipientKey, attempt, Status.HELD, held, null, null);
                return new Admission(held, last.map(NotificationLedger::instantOf).orElse(null), counts);
            }
            if (!window.isZero()) {
                sentMarks.insert(universeId, recipientKey, fingerprint, timeOf(attempt.at()));
            }
            Map<Reason, Integer> report = heldOf(universeId, recipientKey);
            heldCounts.deleteByRecipient(universeId, recipientKey);
            return new Admission(null, null, report);
        });
    }

    // 자리는 그날의 행에 거는 조건 붙은 UPDATE 하나가 가른다. 행이 없을 때만 넣는다 — 없음을 본 뒤 넣기까지는 잠금이 줄을 세운다.
    private boolean claimDay(Long universeId, String recipientKey, LocalDate day, int dailyCap) {
        int limit = dailyCap > 0 ? dailyCap : Integer.MAX_VALUE;
        if (dailySent.claim(universeId, recipientKey, day, limit) == 1) {
            return true;
        }
        if (dailySent.existsByUniverseIdAndRecipientIdAndSentDay(universeId, recipientKey, day)) {
            return false;
        }
        dailySent.insert(universeId, recipientKey, day, 1);
        return true;
    }

    /** 보내기 전 조건에서 보류한 것 — 세고 최근 알림에 남긴다. @return 이번 것까지 센 보류 건수 */
    public Map<Reason, Integer> hold(Long universeId, String recipientKey, Reason reason, String detail, Attempt attempt) {
        return lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            Map<Reason, Integer> counts = addHeld(universeId, recipientKey, Map.of(reason, 1));
            appendRecent(universeId, recipientKey, attempt, Status.HELD, reason, detail, null);
            return counts;
        });
    }

    /** 거절 — 세지 않고 최근 알림에만 남긴다. @param recipientKey 받는 곳을 찾은 뒤의 거절이면 그 고정 id, 찾기 전이면 null */
    public void refuse(Long universeId, String recipientKey, Reason reason, String detail, Attempt attempt) {
        lock.inLock(SchedulerLock.LOCK_NOTIFICATION,
                () -> appendRecent(universeId, recipientKey, attempt, Status.REFUSED, reason, detail, null));
    }

    public void sent(Long universeId, String recipientKey, Attempt attempt, int rows) {
        lock.inLock(SchedulerLock.LOCK_NOTIFICATION,
                () -> appendRecent(universeId, recipientKey, attempt, Status.SENT, null, null, rows));
    }

    /** 발송이 실패했을 때 {@link #admit} 이 잡은 자리를 무른다 — 지문·오늘 보낸 수·가져간 보류 건수를 되돌린다. */
    public void undo(Long universeId, String recipientKey, String fingerprint, Admission admission, String detail,
                     Attempt attempt) {
        lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            sentMarks.deleteIfSentBy(universeId, recipientKey, fingerprint, timeOf(attempt.at()));
            dailySent.release(universeId, recipientKey, dayOf(attempt.at()));
            addHeld(universeId, recipientKey, admission.heldCounts());
            appendRecent(universeId, recipientKey, attempt, Status.REFUSED, Reason.DELIVERY_FAILED, detail, null);
        });
    }

    private Map<Reason, Integer> addHeld(Long universeId, String recipientKey, Map<Reason, Integer> add) {
        add.forEach((reason, n) -> {
            if (heldCounts.add(universeId, recipientKey, reason.name(), n) == 0) {
                heldCounts.insert(universeId, recipientKey, reason.name(), n);
            }
        });
        return heldOf(universeId, recipientKey);
    }

    private Map<Reason, Integer> heldOf(Long universeId, String recipientKey) {
        Map<Reason, Integer> out = new EnumMap<>(Reason.class);
        for (NotificationHeldCount row : heldCounts.findByUniverseIdAndRecipientId(universeId, recipientKey)) {
            try {
                if (row.getHeldCount() > 0) out.put(Reason.valueOf(row.getReason()), row.getHeldCount());
            } catch (IllegalArgumentException ignored) {
                // 걷힌 사유의 옛 수는 보고하지 않는다.
            }
        }
        return out;
    }

    /**
     * 옛 배포가 text_store 에 남긴 받는 곳 하나의 장부를 행으로 들인다. 새 코드가 먼저 세운 행은 덮지 않는다 — 수는 더하고, 이미
     * 있는 지문은 그대로 둔다. {@code sentCount} 는 {@code day} 의 수다.
     */
    public void restore(Long universeId, String recipientKey, LocalDate day, int sentCount, Map<String, Instant> sent,
                        Map<Reason, Integer> held) {
        lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            if (sentCount > 0 && dailySent.add(universeId, recipientKey, day, sentCount) == 0) {
                dailySent.insert(universeId, recipientKey, day, sentCount);
            }
            sent.forEach((fingerprint, at) -> {
                if (sentMarks.findSentAt(universeId, recipientKey, fingerprint).isEmpty()) {
                    sentMarks.insert(universeId, recipientKey, fingerprint, timeOf(at));
                }
            });
            addHeld(universeId, recipientKey, held);
        });
    }

    /** 장부의 행 — 최근 알림 칸은 Universe 의 text_store 칸과 함께 간다. */
    public void deleteFor(Long universeId) {
        dailySent.deleteByUniverseId(universeId);
        sentMarks.deleteByUniverseId(universeId);
        heldCounts.deleteByUniverseId(universeId);
    }

    /** 최근 것이 앞이다. */
    public List<RecentEntry> recent(Long universeId) {
        List<RecentEntry> entries = readRecent(universeId);
        List<RecentEntry> out = new ArrayList<>(entries);
        Collections.reverse(out);
        return out;
    }

    private void appendRecent(Long universeId, String recipientKey, Attempt attempt, Status outcome, Reason reason,
                              String detail, Integer rows) {
        List<RecentEntry> entries = new ArrayList<>(readRecent(universeId));
        entries.add(new RecentEntry(attempt.at(), attempt.source(), attempt.caller(), attempt.recipient(), recipientKey,
                outcome.name(), reason == null ? null : reason.code(), detail, attempt.reference(), rows));
        while (entries.size() > MAX_RECENT) {
            entries.remove(0);
        }
        save(universeId, RECENT, entries);
    }

    private List<RecentEntry> readRecent(Long universeId) {
        String json = textStoreService.read(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId), RECENT);
        if (json == null || json.isBlank()) return List.of();
        try {
            List<RecentEntry> entries = MAPPER.readValue(json, RECENT_LIST);
            return entries == null ? List.of() : entries;
        } catch (Exception e) {
            log.warn("[notification] 최근 알림을 읽지 못해 새로 시작한다 (universeId={}): {}", universeId, e.toString());
            return List.of();
        }
    }

    private static LocalDate dayOf(Instant at) {
        return LocalDate.ofInstant(at, KST);
    }

    // 초로 자른다 — MySQL 의 TIMESTAMP 는 초 아래를 반올림해 넣으므로, 자르지 않으면 무를 때 "그 시각까지" 가 제 지문을 놓친다.
    private static LocalDateTime timeOf(Instant at) {
        return LocalDateTime.ofInstant(at, KST).truncatedTo(ChronoUnit.SECONDS);
    }

    private static Instant instantOf(LocalDateTime at) {
        return at.atZone(KST).toInstant();
    }

    private void save(Long universeId, String field, Object value) {
        try {
            textStoreService.write(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId), field,
                    MAPPER.writeValueAsString(value));
        } catch (Exception e) {
            throw new IllegalStateException("could not store the notification " + field + ": " + e.getMessage(), e);
        }
    }
}
