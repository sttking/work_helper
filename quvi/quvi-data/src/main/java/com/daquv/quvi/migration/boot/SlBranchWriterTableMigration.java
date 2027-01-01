package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.SlBranchWriter;
import com.daquv.quvi.entity.SlBranchWriterId;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SlBranchWriterRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 옛 배포가 text_store({@code SL_BRANCH_WRITER}, entityId {@code "{versionId}:{userId}"})에 남긴 Semantic Layer branch 의
 * 쓴 사람을 {@code quvi_sl_branch_writer} 로 한 번 옮기고 옛 칸을 지운다. 끝나면 표시를 남기고 다음 기동부터 건너뛴다.
 * 이미 table 에 선 사람은 덮지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 남은 뒤 그 instance 가 옛 칸에 쓴 사람이 옮겨지지 못한다.
 * 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SlBranchWriterTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "sl-branch-writer-table";
    static final String LEGACY_FIELD = "body";

    private final SlBranchWriterRepository writers;
    private final TextStoreRepository textStoreRepository;
    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = move();
                textStoreRepository.deleteByEntityType(TextStoreEntityType.SL_BRANCH_WRITER.code());
                startupCorrections.markDone(MARKER_ID);
                return rows;
            });
            if (moved != null && moved > 0) {
                log.info("[SlBranchWriterTable] branch 의 쓴 사람 {}건을 table 로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 기동을 멈춘다 — 옮기지 못한 채 뜨면 그 사람이 쓴 branch 의 PR 을 그 사람이 승인할 수 있다.
            // 표시가 없으니 다음 기동이 다시 시도한다.
            throw new IllegalStateException("[SlBranchWriterTable] branch 의 쓴 사람을 table 로 옮기지 못해 기동을 멈춘다", e);
        }
    }

    private int move() {
        int moved = 0;
        for (Map.Entry<String, String> cell
                : textStoreService.readAllByField(TextStoreEntityType.SL_BRANCH_WRITER, LEGACY_FIELD).entrySet()) {
            String entityId = cell.getKey();
            int colon = entityId.indexOf(':');
            if (colon <= 0 || colon == entityId.length() - 1) {
                continue;
            }
            Long versionId;
            try {
                versionId = Long.valueOf(entityId.substring(0, colon));
            } catch (NumberFormatException e) {
                continue;
            }
            String userId = entityId.substring(colon + 1);
            if (writers.existsById(new SlBranchWriterId(versionId, userId))) {
                continue;
            }
            writers.save(SlBranchWriter.builder().versionId(versionId).userId(userId)
                    .firstWriteAt(firstWriteAt(cell.getValue())).build());
            moved++;
        }
        return moved;
    }

    // 옛 칸의 본문은 {"firstWriteAt":"<LocalDateTime>"} 이다. 읽지 못하면 옮기는 시각으로 선다 — 쓴 사람인 것이 중요하다.
    private LocalDateTime firstWriteAt(String body) {
        try {
            return LocalDateTime.parse(objectMapper.readTree(body).path("firstWriteAt").asText());
        } catch (Exception e) {
            return LocalDateTime.now();
        }
    }
}
