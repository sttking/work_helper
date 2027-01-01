package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 대화를 연 channel 의 표지를 text_store(SESSION) 칸에서 그 대화 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝 표시를 남기고 그 뒤
 * 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — 옛 버전으로 되돌린 배포가 그 칸을 다시 읽는다.
 *
 * <p>옛 칸은 <b>있는 것</b>이 목록에서 빠지는 표지였다 — 값은 그대로 옮긴다. 컬럼에 이미 표지가 있는 행은 덮지 않는다(새 코드가
 * 먼저 쓴 표지다). 주인 행이 없는 칸은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 표지가 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionChannelColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "session-channel-column";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String CHANNEL_FIELD = "channel";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final SessionRepository sessionRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[SessionChannelColumn] channel 표지 {}개를 대화 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[SessionChannelColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<String, List<String>> byChannel = textStoreService.readAllByField(TextStoreEntityType.SESSION, CHANNEL_FIELD)
                .entrySet().stream()
                .collect(Collectors.groupingBy(e -> e.getValue().strip(),
                        Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        int moved = 0;
        for (Map.Entry<String, List<String>> e : byChannel.entrySet()) {
            for (List<String> chunk : InListChunks.split(e.getValue())) {
                moved += sessionRepository.markChannel(chunk, e.getKey());
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }
}
