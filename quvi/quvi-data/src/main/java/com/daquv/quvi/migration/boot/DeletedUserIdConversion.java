package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * 옛 묘비(text_store 의 지운 로그인 id — 계정 행은 지워졌다)마다 {@code deleted_at} 이 선 계정 행을 세운다. 다 세우면 끝났다는
 * 표시를 남기고, 그 뒤 기동은 아무것도 읽지 않는다. 옛 행은 이 버전에서 지우지 않는다.
 *
 * <p>함정: 표시가 서기 전까지는 옛 묘비의 id 가 막히지 않는다 — 막힌 id 는 이제 행으로만 판정한다. 그래서 다른 기동 이행보다 먼저
 * 돈다. 옛 버전 instance 가 아직 도는 배포에서는 표시 뒤에 그 instance 가 남긴 묘비가 행이 되지 못한다 — 모든 instance 를 멈추고
 * 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
public class DeletedUserIdConversion implements ApplicationRunner {

    static final String MARKER_ID = "deleted-user-id-to-row";
    public static final String LEGACY_FIELD = "deletedAt";

    private final UserRepository userRepository;
    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer created = new TransactionTemplate(transactionManager).execute(s -> convert());
            if (created != null && created > 0) {
                log.info("[DeletedUserId] 옛 묘비 {}건을 지운 계정 행으로 세움", created);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옛 묘비의 id 는 막히지 않는다.
            log.warn("[DeletedUserId] 옛 묘비를 행으로 세우지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 세운 행과 표시가 함께 되돌려져야 한다. */
    public int convert() {
        Map<String, String> legacy = textStoreService.readAllByField(TextStoreEntityType.DELETED_USER_ID, LEGACY_FIELD);
        int created = 0;
        for (Map.Entry<String, String> tombstone : legacy.entrySet()) {
            // 행이 있으면 그 id 로 다시 선 계정이다(부트스트랩 System Admin 은 막힌 id 를 묻지 않는다) — 덮지 않는다.
            if (userRepository.existsById(tombstone.getKey())) {
                continue;
            }
            userRepository.save(User.tombstone(tombstone.getKey(), deletedAt(tombstone.getValue())));
            created++;
        }
        startupCorrections.markDone(MARKER_ID);
        return created;
    }

    // 옛 본문은 Instant.toString() 이다. 읽지 못해도 막는 것이 요점이라 지금 시각으로 세운다.
    private static LocalDateTime deletedAt(String text) {
        if (text == null) {
            return LocalDateTime.now();
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(text.strip()), ZoneId.systemDefault());
        } catch (DateTimeParseException e) {
            return LocalDateTime.now();
        }
    }
}
