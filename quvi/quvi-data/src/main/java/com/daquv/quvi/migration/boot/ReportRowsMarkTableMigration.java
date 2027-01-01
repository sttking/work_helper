package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.ReportRowsMarkState;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 거둘 보고서 dataset 행 칸의 표시를 text_store(CUSTOM_REPORT_DATA_ROWS, {@code "T:{ref}"}, "mark") 칸에서 행 칸마다의 행으로
 * 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>이미 행이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 표시다. 실행 중인 칸(open)은 행 칸 id 에 든 연 시각을 이어받아
 * 유예 시간이 업그레이드로 다시 시작되지 않는다. 옛 코드도 거두지 않던 값은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 남긴 표시가 옮겨지지 못해, 그 행 칸은
 * 거둬지지 않는다. 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportRowsMarkTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "report-rows-mark-table";

    // 옛 text_store 칸의 entity_id 접두·fieldName·값과 실행 중인 칸 id 의 모양 — 배포에 저장된 것이라 바꾸지 않는다.
    static final String LEGACY_PREFIX = "T:";
    static final String LEGACY_FIELD = "mark";
    static final String LEGACY_OPEN = "open";
    static final String LEGACY_DROP = "drop";
    private static final String SPOOL_PREFIX = "S:";
    private static final DateTimeFormatter SPOOL_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final TextStoreService textStoreService;
    private final ReportRowsMarkRepository markRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[ReportRowsMarkTable] 보고서 행 칸 표시 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 행 칸은 거둬지지 않고 남을 뿐이다.
            log.error("[ReportRowsMarkTable] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 행·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        List<String> ids = textStoreService.listEntityIdsByPrefix(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS,
                LEGACY_PREFIX);
        Map<String, String> states = textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ids,
                LEGACY_FIELD);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int moved = 0;
        for (String id : ids) {
            String ref = id.substring(LEGACY_PREFIX.length());
            ReportRowsMarkState state = stateOf(states.get(id));
            if (!ref.isEmpty() && state != null && !markRepository.existsByRowsRef(ref)) {
                LocalDateTime markedAt = state == ReportRowsMarkState.OPEN ? openedAt(ref, now) : now;
                markRepository.insert(ref, state, markedAt);
                moved++;
            }
            textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, id);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static ReportRowsMarkState stateOf(String raw) {
        if (LEGACY_OPEN.equals(raw)) return ReportRowsMarkState.OPEN;
        if (LEGACY_DROP.equals(raw)) return ReportRowsMarkState.DROP;
        return null;
    }

    // "S:{yyyyMMddHHmmss UTC}:{token}" — 읽지 못하면 지금부터 유예 시간을 센다(일찍 거두는 쪽으로 틀리지 않는다).
    private static LocalDateTime openedAt(String ref, LocalDateTime now) {
        int end = ref.indexOf(':', SPOOL_PREFIX.length());
        if (!ref.startsWith(SPOOL_PREFIX) || end < 0) return now;
        try {
            return LocalDateTime.parse(ref.substring(SPOOL_PREFIX.length(), end), SPOOL_STAMP);
        } catch (DateTimeParseException e) {
            return now;
        }
    }
}
