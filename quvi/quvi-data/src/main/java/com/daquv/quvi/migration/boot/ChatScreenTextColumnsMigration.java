package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Universe 의 채팅 화면 문구를 text_store(CHAT_SCREEN_TEXT, "자리.화면 언어") 칸에서 Universe 설정 행의 컬럼으로 한 번 옮기고 옛
 * 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 Universe 가 없거나 해체 중이면 옮기지 않는다.
 * 컬럼보다 긴 문구는 옮기지 않고 옛 칸에 남긴다 — 그 자리는 제품 문구가 서고, 운영자가 줄여 다시 저장해야 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatScreenTextColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "chat-screen-text-columns";

    private record Spot(String field, Function<UniverseConfig, String> column, BiConsumer<UniverseConfig, String> set) {}

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    private static final List<Spot> SPOTS = List.of(
            new Spot("emptyHeading.ko", UniverseConfig::getChatEmptyHeadingKo, UniverseConfig::setChatEmptyHeadingKo),
            new Spot("emptyHeading.en", UniverseConfig::getChatEmptyHeadingEn, UniverseConfig::setChatEmptyHeadingEn),
            new Spot("inputPlaceholder.ko", UniverseConfig::getChatInputPlaceholderKo,
                    UniverseConfig::setChatInputPlaceholderKo),
            new Spot("inputPlaceholder.en", UniverseConfig::getChatInputPlaceholderEn,
                    UniverseConfig::setChatInputPlaceholderEn),
            new Spot("footnote.ko", UniverseConfig::getChatFootnoteKo, UniverseConfig::setChatFootnoteKo),
            new Spot("footnote.en", UniverseConfig::getChatFootnoteEn, UniverseConfig::setChatFootnoteEn));

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[ChatScreenTextColumns] 채팅 화면 문구 {}칸을 Universe 설정 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 채팅 화면은 제품 문구를 보인다.
            log.error("[ChatScreenTextColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Spot spot : SPOTS) {
            for (Map.Entry<String, String> e
                    : textStoreService.readAllByField(TextStoreEntityType.CHAT_SCREEN_TEXT, spot.field()).entrySet()) {
                String text = e.getValue() == null || e.getValue().isBlank() ? null : e.getValue().strip();
                if (text != null && Utf8Text.exceedsBytes(text, UniverseConfigService.SCREEN_TEXT_MAX_BYTES)) {
                    log.warn("[ChatScreenTextColumns] universeId={} 의 채팅 화면 문구 {} 가 {} byte 를 넘어 옮기지 않는다"
                            + " — 그 자리는 제품 문구가 선다", e.getKey(), spot.field(), UniverseConfigService.SCREEN_TEXT_MAX_BYTES);
                    continue;
                }
                Long universeId = liveUniverse(e.getKey());
                if (text != null && universeId != null) {
                    UniverseConfig row = universeConfigRepository.findById(universeId)
                            .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
                    if (spot.column().apply(row) == null) {
                        spot.set().accept(row, text);
                        universeConfigRepository.save(row);
                        moved++;
                    }
                }
                textStoreService.deleteByField(TextStoreEntityType.CHAT_SCREEN_TEXT, e.getKey(), spot.field());
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private Long liveUniverse(String key) {
        Long universeId;
        try {
            universeId = Long.valueOf(key.strip());
        } catch (NumberFormatException e) {
            return null;
        }
        if (universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return null;
        }
        return universeId;
    }
}
