package com.daquv.quvi.migration.boot;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.announcement.AnnouncementDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 목록이 되기 전의 배포 공지 한 칸(text_store(ANNOUNCEMENT, "GLOBAL", "body"))을 공지 목록 칸("items")의 한 건으로 한 번 옮기고 옛
 * 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>목록이 이미 있으면 옮기지 않고 지운다 — 옛 코드도 목록이 있으면 옛 칸을 읽지 않았다. 읽을 수 없는 옛 칸은 지우지 않고 남겨 손으로
 * 되살릴 수 있게 한다(옛 코드도 그 칸을 덮어쓰기를 거절했다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnouncementItemsMigration implements ApplicationRunner {

    static final String MARKER_ID = "announcement-items";

    // 옛 text_store 칸 — 배포에 저장된 키라 바꾸지 않는다.
    static final String ENTITY_ID = "GLOBAL";
    static final String ITEMS_FIELD = "items";
    static final String LEGACY_FIELD = "body";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final NamedLock lock;
    private final ObjectMapper objectMapper;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            if (Boolean.TRUE.equals(migrate())) {
                log.info("[AnnouncementItems] 옛 공지 한 칸을 공지 목록으로 옮김");
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옛 공지는 배너에 뜨지 않는다.
            log.error("[AnnouncementItems] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 옮겼으면 true. 공지 쓰기와 같은 잠금 안에서 돈다 — 밖에서 돌면 그 사이 다른 instance 가 쓴 목록을 덮는다. */
    Boolean migrate() {
        return lock.inLock(SchedulerLock.LOCK_ANNOUNCEMENT, () -> {
            if (startupCorrections.done(MARKER_ID)) {
                return false;
            }
            boolean moved = false;
            String json = textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, LEGACY_FIELD);
            if (json != null && !json.isBlank()) {
                String items = textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, ITEMS_FIELD);
                if (items == null || items.isBlank()) {
                    AnnouncementItemDto item = parse(json);
                    if (item == null) {
                        log.warn("[AnnouncementItems] 옛 공지 칸을 읽을 수 없어 옮기지 못함 — 옛 칸을 남긴다");
                        startupCorrections.markDone(MARKER_ID);
                        return false;
                    }
                    textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, ITEMS_FIELD,
                            serialize(List.of(item)));
                    moved = true;
                }
                textStoreService.deleteByField(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, LEGACY_FIELD);
            }
            startupCorrections.markDone(MARKER_ID);
            return moved;
        });
    }

    // 올라간 시각은 마지막으로 고친 시각밖에 남아 있지 않다.
    private AnnouncementItemDto parse(String json) {
        try {
            AnnouncementDto old = objectMapper.readValue(json, AnnouncementDto.class);
            return new AnnouncementItemDto(1L, null, old.level(), old.message(), old.updatedAt(), old.expiresAt(),
                    old.updatedAt(), old.updatedBy(), old.updatedAt(), old.updatedBy(), null);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private String serialize(List<AnnouncementItemDto> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("공지 직렬화 실패", e);
        }
    }
}
