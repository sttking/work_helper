package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 발화의 철회 시각과 그 발화가 여는 turn 을 브라우저 채널 text store(MESSAGE) 칸에서 그 발화 행의 컬럼으로 한 번 옮기고, 옮긴 뒤
 * 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>옛 철회 칸은 <b>비지 않은 값이 있는 것</b>이 철회였다 — 시각을 읽지 못해도 기동 시각으로 철회를 옮기고, 빈 값은 철회가 아니다.
 * 컬럼에 이미 값이 있는 행은 덮지 않는다(새 코드가 먼저 쓴 값이다). 주인 행이 없는 칸은 옮기지 않고 지운다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public class ChatMessageRetractionColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "chat-message-retraction-columns";

    // 옛 text store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String RETRACTED_AT_FIELD = "retractedAt";
    static final String OPENS_TURN_FIELD = "opensTurn";

    private final ChatTextStoreService chatTextStoreService;
    private final StartupCorrections startupCorrections;
    private final ChatMessageRepository chatMessageRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[ChatMessageRetractionColumns] 철회 시각·여는 turn {}개를 발화 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 지운 칸도 함께 물러났다.
            log.error("[ChatMessageRetractionColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        LocalDateTime now = LocalDateTime.now();
        // 한 번의 잘라내기가 같은 시각을 여러 발화에 적었다 — 시각마다 묶어 UPDATE 한 번으로 옮긴다.
        Map<LocalDateTime, List<Long>> byTime = new LinkedHashMap<>();
        chatTextStoreService.readAllByField(ChatTextStoreEntityType.MESSAGE, RETRACTED_AT_FIELD).forEach((id, raw) -> {
            Long messageId = parseId(id);
            if (messageId != null && raw != null && !raw.isBlank()) {
                byTime.computeIfAbsent(parseTime(raw, now), k -> new ArrayList<>()).add(messageId);
            }
        });
        int moved = 0;
        for (Map.Entry<LocalDateTime, List<Long>> e : byTime.entrySet()) {
            for (List<Long> chunk : InListChunks.split(e.getValue())) {
                moved += chatMessageRepository.markRetracted(chunk, e.getKey());
            }
        }
        for (Map.Entry<String, String> e
                : chatTextStoreService.readAllByField(ChatTextStoreEntityType.MESSAGE, OPENS_TURN_FIELD).entrySet()) {
            Long messageId = parseId(e.getKey());
            if (messageId != null && e.getValue() != null && !e.getValue().isBlank()) {
                moved += chatMessageRepository.markOpensTurn(messageId, e.getValue().strip());
            }
        }
        chatTextStoreService.deleteByField(ChatTextStoreEntityType.MESSAGE, RETRACTED_AT_FIELD);
        chatTextStoreService.deleteByField(ChatTextStoreEntityType.MESSAGE, OPENS_TURN_FIELD);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseId(String raw) {
        try {
            return Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 옛 칸은 LocalDateTime#toString 으로 적었다.
    private static LocalDateTime parseTime(String raw, LocalDateTime fallback) {
        try {
            return LocalDateTime.parse(raw.strip());
        } catch (DateTimeParseException e) {
            return fallback;
        }
    }
}
