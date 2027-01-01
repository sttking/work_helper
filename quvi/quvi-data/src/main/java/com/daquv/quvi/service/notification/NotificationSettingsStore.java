package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.JsonMappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Universe 마다 Notification 설정 한 칸. 저장한 적 없는 Universe 는 배포 기본값으로 선다.
 *
 * <p>옛 배포 값의 이관: {@code quvi.notification.allowed-recipients} 가 있으면, 저장한 적 없는 Universe 에는 그 주소들로 가는
 * 받는 곳 {@value #LEGACY_RECIPIENT} 하나가 있는 것으로 본다. 그 Universe 의 첫 저장은 이것까지 실은 채 저장되므로, 운영자가
 * 지우기 전에는 사라지지 않는다 — 조용히 버리면 어제까지 오던 알림이 말없이 끊긴다.
 *
 * <p>읽기는 실패하지 않는다 — 읽지 못한 설정은 받는 곳이 없는 설정으로 접고 {@link Loaded#unreadable} 로 알린다. 화면 보기는
 * 접은 채 그리고, 보내는 문은 이를 받는 곳이 없다는 뜻으로 읽지 않고 설정을 읽지 못했다고 거절한다. 함정: 쓰기는 깨진 문서를
 * 접지 않는다 — 접은 뒤 쓰면 읽지 못한 받는 곳·조건이 전부 지워진다.
 */
@Slf4j
@Service
public class NotificationSettingsStore {

    static final String FIELD = "settings";
    public static final String LEGACY_RECIPIENT = "default";

    /** 보내기 전 조건의 값 — 저장된 값, 없으면 배포 기본값. */
    public record Guardrails(Duration duplicateWindow, int dailyCapPerRecipient, int maxEvidenceRows) {
    }

    /**
     * @param stored     이 Universe 가 저장한 적이 있는가 — 없으면 배포 기본값과 옛 받는 곳으로 선 것이다
     * @param unreadable 저장된 설정을 읽지 못했다 — {@code settings} 는 빈 것으로 접은 값이라 받는 곳이 없다는 뜻이 아니다
     */
    public record Loaded(NotificationSettings settings, Guardrails guardrails, boolean stored, boolean unreadable) {
    }

    private final TextStoreService textStoreService;
    private final NamedLock lock;
    private final List<String> legacyRecipients;
    private final int defaultMaxRows;
    private final int defaultWindowMinutes;
    private final int defaultDailyCap;

    public NotificationSettingsStore(TextStoreService textStoreService, NamedLock lock,
                                     @Value("${quvi.notification.allowed-recipients:}") String legacyRecipients,
                                     @Value("${quvi.notification.max-rows:50}") int defaultMaxRows,
                                     @Value("${quvi.notification.cooldown-minutes:1440}") int defaultWindowMinutes,
                                     @Value("${quvi.notification.daily-limit:0}") int defaultDailyCap) {
        this.textStoreService = textStoreService;
        this.lock = lock;
        this.legacyRecipients = legacyRecipients == null ? List.of() : Arrays.stream(legacyRecipients.split(","))
                .map(String::strip).filter(a -> !a.isEmpty()).distinct().toList();
        this.defaultMaxRows = Math.max(1, defaultMaxRows);
        this.defaultWindowMinutes = Math.max(0, defaultWindowMinutes);
        this.defaultDailyCap = Math.max(0, defaultDailyCap);
    }

    public Loaded load(Long universeId) {
        String json;
        try {
            json = textStoreService.read(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId), FIELD);
        } catch (RuntimeException e) {
            log.warn("[notification] 설정 조회 실패 (universeId={})", universeId, e);
            return loaded(new NotificationSettings(), true, true);
        }
        if (json == null || json.isBlank()) {
            return loaded(implied(), false, false);
        }
        try {
            return loaded(JsonMappers.DATE_AS_STRING.readValue(json, NotificationSettings.class), true, false);
        } catch (Exception e) {
            log.warn("[notification] 설정 파싱 실패; 받는 곳 없음으로 접음 (universeId={}): {}", universeId, e.toString());
            return loaded(new NotificationSettings(), true, true);
        }
    }

    /**
     * 최신본에 {@code change} 를 얹어 저장한다 — instance 사이에서 줄 세운다. 저장한 적 없으면 {@link #load} 가 보이는 것에서
     * 시작한다(옛 받는 곳 포함).
     *
     * @return 저장된 것
     */
    public NotificationSettings update(Long universeId, Consumer<NotificationSettings> change) {
        return lock.inLock(SchedulerLock.LOCK_NOTIFICATION, () -> {
            NotificationSettings settings = readForWrite(universeId);
            change.accept(settings);
            write(universeId, settings);
            return settings;
        });
    }

    private NotificationSettings readForWrite(Long universeId) {
        String json = textStoreService.read(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId), FIELD);
        if (json == null || json.isBlank()) {
            return implied();
        }
        try {
            NotificationSettings settings = JsonMappers.DATE_AS_STRING.readValue(json, NotificationSettings.class);
            if (settings.getRecipients() == null) settings.setRecipients(new ArrayList<>());
            return settings;
        } catch (Exception e) {
            throw new IllegalStateException("stored notification settings are unreadable; refusing to overwrite them", e);
        }
    }

    private void write(Long universeId, NotificationSettings settings) {
        try {
            textStoreService.write(TextStoreEntityType.NOTIFICATION, String.valueOf(universeId), FIELD,
                    JsonMappers.DATE_AS_STRING.writeValueAsString(settings));
        } catch (Exception e) {
            throw new IllegalStateException("could not store notification settings: " + e.getMessage(), e);
        }
    }

    private NotificationSettings implied() {
        NotificationSettings settings = new NotificationSettings();
        if (!legacyRecipients.isEmpty()) {
            NotificationSettings.Recipient legacy = new NotificationSettings.Recipient();
            legacy.setId(LEGACY_RECIPIENT);
            legacy.setName(LEGACY_RECIPIENT);
            legacy.setDescription("quvi.notification.allowed-recipients");
            legacy.setChannel(MailNotificationChannel.ID);
            legacy.setAddresses(new ArrayList<>(legacyRecipients));
            settings.getRecipients().add(legacy);
        }
        return settings;
    }

    private Loaded loaded(NotificationSettings settings, boolean stored, boolean unreadable) {
        if (settings.getRecipients() == null) settings.setRecipients(new ArrayList<>());
        Guardrails guardrails = new Guardrails(
                Duration.ofMinutes(settings.getDuplicateWindowMinutes() == null ? defaultWindowMinutes
                        : Math.max(0, settings.getDuplicateWindowMinutes())),
                settings.getDailyCapPerRecipient() == null ? defaultDailyCap : Math.max(0, settings.getDailyCapPerRecipient()),
                settings.getMaxEvidenceRows() == null ? defaultMaxRows : Math.max(1, settings.getMaxEvidenceRows()));
        return new Loaded(settings, guardrails, stored, unreadable);
    }
}
